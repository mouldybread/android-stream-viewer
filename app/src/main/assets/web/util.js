(function (root, factory) {
    if (typeof module === 'object' && module.exports) {
        module.exports = factory();
    } else {
        root.SV = factory();
    }
}(typeof self !== 'undefined' ? self : this, function () {
    'use strict';

    var CAMERA_ID_RE = /^[A-Za-z0-9_-]{1,64}$/;
    var CONTROL_RE = /[\u0000-\u001f\u007f-\u009f]/;
    var ALPHABET = 'abcdefghijklmnopqrstuvwxyz0123456789';
    var MAX_TEXT = 128;
    var PROTOCOL_LABELS = { mse: 'MSE', webrtc: 'WebRTC' };
    var HANDLE_DESCRIPTION = 'Move this camera. Drag it, or press the up or down arrow key';

    // Matches the server's rule for camera ids: letters, digits, underscore and hyphen, 64 at most.
    function newCameraId(cryptoObj) {
        var bytes = new Uint8Array(12);
        if (cryptoObj && typeof cryptoObj.getRandomValues === 'function') {
            cryptoObj.getRandomValues(bytes);
        } else {
            for (var i = 0; i < bytes.length; i++) {
                bytes[i] = Math.floor(Math.random() * 256);
            }
        }
        var id = 'cam-';
        for (var j = 0; j < bytes.length; j++) {
            id += ALPHABET.charAt(bytes[j] % ALPHABET.length);
        }
        return id;
    }

    function isValidCameraId(id) {
        return typeof id === 'string' && CAMERA_ID_RE.test(id);
    }

    function isValidText(value) {
        return typeof value === 'string' && value.trim().length > 0 &&
            value.length <= MAX_TEXT && !CONTROL_RE.test(value);
    }

    // Returns an error message, or '' when both fields are acceptable.
    function validateCameraFields(name, streamName) {
        if (!isValidText(name)) return 'Camera name must be 1-128 characters with no control characters';
        if (!isValidText(streamName)) return 'Stream name must be 1-128 characters with no control characters';
        return '';
    }

    // Reads the server's {"error": "..."} or {"message": "..."} body.
    function parseErrorMessage(text, fallback) {
        try {
            var data = JSON.parse(text);
            if (data && typeof data.error === 'string' && data.error) return data.error;
            if (data && typeof data.message === 'string' && data.message) return data.message;
        } catch (e) {
            // not JSON
        }
        return fallback;
    }

    function sortCameras(list) {
        return list.slice().sort(function (a, b) {
            return (a.order || 0) - (b.order || 0);
        });
    }

    function protocolsFor(webrtcSupported) {
        return webrtcSupported ? ['mse', 'webrtc'] : ['mse'];
    }

    // The same cameras in the same order and state give the same key, so an unchanged list is
    // recognised and the page is not redrawn.
    function cameraKey(list) {
        return JSON.stringify(sortCameras(Array.isArray(list) ? list : []).map(function (c) {
            return [c.id, c.name, c.streamName, !!c.enabled, c.protocol, c.order];
        }));
    }

    // Moves one camera one place up (-1) or down (1) and renumbers the order. Returns a new list,
    // or null when the camera is missing or already at that end.
    function moveCamera(list, id, direction) {
        var sorted = sortCameras(list);
        var index = sorted.findIndex(function (c) { return c.id === id; });
        var target = index + direction;
        if (index < 0 || target < 0 || target >= sorted.length) return null;
        var moved = sorted.splice(index, 1)[0];
        sorted.splice(target, 0, moved);
        return sorted.map(function (c, i) {
            var copy = {};
            Object.keys(c).forEach(function (key) { copy[key] = c[key]; });
            copy.order = i;
            return copy;
        });
    }

    function orDash(value, suffix) {
        if (value === null || value === undefined) return '\u2014';
        return String(value) + (suffix || '');
    }

    // Turns the `playback` object of GET /api/status into label and value pairs. A value that is
    // not known is shown as a dash, never as a guess.
    function formatPlayback(playback) {
        var p = playback && typeof playback === 'object' ? playback : {};
        var size = p.width && p.height ? p.width + '\u00D7' + p.height : null;
        var dropped = p.droppedFrames === null || p.droppedFrames === undefined ? null
            : (p.totalFrames === null || p.totalFrames === undefined ? String(p.droppedFrames)
                : p.droppedFrames + ' of ' + p.totalFrames);
        return [
            { label: 'Player', value: orDash(p.player) },
            { label: 'Transport', value: orDash(p.transport) },
            { label: 'Codec', value: orDash(p.codec) },
            { label: 'Size', value: orDash(size) },
            { label: 'Frame rate', value: orDash(typeof p.fps === 'number' ? Math.round(p.fps * 10) / 10 : null, ' fps') },
            { label: 'Dropped frames', value: orDash(dropped) },
            { label: 'Live-edge lag', value: orDash(p.liveEdgeLagMs, ' ms') },
            { label: 'Reconnects', value: orDash(p.reconnects) }
        ];
    }

    function pad(n) {
        return n < 10 ? '0' + n : String(n);
    }

    function formatTime(date) {
        return pad(date.getHours()) + ':' + pad(date.getMinutes()) + ':' + pad(date.getSeconds());
    }

    function make(doc, tag, className, text) {
        var node = doc.createElement(tag);
        if (className) node.className = className;
        if (text !== undefined && text !== null) node.textContent = String(text);
        return node;
    }

    // A solid single-colour icon. It is drawn by style.css from a mask, in the text colour of the
    // button it sits in, so it is white on the coloured buttons and follows the theme.
    function iconNode(doc, name) {
        var glyph = make(doc, 'span', 'icon icon-' + name);
        glyph.setAttribute('aria-hidden', 'true');
        return glyph;
    }

    // Replaces what a button shows: an icon, then the label if there is one.
    function setButton(doc, button, icon, label) {
        while (button.firstChild) {
            button.removeChild(button.firstChild);
        }
        button.appendChild(iconNode(doc, icon));
        if (label) button.appendChild(doc.createTextNode(label));
    }

    function actionButton(doc, className, label, action, id, description) {
        var button = make(doc, 'button', className, label);
        button.setAttribute('data-action', action);
        if (id !== undefined) button.setAttribute('data-id', id);
        if (description) {
            button.setAttribute('aria-label', description);
            button.setAttribute('title', description);
        }
        return button;
    }

    // A button that shows only an icon; the description is its accessible name and tooltip.
    function iconButton(doc, className, icon, action, id, description) {
        var button = actionButton(doc, className, null, action, id, description);
        button.appendChild(iconNode(doc, icon));
        return button;
    }

    function buildEmptyState(doc) {
        var item = make(doc, 'li', 'empty-state');
        var glyph = make(doc, 'div', 'empty-state-icon');
        glyph.appendChild(iconNode(doc, 'videocam'));
        item.appendChild(glyph);
        item.appendChild(make(doc, 'div', '', 'No cameras configured'));
        item.appendChild(make(doc, 'div', 'empty-hint', 'Use "Discover Cameras" or "Add Camera" to get started'));
        return item;
    }

    // Builds one camera row from text nodes and attributes only, never from HTML strings.
    // The row is not draggable itself: the handle at its left edge is how a camera is moved.
    // `playing` is true when this camera is on the screen and playing: its play button then
    // becomes a pause button.
    function buildCameraItem(doc, cam, webrtcSupported, playing) {
        var item = make(doc, 'li', 'camera-item' + (cam.enabled ? '' : ' disabled'));
        var id = String(cam.id);
        item.setAttribute('data-id', id);

        var main = make(doc, 'div', 'camera-main');
        main.appendChild(actionButton(doc, 'drag-handle', '\u22EE\u22EE', 'drag', id, HANDLE_DESCRIPTION));
        var info = make(doc, 'div', 'camera-info');
        info.appendChild(make(doc, 'h3', '', cam.name));
        main.appendChild(info);
        item.appendChild(main);

        var controls = make(doc, 'div', 'camera-controls');
        var selector = make(doc, 'div', 'protocol-selector');
        protocolsFor(webrtcSupported).forEach(function (protocol) {
            var button = make(doc, 'button', cam.protocol === protocol ? 'active' : '', PROTOCOL_LABELS[protocol]);
            button.setAttribute('data-action', 'protocol');
            button.setAttribute('data-id', id);
            button.setAttribute('data-protocol', protocol);
            selector.appendChild(button);
        });
        controls.appendChild(selector);

        var actions = make(doc, 'div', 'camera-actions');
        if (playing) {
            actions.appendChild(iconButton(doc, 'secondary', 'pause', 'pause', id, 'Pause: stop showing this camera on the device'));
        } else {
            actions.appendChild(iconButton(doc, 'success', 'play', 'test', id, 'Show this camera on the device'));
        }
        actions.appendChild(iconButton(doc, 'secondary', cam.enabled ? 'disable' : 'enable', 'toggle', id,
            cam.enabled ? 'Disable this camera' : 'Enable this camera'));
        actions.appendChild(iconButton(doc, 'danger', 'trash', 'delete', id, 'Delete this camera'));
        controls.appendChild(actions);
        item.appendChild(controls);
        return item;
    }

    return {
        newCameraId: newCameraId,
        isValidCameraId: isValidCameraId,
        validateCameraFields: validateCameraFields,
        parseErrorMessage: parseErrorMessage,
        sortCameras: sortCameras,
        protocolsFor: protocolsFor,
        cameraKey: cameraKey,
        moveCamera: moveCamera,
        formatPlayback: formatPlayback,
        formatTime: formatTime,
        iconNode: iconNode,
        setButton: setButton,
        buildEmptyState: buildEmptyState,
        buildCameraItem: buildCameraItem
    };
}));
