const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webDir = path.join(__dirname, '..', '..', 'main', 'assets', 'web');
const Actions = require(path.join(webDir, 'actions.js'));

function reply(status, body) {
    const text = typeof body === 'string' ? body : JSON.stringify(body);
    return { status, ok: status >= 200 && status < 300, json: async () => body, text: async () => text };
}

// A device with a camera list, a log of requests and a log of status messages.
function setup(options = {}) {
    const device = {
        cameras: options.cameras || [
            { id: 'a', name: 'Front', streamName: 'front', enabled: true, protocol: 'mse', order: 0 },
            { id: 'b', name: 'Back', streamName: 'back', enabled: true, protocol: 'mse', order: 1 },
            { id: 'c', name: 'Side', streamName: 'side', enabled: false, protocol: 'webrtc', order: 2 }
        ],
        requests: [],
        failNext: null,
        streams: { front: {}, garden: {} },
        status: options.status || { playing: false, streamName: null, protocol: null, tourActive: false }
    };
    const reports = [];
    let local = device.cameras.map((c) => Object.assign({}, c));
    let ids = 0;
    const serverUrl = options.serverUrl === undefined ? 'http://go2rtc:1984' : options.serverUrl;
    const env = {
        fetch: async (url, init) => {
            const method = (init && init.method) || 'GET';
            const body = init && init.body ? JSON.parse(init.body) : null;
            device.requests.push({ method, url, body });
            if (options.unauthorized) {
                const error = new Error('Signed out');
                error.unauthorized = true;
                throw error;
            }
            if (device.failNext) {
                const failure = device.failNext;
                device.failNext = null;
                return reply(failure.status, failure.body);
            }
            if (method === 'GET' && url === '/api/cameras') return reply(200, device.cameras);
            if (method === 'GET' && url === '/api/status') {
                return options.statusFails ? reply(500, { success: false, message: 'Broken' }) : reply(200, device.status);
            }
            if (method === 'POST' && url === '/api/cameras') { device.cameras = body; return reply(200, { success: true, count: body.length }); }
            const toggle = /^\/api\/camera\/([^/]+)\/toggle$/.exec(url);
            if (method === 'POST' && toggle) {
                const camera = device.cameras.find((c) => c.id === decodeURIComponent(toggle[1]));
                if (!camera) return reply(404, { success: false, message: 'Camera not found' });
                camera.enabled = !camera.enabled;
                return reply(200, { success: true, cameraId: camera.id, cameraName: camera.name, enabled: camera.enabled });
            }
            if (url === '/api/discover') return reply(200, device.streams);
            if (url === '/api/config' || url === '/api/tour/start' || url === '/api/tour/stop') return reply(200, { success: true });
            if (url === '/api/burn-in/toggle') return reply(200, { success: true, enabled: body.enabled });
            if (url === '/api/settings') return reply(200, { success: true, player: body.player || 'webview', lowPower: !!body.lowPower });
            return reply(404, { success: false, message: 'Not found' });
        },
        getCameras: () => local,
        setCameras: (list) => { local = list; },
        getServerUrl: () => serverUrl,
        report: (message, kind) => reports.push([message, kind]),
        newId: () => 'cam-new' + (++ids)
    };
    return { device, reports, env, actions: Actions.createActions(env), local: () => local };
}

const writes = (t) => t.device.requests.filter((r) => r.method === 'POST');

// ---- no lost updates ---------------------------------------------------------------

test('enabling and disabling uses the toggle endpoint, not a save of the whole list', async () => {
    const t = setup();
    const result = await t.actions.toggleCamera('a');
    assert.equal(result.ok, true);
    assert.deepEqual(writes(t).map((r) => r.url), ['/api/camera/a/toggle']);
    assert.equal(t.local().find((c) => c.id === 'a').enabled, false);
    assert.equal(t.reports.length, 1);
    assert.match(t.reports[0][0], /Disabled: Front/);
    assert.equal(t.reports[0][1], 'success');
});

test('a whole-list save starts from the device list, so a change made elsewhere is kept', async () => {
    const t = setup();
    // Home Assistant disables Back and somebody adds Garden while this page still shows the old list.
    t.device.cameras[1].enabled = false;
    t.device.cameras.push({ id: 'd', name: 'Garden', streamName: 'garden', enabled: true, protocol: 'mse', order: 3 });

    await t.actions.moveCamera('c', -1);

    const saved = t.device.cameras;
    assert.deepEqual(saved.map((c) => c.id), ['a', 'c', 'b', 'd']);
    assert.equal(saved.find((c) => c.id === 'b').enabled, false, 'the disable made elsewhere survived');
    assert.deepEqual(saved.map((c) => c.order), [0, 1, 2, 3]);
    assert.deepEqual(t.local().map((c) => c.id), ['a', 'c', 'b', 'd']);
});

test('the fetch comes before the save', async () => {
    const t = setup();
    await t.actions.deleteCamera('b');
    const order = t.device.requests.map((r) => r.method + ' ' + r.url);
    assert.deepEqual(order, ['GET /api/cameras', 'POST /api/cameras']);
    assert.deepEqual(t.device.cameras.map((c) => c.id), ['a', 'c']);
    assert.deepEqual(t.device.cameras.map((c) => c.order), [0, 1]);
});

