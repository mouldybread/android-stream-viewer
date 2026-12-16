'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webDir = path.join(__dirname, '..', '..', 'main', 'assets', 'web');
const read = (name) => fs.readFileSync(path.join(webDir, name), 'utf8');
const SV = require(path.join(webDir, 'util.js'));
const Login = require(path.join(webDir, 'login.js'));

// A tiny stand-in for document: enough to see what the builders create.
function fakeDoc() {
    return {
        createElement(tag) {
            const node = {
                tagName: tag.toUpperCase(),
                className: '',
                textContent: '',
                attributes: {},
                children: [],
                setAttribute(name, value) { this.attributes[name] = String(value); },
                appendChild(child) { this.children.push(child); return child; }
            };
            return node;
        }
    };
}

function walk(node, visit) {
    visit(node);
    node.children.forEach((child) => walk(child, visit));
}

function collect(node) {
    const all = [];
    walk(node, (n) => all.push(n));
    return all;
}

const files = fs.readdirSync(webDir);
const jsFiles = files.filter((f) => f.endsWith('.js'));
const htmlFiles = files.filter((f) => f.endsWith('.html'));
const cssFiles = files.filter((f) => f.endsWith('.css'));

// --- Rendering is DOM-safe -------------------------------------------------

test('camera text and ids never become markup', () => {
    const hostile = {
        id: 'x" onmouseover="alert(1)',
        name: '<img src=x onerror=alert(1)>',
        streamName: '<script>alert(2)</script>',
        enabled: true,
        protocol: 'mse'
    };
    const item = SV.buildCameraItem(fakeDoc(), hostile, true);
    const nodes = collect(item);

    const tags = new Set(nodes.map((n) => n.tagName));
    for (const bad of ['IMG', 'SCRIPT', 'IFRAME', 'A']) {
        assert.ok(!tags.has(bad), 'unexpected <' + bad + '> element');
    }
    const heading = nodes.find((n) => n.tagName === 'H3');
    assert.equal(heading.textContent, hostile.name);
    // The row shows the camera name only: the stream name is not written into the row.
    assert.ok(!nodes.some((n) => n.textContent.includes(hostile.streamName)));
    assert.ok(!nodes.some((n) => n.tagName === 'P'), 'the row has no stream line');

    nodes.forEach((n) => {
        Object.keys(n.attributes).forEach((name) => {
            assert.ok(!/^on/i.test(name) && name !== 'style', 'unexpected attribute ' + name);
        });
    });
    assert.equal(item.attributes['data-id'], hostile.id);
});

test('camera row has a drag handle, three actions and a protocol button per protocol', () => {
    const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled: true, protocol: 'webrtc' };
    const nodes = collect(SV.buildCameraItem(fakeDoc(), cam, true));
    const actions = nodes.map((n) => n.attributes['data-action']).filter(Boolean);
    assert.deepEqual(actions.sort(), ['delete', 'drag', 'protocol', 'protocol', 'test', 'toggle']);
    const active = nodes.filter((n) => n.tagName === 'BUTTON' && n.className === 'active');
    assert.equal(active.length, 1);
    assert.equal(active[0].attributes['data-protocol'], 'webrtc');
});

test('every camera button says what it does, for a screen reader and a tooltip', () => {
    const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled: true, protocol: 'mse' };
    const buttons = collect(SV.buildCameraItem(fakeDoc(), cam, true))
        .filter((n) => n.tagName === 'BUTTON' && n.attributes['data-action'] !== 'protocol');
    assert.equal(buttons.length, 4);
    for (const b of buttons) {
        assert.ok(b.attributes['aria-label'], b.attributes['data-action'] + ' has no aria-label');
        assert.equal(b.attributes['aria-label'], b.attributes.title);
    }
});

test('a camera is moved by its handle, not by dragging the whole row', () => {
    const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled: true, protocol: 'mse' };
    const item = SV.buildCameraItem(fakeDoc(), cam, true);
    assert.equal(item.attributes.draggable, undefined);
    const handle = collect(item).find((n) => n.className === 'drag-handle');
    assert.ok(handle, 'the row has no drag handle');
    assert.equal(handle.tagName, 'BUTTON');
    assert.equal(handle.attributes['data-id'], 'cam-1');
    assert.match(handle.attributes['aria-label'], /arrow/);
});

test('the handle works with a pointer and with the arrow keys', () => {
    const app = read('app.js');
    for (const word of ['pointerdown', 'pointermove', 'pointerup', 'pointercancel', 'ArrowUp', 'ArrowDown']) {
        assert.ok(app.includes(word), 'app.js does not handle ' + word);
    }
    assert.ok(!/dragstart|dataTransfer/.test(app), 'the old whole-row drag code is still there');
    assert.match(read('style.css'), /button\.drag-handle\s*\{[^}]*touch-action:\s*none/);
});

