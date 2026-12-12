(function (root, factory) {
    var api = factory();
    if (typeof module === 'object' && module.exports) {
        module.exports = api;
    } else {
        root.SVStream = api;
    }
})(typeof self !== 'undefined' ? self : this, function () {
    'use strict';

    // The retry delays shared with the app (Backoff.kt): 5, 10, 20, 40 and 80 seconds.
    var BACKOFF_STEPS_MS = [5000, 10000, 20000, 40000, 80000];
    var BACK_BUFFER_S = 8;
    var LIVE_EDGE_MAX_LAG_S = 2.5;
    var MAX_QUEUE = 120;
    var STALL_MS = 10000;
    var CONNECT_LIMIT_MS = 30000;
    var DECODER_RELEASE_DELAY_MS = 300;
    var WEBRTC_TIMEOUT_MS = 10000;
    var ICE_DISCONNECT_MS = 3000;
    var STATUS_HIDE_MS = 3000;
    var TICK_MS = 1000;
    var HEARTBEAT_MS = 5000;
    var METRICS_MS = 5000;
    var WEBRTC_MEMORY_MS = 30 * 60 * 1000;
    var DROP_WINDOW_MS = 10000;
    var DROP_RATIO_LIMIT = 0.3;
    var DROP_MIN_FRAMES = 60;
    var DECODE_ERRORS_BEFORE_FALLBACK = 2;

    var H264_CANDIDATES = ['avc1.640029', 'avc1.4d401f', 'avc1.42e01f'];
    var H265_CANDIDATE = 'hvc1.1.6.L153.B0';
    var DEFAULT_MSE_REQUEST = 'video/mp4; codecs="avc1.640029"';

    function Backoff(steps) {
        this.steps = steps || BACKOFF_STEPS_MS;
        this.level = 0;
    }

    Backoff.prototype.next = function () {
        var delay = this.steps[Math.min(this.level, this.steps.length - 1)];
        if (this.level < this.steps.length) this.level++;
        return delay;
    };

    Backoff.prototype.reset = function () {
        this.level = 0;
    };

    /** Every timer of the page lives here, by name, so one call can cancel them all. */
    function Timers(env) {
        this.env = env;
        this.ids = {};
    }

    Timers.prototype.after = function (name, ms, fn) {
        this.cancel(name);
        var self = this;
        var id = this.env.setTimeout(function () {
            delete self.ids[name];
            fn();
        }, ms);
        this.ids[name] = { interval: false, id: id };
    };

    Timers.prototype.every = function (name, ms, fn) {
        this.cancel(name);
        this.ids[name] = { interval: true, id: this.env.setInterval(fn, ms) };
    };

    Timers.prototype.cancel = function (name) {
        var entry = this.ids[name];
        if (!entry) return;
        if (entry.interval) this.env.clearInterval(entry.id);
        else this.env.clearTimeout(entry.id);
        delete this.ids[name];
    };

    Timers.prototype.cancelAll = function () {
        var names = Object.keys(this.ids);
        for (var i = 0; i < names.length; i++) this.cancel(names[i]);
    };

    Timers.prototype.names = function () {
        return Object.keys(this.ids);
    };

    /**
     * Removes the H.264 payload types that are not Constrained Baseline (profile-level-id 42e0...)
     * from the video section, together with their rtpmap, fmtp and rtcp-fb lines and the
     * retransmission types that point at them, and from the m=video line. When the offer has no
     * Constrained Baseline payload it is returned unchanged, so the filter never leaves a video
     * section without a codec.
     */
    function filterH264Baseline(sdp) {
        var eol = sdp.indexOf('\r\n') >= 0 ? '\r\n' : '\n';
        var lines = sdp.split(eol);
        var info = {};
        var section = '';
        var i, m;

        for (i = 0; i < lines.length; i++) {
            var line = lines[i];
            if (line.indexOf('m=') === 0) section = line.split(' ')[0].substring(2);
            if (section !== 'video') continue;
            m = /^a=rtpmap:(\d+) ([^\/\s]+)/.exec(line);
            if (m) (info[m[1]] = info[m[1]] || {}).name = m[2].toUpperCase();
            m = /^a=fmtp:(\d+) (.*)$/.exec(line);
            if (m) (info[m[1]] = info[m[1]] || {}).fmtp = m[2];
        }

        var remove = {};
        var baseline = 0;
        Object.keys(info).forEach(function (pt) {
            var entry = info[pt];
            if (entry.name !== 'H264') return;
            if (/profile-level-id=42e0/i.test(entry.fmtp || '')) baseline++;
            else remove[pt] = true;
        });
        if (!baseline) return sdp;

        Object.keys(info).forEach(function (pt) {
            var entry = info[pt];
            if (entry.name !== 'RTX') return;
            var apt = /apt=(\d+)/.exec(entry.fmtp || '');
            if (apt && remove[apt[1]]) remove[pt] = true;
        });

        var out = [];
        section = '';
        for (i = 0; i < lines.length; i++) {
            var current = lines[i];
            if (current.indexOf('m=') === 0) {
                section = current.split(' ')[0].substring(2);
                if (section === 'video') {
                    var parts = current.split(' ');
                    var kept = parts.slice(3).filter(function (pt) { return !remove[pt]; });
                    out.push(parts.slice(0, 3).concat(kept).join(' '));
                    continue;
                }
            }
            if (section === 'video') {
                m = /^a=(?:rtpmap|fmtp|rtcp-fb):(\d+)[ ]/.exec(current);
                if (m && remove[m[1]]) continue;
            }
            out.push(current);
        }
        return out.join(eol);
    }

    /**
     * The codec list sent to go2rtc: the first supported H.264 profile, and H.265 when the
     * decoder supports it. The video is muted, so no audio codec is asked for.
     */
    function buildMseRequest(isTypeSupported) {
        function supported(codec) {
            try {
                return !!isTypeSupported('video/mp4; codecs="' + codec + '"');
            } catch (e) {
                return false;
            }
        }
        var codecs = [];
        for (var i = 0; i < H264_CANDIDATES.length; i++) {
            if (supported(H264_CANDIDATES[i])) {
                codecs.push(H264_CANDIDATES[i]);
                break;
            }
        }
        if (supported(H265_CANDIDATE)) codecs.push(H265_CANDIDATE);
        if (!codecs.length) return DEFAULT_MSE_REQUEST;
        return 'video/mp4; codecs="' + codecs.join(',') + '"';
    }

    function codecFromMime(text) {
        if (!text) return null;
        if (/avc1|h264/i.test(text)) return 'h264';
        if (/hvc1|hev1|h265|hevc/i.test(text)) return 'h265';
        return null;
    }

    function createController(env, config) {
        var video = env.video;
        var statusEl = env.statusEl;
        var timers = new Timers(env);
        var backoff = new Backoff();

        var state = 'idle';
        var generation = 0;
        var streamUrl = config.streamUrl;
        var streamName = config.streamName;
        var forceWebRTC = !!config.forceWebRTC;
        var forceMSE = !!config.forceMSE;

        var ws = null;
        var pc = null;
        var mediaSource = null;
        var sourceBuffer = null;
        var objectUrl = null;
        var queue = [];
        var mode = null;
        var codecName = null;

        var reconnects = 0;
        var decodeErrors = 0;
        var waitCount = 0;
        var lastT = -1;
        var lastProgressAt = 0;
        var lastHeartbeatAt = 0;
        var lastMetricsAt = 0;
        var lastMetricsJson = '';
        var lastQuality = null;
        var dropWindow = null;
        var webrtcFailedUntil = {};

        function log(message) {
            if (env.log) env.log('[STREAM] ' + message);
        }

        function bridge(name, arg) {
            try {
                var android = env.bridge;
                if (android && typeof android[name] === 'function') { if (arg === undefined) android[name](); else android[name](arg); }
            } catch (e) {
                log('Bridge ' + name + ' failed: ' + e.message);
            }
        }

        function setState(next) {
            if (state === next) return;
            log('State ' + state + ' -> ' + next);
            state = next;
            bridge('onStreamState', next);
        }

        /** The one place that shows the status text. While playing it stays hidden. */
        function setStatus(text) {
            if (!statusEl) return;
            statusEl.textContent = text;
            statusEl.style.display = state === 'playing' ? 'none' : '';
        }

        function clearConnectionTimers() {
            timers.cancel('begin');
            timers.cancel('webrtc');
            timers.cancel('ice');
            timers.cancel('play');
            timers.cancel('resume');
            timers.cancel('retry');
        }

        function closeConnections() {
            if (ws) {
                var socket = ws;
                ws = null;
                try {
                    socket.onopen = null;
                    socket.onmessage = null;
                    socket.onerror = null;
                    socket.onclose = null;
                    if (socket.readyState === 0 || socket.readyState === 1) socket.close();
                } catch (e) {
                    log('WebSocket close failed: ' + e.message);
                }
            }
            if (pc) {
                var conn = pc;
                pc = null;
                try {
                    conn.ontrack = null;
                    conn.oniceconnectionstatechange = null;
                    conn.onicecandidate = null;
                    conn.close();
                } catch (e) {
                    log('PeerConnection close failed: ' + e.message);
                }
            }
        }

        /** Empties the video element: srcObject first, so it can never keep the old picture. */
        function resetMedia() {
            try {
                if (video.srcObject) {
                    try {
                        var tracks = video.srcObject.getTracks();
                        for (var i = 0; i < tracks.length; i++) tracks[i].stop();
                    } catch (e) {
                        log('Track stop failed: ' + e.message);
                    }
                    video.srcObject = null;
                }
                if (sourceBuffer) {
                    try {
                        if (!sourceBuffer.updating) sourceBuffer.abort();
                    } catch (e) {
                        log('SourceBuffer abort failed: ' + e.message);
                    }
                    sourceBuffer = null;
                }
                if (mediaSource && mediaSource.readyState === 'open') {
                    try {
                        mediaSource.endOfStream();
                    } catch (e) {
                        log('MediaSource end failed: ' + e.message);
                    }
                }
                mediaSource = null;
                video.src = '';
                video.load();
                video.removeAttribute('src');
                if (objectUrl) {
                    try {
                        env.URL.revokeObjectURL(objectUrl);
                    } catch (e) {
                        log('revokeObjectURL failed: ' + e.message);
                    }
                    objectUrl = null;
                }
            } catch (e) {
                log('Media reset failed: ' + e.message);
            }
            queue = [];
        }

        function teardown() {
            closeConnections();
            resetMedia();
            mode = null;
            codecName = null;
        }

        function recentlyFailedWebrtc() {
            var until = webrtcFailedUntil[streamName];
            return !!until && env.now() < until;
        }

        function begin(reason) {
            var token = ++generation;
            log('Begin (' + reason + '): ' + streamName);
            clearConnectionTimers();
            teardown();
            setState('connecting');
            setStatus('Connecting...');
            lastT = -1;
            lastProgressAt = env.now();
            dropWindow = null;
            // The previous decoder needs a moment to release before a new one is created.
            timers.after('begin', DECODER_RELEASE_DELAY_MS, function () {
                if (token !== generation) return;
                openSocket(token);
            });
        }

        function fail(token, reason) {
            if (token !== generation) return;
            if (state === 'stopped' || state === 'idle' || state === 'backoff') return;
            log('Failure: ' + reason);
            clearConnectionTimers();
            teardown();
            reconnects++;
            setState('backoff');
            var delay = backoff.next();
            setStatus('Reconnecting in ' + Math.round(delay / 1000) + 's');
            timers.after('retry', delay, function () {
                if (state !== 'backoff') return;
                begin('retry');
            });
        }

        function markPlaying() {
            if (state === 'stopped' || state === 'idle' || state === 'backoff') return;
            if (state === 'playing') return;
            setState('playing');
            backoff.reset();
            lastProgressAt = env.now();
            setStatus('Playing: ' + streamName);
            timers.after('hideStatus', STATUS_HIDE_MS, function () {
                if (statusEl) statusEl.style.display = 'none';
            });
        }

        function openSocket(token) {
            var useMse = forceMSE || (!forceWebRTC && recentlyFailedWebrtc());
            var socket;
            try {
                socket = new env.WebSocket(streamUrl);
            } catch (e) {
                fail(token, 'WebSocket: ' + e.message);
                return;
            }
            socket.binaryType = 'arraybuffer';
            ws = socket;
            socket.onopen = function () {
                if (token !== generation || socket !== ws) return;
                log('WebSocket connected');
                if (useMse) {
                    startMse(token);
                } else {
                    startWebrtc(token);
                }
            };
            socket.onmessage = function (event) {
                if (token !== generation || socket !== ws) return;
                onMessage(token, event);
            };
            socket.onerror = function () {
                if (token !== generation || socket !== ws) return;
                log('WebSocket error');
                setStatus('Connection error');
            };
            socket.onclose = function (event) {
                if (token !== generation || socket !== ws) return;
                fail(token, 'WebSocket closed (' + (event && event.code) + ')');
            };
        }

        function onWebrtcUnavailable(token, why) {
            if (token !== generation) return;
            if (forceWebRTC) {
                fail(token, 'WebRTC ' + why);
            } else {
                fallbackToMse(token, why);
            }
        }

        function fallbackToMse(token, why) {
            if (token !== generation || mode === 'mse') return;
            log('Falling back to MSE: ' + why);
            webrtcFailedUntil[streamName] = env.now() + WEBRTC_MEMORY_MS;
            timers.cancel('webrtc');
            timers.cancel('ice');
            timers.cancel('play');
            timers.cancel('resume');
            if (pc) {
                var conn = pc;
                pc = null;
                try {
                    conn.ontrack = null;
                    conn.oniceconnectionstatechange = null;
                    conn.onicecandidate = null;
                    conn.close();
                } catch (e) {
                    log('PeerConnection close failed: ' + e.message);
                }
            }
            resetMedia();
            mode = null;
            setStatus('Trying MSE...');
            startMse(token);
        }

        async function startWebrtc(token) {
            timers.after('webrtc', WEBRTC_TIMEOUT_MS, function () {
                if (token !== generation) return;
                if (mode === null) onWebrtcUnavailable(token, 'timed out');
            });
            try {
                setStatus('Negotiating WebRTC...');
                var conn = new env.RTCPeerConnection({
                    iceServers: [],
                    bundlePolicy: 'max-bundle',
                    rtcpMuxPolicy: 'require',
                    iceTransportPolicy: 'all'
                });
                pc = conn;
                var trackCount = 0;

                conn.ontrack = function (event) {
                    if (token !== generation || conn !== pc) return;
                    trackCount++;
                    if (trackCount === 1) onWebrtcTrack(token, event);
                };

                conn.oniceconnectionstatechange = function () {
                    if (token !== generation || conn !== pc) return;
                    var s = conn.iceConnectionState;
                    log('ICE ' + s);
                    if (s === 'failed') {
                        onWebrtcUnavailable(token, 'ICE failed');
                    } else if (s === 'disconnected') {
                        timers.after('ice', ICE_DISCONNECT_MS, function () {
                            if (token !== generation || conn !== pc) return;
                            if (conn.iceConnectionState === 'disconnected') {
                                onWebrtcUnavailable(token, 'ICE disconnected');
                            }
                        });
                    } else if (s === 'connected' || s === 'completed') {
                        timers.cancel('ice');
                    }
                };

                // Non-trickle: the offer is sent once gathering is complete.
                conn.onicecandidate = function (event) {
                    if (token !== generation || conn !== pc) return;
                    if (event.candidate) return;
                    if (ws && ws.readyState === 1) {
                        ws.send(JSON.stringify({ type: 'webrtc/offer', value: conn.localDescription.sdp }));
                        log('WebRTC offer sent');
                    } else {
                        log('WebSocket not ready for the offer');
                    }
                };

                conn.addTransceiver('video', { direction: 'recvonly' });
                if (config.audio) conn.addTransceiver('audio', { direction: 'recvonly' });

                var offer = await conn.createOffer();
                if (token !== generation || conn !== pc) return;
                offer.sdp = filterH264Baseline(offer.sdp);
                await conn.setLocalDescription(offer);
            } catch (e) {
                if (token !== generation) return;
                onWebrtcUnavailable(token, 'setup failed: ' + e.message);
            }
        }

        function onWebrtcTrack(token, event) {
            mode = 'webrtc';
            timers.cancel('webrtc');
            video.srcObject = event.streams[0];
            try {
                var receivers = pc && pc.getReceivers ? pc.getReceivers() : [];
                var params = receivers.length ? receivers[0].getParameters() : null;
                codecName = params && params.codecs && params.codecs.length
                    ? codecFromMime(params.codecs[0].mimeType) : null;
            } catch (e) {
                codecName = null;
            }
            timers.after('play', 100, function () {
                if (token !== generation || !video.srcObject) return;
                tryPlay(token);
            });
        }

        function tryPlay(token) {
            var result;
            try {
                result = video.play();
            } catch (e) {
                result = Promise.reject(e);
            }
            if (result && typeof result.catch === 'function') {
                result.catch(function (e) {
                    if (token !== generation) return;
                    log('Play failed: ' + e.message);
                    timers.after('play', 1000, function () {
                        if (token !== generation) return;
                        tryPlay(token);
                    });
                });
            }
        }

        function startMse(token) {
            try {
                var source = new env.MediaSource();
                mediaSource = source;
                objectUrl = env.URL.createObjectURL(source);
                video.src = objectUrl;
                queue = [];
                source.addEventListener('sourceopen', function () {
                    if (token !== generation || source !== mediaSource) return;
                    if (ws && ws.readyState === 1) {
                        ws.send(JSON.stringify({ type: 'mse', value: buildMseRequest(env.isTypeSupported) }));
                        log('MSE codec request sent');
                    } else {
                        log('WebSocket not ready for the MSE request');
                    }
                });
                source.addEventListener('error', function () {
                    log('MediaSource error');
                });
            } catch (e) {
                fail(token, 'MSE setup failed: ' + e.message);
            }
        }

        function onMessage(token, event) {
            try {
                if (typeof event.data === 'string') {
                    var msg = JSON.parse(event.data);
                    if (msg.type === 'webrtc/answer' && pc) {
                        pc.setRemoteDescription({ type: 'answer', sdp: msg.value }).catch(function (e) {
                            onWebrtcUnavailable(token, 'answer rejected: ' + e.message);
                        });
                    } else if (msg.type === 'webrtc/candidate') {
                        // Candidates are in the answer already (non-trickle).
                    } else if (msg.type === 'mse') {
                        onMseCodec(token, msg.value);
                    } else if (msg.type === 'error') {
                        setStatus('Server error');
                        fail(token, 'server error: ' + msg.value);
                    }
                } else if (sourceBuffer && event.data) {
                    queue.push(event.data);
                    if (queue.length > MAX_QUEUE) {
                        fail(token, 'append queue overflow');
                        return;
                    }
                    pump(token);
                }
            } catch (e) {
                log('Message error: ' + e.message);
            }
        }

        function onMseCodec(token, value) {
            mode = 'mse';
            codecName = codecFromMime(value);
            if (mediaSource && env.isTypeSupported(value)) {
                sourceBuffer = mediaSource.addSourceBuffer(value);
                sourceBuffer.mode = 'segments';
                sourceBuffer.addEventListener('updateend', function () {
                    pump(token);
                });
                sourceBuffer.addEventListener('error', function () {
                    log('SourceBuffer error');
                });
                tryPlay(token);
            } else {
                setStatus('Codec not supported');
                fail(token, 'MSE codec not supported: ' + value);
            }
        }

        function pump(token) {
            if (!sourceBuffer || !mediaSource || mediaSource.readyState !== 'open' || sourceBuffer.updating) return;
            try {
                var buffered = sourceBuffer.buffered;
                if (buffered.length) {
                    var start = buffered.start(0);
                    var trimTo = video.currentTime - BACK_BUFFER_S;
                    if (trimTo - start > 1) {
                        sourceBuffer.remove(start, trimTo);
                        return;
                    }
                }
                if (queue.length) {
                    sourceBuffer.appendBuffer(queue[0]);
                    queue.shift();
                }
            } catch (e) {
                if (e.name === 'QuotaExceededError') {
                    try {
                        var b = sourceBuffer.buffered;
                        var cut = Math.max(video.currentTime - 1, 0);
                        if (b.length && cut > b.start(0)) {
                            sourceBuffer.remove(b.start(0), cut);
                        } else {
                            fail(token, 'buffer full and cannot be trimmed');
                        }
                    } catch (e2) {
                        fail(token, 'buffer trim failed: ' + e2.message);
                    }
                } else {
                    log('Append error: ' + e.name + ' ' + e.message);
                }
            }
        }

        function qualityNow() {
            try {
                return video.getVideoPlaybackQuality ? video.getVideoPlaybackQuality() : null;
            } catch (e) {
                return null;
            }
        }

        function collectMetrics() {
            var now = env.now();
            var quality = qualityNow();
            var fps = null;
            if (quality && lastQuality && quality.totalVideoFrames >= lastQuality.total && now > lastQuality.at) {
                fps = Math.round((quality.totalVideoFrames - lastQuality.total) * 10000 / (now - lastQuality.at)) / 10;
            }
            lastQuality = quality ? { total: quality.totalVideoFrames, at: now } : null;

            var lag = null;
            if (mode === 'mse' && video.buffered && video.buffered.length) {
                lag = Math.max(0, Math.round((video.buffered.end(video.buffered.length - 1) - video.currentTime) * 1000));
            }
            return {
                droppedFrames: quality ? quality.droppedVideoFrames : null,
                totalFrames: quality ? quality.totalVideoFrames : null,
                fps: fps,
                width: video.videoWidth || null,
                height: video.videoHeight || null,
                codec: codecName,
                transport: mode,
                liveEdgeLagMs: lag,
                reconnects: reconnects
            };
        }

        function reportMetrics(force) {
            var now = env.now();
            if (state !== 'playing') return;
            var metrics = collectMetrics();
            var json = JSON.stringify(metrics);
            if (!force && json === lastMetricsJson) return;
            lastMetricsJson = json;
            lastMetricsAt = now;
            bridge('onPlaybackMetrics', json);
        }

        function checkDroppedFrames(token, now) {
            if (mode !== 'webrtc' || forceWebRTC) return;
            var quality = qualityNow();
            if (!quality) return;
            if (!dropWindow) {
                dropWindow = { at: now, total: quality.totalVideoFrames, dropped: quality.droppedVideoFrames };
                return;
            }
            if (now - dropWindow.at < DROP_WINDOW_MS) return;
            var total = quality.totalVideoFrames - dropWindow.total;
            var dropped = quality.droppedVideoFrames - dropWindow.dropped;
            dropWindow = { at: now, total: quality.totalVideoFrames, dropped: quality.droppedVideoFrames };
            if (total >= DROP_MIN_FRAMES && dropped / total > DROP_RATIO_LIMIT) {
                onWebrtcUnavailable(token, 'too many dropped frames');
            }
        }

        function tick() {
            var token = generation;
            var now = env.now();
            if (state !== 'playing' && state !== 'connecting') return;

            var t = video.currentTime;
            if (Math.abs(t - lastT) > 0.05) {
                lastT = t;
                lastProgressAt = now;
                if (state === 'connecting' && mode !== null && !video.paused) markPlaying();
            }

            if (state === 'playing') {
                if (mode === 'mse' && video.buffered && video.buffered.length) {
                    var end = video.buffered.end(video.buffered.length - 1);
                    if (end - t > LIVE_EDGE_MAX_LAG_S) video.currentTime = end - 0.5;
                }
                if (now - lastProgressAt > STALL_MS) {
                    fail(token, 'no playback progress for ' + Math.round((now - lastProgressAt) / 1000) + 's');
                    return;
                }
                if (now - lastHeartbeatAt >= HEARTBEAT_MS && now - lastProgressAt < 6000) {
                    lastHeartbeatAt = now;
                    bridge('onStreamPlaying');
                }
                if (now - lastMetricsAt >= METRICS_MS) reportMetrics(false);
                checkDroppedFrames(token, now);
            } else if (now - lastProgressAt > CONNECT_LIMIT_MS) {
                fail(token, 'could not start within ' + (CONNECT_LIMIT_MS / 1000) + 's');
            }
        }

        function onVideoError() {
            var error = video.error;
            var teardownNoise = (error && /Empty src/i.test(error.message || '')) ||
                (!video.getAttribute('src') && !video.srcObject);
            if (teardownNoise) {
                log('Ignoring video error caused by teardown');
                return;
            }
            var token = generation;
            decodeErrors++;
            log('Video error ' + (error ? error.code + ' ' + error.message : ''));
            if (mode === 'webrtc' && !forceWebRTC && decodeErrors >= DECODE_ERRORS_BEFORE_FALLBACK) {
                onWebrtcUnavailable(token, 'repeated decode errors');
            } else {
                fail(token, 'video error');
            }
        }

        video.addEventListener('playing', function () {
            decodeErrors = 0;
            markPlaying();
        });
        video.addEventListener('waiting', function () {
            waitCount++;
        });
        video.addEventListener('error', onVideoError);
        video.addEventListener('pause', function () {
            if (state === 'playing' && mode === 'webrtc') {
                timers.after('resume', 100, function () {
                    if (state === 'playing') tryPlay(generation);
                });
            }
        });

        return {
            start: function () {
                timers.every('tick', TICK_MS, tick);
                backoff.reset();
                begin('start');
            },
            switchStream: function (url, name) {
                streamUrl = url;
                streamName = name;
                backoff.reset();
                reconnects = 0;
                if (state === 'stopped') timers.every('tick', TICK_MS, tick);
                begin('switch');
                return true;
            },
            stop: function () {
                generation++;
                timers.cancelAll();
                teardown();
                setState('stopped');
            },
            getState: function () { return state; },
            getMode: function () { return mode; },
            getTimerNames: function () { return timers.names(); },
            collectMetrics: collectMetrics,
            waitCount: function () { return waitCount; }
        };
    }

    function boot(win) {
        var statusEl = win.document.getElementById('status');
        try {
            var config = JSON.parse(win.document.getElementById('sv-config').textContent);
            var video = win.document.getElementById('player');
            video.controls = false;
            video.defaultMuted = true;
            video.muted = true;
            video.volume = 0;

            var controller = createController({
                video: video,
                statusEl: statusEl,
                now: function () { return Date.now(); },
                setTimeout: function (fn, ms) { return win.setTimeout(fn, ms); },
                clearTimeout: function (id) { win.clearTimeout(id); },
                setInterval: function (fn, ms) { return win.setInterval(fn, ms); },
                clearInterval: function (id) { win.clearInterval(id); },
                WebSocket: win.WebSocket,
                RTCPeerConnection: win.RTCPeerConnection,
                MediaSource: win.MediaSource,
                URL: win.URL,
                isTypeSupported: function (mime) {
                    return win.MediaSource && win.MediaSource.isTypeSupported(mime);
                },
                bridge: win.AndroidInterface,
                log: function (message) { win.console.log(message); }
            }, config);

            win.switchStream = function (url, name) {
                try {
                    return controller.switchStream(url, name);
                } catch (e) {
                    win.console.log('[STREAM] switchStream failed: ' + e.message);
                    return false;
                }
            };
            win.stopStream = function () {
                controller.stop();
            };
            win.addEventListener('beforeunload', function () {
                controller.stop();
            });
            win.document.addEventListener('visibilitychange', function () {
                if (win.document.hidden && video.paused) {
                    try {
                        video.play();
                    } catch (e) {
                        win.console.log('[STREAM] resume failed: ' + e.message);
                    }
                }
            });
            win.SVStreamController = controller;
            controller.start();
        } catch (error) {
            win.console.error('Script initialization error:', error);
            if (statusEl) statusEl.textContent = 'Script error: ' + error.message;
        }
    }

    return {
        BACKOFF_STEPS_MS: BACKOFF_STEPS_MS,
        Backoff: Backoff,
        Timers: Timers,
        filterH264Baseline: filterH264Baseline,
        buildMseRequest: buildMseRequest,
        createController: createController,
        boot: boot
    };
});