test('moving the first camera up or the last one down changes nothing and says so once', async () => {
    const t = setup();
    const up = await t.actions.moveCamera('a', -1);
    assert.equal(up.ok, false);
    assert.equal(writes(t).length, 0);
    assert.equal(t.reports.length, 1);
    assert.match(t.reports[0][0], /already first/);
    const down = await t.actions.moveCamera('c', 1);
    assert.equal(down.ok, false);
    assert.match(t.reports[1][0], /already last/);
});

test('drag and drop reorders from the device list', async () => {
    const t = setup();
    await t.actions.reorder('c', 'a');
    assert.deepEqual(t.device.cameras.map((c) => c.id), ['c', 'a', 'b']);
});

test('protocol, clear all and settings go to the right endpoints', async () => {
    const t = setup();
    await t.actions.setProtocol('a', 'webrtc');
    assert.equal(t.device.cameras.find((c) => c.id === 'a').protocol, 'webrtc');
    await t.actions.saveSettings({ player: 'media3' });
    assert.deepEqual(t.device.requests[t.device.requests.length - 1].body, { player: 'media3' });
    await t.actions.setBurnIn(true);
    assert.equal(t.device.requests[t.device.requests.length - 1].url, '/api/burn-in/toggle');
    await t.actions.clearAll();
    assert.deepEqual(t.device.cameras, []);
});

// ---- switching the protocol of the camera that is on screen ------------------------------

test('switching the protocol of the camera on screen plays it again with the new protocol', async () => {
    const t = setup({ status: { playing: true, streamName: 'front', protocol: 'mse', tourActive: false } });
    const result = await t.actions.setProtocol('a', 'webrtc');
    assert.equal(result.ok, true);
    assert.equal(result.restarted, true);
    assert.equal(t.device.cameras.find((c) => c.id === 'a').protocol, 'webrtc');
    const played = writes(t).filter((r) => r.url === '/api/config');
    assert.equal(played.length, 1);
    assert.deepEqual(played[0].body, { go2rtcUrl: 'http://go2rtc:1984', streamName: 'front', protocol: 'webrtc' });
    assert.equal(t.reports.length, 1);
    assert.match(t.reports[0][0], /Front: WEBRTC \(restarted\)/);
    assert.equal(t.reports[0][1], 'success');
});

test('switching the protocol of a camera that is not on screen only saves it', async () => {
    const t = setup({ status: { playing: true, streamName: 'back', protocol: 'mse', tourActive: false } });
    const result = await t.actions.setProtocol('a', 'webrtc');
    assert.equal(result.restarted, false);
    assert.equal(writes(t).filter((r) => r.url === '/api/config').length, 0);
    assert.equal(t.device.cameras.find((c) => c.id === 'a').protocol, 'webrtc');
    assert.equal(t.reports.length, 1);
    assert.ok(!/restarted/.test(t.reports[0][0]));
});

test('a protocol switch leaves a running tour alone', async () => {
    const t = setup({ status: { playing: true, streamName: 'front', protocol: 'mse', tourActive: true } });
    await t.actions.setProtocol('a', 'webrtc');
    assert.equal(writes(t).filter((r) => r.url === '/api/config').length, 0);
    assert.equal(t.reports.length, 1);
});

test('choosing the protocol the camera already has changes and restarts nothing', async () => {
    const t = setup({ status: { playing: true, streamName: 'front', protocol: 'mse', tourActive: false } });
    await t.actions.setProtocol('a', 'mse');
    assert.equal(t.device.requests.filter((r) => r.url === '/api/status').length, 0);
    assert.equal(writes(t).filter((r) => r.url === '/api/config').length, 0);
    assert.equal(t.reports.length, 1);
});

test('if the restart cannot be done the protocol stays saved and the message is still one', async () => {
    const t = setup({ statusFails: true });
    const result = await t.actions.setProtocol('a', 'webrtc');
    assert.equal(result.ok, true);
    assert.equal(t.device.cameras.find((c) => c.id === 'a').protocol, 'webrtc');
    assert.equal(writes(t).filter((r) => r.url === '/api/config').length, 0);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0][1], 'success');
});

test('without a go2rtc address the protocol is saved and the device is not asked', async () => {
    const t = setup({ serverUrl: '', status: { playing: true, streamName: 'front', protocol: 'mse', tourActive: false } });
    await t.actions.setProtocol('a', 'webrtc');
    assert.equal(t.device.requests.filter((r) => r.url === '/api/status').length, 0);
    assert.equal(t.device.cameras.find((c) => c.id === 'a').protocol, 'webrtc');
    assert.equal(t.reports.length, 1);
});

// ---- adding and discovering ----------------------------------------------------------

test('a camera with an invalid name is refused before anything is sent', async () => {
    const t = setup();
    const result = await t.actions.addCamera({ name: '', streamName: 'x', protocol: 'mse' });
    assert.equal(result.ok, false);
    assert.equal(t.device.requests.length, 0);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0][1], 'error');
});

