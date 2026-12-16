(function () {
    'use strict';

    var SV = window.SV;
    var cameras = [];
    var renderedKey = null;
    var serverUrl = '';
    var statusSeen = false;
    var webrtcSupported = !!(window.RTCPeerConnection || window.webkitRTCPeerConnection || window.mozRTCPeerConnection);
    var armedDeleteId = null;
    var deleteTimer = null;
    var clearArmed = false;
    var clearTimer = null;
    var urlArmed = false;
    var urlTimer = null;
    var allowDuplicate = false;
    var savingCamera = false;
    var modalOpener = null;
    var loggedOut = false;
    var dragState = null;
    var playingStream = null;
    var lastTour = null;

    var logsVisible = false;
    var logsPaused = false;
    var autoScrollLogs = true;
    var savedLogHashes = new Set();
    var lastLogContent = '';
    var logBatchBuffer = [];
    var saveLogTimeout = null;

    function byId(id) {
        return document.getElementById(id);
    }

    function setHidden(node, hidden) {
        node.classList.toggle('hidden', hidden);
    }

    // A button's icon and label. The icon is a solid shape in the button's own text colour.
    function setButton(button, icon, label) {
        SV.setButton(document, button, icon, label);
    }

    function goLogin() {
        if (loggedOut) return;
        loggedOut = true;
        window.location.href = '/login.html';
    }

    // Every call goes through here so an expired session sends the user to the sign-in page.
    function api(path, options) {
        return fetch(path, options).then(function (response) {
            if (response.status === 401) {
                goLogin();
                var error = new Error('Signed out');
                error.unauthorized = true;
                throw error;
            }
            return response;
        });
    }

    // ---- The status bar: one place for the connection and for the result of the last action ----

    function report(message, kind) {
        var node = byId('status-message');
        node.textContent = message;
        node.className = 'message' + (kind ? ' ' + kind : '');
    }

    function renderConnection(state, lastRefresh) {
        var labels = {
            connecting: 'Connecting\u2026',
            connected: '\u25CF Connected',
            stale: '\u25CF Stale: the device did not answer',
            unreachable: '\u25CF Device unreachable'
        };
        var node = byId('connection-state');
        node.textContent = labels[state] || labels.connecting;
        node.className = 'conn conn-' + state;
        byId('last-refresh').textContent = lastRefresh ? 'Updated ' + SV.formatTime(new Date(lastRefresh)) : '';
    }

    // ---- Data from the device ----

    var actions = SVActions.createActions({
        fetch: api,
        getCameras: function () { return cameras; },
        setCameras: function (list) { renderCameras(list); },
        getServerUrl: function () { return serverUrl || byId('server-url').value.trim(); },
        report: report,
        newId: function () { return SV.newCameraId(window.crypto); }
    });

    var sync = SVSync.createSync({
        fetch: api,
        now: function () { return Date.now(); },
        isVisible: function () { return !document.hidden; },
        setTimeout: function (fn, ms) { return window.setTimeout(fn, ms); },
        clearTimeout: function (id) { window.clearTimeout(id); },
        onStatus: renderStatus,
        onCameras: renderCameras,
        onTour: renderTour,
        onConnection: renderConnection,
        onUnauthorized: goLogin
    });

    // Play and pause are one button that swaps its action, so focus treats them as the same control.
    function focusAction(action) {
        return action === 'pause' ? 'test' : action;
    }

    function focusKeyOf(node) {
        if (!node || !node.closest || !node.closest('#camera-list')) return null;
        return [focusAction(node.getAttribute('data-action')), node.getAttribute('data-id'), node.getAttribute('data-protocol')];
    }

    function restoreFocus(key) {
        if (!key) return;
        var buttons = byId('camera-list').querySelectorAll('[data-action]');
        for (var i = 0; i < buttons.length; i++) {
            var b = buttons[i];
            if (focusAction(b.getAttribute('data-action')) === key[0] && b.getAttribute('data-id') === key[1] &&
                b.getAttribute('data-protocol') === key[2]) {
                b.focus();
                return;
            }
        }
    }

    function applyArmedDelete() {
        if (!armedDeleteId) return;
        var buttons = byId('camera-list').querySelectorAll('[data-action="delete"]');
        for (var i = 0; i < buttons.length; i++) {
            if (buttons[i].getAttribute('data-id') === armedDeleteId) {
                setButton(buttons[i], 'warning', 'Delete?');
                buttons[i].classList.add('armed');
            }
        }
    }

    // Redraws only when the list changed, so a focused button or an open field is left alone.
    function renderCameras(list) {
        // A redraw would replace the row being held. The next update draws the list instead.
        if (dragState) {
            renderedKey = null;
            return;
        }
        var key = SV.cameraKey(list);
        cameras = SV.sortCameras(list);
        byId('camera-count').textContent = String(cameras.length);
        if (key === renderedKey) return;
        renderedKey = key;

        var focusKey = focusKeyOf(document.activeElement);
        var listNode = byId('camera-list');
        while (listNode.firstChild) {
            listNode.removeChild(listNode.firstChild);
        }
        if (cameras.length === 0) {
            listNode.appendChild(SV.buildEmptyState(document));
            return;
        }
        cameras.forEach(function (cam) {
            var playing = playingStream !== null && cam.streamName === playingStream;
            listNode.appendChild(SV.buildCameraItem(document, cam, webrtcSupported, playing));
        });
        applyArmedDelete();
        restoreFocus(focusKey);
    }

    function showUrlLocked(url) {
        var input = byId('server-url');
        input.value = url;
        input.disabled = true;
        setHidden(byId('removeGo2rtcUrlBtn'), false);
    }

    function syncGo2rtcUrl(status) {
        if (status.go2rtcUrl) {
            localStorage.setItem('go2rtcServerUrl', status.go2rtcUrl);
            serverUrl = status.go2rtcUrl;
            showUrlLocked(status.go2rtcUrl);
            return;
        }
        var saved = localStorage.getItem('go2rtcServerUrl');
        if (saved && !statusSeen) {
            serverUrl = saved;
            showUrlLocked(saved);
            api('/api/save-server-url', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ url: saved })
            }).catch(function (err) { console.error('Failed to sync the server URL to the device', err); });
        } else if (!saved) {
            byId('server-url').disabled = false;
            setHidden(byId('removeGo2rtcUrlBtn'), true);
        }
    }

    // One tile per number: a small label over the value. The tiles share a <dl>, one <div> each.
    function renderMetrics(playback) {
        var list = byId('metrics');
        while (list.firstChild) {
            list.removeChild(list.firstChild);
        }
        SV.formatPlayback(playback).forEach(function (row) {
            var tile = document.createElement('div');
            tile.className = 'metric';
            var term = document.createElement('dt');
            term.textContent = row.label;
            var value = document.createElement('dd');
            value.textContent = row.value;
            tile.appendChild(term);
            tile.appendChild(value);
            list.appendChild(tile);
        });
    }

    // The stream that is on the screen and playing, or null.
    function shownStream(status) {
        return status.playing && status.displayAttached !== false && status.streamName ? status.streamName : null;
    }

    function renderStatus(status) {
        syncGo2rtcUrl(status);
        statusSeen = true;

        var shown = shownStream(status);
        if (shown !== playingStream) {
            playingStream = shown;
            renderedKey = null;
            renderCameras(cameras);
        }

        var now = byId('now-playing');
        if (status.displayAttached === false) {
            now.textContent = 'Screen not open on the device';
        } else if (status.playing && status.streamName) {
            now.textContent = status.streamName + ' (' + (status.protocol || '?') + ')';
        } else {
            now.textContent = 'Nothing playing';
        }

        // Do not change a control the user is working with.
        var select = byId('player-select');
        if (document.activeElement !== select && typeof status.player === 'string') select.value = status.player;
        var lowPower = byId('low-power-toggle');
        if (document.activeElement !== lowPower && typeof status.lowPower === 'boolean') lowPower.checked = status.lowPower;
        var tourInterval = byId('tour-duration');
        if (document.activeElement !== tourInterval && typeof status.tourInterval === 'number') tourInterval.value = status.tourInterval;

        var inUse = status.playback && status.playback.player;
        byId('player-note').textContent = inUse && status.player && inUse !== status.player
            ? 'In use now: ' + inUse + ' (the saved player failed for this camera)'
            : '';
        renderMetrics(status.playback);
        setHidden(byId('metrics'), shown === null);
    }

    // The tour has no status bar item of its own. Starting a tour leaves the message
    // "Tour: 8 cameras, 60 s each" in the status bar; while the tour runs, this adds
    // ", playing HALL2" to it and follows the tour from camera to camera.
    var TOUR_MESSAGE_START = '\u25B6\uFE0F Tour: ';
    var TOUR_PLAYING = ', playing ';

    function showTourPlaying(tour) {
        var node = byId('status-message');
        var text = node.textContent;
        if (!tour || !tour.active || text.indexOf(TOUR_MESSAGE_START) !== 0) return;
        var at = text.indexOf(TOUR_PLAYING);
        var base = at < 0 ? text : text.substring(0, at);
        node.textContent = tour.currentStream ? base + TOUR_PLAYING + tour.currentStream : base;
    }

    // One button starts and stops the tour: green "Start Tour" while no tour runs, red "Stop Tour" while one does.
    function updateTourButton(tour) {
        var button = byId('tour-toggle-btn');
        var running = !!(tour && tour.active);
        setButton(button, running ? 'stop' : 'play', running ? 'Stop Tour' : 'Start Tour');
        button.classList.toggle('danger', running);
        button.classList.toggle('success', !running);
    }

    function renderTour(tour) {
        lastTour = tour;
        updateTourButton(tour);
        showTourPlaying(tour);
    }

    // ---- Camera list ----

    // Reordering: drag the handle at the left of a row with a mouse, a finger or a pen, or press
    // the Up or Down arrow key while the handle has focus. The drop line shows where the camera
    // lands: below the row it is dropped on when moving down, above it when moving up.

    var DRAG_EDGE_PX = 100;
    var DRAG_SCROLL_PX = 16;

    function rowAt(x, y) {
        var node = document.elementFromPoint(x, y);
        return node && node.closest ? node.closest('.camera-item') : null;
    }

    function clearDropMarks() {
        var marked = byId('camera-list').querySelectorAll('.drop-before, .drop-after');
        for (var i = 0; i < marked.length; i++) {
            marked[i].classList.remove('drop-before', 'drop-after');
        }
    }

    function indexOfCamera(id) {
        return cameras.findIndex(function (c) { return c.id === id; });
    }

    function startDrag(event) {
        var handle = event.target && event.target.closest ? event.target.closest('.drag-handle') : null;
        if (!handle || dragState || event.button > 0) return;
        var row = handle.closest('.camera-item');
        if (!row) return;
        event.preventDefault();
        try {
            handle.setPointerCapture(event.pointerId);
        } catch (e) {
            // Without capture the drag still works while the pointer stays over the list.
        }
        dragState = { id: row.getAttribute('data-id'), row: row, pointerId: event.pointerId, targetId: null };
        row.classList.add('dragging');
    }

    function moveDrag(event) {
        if (!dragState || event.pointerId !== dragState.pointerId) return;
        if (event.clientY < DRAG_EDGE_PX) {
            window.scrollBy(0, -DRAG_SCROLL_PX);
        } else if (event.clientY > window.innerHeight - DRAG_EDGE_PX) {
            window.scrollBy(0, DRAG_SCROLL_PX);
        }
        clearDropMarks();
        dragState.targetId = null;
        var row = rowAt(event.clientX, event.clientY);
        if (!row || row === dragState.row) return;
        var targetId = row.getAttribute('data-id');
        var below = indexOfCamera(targetId) > indexOfCamera(dragState.id);
        row.classList.add(below ? 'drop-after' : 'drop-before');
        dragState.targetId = targetId;
    }

    function finishDrag(event, drop) {
        if (!dragState || event.pointerId !== dragState.pointerId) return;
        var finished = dragState;
        finished.row.classList.remove('dragging');
        clearDropMarks();
        dragState = null;
        if (drop && finished.targetId) actions.reorder(finished.id, finished.targetId);
    }

    function handleKey(event) {
        var handle = event.target && event.target.closest ? event.target.closest('.drag-handle') : null;
        if (!handle) return;
        var direction = event.key === 'ArrowUp' ? -1 : (event.key === 'ArrowDown' ? 1 : 0);
        if (!direction) return;
        event.preventDefault();
        actions.moveCamera(handle.getAttribute('data-id'), direction);
    }

    function disarmDelete() {
        armedDeleteId = null;
        clearTimeout(deleteTimer);
        renderedKey = null;
        renderCameras(cameras);
    }

    // The first press arms the button, the second press within three seconds deletes.
    function deleteCamera(id) {
        if (armedDeleteId !== id) {
            armedDeleteId = id;
            clearTimeout(deleteTimer);
            deleteTimer = setTimeout(disarmDelete, 3000);
            applyArmedDelete();
            report('\u26A0\uFE0F Press Delete? again to remove this camera', 'warn');
            return;
        }
        clearTimeout(deleteTimer);
        armedDeleteId = null;
        actions.deleteCamera(id);
    }

    // Pause stops what the screen shows (and a running tour). The button is a play button again at once.
    async function pauseCamera(id) {
        var camera = cameras.find(function (c) { return c.id === id; });
        try {
            var response = await api('/api/stop', { method: 'POST' });
            if (!response.ok) throw new Error('Pause failed');
            playingStream = null;
            renderedKey = null;
            renderCameras(cameras);
            report('\u23F8\uFE0F Paused: ' + (camera ? camera.name : 'camera'), 'success');
        } catch (error) {
            if (!error.unauthorized) report('\u2717 ' + error.message, 'error');
        }
    }

    function disarmClearAll() {
        clearArmed = false;
        var button = byId('clear-all-btn');
        setButton(button, 'trash', 'Clear All');
        button.classList.remove('armed');
    }

    function clearAllCameras() {
        if (!clearArmed) {
            clearArmed = true;
            var button = byId('clear-all-btn');
            setButton(button, 'warning', 'Press Again');
            button.classList.add('armed');
            clearTimer = setTimeout(disarmClearAll, 3000);
            report('\u26A0\uFE0F Press the button again to remove every camera', 'warn');
            return;
        }
        clearTimeout(clearTimer);
        disarmClearAll();
        actions.clearAll();
    }

    function disarmRemoveUrl() {
        urlArmed = false;
        clearTimeout(urlTimer);
        var button = byId('removeGo2rtcUrlBtn');
        setButton(button, 'trash', '');
        button.classList.remove('armed');
    }

    // The first press arms the trash button, the second press within three seconds removes the URL.
    function removeGo2rtcUrl() {
        if (!urlArmed) {
            urlArmed = true;
            var button = byId('removeGo2rtcUrlBtn');
            setButton(button, 'warning', '');
            button.classList.add('armed');
            clearTimeout(urlTimer);
            urlTimer = setTimeout(disarmRemoveUrl, 3000);
            report('\u26A0\uFE0F Press the trash button again to remove the go2rtc server URL', 'warn');
            return;
        }
        disarmRemoveUrl();
        localStorage.removeItem('go2rtcServerUrl');
        serverUrl = '';
        var input = byId('server-url');
        input.value = '';
        input.disabled = false;
        setHidden(byId('removeGo2rtcUrlBtn'), true);
        report('\u2713 go2rtc server URL removed from this browser', 'success');
    }

    async function discoverCameras() {
        var url = byId('server-url').value.trim();
        var line = byId('discover-status');
        line.textContent = url ? '\uD83D\uDD0D Discovering\u2026' : '';
        var result = await actions.discover(url);
        if (result.ok && result.found > 0) {
            localStorage.setItem('go2rtcServerUrl', url);
            serverUrl = url;
            showUrlLocked(url);
            line.textContent = '\u2713 Found ' + result.found + ' streams, added ' + result.added + ' new';
        } else if (result.ok) {
            line.textContent = '\u26A0\uFE0F No streams found';
        } else {
            line.textContent = '';
        }
    }

    async function testCamera(id) {
        var url = serverUrl || byId('server-url').value.trim();
        await actions.testCamera(id, url);
    }

    // ---- Add camera ----

    function resetAddButton() {
        allowDuplicate = false;
        setButton(byId('save-camera-btn'), 'save', 'Save');
    }

    function showAddCamera() {
        modalOpener = document.activeElement;
        byId('add-camera-modal').classList.add('open');
        byId('new-camera-name').focus();
    }

    // Closing the dialog clears every field. The source URL can carry the camera's password, so
    // it is never kept after the dialog closes.
    function hideAddCamera() {
        byId('add-camera-modal').classList.remove('open');
        byId('new-camera-name').value = '';
        byId('new-camera-stream').value = '';
        byId('new-camera-source').value = '';
        byId('new-camera-protocol').value = 'webrtc';
        resetAddButton();
        if (modalOpener && modalOpener.focus) modalOpener.focus();
    }

    // With a source URL the device creates the stream on go2rtc first; without one this adds a
    // camera for a stream go2rtc already has. A second press while a request runs is ignored.
    async function saveNewCamera() {
        if (savingCamera) return;
        savingCamera = true;
        try {
            var fields = {
                name: byId('new-camera-name').value.trim(),
                streamName: byId('new-camera-stream').value.trim(),
                protocol: byId('new-camera-protocol').value
            };
            var source = byId('new-camera-source').value.trim();
            var result;
            if (source) {
                fields.source = source;
                result = await actions.addStream(fields);
            } else {
                result = await actions.addCamera(fields, { allowDuplicate: allowDuplicate });
            }
            if (result.ok) {
                hideAddCamera();
            } else if (result.duplicate) {
                allowDuplicate = true;
                setButton(byId('save-camera-btn'), 'plus', 'Add anyway');
            }
        } finally {
            savingCamera = false;
        }
    }

    // ---- Tour and settings ----

    // After a successful start the status message is the tour message; add the camera that is
    // playing from the last tour state, then ask for a fresh state so the name is never missing.
    async function startTour() {
        var result = await actions.startTour(parseInt(byId('tour-duration').value, 10));
        if (result && result.ok) {
            showTourPlaying(lastTour);
            sync.refreshNow();
        }
    }

    // The button follows the tour state the device reports, so it is never changed on a guess.
    async function toggleTour() {
        if (lastTour && lastTour.active) {
            var stopped = await actions.stopTour();
            if (stopped && stopped.ok) sync.refreshNow();
            return;
        }
        await startTour();
    }

    // Burn-in protection shows in the status bar: a green dot when it is on, a red dot when it is off.
    function updateBurnInStatus(enabled) {
        var node = byId('burn-in-state');
        node.textContent = enabled
            ? '\uD83D\uDFE2 Burn-in protection on'
            : '\uD83D\uDD34 Burn-in protection off';
        node.title = enabled ? 'The screen blanks for 1 minute every 2 hours' : 'The screen is not blanked';
        setHidden(node, false);
    }

    async function loadBurnInStatus() {
        try {
            var response = await api('/api/burn-in/status');
            if (!response.ok) throw new Error('Failed to load burn-in status');
            var status = await response.json();
            byId('burn-in-toggle').checked = status.enabled;
            updateBurnInStatus(status.enabled);
        } catch (error) {
            console.error('Error loading burn-in status:', error);
        }
    }

    async function toggleBurnIn() {
        var toggle = byId('burn-in-toggle');
        var wanted = toggle.checked;
        var result = await actions.setBurnIn(wanted);
        if (result.ok) {
            updateBurnInStatus(result.enabled);
        } else {
            toggle.checked = !wanted;
        }
    }

    function saveSettings(partial) {
        actions.saveSettings(partial);
    }

    // The tour interval is saved on the device when the field changes, so the page, the API and
    // Home Assistant all use the same value.
    function saveTourInterval() {
        var seconds = parseInt(byId('tour-duration').value, 10);
        if (!(seconds >= 5 && seconds <= 3600)) {
            report('\u2717 The tour interval must be a whole number from 5 to 3600 seconds', 'error');
            return;
        }
        api('/api/settings', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ tourInterval: seconds })
        }).then(function (response) {
            if (!response.ok) throw new Error('Saving the tour interval failed');
            report('\u2713 Tour interval saved: ' + seconds + ' s', 'success');
        }).catch(function (error) {
            if (!error.unauthorized) report('\u2717 ' + error.message, 'error');
        });
    }

    byId('tour-duration').addEventListener('change', saveTourInterval);

    // ---- Logs: polled only while shown, not paused and the tab is visible ----

    function saveLogToStorage(log) {
        try {
            var hash = log.substring(0, 60);
            if (savedLogHashes.has(hash)) return;
            savedLogHashes.add(hash);
            logBatchBuffer.push({ timestamp: new Date().toISOString(), message: log });
            if (!saveLogTimeout) {
                saveLogTimeout = setTimeout(function () {
                    try {
                        var stored = JSON.parse(localStorage.getItem('streamViewerLogs') || '[]');
                        stored = stored.concat(logBatchBuffer);
                        if (stored.length > 500) stored = stored.slice(-500);
                        localStorage.setItem('streamViewerLogs', JSON.stringify(stored));
                        logBatchBuffer = [];
                        saveLogTimeout = null;
                    } catch (e) {
                        console.error('Failed to batch save logs:', e);
                    }
                }, 2000);
            }
        } catch (e) {
            console.error('Failed to save log:', e);
        }
    }

    function loadPersistedLogs() {
        try {
            var stored = JSON.parse(localStorage.getItem('streamViewerLogs') || '[]');
            if (stored.length > 0) {
                var text = stored.map(function (l) { return l.timestamp + ' ' + l.message; }).join('\n');
                return '\n=== PERSISTED LOGS ===\n' + text + '\n=== END PERSISTED LOGS ===\n\n';
            }
        } catch (e) {
            console.error('Failed to load persisted logs:', e);
        }
        return '';
    }

    async function fetchLogs() {
        try {
            var response = await api('/api/logs');
            if (!response.ok) throw new Error('Log fetch failed');
            var logs = await response.text();
            if (logs === lastLogContent) return true;
            lastLogContent = logs;
            var content = byId('logs-content');
            var box = byId('logs');
            var wasAtBottom = box.scrollHeight - box.scrollTop <= box.clientHeight + 50;
            content.textContent = logs || 'No logs yet...';
            if (logs) {
                var lines = logs.split('\n').filter(function (line) { return line.trim(); });
                Array.from(new Set(lines.slice(-5))).forEach(function (log) {
                    if (log.indexOf('Server started') < 0 && log.indexOf('Server initialized') < 0) saveLogToStorage(log);
                });
            }
            if (wasAtBottom && autoScrollLogs) box.scrollTop = box.scrollHeight;
            return true;
        } catch (error) {
            if (!error.unauthorized) byId('logs-content').textContent = '\u2717 Error: ' + error.message;
            return false;
        }
    }

    var logLoop = SVSync.createLoop({
        isVisible: function () { return !document.hidden; },
        setTimeout: function (fn, ms) { return window.setTimeout(fn, ms); },
        clearTimeout: function (id) { window.clearTimeout(id); }
    }, fetchLogs);

    function toggleLogs() {
        logsVisible = !logsVisible;
        var button = document.querySelector('[data-action="toggle-logs"]');
        setButton(button, logsVisible ? 'eye-off' : 'eye', logsVisible ? 'Hide Logs' : 'View Logs');
        button.setAttribute('aria-expanded', String(logsVisible));
        button.setAttribute('aria-controls', 'logs');
        var box = byId('logs');
        box.classList.toggle('visible', logsVisible);
        if (logsVisible) {
            byId('logs-content').textContent = loadPersistedLogs() + 'Loading...';
            if (!logsPaused) logLoop.start();
        } else {
            logLoop.stop();
        }
    }

    // One button: it reads "Pause Updates" while the log is live and "Resume Updates" while it is paused.
    function toggleLogPause() {
        logsPaused = !logsPaused;
        var button = byId('pause-logs-btn');
        var box = byId('logs');
        setButton(button, logsPaused ? 'play' : 'pause', logsPaused ? 'Resume Updates' : 'Pause Updates');
        box.classList.toggle('paused', logsPaused);
        if (logsPaused) {
            logLoop.stop();
        } else if (logsVisible) {
            logLoop.start();
        }
    }

    async function copyLogs() {
        try {
            var text = byId('logs-content').textContent;
            if (navigator.clipboard && navigator.clipboard.writeText) {
                await navigator.clipboard.writeText(text);
            } else {
                var area = document.createElement('textarea');
                area.value = text;
                area.className = 'offscreen';
                document.body.appendChild(area);
                area.select();
                var done = document.execCommand('copy');
                document.body.removeChild(area);
                if (!done) throw new Error('Copy command failed');
            }
            report('\u2713 Logs copied', 'success');
        } catch (error) {
            report('\u2717 Copy failed. Use Download instead', 'error');
        }
    }

    function downloadLogs() {
        try {
            var text = byId('logs-content').textContent;
            var stamp = new Date().toISOString().replace(/[:.]/g, '-');
            var url = URL.createObjectURL(new Blob([text], { type: 'text/plain' }));
            var link = document.createElement('a');
            link.href = url;
            link.download = 'logs-' + stamp + '.txt';
            link.click();
            URL.revokeObjectURL(url);
            report('\u2713 Logs downloaded', 'success');
        } catch (error) {
            report('\u2717 Download failed: ' + error.message, 'error');
        }
    }

    async function logout() {
        try {
            await fetch('/api/logout', { method: 'POST' });
        } catch (e) {
            console.error('Logout request failed:', e);
        }
        goLogin();
    }

    // ---- Events ----

    // One click handler for every button; the markup carries data-action and data-id.
    document.addEventListener('click', function (event) {
        var target = event.target.closest('[data-action]');
        if (!target) return;
        var id = target.getAttribute('data-id');
        switch (target.getAttribute('data-action')) {
            case 'discover': discoverCameras(); break;
            case 'remove-url': removeGo2rtcUrl(); break;
            case 'clear-all': clearAllCameras(); break;
            case 'show-add': showAddCamera(); break;
            case 'hide-add': hideAddCamera(); break;
            case 'save-camera': saveNewCamera(); break;
            case 'toggle-tour': toggleTour(); break;
            case 'toggle-logs': toggleLogs(); break;
            case 'pause-logs': toggleLogPause(); break;
            case 'copy-logs': copyLogs(); break;
            case 'download-logs': downloadLogs(); break;
            case 'logout': logout(); break;
            case 'protocol': actions.setProtocol(id, target.getAttribute('data-protocol')); break;
            case 'test': testCamera(id); break;
            case 'pause': pauseCamera(id); break;
            case 'toggle': actions.toggleCamera(id); break;
            case 'delete': deleteCamera(id); break;
            case 'drag': break; // the pointer and key handlers below move the camera, not a click
            default: break;
        }
    });

    var cameraList = byId('camera-list');
    cameraList.addEventListener('pointerdown', startDrag);
    cameraList.addEventListener('pointermove', moveDrag);
    cameraList.addEventListener('pointerup', function (event) { finishDrag(event, true); });
    cameraList.addEventListener('pointercancel', function (event) { finishDrag(event, false); });
    cameraList.addEventListener('lostpointercapture', function (event) { finishDrag(event, false); });
    cameraList.addEventListener('keydown', handleKey);

    byId('burn-in-toggle').addEventListener('change', toggleBurnIn);
    byId('player-select').addEventListener('change', function () { saveSettings({ player: this.value }); });
    byId('low-power-toggle').addEventListener('change', function () { saveSettings({ lowPower: this.checked }); });
    byId('new-camera-name').addEventListener('keydown', function (e) { if (e.key === 'Enter') saveNewCamera(); });
    byId('new-camera-stream').addEventListener('keydown', function (e) {
        if (e.key === 'Enter') saveNewCamera();
    });
    byId('new-camera-source').addEventListener('keydown', function (e) {
        if (e.key === 'Enter') saveNewCamera();
    });
    byId('new-camera-stream').addEventListener('input', resetAddButton);
    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && byId('add-camera-modal').classList.contains('open')) hideAddCamera();
    });
    byId('logs').addEventListener('scroll', function () {
        autoScrollLogs = this.scrollHeight - this.scrollTop <= this.clientHeight + 50;
    });
    byId('logs').addEventListener('mouseup', function () {
        var selection = window.getSelection();
        if (selection.toString().length > 0 && !logsPaused && logsVisible) toggleLogPause();
    });

    // A hidden tab stops polling; showing it again refreshes at once.
    document.addEventListener('visibilitychange', function () {
        sync.visibilityChanged();
        logLoop.visibilityChanged();
    });

    renderConnection('connecting', null);
    sync.start();
    loadBurnInStatus();
}());
