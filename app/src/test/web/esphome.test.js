'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webDir = path.join(__dirname, '..', '..', 'main', 'assets', 'web');
const read = (name) => fs.readFileSync(path.join(webDir, name), 'utf8');
const Esphome = require(path.join(webDir, 'esphome.js'));

const KEY1 = 'AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=';
const KEY2 = 'ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8=';

function fakeClock() {
    let next = 1;
    const timers = new Map();
    return {
        setTimeout(fn, ms) { const id = next++; timers.set(id, { fn, ms }); return id; },
        clearTimeout(id) { timers.delete(id); },
        pending() { return [...timers.values()].map((t) => t.ms); },
        fire(ms) {
            for (const [id, t] of [...timers]) {
                if (t.ms === ms) { timers.delete(id); t.fn(); }
            }
        }
    };
}

function setup(overrides = {}) {
    const clock = fakeClock();
    const state = { enabled: false, running: false, name: 'stream-viewer-1a2b', port: 6053, clients: 1, key: KEY1 };
    const calls = [];
    const views = [];
    const reports = [];
    const copied = [];
    let unauthorized = 0;
    let signedOut = false;
    let failure = null;
    const respond = (status, body) => Promise.resolve({
        status,
        ok: status >= 200 && status < 300,
        json: () => Promise.resolve(body)
    });
    const env = {
        fetch(url, options) {
            const method = (options && options.method) || 'GET';
            calls.push(method + ' ' + url + (options && options.body ? ' ' + options.body : ''));
            if (signedOut) return respond(401, { success: false, message: 'Unauthorized' });
            if (failure) {
                const f = failure;
                failure = null;
                return respond(f.status, f.body);
            }
            if (url === '/api/esphome/status') {
                return respond(200, { enabled: state.enabled, running: state.running, name: state.name, port: state.port, clients: state.clients });
            }
            if (url === '/api/esphome/settings') {
                state.enabled = JSON.parse(options.body).enabled;
                state.running = state.enabled;
                return respond(200, { success: true, message: 'ESPHome API settings saved', enabled: state.enabled });
            }
            if (url === '/api/esphome/key') return respond(200, { key: state.key });
            if (url === '/api/esphome/regenerate-key') {
                const count = state.clients;
                state.key = KEY2;
                state.clients = 0;
                return respond(200, { success: true, message: 'New key made', key: KEY2, disconnected: count });
            }
            return respond(404, { success: false, message: 'Not found' });
        },
        render(view) { views.push(view); },
        report(message, kind) { reports.push({ message, kind }); },
        copyText(text) {
            if (overrides.copyFails) return Promise.reject(new Error('no clipboard'));
            copied.push(text);
            return Promise.resolve();
        },
        setTimeout: clock.setTimeout,
        clearTimeout: clock.clearTimeout,
        onUnauthorized() { unauthorized++; }
    };
    return {
        controller: Esphome.createController(env),
        clock,
        state,
        calls,
        views,
        reports,
        copied,
        last: () => views[views.length - 1],
        unauthorized: () => unauthorized,
        signOut() { signedOut = true; },
        failNext(status, body) { failure = { status, body }; }
    };
}

// --- What the switch says ------------------------------------------------------

test('the switch label follows enabled and running', () => {
    assert.deepEqual(Esphome.describe(null), { label: 'Checking\u2026', checked: false });
    assert.deepEqual(Esphome.describe({ enabled: true, running: true }), { label: 'On', checked: true });
    assert.deepEqual(Esphome.describe({ enabled: true, running: false }), { label: 'Starting\u2026', checked: true });
    assert.deepEqual(Esphome.describe({ enabled: false, running: true }), { label: 'Turning off\u2026', checked: false });
    assert.deepEqual(Esphome.describe({ enabled: false, running: false }), { label: 'Off', checked: false });
});

test('a status body is cut down to the fields the box shows', () => {
    assert.equal(Esphome.readStatus(null), null);
    assert.equal(Esphome.readStatus('x'), null);
    assert.deepEqual(Esphome.readStatus({ enabled: 'yes', port: 'x', key: 'must not be kept' }),
        { enabled: false, running: false, name: '', port: 6053, clients: 0 });
    assert.deepEqual(Esphome.readStatus({ enabled: true, running: true, name: 'n', port: 6053, clients: 2 }),
        { enabled: true, running: true, name: 'n', port: 6053, clients: 2 });
});

