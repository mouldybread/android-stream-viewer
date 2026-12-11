const test = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const SV = require(path.join(__dirname, '..', '..', 'main', 'assets', 'player', 'stream.js'));

// ---- fakes -------------------------------------------------------------------------------

class FakeClock {
    constructor() { this.t = 1000; this.nextId = 1; this.tasks = new Map(); }
    now() { return this.t; }
    setTimeout(fn, ms) { const id = this.nextId++; this.tasks.set(id, { at: this.t + ms, fn, every: 0 }); return id; }
    setInterval(fn, ms) { const id = this.nextId++; this.tasks.set(id, { at: this.t + ms, fn, every: ms }); return id; }
    clearTimeout(id) { this.tasks.delete(id); }
    clearInterval(id) { this.tasks.delete(id); }
    pending() { return this.tasks.size; }
    advance(ms) {
        const end = this.t + ms;
        for (;;) {
            let nextId = null;
            let next = null;
            for (const [id, task] of this.tasks) {
                if (task.at <= end && (next === null || task.at < next.at)) { next = task; nextId = id; }
            }
            if (!next) break;
            this.t = next.at;
            if (next.every) next.at += next.every; else this.tasks.delete(nextId);
            next.fn();
        }
        this.t = end;
    }
}

class FakeVideo {
    constructor(ops) {
        this.ops = ops;
        this.listeners = {};
        this.currentTime = 0;
        this.paused = false;
        this.error = null;
        this.videoWidth = 0;
        this.videoHeight = 0;
        this.buffered = { length: 0 };
        this._srcObject = null;
        this._src = '';
        this.attrs = {};
        this.quality = null;
    }
    get srcObject() { return this._srcObject; }
    set srcObject(v) { this.ops.push('srcObject=' + (v ? 'stream' : 'null')); this._srcObject = v; }
    get src() { return this._src; }
    set src(v) { this.ops.push('src=' + (v ? 'set' : 'empty')); this._src = v; if (v) this.attrs.src = v; }
    addEventListener(name, fn) { (this.listeners[name] = this.listeners[name] || []).push(fn); }
    emit(name) { (this.listeners[name] || []).forEach((fn) => fn({})); }
    play() { return Promise.resolve(); }
    load() {}
    removeAttribute(name) { delete this.attrs[name]; }
    getAttribute(name) { return this.attrs[name] || null; }
    getVideoPlaybackQuality() { return this.quality; }
}

function setup(config = {}, options = {}) {
    const clock = new FakeClock();
    const ops = [];
    const sockets = [];
    const peers = [];
    const sources = [];
    const bridgeCalls = [];
    const video = new FakeVideo(ops);
    const status = { textContent: '', style: { display: '' } };

    class FakeWebSocket {
        constructor(url) { this.url = url; this.readyState = 0; this.sent = []; sockets.push(this); }
        send(data) { this.sent.push(JSON.parse(data)); }
        close() { this.readyState = 3; }
        open() { this.readyState = 1; if (this.onopen) this.onopen(); }
        message(data) { if (this.onmessage) this.onmessage({ data }); }
        drop(code = 1006) { this.readyState = 3; if (this.onclose) this.onclose({ code }); }
    }

    class FakePeer {
        constructor() {
            this.closed = false;
            this.iceConnectionState = 'new';
            this.localDescription = { sdp: 'local-sdp' };
            this.transceivers = [];
            peers.push(this);
        }
        addTransceiver(kind) { this.transceivers.push(kind); }
        async createOffer() { return { sdp: options.offerSdp || 'v=0' }; }
        async setLocalDescription() { if (this.onicecandidate) this.onicecandidate({ candidate: null }); }
        async setRemoteDescription() {}
        getReceivers() { return []; }
        close() { this.closed = true; }
    }

    class FakeMediaSource {
        constructor() { this.readyState = 'open'; this.listeners = {}; sources.push(this); }
        addEventListener(name, fn) { this.listeners[name] = fn; }
        addSourceBuffer() {
            return { updating: false, buffered: { length: 0 }, listeners: {}, addEventListener() {}, appendBuffer() {}, remove() {}, abort() {} };
        }
        endOfStream() {}
    }

    const env = {
        video,
        statusEl: status,
        now: () => clock.now(),
        setTimeout: (fn, ms) => clock.setTimeout(fn, ms),
        clearTimeout: (id) => clock.clearTimeout(id),
        setInterval: (fn, ms) => clock.setInterval(fn, ms),
        clearInterval: (id) => clock.clearInterval(id),
        WebSocket: FakeWebSocket,
        RTCPeerConnection: FakePeer,
        MediaSource: FakeMediaSource,
        URL: { createObjectURL: () => 'blob:1', revokeObjectURL: () => {} },
        isTypeSupported: options.isTypeSupported || (() => true),
        bridge: {
            onStreamPlaying: () => bridgeCalls.push(['playing']),
            onStreamError: (m) => bridgeCalls.push(['error', m]),
            onPlaybackMetrics: (j) => bridgeCalls.push(['metrics', JSON.parse(j)]),
            onStreamState: (s) => bridgeCalls.push(['state', s])
        },
        log: () => {}
    };
    const controller = SV.createController(env, Object.assign({
        streamUrl: 'ws://go2rtc:1984/api/ws?src=cam1', streamName: 'cam1', forceWebRTC: false, forceMSE: false, audio: false
    }, config));
    return { clock, ops, sockets, peers, sources, bridgeCalls, video, status, controller };
}