test('without WebRTC support only MSE is offered', () => {
    assert.deepEqual(SV.protocolsFor(false), ['mse']);
    assert.deepEqual(SV.protocolsFor(true), ['mse', 'webrtc']);
    const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled: false, protocol: 'mse' };
    const item = SV.buildCameraItem(fakeDoc(), cam, false);
    const protocolButtons = collect(item).filter((n) => n.attributes['data-action'] === 'protocol');
    assert.equal(protocolButtons.length, 1);
    assert.ok(item.className.includes('disabled'));
});

test('empty state is plain text', () => {
    const nodes = collect(SV.buildEmptyState(fakeDoc()));
    assert.ok(nodes.some((n) => n.textContent === 'No cameras configured'));
});

// --- Helpers ---------------------------------------------------------------

test('new camera ids match the server rule', () => {
    const serverRule = /^[A-Za-z0-9_-]{1,64}$/;
    for (let i = 0; i < 200; i++) {
        assert.match(SV.newCameraId(globalThis.crypto), serverRule);
        assert.match(SV.newCameraId(null), serverRule);
    }
    assert.notEqual(SV.newCameraId(globalThis.crypto), SV.newCameraId(globalThis.crypto));
});

test('camera id check rejects quotes, markup and long ids', () => {
    assert.ok(SV.isValidCameraId('1712345678901abc'));
    assert.ok(SV.isValidCameraId('a-b_c'));
    for (const bad of ['', "a'b", 'a"b', '<script>', 'a b', 'a/b', 'a'.repeat(65), null, 5]) {
        assert.ok(!SV.isValidCameraId(bad), String(bad));
    }
});

test('camera fields follow the server rules', () => {
    assert.equal(SV.validateCameraFields('Front door', 'front_door'), '');
    assert.notEqual(SV.validateCameraFields('', 'front'), '');
    assert.notEqual(SV.validateCameraFields('   ', 'front'), '');
    assert.notEqual(SV.validateCameraFields('Front', ''), '');
    assert.notEqual(SV.validateCameraFields('x'.repeat(129), 'front'), '');
    assert.notEqual(SV.validateCameraFields('Front', 'fr\u0000ont'), '');
    assert.notEqual(SV.validateCameraFields('Front', 'fr\u0085ont'), '');
    assert.equal(SV.validateCameraFields('x'.repeat(128), 'y'.repeat(128)), '');
});

test('server error bodies are read safely', () => {
    assert.equal(SV.parseErrorMessage('{"error":"Invalid stream name"}', 'x'), 'Invalid stream name');
    assert.equal(SV.parseErrorMessage('{"message":"No go2rtc server configured"}', 'x'), 'No go2rtc server configured');
    assert.equal(SV.parseErrorMessage('not json', 'fallback'), 'fallback');
    assert.equal(SV.parseErrorMessage('{"error":5}', 'fallback'), 'fallback');
    assert.equal(SV.parseErrorMessage('', 'fallback'), 'fallback');
});

test('cameras sort by order without changing the input', () => {
    const input = [{ id: 'b', order: 2 }, { id: 'a', order: 0 }, { id: 'c', order: 1 }];
    assert.deepEqual(SV.sortCameras(input).map((c) => c.id), ['a', 'c', 'b']);
    assert.deepEqual(input.map((c) => c.id), ['b', 'a', 'c']);
});

test('the camera key ignores the order of the array and notices every shown change', () => {
    const a = { id: 'a', name: 'A', streamName: 'a', enabled: true, protocol: 'mse', order: 0 };
    const b = { id: 'b', name: 'B', streamName: 'b', enabled: true, protocol: 'mse', order: 1 };
    assert.equal(SV.cameraKey([a, b]), SV.cameraKey([b, a]));
    assert.notEqual(SV.cameraKey([a, b]), SV.cameraKey([a, Object.assign({}, b, { enabled: false })]));
    assert.notEqual(SV.cameraKey([a, b]), SV.cameraKey([a, Object.assign({}, b, { name: 'B2' })]));
    assert.notEqual(SV.cameraKey([a, b]), SV.cameraKey([a, Object.assign({}, b, { protocol: 'webrtc' })]));
    assert.notEqual(SV.cameraKey([a, b]), SV.cameraKey([a]));
    assert.equal(SV.cameraKey(null), SV.cameraKey([]));
});

