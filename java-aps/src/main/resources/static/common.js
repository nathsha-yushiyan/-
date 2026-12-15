(() => {
    'use strict';

    const NAV_ITEMS = [
        {page: 'dashboard', href: '/dashboard.html', icon: 'dashboard', label: '交付总览'},
        {page: 'gantt', href: '/gantt.html', icon: 'gantt', label: '排产甘特图'},
        {page: 'orders', href: '/index.html', icon: 'orders', label: '订单与交期'},
        {page: 'routes', href: '/routes.html', icon: 'edit', label: '产线与工序预设'},
        {page: 'resources', href: '/resources.html', icon: 'capacity', label: '产能与人员'},
        {page: 'exceptions', href: '/exceptions.html', icon: 'scenario', label: '异常模拟与重排'},
        {page: 'reports', href: '/reports.html', icon: 'report', label: '报工与追溯'}
    ];
    const MOBILE_PAGES = ['dashboard', 'gantt', 'orders', 'resources', 'reports'];
    const ICON_PATHS = {
        dashboard: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
        gantt: '<path d="M4 5h16M4 12h10M4 19h7"/><path d="M8 8h8M11 15h9"/>',
        orders: '<path d="M6 3h12v18l-3-2-3 2-3-2-3 2z"/><path d="M9 8h6M9 12h6"/>',
        capacity: '<path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/>',
        scenario: '<path d="M21 12a9 9 0 1 1-2.64-6.36"/><path d="M21 3v6h-6"/>',
        report: '<path d="M12 3v12"/><path d="m7 10 5 5 5-5"/><path d="M5 21h14"/>',
        edit: '<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z"/>',
        plus: '<path d="M12 5v14M5 12h14"/>',
        search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/>',
        close: '<path d="m6 6 12 12M18 6 6 18"/>',
        refresh: '<path d="M20 11a8 8 0 1 0-2.34 5.66"/><path d="M20 4v7h-7"/>',
        clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
        check: '<path d="m5 12 4 4L19 6"/>',
        warning: '<path d="M12 3 2 21h20z"/><path d="M12 9v5M12 18h.01"/>',
        play: '<path d="m8 5 11 7-11 7z"/>',
        compare: '<path d="M8 3 4 7l4 4M4 7h16M16 21l4-4-4-4M20 17H4"/>',
        download: '<path d="M12 3v12"/><path d="m7 10 5 5 5-5M5 21h14"/>',
        user: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
        logout: '<path d="M10 4H5v16h5M14 8l4 4-4 4M18 12H9"/>',
        key: '<circle cx="8" cy="15" r="4"/><path d="m11 12 9-9M17 6l3 3M14 9l3 3"/>',
        arrow: '<path d="M5 12h14M13 6l6 6-6 6"/>',
        downtime: '<path d="M14.7 6.3a4 4 0 0 0-5.4 5.4L4 17v3h3l5.3-5.3a4 4 0 0 0 5.4-5.4l-2.6 2.6-2.4-2.4z"/>'
    };

    let csrfToken;
    let currentUser = null;
    let permissionObserver = null;
    let resolveUserReady;
    const userReady = new Promise(resolve => { resolveUserReady = resolve; });

    function esc(value) {
        return String(value ?? '').replace(/[&<>"']/g, char => ({
            '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
        }[char]));
    }

    function icon(name, className = '') {
        return `<svg class="icon ${className}" aria-hidden="true"><use href="#i-${esc(name)}"/></svg>`;
    }

    function initIcons() {
        document.querySelectorAll('svg[width="0"][height="0"]').forEach(node => node.remove());
        const sprite = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        sprite.setAttribute('width', '0');
        sprite.setAttribute('height', '0');
        sprite.style.position = 'absolute';
        sprite.setAttribute('aria-hidden', 'true');
        sprite.innerHTML = Object.entries(ICON_PATHS).map(([name, paths]) =>
            `<symbol id="i-${name}" viewBox="0 0 24 24">${paths}</symbol>`).join('');
        document.body.prepend(sprite);
    }

    function initShell() {
        initIcons();
        const page = document.body.dataset.page;
        const desktop = document.getElementById('desktopNav');
        if (desktop) {
            desktop.innerHTML = NAV_ITEMS.map(item => {
                const active = item.page === page;
                return `<a class="nav-item${active ? ' active' : ''}" href="${item.href}"${active ? ' aria-current="page"' : ''}>
                    ${icon(item.icon)}<span>${item.label}</span>
                </a>`;
            }).join('');
        }
        const mobile = document.getElementById('mobileNavIn');
        if (mobile) {
            mobile.innerHTML = MOBILE_PAGES.map(name => {
                const item = NAV_ITEMS.find(nav => nav.page === name);
                const active = item.page === page;
                return `<a class="mobile-tab${active ? ' active' : ''}" href="${item.href}"${active ? ' aria-current="page"' : ''}>
                    ${icon(item.icon)}<span>${item.label.replace('与交期', '').replace('排产甘特图', '甘特').replace('报工与追溯', '报工')}</span>
                </a>`;
            }).join('');
        }
        loadCurrentUser();
    }

    async function loadCurrentUser() {
        const box = document.getElementById('userBox');
        try {
            const user = await api('/api/auth/me');
            if (!user || !user.username) {
                if (box) box.innerHTML = '';
                return;
            }
            currentUser = user;
            if (box) {
                box.innerHTML = `<div class="user-line">${icon('user')}<span>${esc(user.displayName || user.username)}</span>
                    <span class="pill gray">${esc(roleLabel(user.role))}</span></div>
                    <div class="user-actions">
                        <button class="btn small ghost" id="passwordBtn" type="button">${icon('key')}修改密码</button>
                        <button class="btn small ghost logout-btn" id="logoutBtn" type="button">${icon('logout')}退出</button>
                    </div>`;
                document.getElementById('logoutBtn').addEventListener('click', logout);
                document.getElementById('passwordBtn').addEventListener('click', openPasswordDialog);
            }
            ensureAccountButton(user);
            document.body.dataset.role = user.role;
            applyPermissions(document, user.role);
            if (!permissionObserver) {
                permissionObserver = new MutationObserver(records => {
                    records.forEach(record => record.addedNodes.forEach(node => {
                        if (node.nodeType === Node.ELEMENT_NODE) applyPermissions(node, user.role);
                    }));
                });
                permissionObserver.observe(document.body, {childList: true, subtree: true});
            }
            document.dispatchEvent(new CustomEvent('aps:user', {detail: user}));
        } catch (error) {
            if (box) box.innerHTML = '';
        } finally {
            resolveUserReady(currentUser);
        }
    }

    function ensureAccountButton(user) {
        const actions = document.querySelector('.top-actions');
        if (!actions || document.getElementById('accountMenuBtn')) return;
        const button = document.createElement('button');
        button.className = 'btn small ghost account-menu-btn';
        button.id = 'accountMenuBtn';
        button.type = 'button';
        button.title = '账号与密码';
        button.innerHTML = `${icon('user')}<span>${esc(user.displayName || user.username)}</span>`;
        button.addEventListener('click', openAccountDialog);
        actions.appendChild(button);
    }

    function openAccountDialog() {
        if (!currentUser) return;
        const person = currentUser.personCode
            ? `人员编号 ${esc(currentUser.personCode)}`
            : '未绑定生产人员档案';
        const content = openModal('当前账号', `
            <div class="account-summary">
                <div class="account-avatar">${icon('user')}</div>
                <div><strong>${esc(currentUser.displayName || currentUser.username)}</strong>
                    <div class="muted">@${esc(currentUser.username)} · ${esc(roleLabel(currentUser.role))}</div>
                    <div class="muted">${person}</div>
                </div>
            </div>`, `
            <button class="btn" type="button" data-account-password>${icon('key')}修改密码</button>
            <button class="btn danger-ghost" type="button" data-account-logout>${icon('logout')}退出登录</button>
            <button class="btn primary" type="button" data-modal-close>关闭</button>`);
        content.querySelector('[data-account-password]').addEventListener('click', () => {
            closeModal();
            openPasswordDialog();
        });
        content.querySelector('[data-account-logout]').addEventListener('click', logout);
    }

    function openPasswordDialog() {
        const content = openModal('修改登录密码', `
            <form id="passwordForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field full"><span>当前密码</span>
                        <input class="input" type="password" name="currentPassword" required autocomplete="current-password">
                    </label>
                    <label class="form-field full"><span>新密码（至少 8 位）</span>
                        <input class="input" type="password" name="newPassword" minlength="8" maxlength="72" required autocomplete="new-password">
                    </label>
                    <label class="form-field full"><span>再次输入新密码</span>
                        <input class="input" type="password" name="confirmPassword" minlength="8" maxlength="72" required autocomplete="new-password">
                    </label>
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="passwordForm">保存新密码</button>`);
        const form = content.querySelector('#passwordForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            clearFormErrors(content);
            const values = new FormData(form);
            const currentPassword = String(values.get('currentPassword') || '');
            const newPassword = String(values.get('newPassword') || '');
            const confirmPassword = String(values.get('confirmPassword') || '');
            if (newPassword !== confirmPassword) {
                showFormError(content, new Error('两次输入的新密码不一致'));
                return;
            }
            const submit = content.querySelector('[type="submit"]');
            setBusy(submit, true, '保存中…');
            try {
                await api('/api/auth/password', {
                    method: 'PUT',
                    body: JSON.stringify({currentPassword, newPassword})
                });
                closeModal();
                toast('密码已修改，下次登录请使用新密码', 'success');
            } catch (error) {
                showFormError(content, error);
            } finally {
                setBusy(submit, false);
            }
        });
    }

    function roleLabel(role) {
        return {ADMIN: '管理员', PLANNER: '计划员', OPERATOR: '操作员'}[role] || role || '';
    }

    function applyPermissions(root = document, knownRole = currentUser?.role) {
        if (!knownRole) return;
        const nodes = [];
        if (root.nodeType === Node.ELEMENT_NODE && root.matches('[data-roles]')) nodes.push(root);
        if (root.querySelectorAll) nodes.push(...root.querySelectorAll('[data-roles]'));
        nodes.forEach(node => {
            const roles = node.dataset.roles.split(',').map(value => value.trim());
            node.hidden = !roles.includes(knownRole);
        });
    }

    async function logout() {
        try {
            await api('/api/auth/logout', {method: 'POST'});
        } finally {
            csrfToken = undefined;
            window.location.assign('/login.html');
        }
    }

    async function getCsrf() {
        if (csrfToken !== undefined) return csrfToken;
        try {
            const response = await fetch('/api/auth/csrf', {credentials: 'same-origin'});
            csrfToken = response.ok ? await response.json() : null;
        } catch (error) {
            csrfToken = null;
        }
        return csrfToken;
    }

    async function api(url, options = {}) {
        const method = String(options.method || 'GET').toUpperCase();
        const headers = {...(options.headers || {})};
        if (options.body && !(options.body instanceof FormData) && !headers['Content-Type']) {
            headers['Content-Type'] = 'application/json';
        }
        if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
            const token = await getCsrf();
            if (token && token.token) headers[token.headerName || 'X-CSRF-TOKEN'] = token.token;
        }
        let response;
        try {
            response = await fetch(url, {...options, method, headers, credentials: 'same-origin'});
        } catch (error) {
            const networkError = new Error('无法连接服务器，请确认后端服务仍在运行');
            networkError.cause = error;
            throw networkError;
        }
        const text = await response.text();
        let data = null;
        if (text) {
            try {
                data = JSON.parse(text);
            } catch (error) {
                data = null;
            }
        }
        if (!response.ok) {
            if (response.status === 401 && !url.startsWith('/api/auth/')
                    && !window.location.pathname.endsWith('/login.html')) {
                const next = encodeURIComponent(window.location.pathname + window.location.search);
                window.location.assign(`/login.html?next=${next}`);
            }
            const error = new Error(data?.message || `请求失败（HTTP ${response.status}）`);
            error.status = response.status;
            error.code = data?.code;
            error.fieldErrors = data?.fieldErrors || {};
            throw error;
        }
        return data;
    }

    function resetCsrf() {
        csrfToken = undefined;
    }

    function toast(message, type = '') {
        let wrap = document.getElementById('toastWrap');
        if (!wrap) {
            wrap = document.createElement('div');
            wrap.id = 'toastWrap';
            wrap.className = 'toast-wrap';
            wrap.setAttribute('aria-live', 'polite');
            document.body.appendChild(wrap);
        }
        const node = document.createElement('div');
        node.className = `toast ${type}`;
        node.textContent = message;
        wrap.appendChild(node);
        setTimeout(() => node.remove(), 4200);
    }

    function ensureModal() {
        let modal = document.getElementById('modal');
        if (!modal) {
            modal = document.createElement('dialog');
            modal.id = 'modal';
            modal.setAttribute('aria-labelledby', 'modalTitle');
            const content = document.createElement('div');
            content.id = 'modalContent';
            modal.appendChild(content);
            document.body.appendChild(modal);
        }
        return modal;
    }

    function openModal(title, body, footer = '') {
        const modal = ensureModal();
        const content = document.getElementById('modalContent');
        content.innerHTML = `<div class="modal-head">
                <h2 class="modal-title" id="modalTitle">${esc(title)}</h2>
                <button class="btn ghost small icon-btn" type="button" data-modal-close aria-label="关闭">${icon('close')}</button>
            </div>
            <div class="modal-body">${body}</div>
            ${footer ? `<div class="modal-foot">${footer}</div>` : ''}`;
        content.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', closeModal));
        if (!modal.open) modal.showModal();
        return content;
    }

    function closeModal() {
        const modal = document.getElementById('modal');
        if (modal && modal.open) modal.close();
    }

    function showFormError(container, error) {
        const banner = container.querySelector('[data-form-error]');
        if (banner) {
            banner.hidden = false;
            banner.textContent = error.message || '提交失败，请稍后重试';
        }
        const form = container.querySelector('form');
        if (!form) return;
        form.querySelectorAll('[aria-invalid="true"]').forEach(input => input.removeAttribute('aria-invalid'));
        form.querySelectorAll('.field-error').forEach(node => node.remove());
        Object.entries(error.fieldErrors || {}).forEach(([name, message]) => {
            const input = form.elements[name];
            if (!input) return;
            input.setAttribute('aria-invalid', 'true');
            const field = input.closest('.form-field');
            if (!field) return;
            const node = document.createElement('div');
            node.className = 'field-error';
            node.textContent = message;
            field.appendChild(node);
        });
    }

    function clearFormErrors(container) {
        const banner = container.querySelector('[data-form-error]');
        if (banner) {
            banner.hidden = true;
            banner.textContent = '';
        }
        container.querySelectorAll('[aria-invalid="true"]').forEach(input => input.removeAttribute('aria-invalid'));
        container.querySelectorAll('.field-error').forEach(node => node.remove());
    }

    function setBusy(button, busy, busyText = '处理中…') {
        if (!button) return;
        if (busy) {
            button.dataset.originalHtml = button.innerHTML;
            button.disabled = true;
            button.textContent = busyText;
        } else {
            button.disabled = false;
            if (button.dataset.originalHtml) button.innerHTML = button.dataset.originalHtml;
        }
    }

    function fmtDateTime(value) {
        return value ? String(value).replace('T', ' ').slice(0, 16) : '—';
    }

    function fmtDate(value) {
        return value ? String(value).slice(0, 10) : '—';
    }

    function fmtTime(value) {
        return value ? String(value).replace('T', ' ').slice(11, 16) : '—';
    }

    function fmtNumber(value) {
        return new Intl.NumberFormat('zh-CN').format(Number(value) || 0);
    }

    function fmtPercent(value, digits = 1) {
        return `${(Number(value || 0) * 100).toFixed(digits)}%`;
    }

    function fmtHours(minutes) {
        return `${(Number(minutes || 0) / 60).toFixed(1)} h`;
    }

    function pad(number) {
        return String(number).padStart(2, '0');
    }

    function toDateTimeInput(value) {
        if (typeof value === 'string') return value.slice(0, 16);
        const date = value || new Date();
        return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
    }

    function dateTimeOffset(hours, roundToHalfHour = false) {
        const date = new Date();
        if (roundToHalfHour) {
            date.setSeconds(0, 0);
            const minutes = date.getMinutes();
            date.setMinutes(minutes <= 30 ? 30 : 60);
        }
        date.setHours(date.getHours() + hours);
        return toDateTimeInput(date);
    }

    function downloadCsv(filename, headers, rows) {
        const quote = value => {
            const text = String(value ?? '');
            return /[",\r\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
        };
        const csv = [headers, ...rows].map(row => row.map(quote).join(',')).join('\r\n');
        const blob = new Blob([`﻿${csv}`], {type: 'text/csv;charset=utf-8'});
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = filename;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    const RUN_STATUS = {
        DRAFT: {label: '试排草稿', className: 'amber'},
        PUBLISHED: {label: '当前发布', className: 'green'},
        ARCHIVED: {label: '已归档', className: 'gray'}
    };
    const TRIGGERS = {
        MANUAL: '手动试排',
        ORDER_CHANGE: '订单变更',
        URGENT_ORDER: '急单/插单',
        EQUIPMENT_FAILURE: '设备故障',
        PERSON_LEAVE: '人员请假'
    };

    function pill(label, className = 'gray') {
        return `<span class="pill ${esc(className)}">${esc(label)}</span>`;
    }

    function runStatusPill(status) {
        const meta = RUN_STATUS[status] || {label: status || '未知', className: 'gray'};
        return pill(meta.label, meta.className);
    }

    function riskPill(risk) {
        const map = {
            late: ['延期风险', 'red'],
            urgent: ['3 天内到期', 'amber'],
            soon: ['7 天内到期', 'blue'],
            normal: ['交期正常', 'green'],
            done: ['已完成', 'gray']
        };
        const meta = map[risk] || [risk || '待核查', 'gray'];
        return pill(meta[0], meta[1]);
    }

    function emptyState(message, action = '') {
        return `<div class="empty-state"><div class="empty-icon">${icon('clock')}</div>
            <div>${esc(message)}</div>${action ? `<div class="empty-action">${action}</div>` : ''}</div>`;
    }

    function init() {
        initShell();
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init, {once: true});
    } else {
        init();
    }

    window.Aps = {
        api, resetCsrf, esc, icon, toast, openModal, closeModal, showFormError,
        clearFormErrors, setBusy, fmtDateTime, fmtDate, fmtTime, fmtNumber,
        fmtPercent, fmtHours, toDateTimeInput, dateTimeOffset, downloadCsv,
        pill, runStatusPill, riskPill, emptyState, roleLabel, applyPermissions,
        getUser: () => currentUser, whenUserReady: () => userReady,
        openAccountDialog, openPasswordDialog
    };
})();