const flush = () => new Promise((resolve) => setImmediate(resolve));

// ---- pure helpers ------------------------------------------------------------------------

test('backoff steps are 5, 10, 20, 40, 80 s and then stay at 80 s; reset starts over', () => {
    const b = new SV.Backoff();
    assert.deepStrictEqual([1, 2, 3, 4, 5, 6, 7].map(() => b.next() / 1000), [5, 10, 20, 40, 80, 80, 80]);
    b.reset();
    assert.strictEqual(b.next(), 5000);
});

const OFFER = [
    'v=0',
    'm=audio 9 UDP/TLS/RTP/SAVPF 111',
    'a=rtpmap:111 opus/48000/2',
    'm=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99 100 101',
    'a=rtpmap:96 VP8/90000',
    'a=rtcp-fb:96 nack',
    'a=rtpmap:97 rtx/90000',
    'a=fmtp:97 apt=96',
    'a=rtpmap:98 H264/90000',
    'a=rtcp-fb:98 nack',
    'a=fmtp:98 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=640c1f',
    'a=rtpmap:99 rtx/90000',
    'a=fmtp:99 apt=98',
    'a=rtpmap:100 H264/90000',
    'a=fmtp:100 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f',
    'a=rtpmap:101 rtx/90000',
    'a=fmtp:101 apt=100',
    ''
].join('\r\n');

test('the SDP filter removes the non-baseline H.264 payloads everywhere, and only those', () => {
    const out = SV.filterH264Baseline(OFFER);
    assert.ok(out.includes('m=video 9 UDP/TLS/RTP/SAVPF 96 97 100 101'));
    assert.ok(!/a=\w+:98[ ]/.test(out), 'payload 98 lines are gone');
    assert.ok(!/a=\w+:99[ ]/.test(out), 'the rtx for 98 is gone');
    assert.ok(out.includes('a=fmtp:100 '), 'baseline stays');
    assert.ok(out.includes('a=fmtp:101 apt=100'), 'its rtx stays');
    assert.ok(out.includes('a=rtpmap:96 VP8/90000'), 'other codecs stay');
    assert.ok(out.includes('m=audio 9 UDP/TLS/RTP/SAVPF 111'), 'the audio section is untouched');
    assert.ok(out.endsWith('\r\n'));
});

test('an offer without a Constrained Baseline payload is returned unchanged', () => {
    const noBaseline = OFFER.replace('profile-level-id=42e01f', 'profile-level-id=4d001f');
    assert.strictEqual(SV.filterH264Baseline(noBaseline), noBaseline);
    assert.strictEqual(SV.filterH264Baseline('v=0\r\nm=video 9 RTP/AVP 96\r\n'), 'v=0\r\nm=video 9 RTP/AVP 96\r\n');
});

