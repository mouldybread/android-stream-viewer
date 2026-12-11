const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');

const Sync = require(path.join(__dirname, '..', '..', 'main', 'assets', 'web', 'sync.js'));

class FakeClock {
    constructor() { this.t = 1000; this.nextId = 1; this.tasks = new Map(); }
    now() { return this.t; }
    setTimeout(fn, ms) { const id = this.nextId++; this.tasks.set(id, { at: this.t + ms, fn }); return id; }
    clearTimeout(id) { this.tasks.delete(id); }
    pending() { return this.tasks.size; }
    nextDelay() {
        const times = [...this.tasks.values()].map((task) => task.at - this.t);
        return times.length ? Math.min(...times) : null;
    }
    async advance(ms) {
        const end = this.t + ms;
        for (;;) {
            let pickedId = null;
            let picked = null;
            for (const [id, task] of this.tasks) {
                if (task.at <= end && (picked === null || task.at < picked.at)) { picked = task; pickedId = id; }
            }
            if (!picked) break;
            this.t = picked.at;
            this.tasks.delete(pickedId);
            picked.fn();
            await settle();
        }
        this.t = end;
    }
}

const settle = () => new Promise((resolve) => setImmediate(resolve));

function reply(status, body) {
    return { status, ok: status >= 200 && status < 300, json: async () => body, text: async () => JSON.stringify(body) };
}

function setup(options = {}) {
    const clock = new FakeClock();
    const state = {
        visible: options.visible !== false,
        down: false,
        unauthorized: false,
        status: { playing: false },
        cameras: [{ id: 'a', name: 'A', order: 0 }],
        tour: { active: false }
    };
    const calls = [];
    const events = [];
    const env = {
        now: () => clock.now(),
        isVisible: () => state.visible,
        setTimeout: (fn, ms) => clock.setTimeout(fn, ms),
        clearTimeout: (id) => clock.clearTimeout(id),
        fetch: async (url) => {
            calls.push(url);
            if (state.down) throw new Error('network');
            if (state.unauthorized) return reply(401, {});
            if (url === '/api/status') return reply(200, state.status);
            if (url === '/api/cameras') return reply(200, state.cameras);
            if (url === '/api/tour/status') return reply(200, state.tour);
            return reply(404, {});
        },
        onStatus: (v) => events.push(['status', v]),
        onCameras: (v) => events.push(['cameras', v]),
        onTour: (v) => events.push(['tour', v]),
        onConnection: (s, t) => events.push(['connection', s, t]),
        onUnauthorized: () => events.push(['unauthorized'])
    };
    return { clock, state, calls, events, env, sync: Sync.createSync(env) };
}

const count = (events, name) => events.filter((e) => e[0] === name).length;

// ---- the loop --------------------------------------------------------------------------------

test('the loop runs at once, then every 5 seconds while the page is visible', async () => {
    const clock = new FakeClock();
    let runs = 0;
    const loop = Sync.createLoop({ isVisible: () => true, setTimeout: (f, m) => clock.setTimeout(f, m), clearTimeout: (i) => clock.clearTimeout(i) },
        async () => { runs++; return true; });
    await loop.start();
    assert.equal(runs, 1);
    await clock.advance(4999);
    assert.equal(runs, 1);
    await clock.advance(1);
    assert.equal(runs, 2);
    await clock.advance(10000);
    assert.equal(runs, 4);
    loop.stop();
    await clock.advance(60000);
    assert.equal(runs, 4);
    assert.equal(clock.pending(), 0);
});

test('failures double the wait up to 60 seconds, and a success resets it', async () => {
    const clock = new FakeClock();
    let ok = false;
    const loop = Sync.createLoop({ isVisible: () => true, setTimeout: (f, m) => clock.setTimeout(f, m), clearTimeout: (i) => clock.clearTimeout(i) },
        async () => ok);
    await loop.start();
    const delays = [clock.nextDelay()];
    for (let i = 0; i < 6; i++) {
        await clock.advance(clock.nextDelay());
        delays.push(clock.nextDelay());
    }
    assert.deepEqual(delays.map((d) => d / 1000), [10, 20, 40, 60, 60, 60, 60]);
    ok = true;
    await clock.advance(clock.nextDelay());
    assert.equal(clock.nextDelay(), 5000);
});

