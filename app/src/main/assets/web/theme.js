(function (root, factory) {
    var api = factory();
    if (typeof module === 'object' && module.exports) {
        module.exports = api;
    } else {
        root.SVTheme = api;
    }
}(typeof self !== 'undefined' ? self : this, function () {
    'use strict';

    var KEY = 'sv-theme';
    var MODES = ['auto', 'light', 'dark'];
    var LABELS = { auto: 'Theme: Auto', light: 'Theme: Light', dark: 'Theme: Dark' };

    function normalize(value) {
        return MODES.indexOf(value) >= 0 ? value : 'auto';
    }

    // Storage can be missing or blocked (private mode, a strict browser setting); never throw.
    function readSaved(storage) {
        try {
            return normalize(storage ? storage.getItem(KEY) : null);
        } catch (e) {
            return 'auto';
        }
    }

    function save(storage, mode) {
        try {
            storage.setItem(KEY, mode);
            return true;
        } catch (e) {
            return false;
        }
    }

    // Auto removes the attribute, so the system setting decides (see the media query in style.css).
    function apply(element, mode) {
        if (mode === 'light' || mode === 'dark') {
            element.setAttribute('data-theme', mode);
        } else {
            element.removeAttribute('data-theme');
        }
    }

    function nextMode(mode) {
        return MODES[(MODES.indexOf(normalize(mode)) + 1) % MODES.length];
    }

    function labelFor(mode) {
        return LABELS[normalize(mode)];
    }

    // Applies the saved choice at once (this file is loaded in <head>, before the stylesheet),
    // and wires the button when the page is ready.
    function init(doc, storage) {
        var mode = readSaved(storage);
        apply(doc.documentElement, mode);

        function wire() {
            var button = doc.getElementById('theme-button');
            if (!button) return;
            button.textContent = labelFor(mode);
            button.addEventListener('click', function () {
                mode = nextMode(mode);
                save(storage, mode);
                apply(doc.documentElement, mode);
                button.textContent = labelFor(mode);
            });
        }

        if (doc.readyState === 'loading') {
            doc.addEventListener('DOMContentLoaded', wire);
        } else {
            wire();
        }
        return { getMode: function () { return mode; } };
    }

    if (typeof document !== 'undefined' && typeof window !== 'undefined') {
        var storage = null;
        try {
            storage = window.localStorage;
        } catch (e) {
            storage = null;
        }
        init(document, storage);
    }

    return {
        KEY: KEY,
        MODES: MODES,
        normalize: normalize,
        readSaved: readSaved,
        save: save,
        apply: apply,
        nextMode: nextMode,
        labelFor: labelFor,
        init: init
    };
}));