test('the MSE request lists the supported video codecs only, with no audio', () => {
    assert.strictEqual(SV.buildMseRequest(() => true), 'video/mp4; codecs="avc1.640029,hvc1.1.6.L153.B0"');
    assert.strictEqual(
        SV.buildMseRequest((m) => !m.includes('hvc1') && !m.includes('640029')),
        'video/mp4; codecs="avc1.4d401f"'
    );
    assert.strictEqual(SV.buildMseRequest(() => false), 'video/mp4; codecs="avc1.640029"');
    assert.strictEqual(SV.buildMseRequest(() => { throw new Error('x'); }), 'video/mp4; codecs="avc1.640029"');
});

// ---- the state machine -------------------------------------------------------------------

test('start waits for the decoder to release, then opens one socket', () => {
    const t = setup();
    t.controller.start();
    assert.strictEqual(t.sockets.length, 0);
    t.clock.advance(299);
    assert.strictEqual(t.sockets.length, 0);
    t.clock.advance(1);
    assert.strictEqual(t.sockets.length, 1);
    assert.strictEqual(t.sockets[0].url, 'ws://go2rtc:1984/api/ws?src=cam1');
    assert.strictEqual(t.controller.getState(), 'connecting');
});

test('failures retry after 5, 10 and 20 seconds, one at a time', () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();

    t.sockets[0].drop();
    assert.strictEqual(t.controller.getState(), 'backoff');
    t.clock.advance(4999);
    assert.strictEqual(t.sockets.length, 1);
    t.clock.advance(1 + 300);
    assert.strictEqual(t.sockets.length, 2);

    t.sockets[1].drop();
    t.clock.advance(9999);
    assert.strictEqual(t.sockets.length, 2);
    t.clock.advance(1 + 300);
    assert.strictEqual(t.sockets.length, 3);

    t.sockets[2].drop();
    t.clock.advance(19999);
    assert.strictEqual(t.sockets.length, 3);
    t.clock.advance(1 + 300);
    assert.strictEqual(t.sockets.length, 4);
});

test('a picture resets the backoff', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].drop();
    t.clock.advance(5300);
    t.sockets[1].drop();
    t.clock.advance(10300);
    assert.strictEqual(t.sockets.length, 3);

    t.sockets[2].open();
    t.video.emit('playing');
    assert.strictEqual(t.controller.getState(), 'playing');

    t.sockets[2].drop();
    t.clock.advance(5000 + 300);
    assert.strictEqual(t.sockets.length, 4, 'the next retry is 5 s again');
});

test('a second failure while backing off does not schedule a second retry', () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    const socket = t.sockets[0];
    socket.open();
    socket.drop();
    socket.drop();
    t.video.error = { code: 3, message: 'decode' };
    t.video.attrs.src = 'x';
    t.video.emit('error');
    t.clock.advance(5300);
    assert.strictEqual(t.sockets.length, 2);
});

test('stop cancels every timer and nothing restarts afterwards', () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.sockets[0].drop();
    assert.ok(t.controller.getTimerNames().includes('retry'));

    t.controller.stop();
    assert.deepStrictEqual(t.controller.getTimerNames(), []);
    assert.strictEqual(t.clock.pending(), 0);
    t.clock.advance(10 * 60 * 1000);
    assert.strictEqual(t.sockets.length, 1);
    assert.strictEqual(t.controller.getState(), 'stopped');
});

test('a switch right after a start opens one socket, for the newest stream', () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(100);
    t.controller.switchStream('ws://go2rtc:1984/api/ws?src=cam2', 'cam2');
    t.clock.advance(5000);
    assert.strictEqual(t.sockets.length, 1);
    assert.strictEqual(t.sockets[0].url, 'ws://go2rtc:1984/api/ws?src=cam2');
});

