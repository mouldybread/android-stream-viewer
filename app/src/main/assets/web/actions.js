(function (root, factory) {
    var util = typeof require === 'function' && typeof module === 'object' ? require('./util.js') : root.SV;
    var api = factory(util);
    if (typeof module === 'object' && module.exports) {
        module.exports = api;
    } else {
        root.SVActions = api;
    }
}(typeof self !== 'undefined' ? self : this, function (SV) {
    'use strict';

    // A new stream name, and a source go2rtc may open. These mirror the device's own checks, so a
    // typing mistake is caught before anything is sent. Neither message repeats the source: it can
    // carry the camera's password.
    var NEW_STREAM_NAME_RE = /^[A-Za-z0-9_.-]{1,64}$/;
    var SOURCE_RE = /^(rtsp|rtsps|rtmp|http|https):\/\/\S+$/i;
    var MAX_SOURCE = 2048;

    // The protocol of a new camera when none is chosen. Only an explicit MSE choice gives MSE.
    var DEFAULT_PROTOCOL = 'webrtc';

    function protocolFor(chosen) {
        return chosen === 'mse' ? 'mse' : DEFAULT_PROTOCOL;
    }

    // Everything the page does to the device. Each action ends with exactly one call to
    // env.report(message, kind), so the status bar shows one message per action, and none of
    // them opens a dialog. A whole-list save always starts from a fresh copy of the device's
    // list, so a change made elsewhere (a Home Assistant toggle, another browser) is not lost.
    function createActions(env) {
        function postJson(path, body) {
            return env.fetch(path, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(body)
            });
        }

        async function failure(response, fallback) {
            var text = '';
            try {
                text = await response.text();
            } catch (e) {
                text = '';
            }
            return new Error(SV.parseErrorMessage(text, fallback));
        }

        async function freshCameras() {
            var response = await env.fetch('/api/cameras');
            if (!response.ok) throw await failure(response, 'Could not load the camera list');
            var list = await response.json();
            return Array.isArray(list) ? list : [];
        }

        // Fetch, change, save. The mutator gets a copy and returns the new list, or null to stop.
        async function saveWhole(mutator) {
            var fresh = SV.sortCameras(await freshCameras());
            var next = mutator(fresh.map(function (c) { return Object.assign({}, c); }));
            if (next === null) return null;
            var response = await postJson('/api/cameras', next);
            if (!response.ok) throw await failure(response, 'Save failed');
            env.setCameras(next);
            return next;
        }

        function nameOf(list, id) {
            var found = list.find(function (c) { return c.id === id; });
            return found ? found.name : id;
        }

        // Saving a protocol does not change what the screen shows. When this camera is the one on
        // screen (and no tour is running), play it again with the new protocol. This is best effort:
        // the protocol is already saved, so any problem here leaves it saved and the stream as it was.
        async function restartIfShowing(streamName, protocol) {
            var url = env.getServerUrl ? env.getServerUrl() : '';
            if (!url || !streamName) return false;
            try {
                var statusResponse = await env.fetch('/api/status');
                if (!statusResponse.ok) return false;
                var status = await statusResponse.json();
                if (!status || !status.playing || status.tourActive) return false;
                if (status.streamName !== streamName || status.protocol === protocol) return false;
                var played = await postJson('/api/config', {
                    go2rtcUrl: url,
                    streamName: streamName,
                    protocol: protocol
                });
                return !!played.ok;
            } catch (error) {
                if (error && error.unauthorized) throw error;
                return false;
            }
        }

        // Runs one action: a thrown error becomes the single message, a sign-out is silent.
        async function run(task) {
            try {
                return await task();
            } catch (error) {
                if (error && error.unauthorized) return { ok: false };
                env.report('\u2717 ' + (error && error.message ? error.message : 'Failed'), 'error');
                return { ok: false };
            }
        }

        function requireId(id) {
            if (!SV.isValidCameraId(id)) throw new Error('Not a valid camera');
        }

        return {
            toggleCamera: function (id) {
                return run(async function () {
                    requireId(id);
                    var response = await env.fetch('/api/camera/' + encodeURIComponent(id) + '/toggle', { method: 'POST' });
                    if (!response.ok) throw await failure(response, 'Toggle failed');
                    var result = await response.json();
                    var enabled = !!result.enabled;
                    var current = env.getCameras();
                    env.setCameras(current.map(function (c) {
                        return c.id === id ? Object.assign({}, c, { enabled: enabled }) : c;
                    }));
                    env.report((enabled ? '\u2713 Enabled: ' : '\u23F8\uFE0F Disabled: ') + (result.cameraName || nameOf(current, id)), 'success');
                    return { ok: true, enabled: enabled };
                });
            },

            moveCamera: function (id, direction) {
                return run(async function () {
                    requireId(id);
                    var name = id;
                    var moved = false;
                    await saveWhole(function (list) {
                        name = nameOf(list, id);
                        var next = SV.moveCamera(list, id, direction);
                        moved = next !== null;
                        return next;
                    });
                    if (!moved) {
                        env.report('\u26A0\uFE0F ' + name + ' is already ' + (direction < 0 ? 'first' : 'last'), 'warn');
                        return { ok: false };
                    }
                    env.report('\u2713 Moved ' + (direction < 0 ? 'up: ' : 'down: ') + name, 'success');
                    return { ok: true };
                });
            },

            reorder: function (draggedId, droppedId) {
                return run(async function () {
                    var changed = false;
                    await saveWhole(function (list) {
                        var from = list.findIndex(function (c) { return c.id === draggedId; });
                        var to = list.findIndex(function (c) { return c.id === droppedId; });
                        if (from < 0 || to < 0 || from === to) return null;
                        var removed = list.splice(from, 1)[0];
                        list.splice(to, 0, removed);
                        changed = true;
                        return list.map(function (c, i) { return Object.assign({}, c, { order: i }); });
                    });
                    if (!changed) {
                        env.report('\u26A0\uFE0F Nothing to move', 'warn');
                        return { ok: false };
                    }
                    env.report('\u2713 Order updated', 'success');
                    return { ok: true };
                });
            },

            setProtocol: function (id, protocol) {
                return run(async function () {
                    requireId(id);
                    var name = id;
                    var streamName = null;
                    var changed = false;
                    await saveWhole(function (list) {
                        name = nameOf(list, id);
                        var found = list.find(function (c) { return c.id === id; });
                        if (found) {
                            streamName = found.streamName;
                            changed = found.protocol !== protocol;
                        }
                        return list.map(function (c) { return c.id === id ? Object.assign({}, c, { protocol: protocol }) : c; });
                    });
                    var restarted = changed && await restartIfShowing(streamName, protocol);
                    env.report('\u2713 ' + name + ': ' + String(protocol).toUpperCase() + (restarted ? ' (restarted)' : ''), 'success');
                    return { ok: true, restarted: restarted };
                });
            },

            deleteCamera: function (id) {
                return run(async function () {
                    requireId(id);
                    var name = id;
                    await saveWhole(function (list) {
                        name = nameOf(list, id);
                        return list.filter(function (c) { return c.id !== id; })
                            .map(function (c, i) { return Object.assign({}, c, { order: i }); });
                    });
                    env.report('\u2713 Deleted: ' + name, 'success');
                    return { ok: true };
                });
            },

            clearAll: function () {
                return run(async function () {
                    await saveWhole(function () { return []; });
                    env.report('\u2713 All cameras removed', 'success');
                    return { ok: true };
                });
            },

            // Returns {ok:false, duplicate:true} when the stream is already saved and
            // options.allowDuplicate is not set, so the page can ask for a second press.
            addCamera: function (fields, options) {
                return run(async function () {
                    var problem = SV.validateCameraFields(fields.name, fields.streamName);
                    if (problem) throw new Error(problem);
                    var duplicate = false;
                    var added = false;
                    await saveWhole(function (list) {
                        if (!(options && options.allowDuplicate) &&
                            list.some(function (c) { return c.streamName === fields.streamName; })) {
                            duplicate = true;
                            return null;
                        }
                        list.push({
                            id: env.newId(),
                            name: fields.name,
                            streamName: fields.streamName,
                            enabled: true,
                            protocol: protocolFor(fields.protocol),
                            order: list.length
                        });
                        added = true;
                        return list;
                    });
                    if (duplicate) {
                        env.report('\u26A0\uFE0F A camera with this stream exists. Press again to add it anyway', 'warn');
                        return { ok: false, duplicate: true };
                    }
                    if (added) env.report('\u2713 Added: ' + fields.name, 'success');
                    return { ok: added };
                });
            },

            // Creates a stream on go2rtc from a source URL, through the device, and adds the camera.
            // fields: {name, streamName, source, protocol}. The source can carry the camera's
            // password: it goes to the device and nowhere else, and no message repeats it.
            addStream: function (fields) {
                return run(async function () {
                    var problem = SV.validateCameraFields(fields.name, fields.streamName);
                    if (problem) throw new Error(problem);
                    if (!NEW_STREAM_NAME_RE.test(fields.streamName)) {
                        throw new Error('A new stream name may only use letters, digits, _, - and . (up to 64)');
                    }
                    var source = typeof fields.source === 'string' ? fields.source.trim() : '';
                    if (!source) throw new Error('Enter the source URL');
                    if (source.length > MAX_SOURCE || !SOURCE_RE.test(source)) {
                        throw new Error('The source must start with rtsp://, rtsps://, rtmp://, http:// or https:// and have no spaces');
                    }
                    var response = await postJson('/api/add-stream', {
                        name: fields.name,
                        streamName: fields.streamName,
                        source: source,
                        protocol: protocolFor(fields.protocol)
                    });
                    if (!response.ok) throw await failure(response, 'Could not create the stream');
                    try {
                        env.setCameras(await freshCameras());
                    } catch (error) {
                        if (error && error.unauthorized) throw error;
                        // The stream and camera exist on the device; the list refreshes on the next poll.
                    }
                    env.report('\u2713 Stream created and added: ' + fields.name, 'success');
                    return { ok: true };
                });
            },

            discover: function (url) {
                return run(async function () {
                    if (!url) throw new Error('Enter the go2rtc server URL first');
                    var response = await postJson('/api/discover', { serverUrl: url });
                    if (!response.ok) throw await failure(response, 'Discovery failed');
                    var streams = await response.json();
                    var names = Object.keys(streams || {});
                    if (names.length === 0) {
                        env.report('\u26A0\uFE0F No streams found', 'warn');
                        return { ok: true, found: 0, added: 0 };
                    }
                    var added = 0;
                    await saveWhole(function (list) {
                        names.forEach(function (streamName) {
                            if (!list.some(function (c) { return c.streamName === streamName; })) {
                                list.push({
                                    id: env.newId(),
                                    name: streamName,
                                    streamName: streamName,
                                    enabled: true,
                                    protocol: DEFAULT_PROTOCOL,
                                    order: list.length
                                });
                                added++;
                            }
                        });
                        return list;
                    });
                    env.report('\u2713 Found ' + names.length + ' streams, added ' + added + ' new', 'success');
                    return { ok: true, found: names.length, added: added };
                });
            },

            testCamera: function (id, serverUrl) {
                return run(async function () {
                    requireId(id);
                    if (!serverUrl) throw new Error('Enter the go2rtc server URL first');
                    var camera = env.getCameras().find(function (c) { return c.id === id; });
                    if (!camera) throw new Error('That camera is not in the list any more');
                    var response = await postJson('/api/config', {
                        go2rtcUrl: serverUrl,
                        streamName: camera.streamName,
                        protocol: camera.protocol
                    });
                    if (!response.ok) throw await failure(response, 'Test failed');
                    env.report('\u25B6\uFE0F Showing: ' + camera.name, 'success');
                    return { ok: true };
                });
            },

            startTour: function (duration) {
                return run(async function () {
                    if (!(duration >= 5 && duration <= 600)) throw new Error('Duration must be 5-600 seconds');
                    var enabled = env.getCameras().filter(function (c) { return c.enabled; });
                    if (enabled.length === 0) throw new Error('No enabled cameras');
                    var response = await postJson('/api/tour/start', { duration: duration });
                    if (!response.ok) throw await failure(response, 'Tour start failed');
                    env.report('\u25B6\uFE0F Tour: ' + enabled.length + ' cameras, ' + duration + ' s each', 'success');
                    return { ok: true };
                });
            },

            stopTour: function () {
                return run(async function () {
                    var response = await env.fetch('/api/tour/stop', { method: 'POST' });
                    if (!response.ok) throw await failure(response, 'Stop failed');
                    env.report('\u23F9\uFE0F Tour stopped', 'success');
                    return { ok: true };
                });
            },

            setBurnIn: function (enabled) {
                return run(async function () {
                    var response = await postJson('/api/burn-in/toggle', { enabled: !!enabled });
                    if (!response.ok) throw await failure(response, 'Could not change burn-in protection');
                    var result = await response.json();
                    env.report('\uD83D\uDEE1\uFE0F Burn-in protection ' + (result.enabled ? 'on' : 'off'), 'success');
                    return { ok: true, enabled: !!result.enabled };
                });
            },

            // settings: {player?: 'webview'|'media3', lowPower?: boolean}
            saveSettings: function (settings) {
                return run(async function () {
                    var response = await postJson('/api/settings', settings);
                    if (!response.ok) throw await failure(response, 'Could not save the settings');
                    var result = await response.json();
                    env.report('\u2713 Saved. Applies to the next camera that starts', 'success');
                    return { ok: true, settings: result };
                });
            }
        };
    }

    return { createActions: createActions };
}));