test('moving a camera renumbers the order and leaves the input alone', () => {
    const list = [{ id: 'a', order: 0 }, { id: 'b', order: 1 }, { id: 'c', order: 2 }];
    const moved = SV.moveCamera(list, 'c', -1);
    assert.deepEqual(moved.map((c) => c.id + c.order), ['a0', 'c1', 'b2']);
    assert.deepEqual(list.map((c) => c.id + c.order), ['a0', 'b1', 'c2']);
    assert.equal(SV.moveCamera(list, 'a', -1), null);
    assert.equal(SV.moveCamera(list, 'c', 1), null);
    assert.equal(SV.moveCamera(list, 'zzz', 1), null);
});

test('playback numbers are shown as a dash when the player does not know them', () => {
    const rows = SV.formatPlayback({ player: 'webview', transport: 'mse', codec: null, width: 1920, height: 1080,
        fps: 14.96, droppedFrames: 3, totalFrames: 900, liveEdgeLagMs: null, reconnects: 2 });
    const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
    assert.equal(byLabel.Player, 'webview');
    assert.equal(byLabel.Codec, '\u2014');
    assert.equal(byLabel.Size, '1920\u00D71080');
    assert.equal(byLabel['Frame rate'], '15 fps');
    assert.equal(byLabel['Dropped frames'], '3 of 900');
    assert.equal(byLabel['Live-edge lag'], '\u2014');
    assert.equal(byLabel.Reconnects, '2');
    for (const empty of [null, undefined, {}, 'x']) {
        assert.ok(SV.formatPlayback(empty).every((r) => typeof r.value === 'string'));
    }
    assert.equal(SV.formatPlayback({ droppedFrames: 4 }).find((r) => r.label === 'Dropped frames').value, '4');
});

test('the time in the status bar has two digits everywhere', () => {
    assert.equal(SV.formatTime(new Date(2026, 11, 12, 1, 5, 9)), '01:05:09');
});

// --- Login page ------------------------------------------------------------

test('login code must be exactly six digits', () => {
    assert.ok(Login.isCodeFormat('012345'));
    for (const bad of ['', '12345', '1234567', 'abcdef', '12 345', null]) {
        assert.ok(!Login.isCodeFormat(bad), String(bad));
    }
});

test('lockout message says how long to wait', () => {
    assert.match(Login.retryMessage('30'), /30 s/);
    assert.match(Login.retryMessage('60'), /1 min\./);
    assert.match(Login.retryMessage('125'), /2 min 5 s/);
    assert.match(Login.retryMessage('3600'), /60 min/);
    assert.match(Login.retryMessage(null), /shortly/);
    assert.match(Login.retryMessage('abc'), /shortly/);
});

// --- Nothing the Content-Security-Policy would block ------------------------

