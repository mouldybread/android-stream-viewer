(function () {
    'use strict';

    var cameras = [];
    var serverUrl = '';
    var logsVisible = false;
    var logsInterval = null;
    var logsPaused = false;
    var autoScrollLogs = true;
    var webrtcSupported = !!(window.RTCPeerConnection || window.webkitRTCPeerConnection || window.mozRTCPeerConnection);
    var savedLogHashes = new Set();
    var lastLogContent = '';
    var logBatchBuffer = [];
    var saveLogTimeout = null;
    var clearArmed = false;
    var clearTimer = null;

    function byId(id) {
        return document.getElementById(id);
    }

    function setHidden(node, hidden) {
        node.classList.toggle('hidden', hidden);
    }

    // Every call goes through here so an expired session sends the user to the sign-in page.
    async function api(path, options) {
        var response = await fetch(path, options);
        if (response.status === 401) {
            window.location.href = '/login.html';
            throw new Error('Signed out');
        }
        return response;
    }

    function postJson(path, body) {
        return api(path, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
    }

    async function errorFrom(response, fallback) {
        var text = '';
        try {
            text = await response.text();
        } catch (e) {
            text = '';
        }
        return SV.parseErrorMessage(text, fallback);
    }

    function updateStatus(message, type) {
        var statusDiv = byId('status');
        statusDiv.textContent = message;
        statusDiv.className = type || '';
        if (type === 'success') {
            setTimeout(function () {
                if (statusDiv.textContent === message) {
                    statusDiv.textContent = 'Ready - Waiting for commands';
                    statusDiv.className = '';
                }
            }, 5000);
        }
    }

    // Persistent logging
    function saveLogToStorage(log) {
        try {
            var hash = log.substring(0, 60);
            if (savedLogHashes.has(hash)) return;
            savedLogHashes.add(hash);

            logBatchBuffer.push({ timestamp: new Date().toISOString(), message: log });

            if (!saveLogTimeout) {
                saveLogTimeout = setTimeout(function () {
                    try {
                        var persistentLogs = JSON.parse(localStorage.getItem('streamViewerLogs') || '[]');
                        persistentLogs = persistentLogs.concat(logBatchBuffer);
                        if (persistentLogs.length > 500) {
                            persistentLogs = persistentLogs.slice(-500);
                        }
                        localStorage.setItem('streamViewerLogs', JSON.stringify(persistentLogs));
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
            var persistentLogs = JSON.parse(localStorage.getItem('streamViewerLogs') || '[]');
            if (persistentLogs.length > 0) {
                var logsText = persistentLogs.map(function (l) { return l.timestamp + ' ' + l.message; }).join('\n');
                return '\n=== PERSISTED LOGS ===\n' + logsText + '\n=== END PERSISTED LOGS ===\n\n';
            }
        } catch (e) {
            console.error('Failed to load persisted logs:', e);
        }
        return '';
    }

    // go2rtc URL persistence
    function showUrlLocked(url) {
        var urlInput = byId('server-url');
        urlInput.value = url;
        urlInput.disabled = true;
        setHidden(byId('removeGo2rtcUrlBtn'), false);
    }

    async function loadSavedGo2rtcUrl() {
        try {
            var response = await api('/api/status');
            if (response.ok) {
                var status = await response.json();
                if (status.go2rtcUrl) {
                    localStorage.setItem('go2rtcServerUrl', status.go2rtcUrl);
                    serverUrl = status.go2rtcUrl;
                    showUrlLocked(status.go2rtcUrl);
                    return;
                }
            }
        } catch (e) {
            console.error('Failed to fetch go2rtc URL from status:', e);
        }

        var savedUrl = localStorage.getItem('go2rtcServerUrl');
        if (savedUrl) {
            serverUrl = savedUrl;
            showUrlLocked(savedUrl);
            postJson('/api/save-server-url', { url: savedUrl })
                .catch(function (err) { console.error('Failed to sync server URL to the device', err); });
        } else {
            byId('server-url').disabled = false;
            setHidden(byId('removeGo2rtcUrlBtn'), true);
        }
    }

    function saveGo2rtcUrl(url) {
        localStorage.setItem('go2rtcServerUrl', url);
        serverUrl = url;
        showUrlLocked(url);
    }

    function removeGo2rtcUrl() {
        localStorage.removeItem('go2rtcServerUrl');
        serverUrl = '';
        var urlInput = byId('server-url');
        urlInput.value = '';
        urlInput.disabled = false;
        setHidden(byId('removeGo2rtcUrlBtn'), true);
        updateStatus('\u2713 go2rtc server URL removed', 'success');
    }

    // Cameras
    async function loadCameras() {
        try {
            var response = await api('/api/cameras');
            if (!response.ok) throw new Error('Failed to load cameras');
            cameras = await response.json();
            renderCameras();
            loadSavedGo2rtcUrl();
            updateStatus('\u2713 Cameras loaded', 'success');
        } catch (error) {
            console.error('Error loading cameras:', error);
            updateStatus('\u2717 Failed to load cameras', 'error');
        }
    }

    function renderCameras() {
        var list = byId('camera-list');
        byId('camera-count').textContent = String(cameras.length);
        while (list.firstChild) {
            list.removeChild(list.firstChild);
        }
        if (cameras.length === 0) {
            list.appendChild(SV.buildEmptyState(document));
            return;
        }
        cameras = SV.sortCameras(cameras);
        cameras.forEach(function (cam) {
            list.appendChild(SV.buildCameraItem(document, cam, webrtcSupported));
        });
        setupDragAndDrop();
    }

    async function changeProtocol(cameraId, protocol) {
        var camera = cameras.find(function (c) { return c.id === cameraId; });
        if (camera) {
            camera.protocol = protocol;
            await saveCameras();
            renderCameras();
            updateStatus('\u2713 ' + camera.name + ': ' + protocol.toUpperCase(), 'success');
        }
    }

    function setupDragAndDrop() {
        var items = document.querySelectorAll('.camera-item');
        var draggedItem = null;
        items.forEach(function (item) {
            item.addEventListener('dragstart', function (e) {
                draggedItem = this;
                this.classList.add('dragging');
                e.dataTransfer.effectAllowed = 'move';
            });
            item.addEventListener('dragend', function () { this.classList.remove('dragging'); });
            item.addEventListener('dragover', function (e) {
                e.preventDefault();
                e.dataTransfer.dropEffect = 'move';
            });
            item.addEventListener('drop', function (e) {
                e.preventDefault();
                if (draggedItem && draggedItem !== this) {
                    reorderCameras(draggedItem.getAttribute('data-id'), this.getAttribute('data-id'));
                }
            });
        });
    }

    async function reorderCameras(draggedId, droppedId) {
        var draggedIdx = cameras.findIndex(function (c) { return c.id === draggedId; });
        var droppedIdx = cameras.findIndex(function (c) { return c.id === droppedId; });
        if (draggedIdx < 0 || droppedIdx < 0) return;
        var removed = cameras.splice(draggedIdx, 1)[0];
        cameras.splice(droppedIdx, 0, removed);
        cameras.forEach(function (cam, idx) { cam.order = idx; });
        await saveCameras();
        renderCameras();
        updateStatus('\u2713 Order updated', 'success');
    }

    async function saveCameras() {
        try {
            var response = await postJson('/api/cameras', cameras);
            if (!response.ok) throw new Error(await errorFrom(response, 'Save failed'));
            return true;
        } catch (error) {
            console.error('Error saving cameras:', error);
            updateStatus('\u2717 Save failed: ' + error.message, 'error');
            return false;
        }
    }

    async function discoverCameras() {
        var url = byId('server-url').value.trim();
        var discoverStatus = byId('discover-status');
        if (!url) {
            updateStatus('\u26A0\uFE0F Please enter server URL', 'error');
            discoverStatus.textContent = 'Please enter server URL';
            return;
        }

        serverUrl = url;
        discoverStatus.textContent = '\uD83D\uDD0D Discovering...';
        updateStatus('\uD83D\uDD0D Discovering...', '');

        try {
            var response = await postJson('/api/discover', { serverUrl: url });
            if (!response.ok) throw new Error(await errorFrom(response, 'Discovery failed'));

            var streams = await response.json();
            var streamNames = Object.keys(streams);

            if (streamNames.length === 0) {
                discoverStatus.textContent = '\u26A0\uFE0F No streams found';
                updateStatus('\u26A0\uFE0F No streams found', 'error');
                return;
            }

            var added = 0;
            streamNames.forEach(function (streamName) {
                if (!cameras.find(function (c) { return c.streamName === streamName; })) {
                    cameras.push({
                        id: SV.newCameraId(window.crypto),
                        name: streamName,
                        streamName: streamName,
                        enabled: true,
                        protocol: 'mse',
                        order: cameras.length
                    });
                    added++;
                }
            });

            await saveCameras();
            renderCameras();
            saveGo2rtcUrl(url);

            discoverStatus.textContent = '\u2713 Found ' + streamNames.length + ' streams, added ' + added + ' new';
            updateStatus('\u2713 Added ' + added + ' cameras', 'success');
        } catch (error) {
            console.error('Discovery error:', error);
            discoverStatus.textContent = '\u2717 Failed: ' + error.message;
            updateStatus('\u2717 Discovery failed', 'error');
        }
    }

    function showAddCamera() {
        byId('add-camera-modal').classList.add('open');
        byId('new-camera-name').focus();
    }

    function hideAddCamera() {
        byId('add-camera-modal').classList.remove('open');
        byId('new-camera-name').value = '';
        byId('new-camera-stream').value = '';
        byId('new-camera-protocol').value = 'mse';
    }

    async function saveNewCamera() {
        var name = byId('new-camera-name').value.trim();
        var stream = byId('new-camera-stream').value.trim();
        var protocol = byId('new-camera-protocol').value;

        if (!name || !stream) {
            alert('\u26A0\uFE0F Please fill in all fields');
            return;
        }
        var problem = SV.validateCameraFields(name, stream);
        if (problem) {
            alert('\u26A0\uFE0F ' + problem);
            return;
        }
        if (cameras.find(function (c) { return c.streamName === stream; })) {
            if (!confirm('Camera with this stream exists. Add anyway?')) return;
        }

        cameras.push({
            id: SV.newCameraId(window.crypto),
            name: name,
            streamName: stream,
            enabled: true,
            protocol: protocol,
            order: cameras.length
        });

        await saveCameras();
        renderCameras();
        hideAddCamera();
        updateStatus('\u2713 Added: ' + name, 'success');
    }

    async function testCamera(id) {
        var camera = cameras.find(function (c) { return c.id === id; });
        if (!camera) return;

        var url = serverUrl;
        if (!url) {
            url = byId('server-url').value.trim();
            if (!url) {
                alert('\u26A0\uFE0F Please enter go2rtc server URL first');
                return;
            }
            serverUrl = url;
            saveGo2rtcUrl(url);
        }

        try {
            var response = await postJson('/api/config', {
                go2rtcUrl: url,
                streamName: camera.streamName,
                protocol: camera.protocol
            });
            if (!response.ok) throw new Error(await errorFrom(response, 'Test failed'));
            updateStatus('\u25B6\uFE0F Testing: ' + camera.name, 'success');
        } catch (error) {
            alert('\u2717 Test failed: ' + error.message);
            updateStatus('\u2717 Test failed', 'error');
        }
    }

    async function toggleCamera(id) {
        var camera = cameras.find(function (c) { return c.id === id; });
        if (camera) {
            camera.enabled = !camera.enabled;
            await saveCameras();
            renderCameras();
            updateStatus((camera.enabled ? '\u2713 Enabled' : '\u23F8\uFE0F Disabled') + ': ' + camera.name, 'success');
        }
    }

    async function deleteCamera(id) {
        var camera = cameras.find(function (c) { return c.id === id; });
        if (!camera) return;
        if (!confirm('Delete "' + camera.name + '"?')) return;
        cameras = cameras.filter(function (c) { return c.id !== id; });
        await saveCameras();
        renderCameras();
        updateStatus('\u2713 Deleted: ' + camera.name, 'success');
    }

    function disarmClearAll() {
        clearArmed = false;
        var btn = byId('clear-all-btn');
        btn.textContent = '\uD83D\uDDD1\uFE0F Clear All';
        btn.classList.remove('armed');
    }

    async function clearAllCameras() {
        if (!clearArmed) {
            clearArmed = true;
            var btn = byId('clear-all-btn');
            btn.textContent = '\u26A0\uFE0F Click Again';
            btn.classList.add('armed');
            clearTimer = setTimeout(disarmClearAll, 3000);
            return;
        }
        clearTimeout(clearTimer);
        disarmClearAll();
        cameras = [];
        await saveCameras();
        renderCameras();
        updateStatus('\u2713 Cleared', 'success');
    }

    // Tour
    async function startTour() {
        var duration = parseInt(byId('tour-duration').value, 10);
        var enabledCameras = cameras.filter(function (c) { return c.enabled; });

        if (enabledCameras.length === 0) {
            alert('\u26A0\uFE0F No enabled cameras');
            return;
        }

        if (!serverUrl) {
            serverUrl = byId('server-url').value.trim();
            if (!serverUrl) {
                alert('\u26A0\uFE0F Please enter go2rtc server URL first');
                return;
            }
            saveGo2rtcUrl(serverUrl);
        }

        if (!(duration >= 5 && duration <= 600)) {
            alert('\u26A0\uFE0F Duration must be 5-600 seconds');
            return;
        }

        try {
            var response = await postJson('/api/tour/start', { duration: duration });
            if (!response.ok) throw new Error(await errorFrom(response, 'Tour start failed'));
            updateStatus('\u25B6\uFE0F Tour: ' + enabledCameras.length + ' cams, ' + duration + 's each', 'success');
        } catch (error) {
            alert('\u2717 Tour failed: ' + error.message);
            updateStatus('\u2717 Tour failed', 'error');
        }
    }

    async function stopTour() {
        try {
            var response = await api('/api/tour/stop', { method: 'POST' });
            if (!response.ok) throw new Error('Stop failed');
            updateStatus('\u23F9\uFE0F Tour stopped', 'success');
        } catch (error) {
            alert('\u2717 Stop failed: ' + error.message);
            updateStatus('\u2717 Stop failed', 'error');
        }
    }

    // Burn-in protection
    function updateBurnInStatus(enabled) {
        var statusDiv = byId('burn-in-status');
        statusDiv.classList.toggle('warn', !enabled);
        statusDiv.textContent = enabled
            ? '\u2713 Protection active: Screen will blank for 1 minute every 2 hours'
            : '\u26A0\uFE0F Protection disabled';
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

    async function toggleBurnInProtection() {
        var toggle = byId('burn-in-toggle');
        var enabled = toggle.checked;
        try {
            var response = await postJson('/api/burn-in/toggle', { enabled: enabled });
            if (!response.ok) throw new Error('Failed to toggle burn-in protection');
            var result = await response.json();
            updateBurnInStatus(result.enabled);
            updateStatus('\uD83D\uDEE1\uFE0F Burn-in protection ' + (result.enabled ? 'enabled' : 'disabled'), 'success');
        } catch (error) {
            console.error('Error toggling burn-in protection:', error);
            updateStatus('\u2717 Failed to toggle burn-in protection', 'error');
            toggle.checked = !enabled;
        }
    }

    // Logs
    function toggleLogs() {
        logsVisible = !logsVisible;
        var logsDiv = byId('logs');
        var logControls = byId('log-controls');

        if (logsVisible) {
            logsDiv.classList.add('visible');
            setHidden(logControls, false);
            byId('logs-content').textContent = loadPersistedLogs() + 'Loading...';
            fetchLogs();
            if (!logsPaused) logsInterval = setInterval(fetchLogs, 1000);
        } else {
            logsDiv.classList.remove('visible');
            setHidden(logControls, true);
            if (logsInterval) {
                clearInterval(logsInterval);
                logsInterval = null;
            }
        }
    }

    function toggleLogPause() {
        logsPaused = !logsPaused;
        var statusIndicator = byId('log-status');
        var logsDiv = byId('logs');

        if (logsPaused) {
            if (logsInterval) {
                clearInterval(logsInterval);
                logsInterval = null;
            }
            statusIndicator.textContent = '\u23F8 Paused';
            statusIndicator.classList.add('paused');
            logsDiv.classList.add('paused');
        } else {
            logsInterval = setInterval(fetchLogs, 1000);
            statusIndicator.textContent = '\u25CF Live';
            statusIndicator.classList.remove('paused');
            logsDiv.classList.remove('paused');
        }
    }

    async function fetchLogs() {
        if (logsPaused) return;
        try {
            var response = await api('/api/logs');
            if (!response.ok) throw new Error('Log fetch failed');
            var logs = await response.text();
            if (logs === lastLogContent) return;
            lastLogContent = logs;
            var logsContent = byId('logs-content');
            var logsDiv = byId('logs');
            var wasAtBottom = logsDiv.scrollHeight - logsDiv.scrollTop <= logsDiv.clientHeight + 50;
            logsContent.textContent = logs || 'No logs yet...';
            if (logs) {
                var logLines = logs.split('\n').filter(function (line) { return line.trim(); });
                var uniqueLines = Array.from(new Set(logLines.slice(-5)));
                uniqueLines.forEach(function (log) {
                    if (log.trim() && log.indexOf('Server started') < 0 && log.indexOf('Server initialized') < 0) {
                        saveLogToStorage(log);
                    }
                });
            }
            if (wasAtBottom && autoScrollLogs) logsDiv.scrollTop = logsDiv.scrollHeight;
        } catch (error) {
            byId('logs-content').textContent = '\u2717 Error: ' + error.message;
        }
    }

    async function copyLogs() {
        try {
            var logsText = byId('logs-content').textContent;
            if (navigator.clipboard && navigator.clipboard.writeText) {
                await navigator.clipboard.writeText(logsText);
                updateStatus('\u2713 Logs copied!', 'success');
            } else {
                var textarea = document.createElement('textarea');
                textarea.value = logsText;
                textarea.className = 'offscreen';
                document.body.appendChild(textarea);
                textarea.select();
                var success = document.execCommand('copy');
                document.body.removeChild(textarea);
                if (!success) throw new Error('Copy command failed');
                updateStatus('\u2713 Logs copied!', 'success');
            }
        } catch (error) {
            alert('\u2717 Copy failed. Use Download instead.');
            updateStatus('\u2717 Copy failed', 'error');
        }
    }

    function downloadLogs() {
        try {
            var logsText = byId('logs-content').textContent;
            var timestamp = new Date().toISOString().replace(/[:.]/g, '-');
            var blob = new Blob([logsText], { type: 'text/plain' });
            var url = URL.createObjectURL(blob);
            var a = document.createElement('a');
            a.href = url;
            a.download = 'logs-' + timestamp + '.txt';
            a.click();
            URL.revokeObjectURL(url);
            updateStatus('\u2713 Downloaded', 'success');
        } catch (error) {
            alert('\u2717 Download failed: ' + error.message);
            updateStatus('\u2717 Download failed', 'error');
        }
    }

    async function logout() {
        try {
            await fetch('/api/logout', { method: 'POST' });
        } catch (e) {
            console.error('Logout request failed:', e);
        }
        window.location.href = '/login.html';
    }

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
            case 'start-tour': startTour(); break;
            case 'stop-tour': stopTour(); break;
            case 'toggle-logs': toggleLogs(); break;
            case 'pause-logs': toggleLogPause(); break;
            case 'copy-logs': copyLogs(); break;
            case 'download-logs': downloadLogs(); break;
            case 'logout': logout(); break;
            case 'protocol': changeProtocol(id, target.getAttribute('data-protocol')); break;
            case 'test': testCamera(id); break;
            case 'toggle': toggleCamera(id); break;
            case 'delete': deleteCamera(id); break;
            default: break;
        }
    });

    byId('burn-in-toggle').addEventListener('change', toggleBurnInProtection);
    byId('new-camera-name').addEventListener('keypress', function (e) { if (e.key === 'Enter') saveNewCamera(); });
    byId('new-camera-stream').addEventListener('keypress', function (e) { if (e.key === 'Enter') saveNewCamera(); });
    document.addEventListener('keydown', function (e) { if (e.key === 'Escape') hideAddCamera(); });
    byId('logs').addEventListener('scroll', function () {
        autoScrollLogs = this.scrollHeight - this.scrollTop <= this.clientHeight + 50;
    });
    byId('logs').addEventListener('mouseup', function () {
        var selection = window.getSelection();
        if (selection.toString().length > 0 && !logsPaused) toggleLogPause();
    });

    loadCameras();
    loadBurnInStatus();
}());