test('events from a closed socket are ignored', () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    const old = t.sockets[0];
    old.open();
    t.controller.switchStream('ws://go2rtc:1984/api/ws?src=cam2', 'cam2');
    old.onclose && old.onclose({ code: 1000 });
    assert.strictEqual(t.controller.getState(), 'connecting');
    t.clock.advance(300);
    assert.strictEqual(t.sockets.length, 2);
});

test('the stream stalling for 10 seconds restarts it through the backoff', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.currentTime = 1;
    t.video.emit('playing');
    t.clock.advance(1000);
    assert.strictEqual(t.controller.getState(), 'playing');
    t.clock.advance(12000);
    assert.strictEqual(t.controller.getState(), 'backoff');
    t.clock.advance(5300);
    assert.strictEqual(t.sockets.length, 2);
});

// ---- fallback ----------------------------------------------------------------------------

test('WebRTC that never connects falls back to MSE, and srcObject is cleared before src is set', async () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    assert.strictEqual(t.peers.length, 1);
    assert.deepStrictEqual(t.sockets[0].sent.map((m) => m.type), ['webrtc/offer']);

    // A picture arrives over WebRTC, then the connection drops.
    t.peers[0].ontrack({ streams: [{ getTracks: () => [{ stop() {} }] }] });
    assert.strictEqual(t.controller.getMode(), 'webrtc');
    t.ops.length = 0;
    t.peers[0].iceConnectionState = 'disconnected';
    t.peers[0].oniceconnectionstatechange();
    t.clock.advance(3000);

    assert.strictEqual(t.peers[0].closed, true);
    assert.strictEqual(t.sources.length, 1, 'an MSE source was created');
    const clearIndex = t.ops.indexOf('srcObject=null');
    const setIndex = t.ops.lastIndexOf('src=set');
    assert.ok(clearIndex >= 0, 'srcObject was cleared');
    assert.ok(setIndex > clearIndex, 'and only then was the MSE source set');
    t.sources[0].listeners.sourceopen();
    assert.strictEqual(t.sockets[0].sent[1].type, 'mse');
});

test('the WebRTC timeout falls back to MSE when WebRTC is not forced', async () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    t.clock.advance(10000);
    assert.strictEqual(t.sources.length, 1);
    assert.strictEqual(t.controller.getState(), 'connecting');
});

test('forced WebRTC has a timeout too, and goes to the backoff instead of MSE', async () => {
    const t = setup({ forceWebRTC: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    t.clock.advance(10000);
    assert.strictEqual(t.sources.length, 0);
    assert.strictEqual(t.controller.getState(), 'backoff');
});

test('a camera whose WebRTC failed starts on MSE for a while, then tries WebRTC again', async () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    t.clock.advance(10000);
    assert.strictEqual(t.sources.length, 1);

    t.controller.switchStream('ws://go2rtc:1984/api/ws?src=cam1', 'cam1');
    t.clock.advance(300);
    t.sockets[t.sockets.length - 1].open();
    await flush();
    assert.strictEqual(t.peers.length, 1, 'no new peer connection while the failure is remembered');

    t.clock.advance(31 * 60 * 1000);
    t.controller.switchStream('ws://go2rtc:1984/api/ws?src=cam1', 'cam1');
    t.clock.advance(300);
    t.sockets[t.sockets.length - 1].open();
    await flush();
    assert.strictEqual(t.peers.length, 2, 'WebRTC is tried again');
});

test('a decode error over WebRTC retries once; a second one before any picture falls back to MSE', async () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    t.peers[0].ontrack({ streams: [{ getTracks: () => [] }] });
    t.video.error = { code: 3, message: 'MEDIA_ERR_DECODE' };
    t.video.emit('error');
    assert.strictEqual(t.controller.getState(), 'backoff', 'the first error is a plain failure');
    assert.strictEqual(t.sources.length, 0);

    t.clock.advance(5300);
    t.sockets[1].open();
    await flush();
    t.peers[1].ontrack({ streams: [{ getTracks: () => [] }] });
    t.video.error = { code: 3, message: 'MEDIA_ERR_DECODE' };
    t.video.emit('error');
    assert.strictEqual(t.sources.length, 1, 'the second error falls back to MSE');
    assert.strictEqual(t.controller.getState(), 'connecting');
});