test('a stream that exists asks for a second press instead of a dialog', async () => {
    const t = setup();
    const first = await t.actions.addCamera({ name: 'Front 2', streamName: 'front', protocol: 'mse' });
    assert.deepEqual([first.ok, first.duplicate], [false, true]);
    assert.equal(writes(t).length, 0);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0][1], 'warn');

    const second = await t.actions.addCamera({ name: 'Front 2', streamName: 'front', protocol: 'mse' }, { allowDuplicate: true });
    assert.equal(second.ok, true);
    assert.equal(t.device.cameras.length, 4);
    assert.equal(t.device.cameras[3].id, 'cam-new1');
    assert.equal(t.device.cameras[3].order, 3);
});

test('discovery adds only the streams that are not saved yet', async () => {
    const t = setup();
    const result = await t.actions.discover('http://192.168.1.10:1984');
    assert.deepEqual([result.ok, result.found, result.added], [true, 2, 1]);
    assert.deepEqual(t.device.cameras.map((c) => c.streamName), ['front', 'back', 'side', 'garden']);
    assert.equal(t.reports.length, 1);
});

test('discovery without an address, or with no streams, reports once', async () => {
    const t = setup();
    await t.actions.discover('');
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0][1], 'error');
    t.device.streams = {};
    await t.actions.discover('http://x');
    assert.equal(t.reports.length, 2);
    assert.equal(t.reports[1][1], 'warn');
});

// ---- one message per action, in every case ----------------------------------------------

test('every action leaves exactly one message', async () => {
    const calls = [
        (a) => a.toggleCamera('a'),
        (a) => a.moveCamera('b', -1),
        (a) => a.moveCamera('a', -1),
        (a) => a.reorder('a', 'c'),
        (a) => a.reorder('a', 'a'),
        (a) => a.setProtocol('a', 'webrtc'),
        (a) => a.deleteCamera('c'),
        (a) => a.clearAll(),
        (a) => a.addCamera({ name: 'N', streamName: 'n', protocol: 'mse' }),
        (a) => a.addCamera({ name: '', streamName: 'n', protocol: 'mse' }),
        (a) => a.discover('http://x'),
        (a) => a.testCamera('a', 'http://x'),
        (a) => a.testCamera('a', ''),
        (a) => a.startTour(30),
        (a) => a.startTour(1),
        (a) => a.stopTour(),
        (a) => a.setBurnIn(false),
        (a) => a.saveSettings({ lowPower: true })
    ];
    for (const call of calls) {
        const t = setup();
        await call(t.actions);
        assert.equal(t.reports.length, 1, call.toString() + ' reported ' + t.reports.length + ' messages');
    }
});

test('a server error is the one message, with the server text', async () => {
    const t = setup();
    t.device.failNext = { status: 400, body: { success: false, message: 'Camera 2: Invalid stream name' } };
    const result = await t.actions.deleteCamera('a');
    assert.equal(result.ok, false);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0][0], '\u2717 Camera 2: Invalid stream name');
    assert.equal(t.reports[0][1], 'error');
});

test('a failed toggle leaves the list as it was', async () => {
    const t = setup();
    t.device.failNext = { status: 404, body: { success: false, message: 'Camera not found' } };
    await t.actions.toggleCamera('a');
    assert.equal(t.local().find((c) => c.id === 'a').enabled, true);
    assert.equal(t.reports.length, 1);
});

test('ids that are not camera ids are refused before any request', async () => {
    const t = setup();
    await t.actions.toggleCamera('a/../../x');
    await t.actions.deleteCamera('<b>');
    assert.equal(t.device.requests.length, 0);
    assert.equal(t.reports.length, 2);
});

test('a sign-out is silent: the page is already on its way to the sign-in page', async () => {
    const t = setup({ unauthorized: true });
    await t.actions.toggleCamera('a');
    await t.actions.moveCamera('a', 1);
    assert.equal(t.reports.length, 0);
});

test('the tour needs an enabled camera and a duration in range', async () => {
    const t = setup({ cameras: [{ id: 'a', name: 'A', streamName: 'a', enabled: false, protocol: 'mse', order: 0 }] });
    await t.actions.startTour(30);
    assert.match(t.reports[0][0], /No enabled cameras/);
    await t.actions.startTour(4);
    assert.match(t.reports[1][0], /5-600/);
    assert.equal(t.device.requests.length, 0);
});

// ---- no dialogs anywhere -------------------------------------------------------------------

test('no script opens a dialog', () => {
    for (const file of fs.readdirSync(webDir).filter((f) => f.endsWith('.js'))) {
        const source = fs.readFileSync(path.join(webDir, file), 'utf8');
        assert.ok(!/\balert\s*\(/.test(source), file + ' calls alert()');
        assert.ok(!/\bconfirm\s*\(/.test(source), file + ' calls confirm()');
        assert.ok(!/\bprompt\s*\(/.test(source), file + ' calls prompt()');
    }
});