test('scripts never build HTML or run strings as code', () => {
    const banned = [
        [/\binnerHTML\b/, 'innerHTML'],
        [/\bouterHTML\b/, 'outerHTML'],
        [/insertAdjacentHTML/, 'insertAdjacentHTML'],
        [/document\.write/, 'document.write'],
        [/\beval\s*\(/, 'eval'],
        [/new\s+Function\b/, 'new Function'],
        [/setTimeout\s*\(\s*['"`]/, 'setTimeout with a string'],
        [/setInterval\s*\(\s*['"`]/, 'setInterval with a string'],
        [/setAttribute\s*\(\s*['"]on/i, 'setAttribute on*'],
        [/setAttribute\s*\(\s*['"]style/i, 'setAttribute style'],
        [/\.cssText\b/, 'cssText'],
        [/javascript:/i, 'javascript: URL']
    ];
    for (const file of jsFiles) {
        const source = read(file);
        for (const [pattern, label] of banned) {
            assert.ok(!pattern.test(source), file + ' uses ' + label);
        }
    }
});

test('pages have no inline script, style, handlers or external resources', () => {
    for (const file of htmlFiles) {
        const html = read(file);
        assert.ok(!/<style[\s>]/i.test(html), file + ' has a <style> block');
        assert.ok(!/\sstyle\s*=/i.test(html), file + ' has a style attribute');
        assert.ok(!/\son[a-z]+\s*=/i.test(html), file + ' has an inline event handler');
        assert.ok(!/javascript:/i.test(html), file + ' has a javascript: URL');
        const scripts = html.match(/<script\b[^>]*>/gi) || [];
        for (const tag of scripts) {
            assert.match(tag, /\ssrc\s*=\s*"[^"]+"/, file + ' has an inline <script>');
        }
        const refs = html.match(/(?:src|href)\s*=\s*"[^"]*"/gi) || [];
        for (const ref of refs) {
            assert.ok(!/=\s*"(?:[a-z]+:)?\/\//i.test(ref), file + ' loads from elsewhere: ' + ref);
        }
    }
});

test('stylesheets load nothing from elsewhere', () => {
    for (const file of cssFiles) {
        const css = read(file);
        assert.ok(!/@import/i.test(css), file + ' uses @import');
        assert.ok(!/url\(\s*['"]?(?:https?:)?\/\//i.test(css), file + ' loads a remote url()');
    }
});

test('every file a page references exists in the web folder', () => {
    for (const file of htmlFiles) {
        const html = read(file);
        const refs = [...html.matchAll(/(?:src|href)\s*=\s*"([^"#?]+)"/gi)].map((m) => m[1]);
        for (const ref of refs) {
            // A data: URI (the embedded favicon) is not a file.
            if (ref.startsWith('data:')) continue;
            assert.ok(files.includes(ref), file + ' references missing ' + ref);
        }
    }
});

test('only file names the server will serve are used', () => {
    const allowed = /^[A-Za-z0-9_-]+\.(html|css|js|png|jpg|jpeg|ico)$/;
    for (const file of files) {
        assert.match(file, allowed);
    }
});

// --- The page and the script agree -------------------------------------------

test('every element id the script asks for exists in index.html', () => {
    const html = read('index.html');
    const ids = new Set([...html.matchAll(/\sid="([^"]+)"/g)].map((m) => m[1]));
    const wanted = [...read('app.js').matchAll(/byId\('([^']+)'\)/g)].map((m) => m[1]);
    assert.ok(wanted.length > 20);
    for (const id of wanted) {
        assert.ok(ids.has(id), 'index.html has no #' + id);
    }
});

test('every element id the login script asks for exists in login.html', () => {
    const html = read('login.html');
    const ids = new Set([...html.matchAll(/\sid="([^"]+)"/g)].map((m) => m[1]));
    const wanted = [...read('login.js').matchAll(/getElementById\('([^']+)'\)/g)].map((m) => m[1]);
    assert.ok(wanted.length >= 4);
    for (const id of wanted) {
        assert.ok(ids.has(id), 'login.html has no #' + id);
    }
});

test('every data-action in the page or the builders is handled', () => {
    const handled = new Set([...read('app.js').matchAll(/case '([a-z-]+)':/g)].map((m) => m[1]));
    const used = new Set([...read('index.html').matchAll(/data-action="([^"]+)"/g)].map((m) => m[1]));
    const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled: true, protocol: 'mse' };
    collect(SV.buildCameraItem(fakeDoc(), cam, true)).forEach((n) => {
        if (n.attributes['data-action']) used.add(n.attributes['data-action']);
    });
    assert.ok(used.size >= 15);
    for (const action of used) {
        assert.ok(handled.has(action), 'no handler for data-action ' + action);
    }
});

test('every icon the page, the row builder and app.js use has a style rule', () => {
    const used = new Set();
    for (const m of read('index.html').matchAll(/class="icon icon-([a-z-]+)"/g)) used.add(m[1]);
    for (const playing of [true, false]) {
        for (const enabled of [true, false]) {
            const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled, protocol: 'mse' };
            collect(SV.buildCameraItem(fakeDoc(), cam, true, playing)).forEach((n) => {
                const m = /^icon icon-([a-z-]+)$/.exec(n.className);
                if (m) used.add(m[1]);
            });
        }
    }
    for (const line of read('app.js').split('\n')) {
        if (!/\bsetButton\(/.test(line)) continue;
        const withoutIds = line.replace(/byId\('[^']*'\)/g, '');
        for (const m of withoutIds.matchAll(/'([a-z]+(?:-[a-z]+)*)'/g)) used.add(m[1]);
    }
    assert.ok(used.size >= 12, 'found only ' + used.size + ' icons');
    const css = read('style.css');
    for (const name of used) {
        assert.ok(new RegExp('\\.icon-' + name + '\\s*\\{\\s*--icon:').test(css), 'style.css has no rule for .icon-' + name);
    }
});

test('the scripts a page loads come in the order they need', () => {
    const order = [...read('index.html').matchAll(/<script\s+src="([^"]+)"/g)].map((m) => m[1]);
    assert.deepEqual(order, ['theme.js', 'util.js', 'sync.js', 'actions.js', 'app.js', 'esphome.js']);
});

test('the sign-in page only loads files that need no session', () => {
    const login = read('login.html');
    assert.match(login, /href="style\.css"/);
    assert.match(login, /src="theme\.js"/);
    assert.match(login, /src="login\.js"/);
    assert.ok(!/util\.js|sync\.js|actions\.js|app\.js|esphome\.js/.test(login), 'login.html must not load files that need a session');
});

test('the status bar is the only place messages go', () => {
    const html = read('index.html');
    assert.equal((html.match(/id="status-message"/g) || []).length, 1);
    assert.ok(!/id="status"/.test(html), 'the old bottom status line is gone');
    assert.ok(!/byId\('status'\)/.test(read('app.js')));
});