// --- The controller ------------------------------------------------------------

test('refresh shows the status and never a key', async () => {
    const t = setup();
    assert.equal(await t.controller.refresh(), true);
    assert.deepEqual(t.last().status, { enabled: false, running: false, name: 'stream-viewer-1a2b', port: 6053, clients: 1 });
    assert.equal(t.last().key, null);
    assert.ok(!JSON.stringify(t.views).includes(KEY1));
});

test('a failed poll answers false so the loop waits longer', async () => {
    const t = setup();
    t.failNext(500, {});
    assert.equal(await t.controller.refresh(), false);
});

test('the switch posts the choice, then reads the status again', async () => {
    const t = setup();
    assert.equal(await t.controller.setEnabled(true), true);
    assert.ok(t.calls.includes('POST /api/esphome/settings {"enabled":true}'));
    assert.equal(t.calls[t.calls.length - 1], 'GET /api/esphome/status');
    assert.equal(t.last().status.enabled, true);
    assert.ok(t.views.some((v) => v.busy), 'the box was not busy while it saved');
    assert.equal(t.last().busy, false);
    assert.equal(t.reports[t.reports.length - 1].kind, 'success');
});

test('a refused switch change is reported with the server message', async () => {
    const t = setup();
    t.failNext(400, { success: false, message: "Field 'enabled' must be true or false" });
    assert.equal(await t.controller.setEnabled(true), false);
    const report = t.reports[t.reports.length - 1];
    assert.equal(report.kind, 'error');
    assert.ok(report.message.includes("Field 'enabled'"));
    assert.equal(t.last().busy, false);
});

test('a shown key goes away after 60 seconds', async () => {
    const t = setup();
    assert.equal(await t.controller.showKey(), true);
    assert.equal(t.last().key, KEY1);
    assert.ok(t.clock.pending().includes(Esphome.KEY_SHOWN_MS));
    assert.equal(Esphome.KEY_SHOWN_MS, 60000);
    t.clock.fire(Esphome.KEY_SHOWN_MS);
    assert.equal(t.last().key, null);
    assert.equal(t.controller.hasKey(), false);
});

test('hiding the key drops it and stops its timer', async () => {
    const t = setup();
    await t.controller.showKey();
    await t.controller.hideKey();
    assert.equal(t.last().key, null);
    assert.deepEqual(t.clock.pending(), []);
});

test('the Show button shows, then hides', async () => {
    const t = setup();
    await t.controller.toggleKey();
    assert.equal(t.controller.hasKey(), true);
    await t.controller.toggleKey();
    assert.equal(t.controller.hasKey(), false);
});

test('showing the key again restarts the timer instead of adding a second one', async () => {
    const t = setup();
    await t.controller.showKey();
    await t.controller.showKey();
    assert.equal(t.clock.pending().filter((ms) => ms === Esphome.KEY_SHOWN_MS).length, 1);
});

test('copy puts the key on the clipboard without showing it', async () => {
    const t = setup();
    assert.equal(await t.controller.copyKey(), true);
    assert.deepEqual(t.copied, [KEY1]);
    assert.ok(t.views.every((v) => v.key === null), 'the key was drawn on the page');
    assert.ok(!JSON.stringify(t.reports).includes(KEY1));
    assert.equal(t.reports[t.reports.length - 1].kind, 'success');
});

test('a copy that fails says so and still does not show the key', async () => {
    const t = setup({ copyFails: true });
    assert.equal(await t.controller.copyKey(), false);
    assert.equal(t.reports[t.reports.length - 1].kind, 'error');
    assert.ok(t.views.every((v) => v.key === null));
});

test('a new key needs two presses', async () => {
    const t = setup();
    assert.equal(await t.controller.regenerate(), false);
    assert.ok(!t.calls.some((c) => c.startsWith('POST /api/esphome/regenerate-key')), 'the first press made a key');
    assert.equal(t.last().armed, true);
    assert.equal(t.reports[t.reports.length - 1].kind, 'warn');
    assert.ok(t.clock.pending().includes(Esphome.ARM_MS));

    assert.equal(await t.controller.regenerate(), true);
    assert.ok(t.calls.includes('POST /api/esphome/regenerate-key'));
    assert.equal(t.last().key, KEY2);
    assert.equal(t.last().armed, false);
    const report = t.reports[t.reports.length - 1];
    assert.equal(report.kind, 'success');
    assert.ok(report.message.includes('1 client was'));
    assert.ok(!report.message.includes(KEY2));
});