test('a picture between two decode errors clears the count', async () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    t.peers[0].ontrack({ streams: [{ getTracks: () => [] }] });
    t.video.error = { code: 3, message: 'MEDIA_ERR_DECODE' };
    t.video.emit('error');
    t.clock.advance(5300);
    t.sockets[1].open();
    await flush();
    t.peers[1].ontrack({ streams: [{ getTracks: () => [] }] });
    t.video.error = null;
    t.video.emit('playing');
    t.video.error = { code: 3, message: 'MEDIA_ERR_DECODE' };
    t.video.emit('error');
    assert.strictEqual(t.sources.length, 0, 'still a plain failure');
    assert.strictEqual(t.controller.getState(), 'backoff');
});

test('errors caused by clearing the element are ignored', () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.error = { code: 4, message: 'MEDIA_ELEMENT_ERROR: Empty src attribute' };
    t.video.emit('error');
    assert.strictEqual(t.controller.getState(), 'connecting');
});

// ---- status text and bridge --------------------------------------------------------------

test('a later playing event does not bring the status text back', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.emit('playing');
    assert.strictEqual(t.status.style.display, 'none');
    t.clock.advance(3000);
    t.video.emit('playing');
    t.video.emit('waiting');
    t.video.emit('playing');
    assert.strictEqual(t.status.style.display, 'none');
});

test('the status text comes back when the stream drops', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.emit('playing');
    t.sockets[0].drop();
    assert.strictEqual(t.status.style.display, '');
    assert.match(t.status.textContent, /Reconnecting in 5s/);
});

test('the heartbeat is sent every 5 seconds while the picture moves, and stalls are not reported as errors', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.emit('playing');
    for (let i = 1; i <= 12; i++) {
        t.video.currentTime = i;
        t.clock.advance(1000);
    }
    t.video.emit('stalled');
    const beats = t.bridgeCalls.filter((c) => c[0] === 'playing').length;
    assert.ok(beats >= 2 && beats <= 3, 'heartbeats: ' + beats);
    assert.strictEqual(t.bridgeCalls.filter((c) => c[0] === 'error').length, 0);
});

test('the page reports its state to the app', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.emit('playing');
    t.sockets[0].drop();
    const states = t.bridgeCalls.filter((c) => c[0] === 'state').map((c) => c[1]);
    assert.deepStrictEqual(states, ['connecting', 'playing', 'backoff']);
});

// ---- metrics -----------------------------------------------------------------------------

test('metrics are null where the page cannot know the value', () => {
    const t = setup({ forceMSE: true });
    const m = t.controller.collectMetrics();
    assert.strictEqual(m.droppedFrames, null);
    assert.strictEqual(m.totalFrames, null);
    assert.strictEqual(m.fps, null);
    assert.strictEqual(m.width, null);
    assert.strictEqual(m.codec, null);
    assert.strictEqual(m.liveEdgeLagMs, null);
    assert.strictEqual(m.reconnects, 0);
});

test('metrics carry the frame counters, the frame rate and the MSE live-edge lag', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.sources[0].listeners.sourceopen();
    t.sockets[0].message(JSON.stringify({ type: 'mse', value: 'video/mp4; codecs="avc1.640029"' }));
    t.video.videoWidth = 1920;
    t.video.videoHeight = 1080;
    t.video.currentTime = 10;
    t.video.buffered = { length: 1, start: () => 0, end: () => 10.4 };
    t.video.quality = { totalVideoFrames: 100, droppedVideoFrames: 1 };
    t.video.emit('playing');
    t.controller.collectMetrics();
    t.clock.advance(2000);
    t.video.quality = { totalVideoFrames: 130, droppedVideoFrames: 2 };
    const m = t.controller.collectMetrics();
    assert.strictEqual(m.droppedFrames, 2);
    assert.strictEqual(m.totalFrames, 130);
    assert.strictEqual(m.fps, 15);
    assert.strictEqual(m.width, 1920);
    assert.strictEqual(m.codec, 'h264');
    assert.strictEqual(m.transport, 'mse');
    assert.strictEqual(m.liveEdgeLagMs, 400);
});

