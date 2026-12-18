(() => {
    'use strict';

    const state = {
        users: [],
        positions: [],
        permissions: [],
        templates: [],
        options: {lines: [], people: []}
    };

    const ROLE_LABELS = {ADMIN: '系统管理员', PLANNER: '计划员', OPERATOR: '操作员'};
    const SCOPE_LABELS = {ALL: '全厂', LINE: '指定产线', SELF: '仅本人', LINE_SELF: '产线 + 本人'};
    const MODULE_LABELS = {
        auth: '账号与权限', master: '主数据', order: '订单与交期', schedule: '排产与发布',
        exception: '异常模拟', report: '生产报工', batch: '生产批次', delivery: '分批交付',
        quality: '质量检验', trace: '生产追溯', outsourcing: '外协与返工', readiness: '齐套准备',
        alert: '预警中心', workflow: '审批与申请', board: '车间看板', kpi: '经营 KPI',
        maintenance: '设备保养', import: 'Excel 导入', settings: '系统设置', dashboard: '交付总览'
    };

    const el = {};

    function init() {
        el.userRows = document.getElementById('userRows');
        el.userStats = document.getElementById('userStats');
        el.positionGrid = document.getElementById('positionGrid');
        document.getElementById('refreshBtn').addEventListener('click', loadAll);
        document.getElementById('createUserBtn').addEventListener('click', () => openUserEditor(null));
        const templateBtn = document.getElementById('createFromTemplateBtn');
        if (templateBtn) templateBtn.addEventListener('click', openTemplatePicker);
        document.getElementById('createPositionBtn').addEventListener('click', () => openPositionEditor(null));
        el.userRows.addEventListener('click', event => {
            const edit = event.target.closest('[data-edit-user]');
            const reset = event.target.closest('[data-reset-password]');
            if (edit) openUserEditor(state.users.find(user => user.id === Number(edit.dataset.editUser)));
            if (reset) openPasswordReset(state.users.find(user => user.id === Number(reset.dataset.resetPassword)));
        });
        el.positionGrid.addEventListener('click', event => {
            const button = event.target.closest('[data-edit-position]');
            if (!button) return;
            openPositionEditor(state.positions.find(position => position.code === button.dataset.editPosition));
        });
        Aps.whenUserReady().then(user => {
            if (user && Aps.hasPermission('user:manage')) loadAll();
        });
    }

    async function loadAll() {
        try {
            const [users, positions, permissions, options, templates] = await Promise.all([
                Aps.api('/api/admin/users'),
                Aps.api('/api/admin/rbac/positions'),
                Aps.api('/api/admin/rbac/permissions'),
                Aps.api('/api/admin/rbac/options'),
                Aps.api('/api/admin/rbac/account-templates')
            ]);
            state.users = users;
            state.positions = positions;
            state.permissions = permissions;
            state.options = options;
            state.templates = templates;
            render();
        } catch (error) {
            Aps.toast(error.message || '读取账号权限数据失败', 'error');
            el.userRows.innerHTML = `<tr><td colspan="8" class="empty">${Aps.esc(error.message || '读取失败')}</td></tr>`;
        }
    }

    function render() {
        const active = state.users.filter(user => user.active).length;
        const operators = state.users.filter(user => user.role === 'OPERATOR').length;
        const overrides = state.users.reduce((sum, user) => sum + (user.overrides || []).length, 0);
        el.userStats.innerHTML = [
            ['登录账号', state.users.length, `${active} 个启用`],
            ['操作员账号', operators, '必须绑定人员档案'],
            ['岗位权限包', state.positions.length, '可多选继承'],
            ['个人权限覆盖', overrides, 'DENY 最终优先']
        ].map(([label, value, foot]) => `<div class="card admin-stat">
            <div class="label">${Aps.esc(label)}</div><div class="value">${Aps.fmtNumber(value)}</div>
            <div class="foot">${Aps.esc(foot)}</div></div>`).join('');

        el.userRows.innerHTML = state.users.map(user => {
            const person = state.options.people.find(item => item.code === user.personCode);
            const overrideCount = (user.overrides || []).length;
            const lines = (user.lineScopes || []).map(code => {
                const line = state.options.lines.find(item => item.code === code);
                return line ? line.name : code;
            }).join('、');
            return `<tr>
                <td><div class="user-account"><div class="user-avatar">${Aps.esc((user.displayName || user.username).slice(0, 1))}</div>
                    <div><div class="user-login">${Aps.esc(user.username)}</div><div class="user-display">${Aps.esc(user.displayName)}</div></div></div></td>
                <td>${Aps.pill(ROLE_LABELS[user.role] || user.role, user.role === 'ADMIN' ? 'blue' : 'gray')}</td>
                <td>${user.personCode ? `${Aps.esc(person?.name || user.personCode)}<div class="scope-lines">${Aps.esc(user.personCode)}</div>` : '<span class="muted">未绑定</span>'}</td>
                <td>${Aps.esc(SCOPE_LABELS[user.dataScope] || user.dataScope)}<div class="scope-lines">${lines ? Aps.esc(lines) : '未限定产线'}</div></td>
                <td><div class="position-tags">${(user.positions || []).map(code => {
                    const position = state.positions.find(item => item.code === code);
                    return Aps.pill(position?.name || code, 'gray');
                }).join('') || '<span class="muted">仅基础角色</span>'}</div></td>
                <td><span class="permission-count">${(user.permissions || []).length}</span> 项
                    ${overrideCount ? `<div class="scope-lines">${overrideCount} 项个人覆盖</div>` : ''}</td>
                <td>${Aps.pill(user.active ? '启用' : '停用', user.active ? 'green' : 'gray')}</td>
                <td><div class="row-actions">
                    <button class="btn small" type="button" data-edit-user="${user.id}">编辑</button>
                    <button class="btn small ghost" type="button" data-reset-password="${user.id}">重置密码</button>
                </div></td>
            </tr>`;
        }).join('');

        el.positionGrid.innerHTML = state.positions.map(position => `<article class="position-card">
            <div class="position-card-head"><div><div class="position-name">${Aps.esc(position.name)}</div>
                <div class="position-code">${Aps.esc(position.code)}${position.builtIn ? ' · 内置' : ' · 自定义'}</div></div>
                ${Aps.pill(position.active ? '启用' : '停用', position.active ? 'green' : 'gray')}</div>
            <div class="position-desc">${Aps.esc(position.description || '未填写岗位说明')}</div>
            <div class="position-meta">${position.permissions.length} 项权限 · 可分配给多个账号，一个账号也可兼任多个岗位</div>
            <div class="position-actions"><button class="btn small" type="button" data-edit-position="${Aps.esc(position.code)}">编辑权限</button></div>
        </article>`).join('');
    }

    function openUserEditor(user) {
        const creating = !user;
        const current = user || {
            username: '', displayName: '', role: 'PLANNER', personCode: '', active: true,
            dataScope: 'ALL', positions: [], lineScopes: [], overrides: []
        };
        const selectedPositions = new Set(current.positions || []);
        const selectedLines = new Set(current.lineScopes || []);
        const overrides = new Map((current.overrides || []).map(item => [item.permission, item.effect]));
        const personOptions = state.options.people.map(person =>
            `<option value="${Aps.esc(person.code)}"${person.code === current.personCode ? ' selected' : ''}>${Aps.esc(person.name)}（${Aps.esc(person.code)}）</option>`).join('');

        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="userForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field"><span>登录账号 *</span><input class="input" name="username" value="${Aps.esc(current.username)}" ${creating ? '' : 'readonly'} required minlength="3" maxlength="64" pattern="[A-Za-z0-9_.\\-]{3,64}"></label>
                    <label class="form-field"><span>显示姓名 *</span><input class="input" name="displayName" value="${Aps.esc(current.displayName)}" required maxlength="64"></label>
                    <label class="form-field"><span>基础角色 *</span><select class="input" name="role">${Object.entries(ROLE_LABELS).map(([code, label]) => `<option value="${code}"${code === current.role ? ' selected' : ''}>${label}</option>`).join('')}</select></label>
                    <label class="form-field"><span>绑定人员档案</span><select class="input" name="personCode"><option value="">不绑定</option>${personOptions}</select><small>OPERATOR 必须绑定；报工记录归属该人员。</small></label>
                    ${creating ? `<label class="form-field full"><span>初始密码 *</span><input class="input" type="password" name="password" required minlength="8" maxlength="72" autocomplete="new-password"><small>至少 8 位；首次交付后应由本人修改。</small></label>` : ''}
                    <label class="form-field"><span>数据范围</span><select class="input" name="dataScope">${Object.entries(SCOPE_LABELS).map(([code, label]) => `<option value="${code}"${code === current.dataScope ? ' selected' : ''}>${label}</option>`).join('')}</select></label>
                    <label class="form-field"><span>账号状态</span><span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>允许登录和使用系统</span></span></label>
                </div>
                <div class="form-section">
                    <div class="form-section-title">岗位权限包（可多选，权限取并集）</div>
                    <div class="check-grid">${state.positions.map(position => `<label class="check-item compact">
                        <input type="checkbox" name="positionCodes" value="${Aps.esc(position.code)}" ${selectedPositions.has(position.code) ? 'checked' : ''}>
                        <span>${Aps.esc(position.name)}<small class="check-desc">${Aps.esc(position.code)} · ${position.permissions.length} 项</small></span>
                    </label>`).join('')}</div>
                </div>
                <div class="form-section scope-box">
                    <div class="scope-box-title">产线范围（数据范围含 LINE 时使用）</div>
                    <div class="check-grid">${state.options.lines.map(line => `<label class="check-item compact">
                        <input type="checkbox" name="lineScopes" value="${Aps.esc(line.code)}" ${selectedLines.has(line.code) ? 'checked' : ''}>
                        <span>${Aps.esc(line.name)}<small class="check-desc">${Aps.esc(line.code)}</small></span>
                    </label>`).join('') || '<span class="muted">暂无启用产线</span>'}</div>
                </div>
                <div class="form-section">
                    <div class="form-section-title">个人权限覆盖</div>
                    <div class="form-hint">“继承”表示使用基础角色和岗位包结果；ALLOW 额外允许，DENY 最终拒绝（即使其他岗位授予）。</div>
                    <div class="permission-editor">${renderPermissionOverrides(overrides, current.permissions || [])}</div>
                </div>
            </form>`;
        const footer = `<button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="userForm">${creating ? '创建账号' : '保存授权'}</button>`;
        const content = Aps.openModal(creating ? '新建登录账号' : `编辑账号 · ${current.username}`, body, footer);
        const form = content.querySelector('#userForm');
        form.elements.role.addEventListener('change', () => {
            if (form.elements.role.value === 'OPERATOR' && form.elements.dataScope.value === 'ALL') {
                form.elements.dataScope.value = 'SELF';
            }
        });
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            if (!form.reportValidity()) return;
            const submit = content.querySelector('[type="submit"][form="userForm"]');
            const payload = {
                displayName: form.elements.displayName.value.trim(),
                role: form.elements.role.value,
                personCode: form.elements.personCode.value || null,
                dataScope: form.elements.dataScope.value,
                active: form.elements.active.checked,
                positionCodes: checkedValues(form, 'positionCodes'),
                lineScopes: checkedValues(form, 'lineScopes'),
                overrides: collectOverrides(form)
            };
            if (creating) {
                payload.username = form.elements.username.value.trim();
                payload.password = form.elements.password.value;
            }
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api(creating ? '/api/admin/users' : `/api/admin/users/${user.id}`, {
                    method: creating ? 'POST' : 'PUT', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast(creating ? '账号已创建' : '账号与授权已保存', 'success');
                await loadAll();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function openTemplatePicker() {
        if (!state.templates.length) {
            Aps.toast('暂无可用账号模板', 'error');
            return;
        }
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="templatePickerForm">
                <div class="form-hint" style="margin-bottom:10px;">
                    模板 = 基础角色（PLANNER/OPERATOR）继承全部角色权限，再叠加岗位包与个人 DENY 收窄；
                    这些预置组合依据企业职权访谈的“设计建议”，不代表企业已发布授权，建号后仍可逐账号微调。
                </div>
                <div class="template-list">${state.templates.map(template => {
                    const denyCount = (template.overrides || []).filter(item => item.effect === 'DENY').length;
                    const allowCount = (template.overrides || []).length - denyCount;
                    return `<label class="template-option">
                        <input type="radio" name="templateCode" value="${Aps.esc(template.code)}" required>
                        <div>
                            <div class="template-name">${Aps.esc(template.name)}
                                <small>${Aps.esc(ROLE_LABELS[template.baseRole] || template.baseRole)} · ${Aps.esc(SCOPE_LABELS[template.dataScope] || template.dataScope)}</small>
                            </div>
                            <div class="template-desc">${Aps.esc(template.description || '')}</div>
                            <div class="template-meta">岗位包：${(template.positionCodes || []).map(code => Aps.esc(state.positions.find(p => p.code === code)?.name || code)).join('、') || '无'}
                                · 覆盖：${denyCount} 项 DENY${allowCount ? `、${allowCount} 项 ALLOW` : ''}</div>
                        </div>
                    </label>`;
                }).join('')}</div>
                <div class="form-grid" style="margin-top:12px;">
                    <label class="form-field"><span>登录账号 *</span><input class="input" name="username" required minlength="3" maxlength="64" pattern="[A-Za-z0-9_.\\-]{3,64}"></label>
                    <label class="form-field"><span>显示姓名 *</span><input class="input" name="displayName" required maxlength="64"></label>
                    <label class="form-field full"><span>初始密码 *</span><input class="input" type="password" name="password" required minlength="8" maxlength="72" autocomplete="new-password"><small>至少 8 位；交付后应由本人修改。</small></label>
                    <label class="form-field"><span>绑定人员档案</span><select class="input" name="personCode"><option value="">不绑定</option>${state.options.people.map(person => `<option value="${Aps.esc(person.code)}">${Aps.esc(person.name)}（${Aps.esc(person.code)}）</option>`).join('')}</select><small>基础角色为操作员且不兼任全厂职能岗位时必须绑定。</small></label>
                    <label class="form-field"><span>限定产线（数据范围含 LINE 时生效）</span><div class="check-grid">${state.options.lines.map(line => `<label class="check-item compact"><input type="checkbox" name="lineScopes" value="${Aps.esc(line.code)}"><span>${Aps.esc(line.name)}</span></label>`).join('') || '<span class="muted">暂无启用产线</span>'}</div></label>
                </div>
            </form>`;
        const footer = `<button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="templatePickerForm">按模板创建</button>`;
        const content = Aps.openModal('按岗位模板创建账号', body, footer);
        const form = content.querySelector('#templatePickerForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            if (!form.reportValidity()) return;
            const submit = content.querySelector('[type="submit"][form="templatePickerForm"]');
            const payload = {
                templateCode: new FormData(form).get('templateCode'),
                username: String(form.elements.username.value).trim(),
                displayName: form.elements.displayName.value.trim(),
                password: form.elements.password.value,
                personCode: form.elements.personCode.value || null,
                lineScopes: checkedValues(form, 'lineScopes')
            };
            Aps.setBusy(submit, true, '创建中…');
            try {
                await Aps.api('/api/admin/users/from-template', {
                    method: 'POST', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast('已按模板创建账号', 'success');
                await loadAll();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function renderPermissionOverrides(overrides, effective) {
        const groups = groupPermissions();
        return [...groups.entries()].map(([module, permissions]) => {
            const hasOverride = permissions.some(permission => overrides.has(permission.code));
            return `<details class="permission-group"${hasOverride ? ' open' : ''}>
                <summary>${Aps.esc(MODULE_LABELS[module] || module)} · ${permissions.length} 项</summary>
                <div class="permission-group-body">${permissions.map(permission => {
                    const effect = overrides.get(permission.code) || '';
                    return `<div class="override-row">
                        <div><div class="permission-name">${Aps.esc(permission.name)}${effective.includes(permission.code) ? ' <span class="muted">（当前有效）</span>' : ''}</div>
                            <div class="permission-code">${Aps.esc(permission.code)}</div></div>
                        <select class="input" data-permission="${Aps.esc(permission.code)}" aria-label="${Aps.esc(permission.name)}覆盖">
                            <option value=""${effect === '' ? ' selected' : ''}>继承</option>
                            <option value="ALLOW"${effect === 'ALLOW' ? ' selected' : ''}>ALLOW</option>
                            <option value="DENY"${effect === 'DENY' ? ' selected' : ''}>DENY</option>
                        </select>
                    </div>`;
                }).join('')}</div>
            </details>`;
        }).join('');
    }

    function groupPermissions() {
        const groups = new Map();
        state.permissions.forEach(permission => {
            if (!groups.has(permission.module)) groups.set(permission.module, []);
            groups.get(permission.module).push(permission);
        });
        return groups;
    }

    function openPositionEditor(position) {
        const creating = !position;
        const selected = new Set(position?.permissions || []);
        const body = `
            <div data-form-error class="form-error" hidden></div>
            <form id="positionForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field"><span>岗位编码 *</span><input class="input" name="code" value="${Aps.esc(position?.code || '')}" ${creating ? '' : 'readonly'} required minlength="2" maxlength="64" pattern="[A-Za-z0-9_]{2,64}"></label>
                    <label class="form-field"><span>岗位名称 ${creating ? '*' : ''}</span><input class="input" name="name" value="${Aps.esc(position?.name || '')}" ${creating ? 'required' : 'readonly'} maxlength="128"></label>
                    ${creating ? `<label class="form-field full"><span>岗位说明</span><input class="input" name="description" maxlength="512" placeholder="例如：生产副总，负责计划批准和急单决定"></label>
                    <label class="form-field full"><span>从现有岗位复制权限</span><select class="input" name="copyFrom"><option value="">不复制，从空权限开始</option>${state.positions.map(item => `<option value="${Aps.esc(item.code)}">${Aps.esc(item.name)}（${item.permissions.length} 项）</option>`).join('')}</select></label>` : `<div class="form-field full"><span>岗位说明</span><div class="form-hint">${Aps.esc(position.description || '未填写')}</div></div>`}
                </div>
                <div class="form-section"><div class="form-section-title">岗位权限</div>
                    <div class="form-hint">保存后立即影响该岗位所有账号，除非账号有个人 ALLOW/DENY。审批、质量处置等敏感权限应只授予确有职责的岗位。</div>
                    <div class="permission-editor">${renderPositionPermissions(selected)}</div>
                </div>
            </form>`;
        const footer = `<button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="positionForm">${creating ? '创建岗位' : '保存岗位权限'}</button>`;
        const content = Aps.openModal(creating ? '新建岗位权限包' : `编辑岗位 · ${position.name}`, body, footer);
        const form = content.querySelector('#positionForm');
        if (creating) {
            form.elements.copyFrom.addEventListener('change', () => {
                const source = state.positions.find(item => item.code === form.elements.copyFrom.value);
                form.querySelectorAll('input[name="permissions"]').forEach(input => {
                    input.checked = Boolean(source && source.permissions.includes(input.value));
                });
            });
        }
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            if (!form.reportValidity()) return;
            const permissions = checkedValues(form, 'permissions');
            const submit = content.querySelector('[type="submit"][form="positionForm"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                if (creating) {
                    await Aps.api('/api/admin/rbac/positions', {
                        method: 'POST',
                        body: JSON.stringify({
                            code: form.elements.code.value.trim().toUpperCase(),
                            name: form.elements.name.value.trim(),
                            description: form.elements.description.value.trim() || null,
                            permissions
                        })
                    });
                } else {
                    await Aps.api(`/api/admin/rbac/positions/${encodeURIComponent(position.code)}/permissions`, {
                        method: 'PUT', body: JSON.stringify({permissions})
                    });
                }
                Aps.closeModal();
                Aps.toast('岗位权限已保存', 'success');
                await loadAll();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function renderPositionPermissions(selected) {
        return [...groupPermissions().entries()].map(([module, permissions]) => `<details class="permission-group">
            <summary>${Aps.esc(MODULE_LABELS[module] || module)} · ${permissions.length} 项</summary>
            <div class="permission-group-body"><div class="check-grid">${permissions.map(permission => `
                <label class="check-item compact"><input type="checkbox" name="permissions" value="${Aps.esc(permission.code)}" ${selected.has(permission.code) ? 'checked' : ''}>
                <span>${Aps.esc(permission.name)}<small class="check-desc">${Aps.esc(permission.code)}${permission.description ? ` · ${Aps.esc(permission.description)}` : ''}</small></span></label>`).join('')}</div></div>
        </details>`).join('');
    }

    function openPasswordReset(user) {
        const body = `<div data-form-error class="form-error" hidden></div>
            <form id="passwordResetForm"><div class="form-grid">
                <label class="form-field full"><span>为 ${Aps.esc(user.displayName || user.username)} 设置新密码</span>
                <input class="input" type="password" name="newPassword" required minlength="8" maxlength="72" autocomplete="new-password">
                <small>至少 8 位。重置后请通过安全方式告知本人，并提醒其登录后修改。</small></label>
            </div></form>`;
        const footer = `<button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="passwordResetForm">确认重置</button>`;
        const content = Aps.openModal('重置登录密码', body, footer);
        const form = content.querySelector('form');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (!form.reportValidity()) return;
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '提交中…');
            try {
                await Aps.api(`/api/admin/users/${user.id}/reset-password`, {
                    method: 'POST', body: JSON.stringify({newPassword: form.elements.newPassword.value})
                });
                Aps.closeModal();
                Aps.toast('密码已重置', 'success');
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function checkedValues(form, name) {
        return [...form.querySelectorAll(`input[name="${name}"]:checked`)].map(input => input.value);
    }

    function collectOverrides(form) {
        return [...form.querySelectorAll('select[data-permission]')].flatMap(select =>
            select.value ? [{permission: select.dataset.permission, effect: select.value}] : []);
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init, {once: true});
    } else {
        init();
    }
})();
