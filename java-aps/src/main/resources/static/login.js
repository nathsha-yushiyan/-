(() => {
    'use strict';

    const form = document.getElementById('loginForm');
    const username = document.getElementById('username');
    const password = document.getElementById('password');
    const errorBox = document.getElementById('loginError');
    const submit = document.getElementById('loginSubmit');

    function safeNext() {
        const next = new URLSearchParams(window.location.search).get('next');
        if (next && next.startsWith('/') && !next.startsWith('//') && !next.startsWith('/login.html')) {
            return next;
        }
        return '/dashboard.html';
    }

    function showError(message) {
        errorBox.textContent = message;
        errorBox.hidden = false;
    }

    async function existingSession() {
        try {
            await Aps.api('/api/auth/me');
            window.location.replace(safeNext());
        } catch (error) {
            if (error.status !== 401) showError(error.message);
        }
    }

    form.addEventListener('submit', async event => {
        event.preventDefault();
        errorBox.hidden = true;
        Aps.setBusy(submit, true, '登录中…');
        try {
            await Aps.api('/api/auth/login', {
                method: 'POST',
                body: JSON.stringify({username: username.value.trim(), password: password.value})
            });
            Aps.resetCsrf();
            window.location.assign(safeNext());
        } catch (error) {
            showError(error.message || '登录失败，请稍后重试');
            password.select();
        } finally {
            Aps.setBusy(submit, false);
        }
    });

    document.getElementById('togglePassword').addEventListener('click', event => {
        const showing = password.type === 'text';
        password.type = showing ? 'password' : 'text';
        event.currentTarget.textContent = showing ? '显示' : '隐藏';
        event.currentTarget.setAttribute('aria-label', showing ? '显示密码' : '隐藏密码');
    });

    document.querySelectorAll('[data-username]').forEach(button => {
        button.addEventListener('click', () => {
            username.value = button.dataset.username;
            password.value = button.dataset.password;
            password.focus();
            errorBox.hidden = true;
        });
    });

    if (['127.0.0.1', 'localhost', '::1'].includes(window.location.hostname)) {
        document.getElementById('localAccounts').hidden = false;
    }

    existingSession();
})();
