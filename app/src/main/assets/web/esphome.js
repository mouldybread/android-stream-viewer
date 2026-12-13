(function (root, factory) {
    if (typeof module === 'object' && module.exports) {
        module.exports = factory();
    } else {
        root.SVEsphome = factory();
    }
}(typeof self !== 'undefined' ? self : this, function () {
    'use strict';

    // How long a shown key stays on the page, and how long the second press of Regenerate waits.
    var KEY_SHOWN_MS = 60000;
    var ARM_MS = 3000;
    var DEFAULT_PORT = 6053;

    // The switch label for a status from /api/esphome/status.
    function describe(status) {
        if (!status) return { label: 'Checking…', checked: false };
        if (status.enabled && status.running) return { label: 'On', checked: true };
        if (status.enabled) return { label: 'Starting…', checked: true };
        if (status.running) return { label: 'Turning off…', checked: false };
        return { label: 'Off', checked: false };
    }

    // Keeps only the fields the box shows, with the right types.
    function readStatus(body) {
        if (!body || typeof body !== 'object') return null;
        return {
            enabled: body.enabled === true,
            running: body.running === true,
            name: typeof body.name === 'string' ? body.name : '',
            port: typeof body.port === 'number' ? body.port : DEFAULT_PORT,
            clients: typeof body.clients === 'number' ? body.clients : 0
        };
    }

    // The logic behind the Home Assistant (ESPHome) box. It has no DOM: env gives it fetch, the
    // timers, a way to copy text, a report line and render(view). The key is held in one variable,
    // only while it is shown: Hide, the 60 second timer, a hidden tab and a new key all drop it.
    function createController(env) {
        var status = null;
        var key = null;
        var keyTimer = null;
        var armed = false;
        var armTimer = null;
        var busy = false;

        function render() {
            env.render({ status: status, key: key, armed: armed, busy: busy });
        }

        function stopKeyTimer() {
            if (keyTimer !== null) {
                env.clearTimeout(keyTimer);
                keyTimer = null;
            }
        }

        function stopArmTimer() {
            if (armTimer !== null) {
                env.clearTimeout(armTimer);
                armTimer = null;
            }
        }

        function disarm() {
            stopArmTimer();
            armed = false;
        }

        function setKey(text) {
            stopKeyTimer();
            key = text;
            if (text !== null) {
                keyTimer = env.setTimeout(function () {
                    keyTimer = null;
                    key = null;
                    render();
                }, KEY_SHOWN_MS);
            }
            render();
        }

        function request(path, options) {
            return env.fetch(path, options).then(function (response) {
                if (response.status === 401) {
                    var denied = new Error('Signed out');
                    denied.unauthorized = true;
                    throw denied;
                }
                return Promise.resolve().then(function () {
                    return response.json();
                }).catch(function () {
                    return {};
                }).then(function (body) {
                    if (!response.ok) {
                        throw new Error(body && typeof body.message === 'string' ? body.message : 'HTTP ' + response.status);
                    }
                    return body || {};
                });
            });
        }

        function fail(error) {
            if (error && error.unauthorized) {
                env.onUnauthorized();
                return false;
            }
            env.report('✗ ' + (error && error.message ? error.message : 'Request failed'), 'error');
            return false;
        }

        function keyFrom(body) {
            if (typeof body.key !== 'string' || body.key === '') throw new Error('The device sent no key');
            return body.key;
        }

        // Resolves true when the poll worked, false when it did not (the loop then waits longer).
        function refresh() {
            return request('/api/esphome/status').then(function (body) {
                status = readStatus(body);
                render();
                return true;
            }, function (error) {
                if (error && error.unauthorized) {
                    env.onUnauthorized();
                    return true;
                }
                return false;
            });
        }

        function whileBusy(task) {
            busy = true;
            render();
            return task().then(function (ok) {
                busy = false;
                render();
                return refresh().then(function () {
                    return ok;
                });
            });
        }

        function setEnabled(on) {
            if (busy) return Promise.resolve(false);
            return whileBusy(function () {
                return request('/api/esphome/settings', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ enabled: on === true })
                }).then(function () {
                    env.report(on ? '✓ Home Assistant (ESPHome) turned on' : '✓ Home Assistant (ESPHome) turned off', 'success');
                    return true;
                }).catch(fail);
            });
        }

        function showKey() {
            return request('/api/esphome/key').then(function (body) {
                setKey(keyFrom(body));
                return true;
            }).catch(fail);
        }

        function hideKey() {
            setKey(null);
            return Promise.resolve(true);
        }

        function toggleKey() {
            return key !== null ? hideKey() : showKey();
        }

        // Copies without showing the key. The key is not kept after the copy.
        function copyKey() {
            if (busy) return Promise.resolve(false);
            return request('/api/esphome/key').then(function (body) {
                return env.copyText(keyFrom(body)).then(function () {
                    env.report('✓ Key copied', 'success');
                    return true;
                }, function () {
                    env.report('✗ Copy failed. Use Show key instead', 'error');
                    return false;
                });
            }).catch(fail);
        }

        // The first press arms the button, the second press within three seconds makes the new key.
        function regenerate() {
            if (busy) return Promise.resolve(false);
            if (!armed) {
                armed = true;
                stopArmTimer();
                armTimer = env.setTimeout(function () {
                    armTimer = null;
                    armed = false;
                    render();
                }, ARM_MS);
                env.report('⚠️ Press the button again to make a new key. Home Assistant is disconnected until it has the new key', 'warn');
                render();
                return Promise.resolve(false);
            }
            disarm();
            return whileBusy(function () {
                return request('/api/esphome/regenerate-key', { method: 'POST' }).then(function (body) {
                    var fresh = keyFrom(body);
                    var count = typeof body.disconnected === 'number' ? body.disconnected : 0;
                    setKey(fresh);
                    env.report('✓ New key made. ' + count + (count === 1 ? ' client was' : ' clients were') +
                        ' disconnected. Give Home Assistant the new key', 'success');
                    return true;
                }).catch(fail);
            });
        }

        // For a hidden tab: nothing secret stays on the page.
        function clearSecrets() {
            var changed = key !== null || armed;
            stopKeyTimer();
            key = null;
            disarm();
            if (changed) render();
        }

        return {
            refresh: refresh,
            setEnabled: setEnabled,
            showKey: showKey,
            hideKey: hideKey,
            toggleKey: toggleKey,
            copyKey: copyKey,
            regenerate: regenerate,
            clearSecrets: clearSecrets,
            hasKey: function () { return key !== null; },
            render: render
        };
    }

    // The page: finds the elements, draws a view and passes the clicks to the controller.
    function wire(win) {
        var doc = win.document;
        var SV = win.SV;
        var SVSync = win.SVSync;

        function byId(id) {
            return doc.getElementById(id);
        }

        function setHidden(node, hidden) {
            node.classList.toggle('hidden', hidden);
        }

        function report(message, kind) {
            var node = byId('status-message');
            node.textContent = message;
            node.className = 'message' + (kind ? ' ' + kind : '');
        }

        function copyText(text) {
            if (win.navigator.clipboard && win.navigator.clipboard.writeText) {
                return win.navigator.clipboard.writeText(text);
            }
            return new Promise(function (resolve, reject) {
                var area = doc.createElement('textarea');
                area.value = text;
                area.className = 'offscreen';
                doc.body.appendChild(area);
                area.select();
                var done = false;
                try {
                    done = doc.execCommand('copy');
                } finally {
                    area.value = '';
                    doc.body.removeChild(area);
                }
                if (done) resolve(); else reject(new Error('Copy command failed'));
            });
        }

        function render(view) {
            var info = describe(view.status);
            var toggle = byId('esphome-toggle');
            if (!view.busy) toggle.checked = info.checked;
            toggle.disabled = view.busy;
            byId('esphome-state').textContent = info.label;
            var shown = view.status;
            byId('esphome-name').textContent = shown && shown.name ? shown.name : '—';
            byId('esphome-port').textContent = shown ? String(shown.port) : '—';
            byId('esphome-clients').textContent = shown ? String(shown.clients) : '—';

            var input = byId('esphome-key');
            input.value = view.key === null ? '' : view.key;
            setHidden(input, view.key === null);

            var show = byId('esphome-show');
            SV.setButton(doc, show, view.key === null ? 'eye' : 'eye-off', view.key === null ? 'Show key' : 'Hide key');
            show.disabled = view.busy;
            byId('esphome-copy').disabled = view.busy;
            var regenerate = byId('esphome-regenerate');
            regenerate.textContent = view.armed ? 'Press again to confirm' : 'Regenerate key';
            regenerate.classList.toggle('armed', view.armed);
            regenerate.disabled = view.busy;
        }

        var controller = createController({
            fetch: function (path, options) { return win.fetch(path, options); },
            render: render,
            report: report,
            copyText: copyText,
            setTimeout: function (fn, ms) { return win.setTimeout(fn, ms); },
            clearTimeout: function (id) { win.clearTimeout(id); },
            onUnauthorized: function () { win.location.href = '/login.html'; }
        });

        byId('esphome-toggle').addEventListener('change', function (event) {
            controller.setEnabled(event.target.checked);
        });
        byId('esphome-show').addEventListener('click', function () { controller.toggleKey(); });
        byId('esphome-copy').addEventListener('click', function () { controller.copyKey(); });
        byId('esphome-regenerate').addEventListener('click', function () { controller.regenerate(); });

        var loop = SVSync.createLoop({
            isVisible: function () { return !doc.hidden; },
            setTimeout: function (fn, ms) { return win.setTimeout(fn, ms); },
            clearTimeout: function (id) { win.clearTimeout(id); }
        }, controller.refresh);

        doc.addEventListener('visibilitychange', function () {
            if (doc.hidden) controller.clearSecrets();
            loop.visibilityChanged();
        });
        win.addEventListener('pagehide', function () { controller.clearSecrets(); });

        controller.render();
        loop.start();
    }

    if (typeof document !== 'undefined' && typeof window !== 'undefined' && document.getElementById('esphome-section')) {
        wire(window);
    }

    return {
        KEY_SHOWN_MS: KEY_SHOWN_MS,
        ARM_MS: ARM_MS,
        describe: describe,
        readStatus: readStatus,
        createController: createController
    };
}));