test('the second press must come within three seconds', async () => {
    const t = setup();
    await t.controller.regenerate();
    t.clock.fire(Esphome.ARM_MS);
    assert.equal(t.last().armed, false);
    assert.equal(await t.controller.regenerate(), false);
    assert.ok(!t.calls.some((c) => c.startsWith('POST /api/esphome/regenerate-key')));
    assert.equal(Esphome.ARM_MS, 3000);
});

test('a hidden tab drops the key and the armed button', async () => {
    const t = setup();
    await t.controller.showKey();
    await t.controller.regenerate();
    t.controller.clearSecrets();
    assert.equal(t.last().key, null);
    assert.equal(t.last().armed, false);
    assert.deepEqual(t.clock.pending(), []);
    const drawn = t.views.length;
    t.controller.clearSecrets();
    assert.equal(t.views.length, drawn, 'nothing changed, so nothing is drawn');
});

test('a second action is refused while one is running', async () => {
    const t = setup();
    const first = t.controller.setEnabled(true);
    assert.equal(await t.controller.setEnabled(false), false);
    assert.equal(await t.controller.copyKey(), false);
    assert.equal(await t.controller.regenerate(), false);
    await first;
    assert.equal(t.calls.filter((c) => c.startsWith('POST /api/esphome/settings')).length, 1);
});

test('a signed-out session goes to the sign-in page without an error line', async () => {
    const t = setup();
    t.signOut();
    assert.equal(await t.controller.refresh(), true);
    assert.equal(t.unauthorized(), 1);
    assert.equal(await t.controller.setEnabled(true), false);
    assert.ok(t.unauthorized() >= 2);
    assert.ok(t.reports.every((r) => r.kind !== 'error'));
});

// --- The page and the script agree ----------------------------------------------

test('every element id esphome.js asks for exists in index.html', () => {
    const html = read('index.html');
    const ids = new Set([...html.matchAll(/\sid="([^"]+)"/g)].map((m) => m[1]));
    const wanted = [...read('esphome.js').matchAll(/byId\('([^']+)'\)/g)].map((m) => m[1]);
    assert.ok(wanted.length >= 10);
    for (const id of wanted) {
        assert.ok(ids.has(id), 'index.html has no #' + id);
    }
});

test('esphome.js is loaded right after app.js', () => {
    const order = [...read('index.html').matchAll(/<script\s+src="([^"]+)"/g)].map((m) => m[1]);
    assert.equal(order.indexOf('esphome.js'), order.indexOf('app.js') + 1);
    assert.ok(order.indexOf('app.js') > order.indexOf('sync.js'));
});

test('the box has no data-action, because app.js would not handle it', () => {
    const html = read('index.html');
    const start = html.indexOf('id="esphome-section"');
    const end = html.indexOf('<div class="section">', start);
    assert.ok(start > 0 && end > start, 'the Home Assistant box was not found');
    assert.ok(!html.slice(start, end).includes('data-action'));
});

test('the key field starts hidden, empty and read-only', () => {
    const field = /<input[^>]*id="esphome-key"[^>]*>/.exec(read('index.html'));
    assert.ok(field, 'no key field');
    assert.ok(/class="hidden"/.test(field[0]));
    assert.ok(/\sreadonly\b/.test(field[0]));
    assert.ok(/autocomplete="off"/.test(field[0]));
    assert.ok(!/\svalue\s*=/.test(field[0]), 'the key field has a value in the page');
});

test('the key is never written to storage, a cookie or the console', () => {
    const source = read('esphome.js');
    assert.ok(!/localStorage|sessionStorage|document\.cookie|indexedDB|console\./.test(source));
});

test('the icons the box uses have a style rule', () => {
    const css = read('style.css');
    for (const name of ['eye', 'eye-off', 'copy']) {
        assert.ok(new RegExp('\\.icon-' + name + '\\s*\\{\\s*--icon:').test(css), 'style.css has no rule for .icon-' + name);
    }
    for (const rule of ['button.armed', '.offscreen', '.hidden']) {
        assert.ok(css.includes(rule), 'style.css has no rule for ' + rule);
    }
});