test('metrics are sent to the app on a change, not every second', () => {
    const t = setup({ forceMSE: true });
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    t.video.emit('playing');
    for (let i = 1; i <= 20; i++) {
        t.video.currentTime = i;
        t.clock.advance(1000);
    }
    const sent = t.bridgeCalls.filter((c) => c[0] === 'metrics');
    assert.ok(sent.length >= 1 && sent.length <= 4, 'metrics messages: ' + sent.length);
    assert.strictEqual(sent[0][1].reconnects, 0);
});

test('a high share of dropped frames over WebRTC falls back to MSE', async () => {
    const t = setup();
    t.controller.start();
    t.clock.advance(300);
    t.sockets[0].open();
    await flush();
    t.peers[0].ontrack({ streams: [{ getTracks: () => [] }] });
    t.video.quality = { totalVideoFrames: 0, droppedVideoFrames: 0 };
    t.video.emit('playing');
    t.clock.advance(1000);
    for (let i = 1; i <= 12; i++) {
        t.video.currentTime = i;
        t.video.quality = { totalVideoFrames: i * 30, droppedVideoFrames: i * 15 };
        t.clock.advance(1000);
    }
    assert.strictEqual(t.sources.length, 1, 'fell back to MSE');
});

// ---- boot --------------------------------------------------------------------------------

test('boot reads the config block, exposes switchStream and stopStream, and starts', () => {
    const clock = new FakeClock();
    const ops = [];
    const sockets = [];
    const video = new FakeVideo(ops);
    const listeners = {};
    const status = { textContent: '', style: {} };
    const elements = {
        player: video,
        status,
        'sv-config': { textContent: JSON.stringify({ streamUrl: 'ws://h:1984/api/ws?src=a', streamName: 'a', forceWebRTC: false, forceMSE: true, audio: false }) }
    };
    const win = {
        document: { getElementById: (id) => elements[id], addEventListener() {}, hidden: false },
        setTimeout: (fn, ms) => clock.setTimeout(fn, ms),
        clearTimeout: (id) => clock.clearTimeout(id),
        setInterval: (fn, ms) => clock.setInterval(fn, ms),
        clearInterval: (id) => clock.clearInterval(id),
        WebSocket: class { constructor(url) { this.url = url; this.readyState = 0; sockets.push(this); } send() {} close() {} },
        RTCPeerConnection: class {},
        MediaSource: class { static isTypeSupported() { return true; } addEventListener() {} },
        URL: { createObjectURL: () => 'blob:x', revokeObjectURL() {} },
        AndroidInterface: undefined,
        console: { log() {}, error() {} },
        addEventListener: (name, fn) => { listeners[name] = fn; }
    };
    SV.boot(win);
    assert.strictEqual(typeof win.switchStream, 'function');
    assert.strictEqual(typeof win.stopStream, 'function');
    clock.advance(300);
    assert.strictEqual(sockets.length, 1);
    assert.strictEqual(sockets[0].url, 'ws://h:1984/api/ws?src=a');
    assert.strictEqual(video.muted, true);

    assert.strictEqual(win.switchStream('ws://h:1984/api/ws?src=b', 'b'), true);
    clock.advance(300);
    assert.strictEqual(sockets.length, 2);
    assert.strictEqual(sockets[1].url, 'ws://h:1984/api/ws?src=b');

    win.stopStream();
    assert.strictEqual(clock.pending(), 0);
    listeners.beforeunload();
});

test('boot shows a script error instead of throwing when the config is missing', () => {
    const status = { textContent: '' };
    const win = {
        document: { getElementById: (id) => (id === 'status' ? status : null) },
        console: { log() {}, error() {} }
    };
    SV.boot(win);
    assert.match(status.textContent, /Script error/);
});
