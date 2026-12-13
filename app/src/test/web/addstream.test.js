'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webDir = path.join(__dirname, '..', '..', 'main', 'assets', 'web');
const { createActions } = require(path.join(webDir, 'actions.js'));
const appSource = fs.readFileSync(path.join(webDir, 'app.js'), 'utf8');
const html = fs.readFileSync(path.join(webDir, 'index.html'), 'utf8');

const SOURCE = 'rtsp://admin:s3cret@192.168.1.20/stream1';

const ok = (body) => ({ ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) });
const failed = (status, body) => ({ ok: false, status, json: async () => body, text: async () => JSON.stringify(body) });

function setup(responses) {
    const calls = [];
    const reports = [];
    const state = { cameras: null };
    const env = {
        fetch: async (url, options) => {
            calls.push({ url, options: options || {} });
            return responses.shift();
        },
        getCameras: () => [],
        setCameras: (list) => { state.cameras = list; },
        getServerUrl: () => '',
        report: (message, kind) => reports.push({ message, kind }),
        newId: () => 'cam-test'
    };
    return { actions: createActions(env), calls, reports, state };
}

const fields = (extra) => Object.assign({ name: 'Front door', streamName: 'front_door', source: SOURCE, protocol: 'mse' }, extra);

test('addStream posts the fields to /api/add-stream, then refreshes the camera list', async () => {
    const list = [{ id: 'cam-1', name: 'Front door', streamName: 'front_door', enabled: true, protocol: 'mse', order: 0 }];
    const t = setup([ok({ success: true }), ok(list)]);
    const result = await t.actions.addStream(fields({ protocol: 'webrtc' }));
    assert.equal(result.ok, true);
    assert.equal(t.calls[0].url, '/api/add-stream');
    assert.equal(t.calls[0].options.method, 'POST');
    assert.deepEqual(JSON.parse(t.calls[0].options.body), {
        name: 'Front door', streamName: 'front_door', source: SOURCE, protocol: 'webrtc'
    });
    assert.equal(t.calls[1].url, '/api/cameras');
    assert.deepEqual(t.state.cameras, list);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0].kind, 'success');
    assert.ok(!t.reports[0].message.includes('s3cret'));
});

test('a source that go2rtc could run as a command, or that is not a network URL, is refused before any request', async () => {
    const bad = ['exec:ffmpeg -i x', 'ffmpeg:rtsp://192.168.1.20/s', 'file:///etc/passwd', 'ftp://192.168.1.20/x',
        'rtsp://192.168.1.20/a b', '192.168.1.20/stream1', '', '   '];
    for (const source of bad) {
        const t = setup([]);
        const result = await t.actions.addStream(fields({ source }));
        assert.equal(result.ok, false, source);
        assert.equal(t.calls.length, 0, 'a request was sent for: ' + source);
        assert.equal(t.reports.length, 1);
        assert.equal(t.reports[0].kind, 'error');
        if (source.trim()) assert.ok(!t.reports[0].message.includes(source), 'the message repeats the source');
    }
});

test('a new stream name must be one go2rtc can use, and the camera fields must be valid', async () => {
    for (const extra of [{ streamName: 'front door' }, { streamName: 'a&src=exec:x' }, { streamName: 'x'.repeat(65) },
        { streamName: '' }, { name: '' }]) {
        const t = setup([]);
        const result = await t.actions.addStream(fields(extra));
        assert.equal(result.ok, false);
        assert.equal(t.calls.length, 0);
        assert.equal(t.reports[0].kind, 'error');
    }
});

test('an error from the device is shown once, and never with the source', async () => {
    const t = setup([failed(400, { success: false, message: 'go2rtc already has a stream with this name' })]);
    const result = await t.actions.addStream(fields());
    assert.equal(result.ok, false);
    assert.equal(t.calls.length, 1);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0].kind, 'error');
    assert.match(t.reports[0].message, /already has a stream/);
    assert.ok(!t.reports[0].message.includes('s3cret'));
    assert.equal(t.state.cameras, null);
});

test('the stream is created even when the list refresh fails afterwards', async () => {
    const t = setup([ok({ success: true }), failed(500, { success: false, message: 'Internal error' })]);
    const result = await t.actions.addStream(fields());
    assert.equal(result.ok, true);
    assert.equal(t.reports.length, 1);
    assert.equal(t.reports[0].kind, 'success');
});

test('the page keeps the source out of storage and clears it when the dialog closes', () => {
    assert.match(html, /id="new-camera-source"/);
    assert.match(appSource, /byId\('new-camera-source'\)\.value = ''/);
    assert.ok(!/localStorage\.setItem\([^)]*source/i.test(appSource), 'the source is written to storage');
    assert.ok(!/report\([^)]*source/i.test(appSource), 'a message includes the source');
});

test('Save uses the add-stream path only when a source is typed, and ignores a second press while it runs', () => {
    assert.match(appSource, /if \(source\) \{[\s\S]*?actions\.addStream\(fields\)[\s\S]*?\} else \{[\s\S]*?actions\.addCamera\(fields/);
    assert.match(appSource, /if \(savingCamera\) return;/);
});
