(function (root, factory) {
    if (typeof module === 'object' && module.exports) {
        module.exports = factory();
    } else {
        root.SVLogin = factory();
    }
}(typeof self !== 'undefined' ? self : this, function () {
    'use strict';

    function isCodeFormat(code) {
        return typeof code === 'string' && /^[0-9]{6}$/.test(code);
    }

    function retryMessage(seconds) {
        var s = parseInt(seconds, 10);
        if (!(s > 0)) return 'Too many attempts. Try again shortly.';
        if (s < 60) return 'Too many attempts. Try again in ' + s + ' s.';
        var minutes = Math.floor(s / 60);
        var rest = s % 60;
        return 'Too many attempts. Try again in ' + minutes + ' min' + (rest ? ' ' + rest + ' s' : '') + '.';
    }

    function init() {
        var form = document.getElementById('login-form');
        var input = document.getElementById('code');
        var button = document.getElementById('login-button');
        var message = document.getElementById('login-error');

        function showError(text) {
            message.textContent = text;
            message.classList.remove('hidden');
        }

        form.addEventListener('submit', function (event) {
            event.preventDefault();
            var code = input.value.trim();
            if (!isCodeFormat(code)) {
                showError('Enter the 6-digit code shown on the device.');
                return;
            }
            message.classList.add('hidden');
            button.disabled = true;
            fetch('/api/login', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ code: code })
            }).then(function (response) {
                if (response.ok) {
                    window.location.replace('/');
                    return null;
                }
                if (response.status === 429) {
                    showError(retryMessage(response.headers.get('Retry-After')));
                } else if (response.status === 401) {
                    showError('Wrong code. Check the code shown on the device.');
                } else {
                    showError('Sign-in failed (HTTP ' + response.status + ').');
                }
                return null;
            }).catch(function () {
                showError('Could not reach the device.');
            }).then(function () {
                button.disabled = false;
                input.select();
            });
        });
        input.focus();
    }

    if (typeof document !== 'undefined' && document.getElementById('login-form')) {
        init();
    }

    return { isCodeFormat: isCodeFormat, retryMessage: retryMessage };
}));
