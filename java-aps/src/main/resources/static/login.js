(() => {
    'use strict';

    const form = document.getElementById('loginForm');
    const username = document.getElementById('username');
    const password = document.getElementById('password');
    const errorBox = document.getElementById('loginError');
    const submit = document.getElementById('loginSubmit');
    const forceForm = document.getElementById('forcePasswordForm');
    const forceError = document.getElementById('forcePasswordError');
    const forceSubmit = document.getElementById('forcePasswordSubmit');
    let forcedUser = null;

    function safeNext(user) {
        const fallback = Aps.homeForRole(user);
        const next = new URLSearchParams(window.location.search).get('next');
        if (!next) return fallback;
        try {
            const target = new URL(next, window.location.origin);
            if (target.origin === window.location.origin
                    && target.pathname !== '/login.html'
                    && Aps.canAccessHref(target.pathname, user)) {
                return target.pathname + target.search + target.hash;
            }
        } catch (error) {
            // Use the role home below for malformed or non-local destinations.
        }
        return fallback;
    }

    function showError(box, message) {
        box.textContent = message;
        box.hidden = false;
    }

    function enter(user) {
        window.location.assign(safeNext(user));
    }

    function showForcePasswordCard(user) {
        forcedUser = user;
        form.hidden = true;
        forceForm.hidden = false;
        forceForm.querySelector('[name="newPassword"]').focus();
    }

    async function existingSession() {
        try {
            const user = await Aps.api('/api/auth/me');
            if (user.mustChangePassword) {
                showForcePasswordCard(user);
            } else {
                window.location.replace(safeNext(user));
            }
        } catch (error) {
            if (error.status !== 401) showError(errorBox, error.message);
        }
    }

    form.addEventListener('submit', async event => {
        event.preventDefault();
        errorBox.hidden = true;
        Aps.setBusy(submit, true, '登录中…');
        try {
            const user = await Aps.api('/api/auth/login', {
                method: 'POST',
                body: JSON.stringify({username: username.value.trim(), password: password.value})
            });
            Aps.resetCsrf();
            if (user.mustChangePassword) {
                showForcePasswordCard(user);
            } else {
                enter(user);
            }
        } catch (error) {
            showError(errorBox, error.message || '登录失败，请稍后重试');
            password.select();
        } finally {
            Aps.setBusy(submit, false);
        }
    });

    forceForm.addEventListener('submit', async event => {
        event.preventDefault();
        forceError.hidden = true;
        const values = new FormData(forceForm);
        const newPassword = String(values.get('newPassword') || '');
        const confirmPassword = String(values.get('confirmPassword') || '');
        if (newPassword !== confirmPassword) {
            showError(forceError, '两次输入的新密码不一致');
            return;
        }
        if (newPassword === password.value) {
            showError(forceError, '新密码不能与初始密码相同');
            return;
        }
        Aps.setBusy(forceSubmit, true, '保存中…');
        try {
            await Aps.api('/api/auth/password', {
                method: 'PUT',
                body: JSON.stringify({currentPassword: password.value, newPassword})
            });
            const user = await Aps.api('/api/auth/me');
            enter({...user, ...(user.username ? {} : forcedUser || {})});
        } catch (error) {
            showError(forceError, error.message || '密码修改失败，请稍后重试');
        } finally {
            Aps.setBusy(forceSubmit, false);
        }
    });

    document.getElementById('togglePassword').addEventListener('click', event => {
        const showing = password.type === 'text';
        password.type = showing ? 'password' : 'text';
        event.currentTarget.textContent = showing ? '显示' : '隐藏';
        event.currentTarget.setAttribute('aria-label', showing ? '显示密码' : '隐藏密码');
    });

    existingSession();
})();