// ---- polling the device ------------------------------------------------------------------

test('the first poll delivers status, cameras and the tour, and marks the page connected', async () => {
    const t = setup();
    await t.sync.start();
    assert.deepEqual(t.calls.sort(), ['/api/cameras', '/api/status', '/api/tour/status']);
    assert.equal(count(t.events, 'status'), 1);
    assert.equal(count(t.events, 'cameras'), 1);
    assert.equal(count(t.events, 'tour'), 1);
    assert.equal(t.sync.getConnection(), 'connected');
    assert.equal(t.sync.getLastRefresh(), 1000);
});

test('an unchanged answer is not delivered again, a changed one is', async () => {
    const t = setup();
    await t.sync.start();
    await t.clock.advance(5000);
    await t.clock.advance(5000);
    assert.equal(count(t.events, 'cameras'), 1, 'not redrawn');
    assert.equal(count(t.events, 'status'), 1);
    t.state.cameras = [{ id: 'a', name: 'A', order: 0 }, { id: 'b', name: 'B', order: 1 }];
    await t.clock.advance(5000);
    assert.equal(count(t.events, 'cameras'), 2);
    assert.equal(count(t.events, 'status'), 1, 'only what changed');
    assert.equal(t.events.filter((e) => e[0] === 'cameras')[1][1].length, 2);
});

test('polling pauses when the page is hidden and resumes at once when it is shown', async () => {
    const t = setup();
    await t.sync.start();
    const before = t.calls.length;
    t.state.visible = false;
    await t.sync.visibilityChanged();
    assert.equal(t.sync.isScheduled(), false);
    await t.clock.advance(120000);
    assert.equal(t.calls.length, before, 'nothing is fetched while hidden');

    t.state.visible = true;
    await t.sync.visibilityChanged();
    assert.equal(t.calls.length, before + 3, 'refreshed at once');
    assert.equal(t.sync.isScheduled(), true);
});

test('a page that starts hidden fetches nothing until it is shown', async () => {
    const t = setup({ visible: false });
    await t.sync.start();
    assert.equal(t.calls.length, 0);
    t.state.visible = true;
    await t.sync.visibilityChanged();
    assert.equal(t.calls.length, 3);
});

test('the last good data stays, the page is marked stale and then unreachable, and it recovers', async () => {
    const t = setup();
    await t.sync.start();
    t.events.length = 0;
    t.state.down = true;
    await t.clock.advance(5000);
    assert.equal(t.sync.getConnection(), 'stale');
    await t.clock.advance(10000);
    assert.equal(t.sync.getConnection(), 'stale');
    await t.clock.advance(20000);
    assert.equal(t.sync.getConnection(), 'unreachable');
    assert.equal(count(t.events, 'cameras'), 0, 'nothing was replaced by an error');
    assert.equal(count(t.events, 'status'), 0);
    assert.deepEqual(t.events.filter((e) => e[0] === 'connection').map((e) => e[1]), ['stale', 'unreachable']);

    t.state.down = false;
    await t.clock.advance(40000);
    assert.equal(t.sync.getConnection(), 'connected');
    assert.equal(count(t.events, 'cameras'), 0, 'the same data is not redrawn after recovery');
    assert.equal(t.clock.nextDelay(), 5000, 'back to the normal rate');
});

test('a 401 goes to the sign-in page once and stops polling', async () => {
    const t = setup();
    await t.sync.start();
    t.state.unauthorized = true;
    await t.clock.advance(5000);
    assert.equal(count(t.events, 'unauthorized'), 1);
    const calls = t.calls.length;
    await t.clock.advance(120000);
    assert.equal(t.calls.length, calls, 'no more requests');
    assert.equal(count(t.events, 'unauthorized'), 1);
    assert.equal(t.clock.pending(), 0);
});

test('a refresh asked for during a poll does not start a second poll', async () => {
    const t = setup();
    const first = t.sync.start();
    const second = t.sync.refreshNow();
    await Promise.all([first, second]);
    assert.equal(t.calls.length, 3);
});
