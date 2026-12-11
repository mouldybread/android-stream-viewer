(function (root, factory) {
    if (typeof module === 'object' && module.exports) {
        module.exports = factory();
    } else {
        root.SVSync = factory();
    }
}(typeof self !== 'undefined' ? self : this, function () {
    'use strict';

    var BASE_MS = 5000;
    var MAX_MS = 60000;
    var UNREACHABLE_AFTER = 3;

    // Runs `task` now and then every BASE_MS while the page is visible. The task resolves true
    // when it worked and false when it did not; after failures the wait doubles up to MAX_MS.
    // Nothing is scheduled while the page is hidden, and showing it again runs the task at once.
    function createLoop(env, task) {
        var timer = null;
        var running = false;
        var inFlight = false;
        var failures = 0;

        function delay() {
            return Math.min(BASE_MS * Math.pow(2, failures), MAX_MS);
        }

        function clear() {
            if (timer !== null) {
                env.clearTimeout(timer);
                timer = null;
            }
        }

        function schedule() {
            clear();
            if (!running || !env.isVisible()) return;
            timer = env.setTimeout(function () {
                timer = null;
                run();
            }, delay());
        }

        function run() {
            if (!running || inFlight) return Promise.resolve();
            inFlight = true;
            return Promise.resolve().then(task).then(function (ok) {
                failures = ok === false ? failures + 1 : 0;
            }, function () {
                failures++;
            }).then(function () {
                inFlight = false;
                schedule();
            });
        }

        return {
            start: function () {
                if (running) return Promise.resolve();
                running = true;
                failures = 0;
                if (!env.isVisible()) return Promise.resolve();
                return run();
            },
            stop: function () {
                running = false;
                clear();
            },
            // Call when document.hidden changes.
            visibilityChanged: function () {
                if (!running) return Promise.resolve();
                if (env.isVisible()) {
                    clear();
                    return run();
                }
                clear();
                return Promise.resolve();
            },
            refreshNow: function () {
                clear();
                return run();
            },
            isScheduled: function () { return timer !== null; },
            failures: function () { return failures; }
        };
    }

    // Keeps the page's data current: status, cameras and tour state. The last good data stays on
    // screen when a poll fails, the connection is then reported as stale and, after repeated
    // failures, unreachable. A callback fires only when its data changed. A 401 is reported once.
    function createSync(env) {
        var last = { status: null, cameras: null, tour: null };
        var connection = 'connecting';
        var lastRefresh = null;
        var failedInARow = 0;
        var unauthorized = false;

        function setConnection(next) {
            if (next === connection) return;
            connection = next;
            env.onConnection(next, lastRefresh);
        }

        function readJson(response) {
            if (response.status === 401) {
                var error = new Error('unauthorized');
                error.unauthorized = true;
                throw error;
            }
            if (!response.ok) throw new Error('HTTP ' + response.status);
            return response.json();
        }

        function fetchAll() {
            return Promise.all([
                env.fetch('/api/status').then(readJson),
                env.fetch('/api/cameras').then(readJson),
                env.fetch('/api/tour/status').then(readJson)
            ]);
        }

        function deliver(key, value, callback) {
            var text = JSON.stringify(value);
            if (last[key] === text) return;
            last[key] = text;
            callback(value);
        }

        function poll() {
            return fetchAll().then(function (results) {
                failedInARow = 0;
                lastRefresh = env.now();
                deliver('status', results[0], env.onStatus);
                deliver('cameras', results[1], env.onCameras);
                deliver('tour', results[2], env.onTour);
                connection = 'connected';
                env.onConnection('connected', lastRefresh);
                return true;
            }, function (error) {
                if (error && error.unauthorized) {
                    if (!unauthorized) {
                        unauthorized = true;
                        loop.stop();
                        env.onUnauthorized();
                    }
                    return true;
                }
                failedInARow++;
                setConnection(failedInARow >= UNREACHABLE_AFTER ? 'unreachable' : 'stale');
                return false;
            });
        }

        var loop = createLoop(env, poll);
        return {
            start: loop.start,
            stop: loop.stop,
            visibilityChanged: loop.visibilityChanged,
            refreshNow: loop.refreshNow,
            getConnection: function () { return connection; },
            getLastRefresh: function () { return lastRefresh; },
            isScheduled: loop.isScheduled
        };
    }

    return { BASE_MS: BASE_MS, MAX_MS: MAX_MS, createLoop: createLoop, createSync: createSync };
}));
