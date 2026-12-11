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

    function make(doc, tag, className, text) {
        var node = doc.createElement(tag);
        if (className) node.className = className;
        if (text !== undefined && text !== null) node.textContent = String(text);
        return node;
    }

    function actionButton(doc, className, label, action, id) {
        var button = make(doc, 'button', className, label);
        button.setAttribute('data-action', action);
        if (id !== undefined) button.setAttribute('data-id', id);
        return button;
    }

    function buildEmptyState(doc) {
        var item = make(doc, 'li', 'empty-state');
        item.appendChild(make(doc, 'div', 'empty-state-icon', '\uD83D\uDCF9'));
        item.appendChild(make(doc, 'div', '', 'No cameras configured'));
        item.appendChild(make(doc, 'div', 'empty-hint', 'Use "Discover Cameras" or "Add Camera" to get started'));
        return item;
    }

    // Builds one camera row from text nodes and attributes only, never from HTML strings.
    function buildCameraItem(doc, cam, webrtcSupported) {
        var item = make(doc, 'li', 'camera-item' + (cam.enabled ? '' : ' disabled'));
        item.setAttribute('draggable', 'true');
        item.setAttribute('data-id', String(cam.id));

        var info = make(doc, 'div', 'camera-info');
        info.appendChild(make(doc, 'h3', '', cam.name));
        info.appendChild(make(doc, 'p', '', 'Stream: ' + cam.streamName + ' | ' + (cam.enabled ? '\u2713 Enabled' : '\u2717 Disabled')));
        item.appendChild(info);

        var controls = make(doc, 'div', 'camera-controls');
        var selector = make(doc, 'div', 'protocol-selector');
        protocolsFor(webrtcSupported).forEach(function (protocol) {
            var button = make(doc, 'button', cam.protocol === protocol ? 'active' : '', PROTOCOL_LABELS[protocol]);
            button.setAttribute('data-action', 'protocol');
            button.setAttribute('data-id', String(cam.id));
            button.setAttribute('data-protocol', protocol);
            selector.appendChild(button);
        });
        controls.appendChild(selector);

        var actions = make(doc, 'div', 'camera-actions');
        actions.appendChild(actionButton(doc, 'success', '\u25B6\uFE0F', 'test', String(cam.id)));
        actions.appendChild(actionButton(doc, 'secondary', cam.enabled ? '\u23F8\uFE0F' : '\u25B6\uFE0F', 'toggle', String(cam.id)));
        actions.appendChild(actionButton(doc, 'danger', '\uD83D\uDDD1\uFE0F', 'delete', String(cam.id)));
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
        buildEmptyState: buildEmptyState,
        buildCameraItem: buildCameraItem
    };
}));
