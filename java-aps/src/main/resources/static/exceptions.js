(() => {
    'use strict';

    const state = {equipment: [], people: [], downtime: [], leave: [], now: new Date(), lastTrigger: 'EQUIPMENT_FAILURE'};
    const el = id => document.getElementById(id);

    async function load() {
        try {
            const directory = await Aps.api('/api/master/resources');
            state.equipment = directory.equipment || [];
            state.people = directory.people || [];
            if (directory.loadedAt) state.now = new Date(directory.loadedAt);
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
        await Promise.all([loadDowntime(), loadLeave()]);
    }

    async function loadDowntime() {
        try {
            state.downtime = await Aps.api('/api/resources/downtime');
            renderDowntime();
        } catch (error) {
            el('downtimeBody').innerHTML = `<tr><td colspan="6" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    async function loadLeave() {
        try {
            state.leave = await Aps.api('/api/resources/leave');
            renderLeave();
        } catch (error) {
            el('leaveBody').innerHTML = `<tr><td colspan="6" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function exceptionStatus(record) {
        if (record.cancelled) return {label: '已取消 / 已恢复', className: 'gray', releasable: false};
        const start = new Date(record.startAt).getTime();
        const end = new Date(record.endAt).getTime();
        const now = state.now.getTime();
        if (end <= now) return {label: '已结束', className: 'gray', releasable: false};
        if (start > now) return {label: '未来计划', className: 'blue', releasable: true, future: true};
        return {label: '进行中', className: 'red', releasable: true, future: false};
    }

    function resourceName(type, code) {
        const list = type === 'equipment' ? state.equipment : state.people;
        const resource = list.find(item => item.code === code);
        return resource ? `${code} · ${resource.name || ''}` : code;
    }

    function releaseButton(type, record, status) {
        if (!status.releasable || document.body.dataset.role === 'OPERATOR') return '—';
        return `<button class="btn small" data-release-type="${type}" data-release-id="${record.id}" type="button">
            ${status.future ? '取消记录' : '提前恢复'}</button>`;
    }

    function bindReleaseButtons() {
        document.querySelectorAll('[data-release-id]').forEach(button => {
            button.addEventListener('click', async () => {
                const type = button.dataset.releaseType;
                const id = button.dataset.releaseId;
                const action = button.textContent.trim();
                if (!window.confirm(`确认${action}？\n\n系统会保留原记录；后续重新试排才会使用恢复后的可用时间。`)) return;
                Aps.setBusy(button, true);
                try {
                    await Aps.api(`/api/resources/${type === 'downtime' ? 'downtime' : 'leave'}/${id}/release`, {method: 'POST'});
                    Aps.toast(`${action}成功，请重新生成试排`, 'success');
                    if (type === 'downtime') await loadDowntime();
                    else await loadLeave();
                } catch (error) {
                    Aps.toast(error.message, 'warn');
                    Aps.setBusy(button, false);
                }
            });
        });
    }

    function renderDowntime() {
        el('downtimeBody').innerHTML = state.downtime.length ? state.downtime.map(record => {
            const status = exceptionStatus(record);
            const kind = {failure: '故障', maintenance: '保养', other: '其他'}[record.kind] || record.kind || '其他';
            return `<tr>
                <td><span class="machine-code">${Aps.esc(resourceName('equipment', record.equipmentCode))}</span></td>
                <td class="nowrap">${Aps.fmtDateTime(record.startAt)}</td>
                <td class="nowrap">${Aps.fmtDateTime(record.endAt)}</td>
                <td><span class="pill gray">${Aps.esc(kind)}</span><div class="product-sub reason-text">${Aps.esc(record.reason)}</div></td>
                <td>${Aps.pill(status.label, status.className)}</td>
                <td>${releaseButton('downtime', record, status)}</td>
            </tr>`;
        }).join('') : '<tr><td colspan="6" class="empty">暂无停机记录</td></tr>';
        bindReleaseButtons();
    }

    function renderLeave() {
        el('leaveBody').innerHTML = state.leave.length ? state.leave.map(record => {
            const status = exceptionStatus(record);
            return `<tr>
                <td><span class="machine-code">${Aps.esc(resourceName('people', record.personCode))}</span></td>
                <td class="nowrap">${Aps.fmtDateTime(record.startAt)}</td>
                <td class="nowrap">${Aps.fmtDateTime(record.endAt)}</td>
                <td><div class="reason-text">${Aps.esc(record.reason)}</div></td>
                <td>${Aps.pill(status.label, status.className)}</td>
                <td>${releaseButton('leave', record, status)}</td>
            </tr>`;
        }).join('') : '<tr><td colspan="6" class="empty">暂无请假记录</td></tr>';
        bindReleaseButtons();
    }

    function openDowntimeForm() {
        if (!state.equipment.length) {
            Aps.toast('设备主数据尚未加载，请刷新后重试', 'warn');
            return;
        }
        const start = Aps.dateTimeOffset(0, true);
        const end = Aps.dateTimeOffset(4, true);
        const content = Aps.openModal('登记设备停机 / 故障', `<form id="downtimeForm"><div class="form-grid">
            <label class="form-field full"><span class="form-label">设备</span><select class="select" name="equipmentCode" required>
                ${state.equipment.map(item => `<option value="${Aps.esc(item.code)}">${Aps.esc(item.code)} · ${Aps.esc(item.name || '')} · ${Aps.esc(item.machineGroup || '')}</option>`).join('')}
            </select></label>
            <label class="form-field full"><span class="form-label">类型</span><select class="select" name="kind">
                <option value="failure">故障</option><option value="maintenance">计划保养</option><option value="other">其他停机</option>
            </select></label>
            <label class="form-field"><span class="form-label">开始时间</span><input class="input" type="datetime-local" name="startAt" value="${start}" required></label>
            <label class="form-field"><span class="form-label">预计结束时间</span><input class="input" type="datetime-local" name="endAt" value="${end}" required></label>
            <label class="form-field full"><span class="form-label">原因</span><input class="input" name="reason" maxlength="256" placeholder="例如：主轴异常，等待维修确认" required></label>
        </div><div class="form-hint preview-hint">保存后只影响后续试排。若停机已经结束，可先保存实际区间；进行中的记录可使用“提前恢复”。</div>
        <div class="form-error" data-form-error hidden></div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="downtimeForm">保存停机记录</button>`);
        bindForm(content, 'downtimeForm', '/api/resources/downtime', () => {
            state.lastTrigger = 'EQUIPMENT_FAILURE';
            return loadDowntime();
        });
    }

    function openLeaveForm() {
        if (!state.people.length) {
            Aps.toast('人员主数据尚未加载，请刷新后重试', 'warn');
            return;
        }
        const start = Aps.dateTimeOffset(0, true);
        const end = Aps.dateTimeOffset(8, true);
        const content = Aps.openModal('登记人员请假', `<form id="leaveForm"><div class="form-grid">
            <label class="form-field full"><span class="form-label">人员</span><select class="select" name="personCode" required>
                ${state.people.map(item => `<option value="${Aps.esc(item.code)}">${Aps.esc(item.code)} · ${Aps.esc(item.name || '')}</option>`).join('')}
            </select></label>
            <label class="form-field"><span class="form-label">开始时间</span><input class="input" type="datetime-local" name="startAt" value="${start}" required></label>
            <label class="form-field"><span class="form-label">结束时间</span><input class="input" type="datetime-local" name="endAt" value="${end}" required></label>
            <label class="form-field full"><span class="form-label">请假原因</span><input class="input" name="reason" maxlength="256" placeholder="例如：临时请假，已通知班组长" required></label>
        </div><div class="form-hint preview-hint">排产会同时检查人员资格和请假区间；保存请假不会自动取消或移动已发布任务。</div>
        <div class="form-error" data-form-error hidden></div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="leaveForm">保存请假记录</button>`);
        bindForm(content, 'leaveForm', '/api/resources/leave', () => {
            state.lastTrigger = 'PERSON_LEAVE';
            return loadLeave();
        });
    }

    function bindForm(content, formId, url, reload) {
        content.querySelectorAll('[data-modal-close]').forEach(button => button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector(`#${formId}`);
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const data = Object.fromEntries(new FormData(form).entries());
            if (data.endAt <= data.startAt) {
                const error = new Error('结束时间必须晚于开始时间');
                error.fieldErrors = {endAt: error.message};
                Aps.showFormError(content, error);
                return;
            }
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api(url, {method: 'POST', body: JSON.stringify(data)});
                Aps.closeModal();
                Aps.toast('异常记录已保存；请重新试排并对比影响', 'success');
                await reload();
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    function openExceptionPreview() {
        ScheduleUi.openPreviewDialog({
            triggerType: state.lastTrigger,
            onCreated: detail => {
                window.location.href = `/gantt.html?run=${detail.run.id}`;
            }
        });
    }

    el('addDowntimeTop').addEventListener('click', openDowntimeForm);
    el('addDowntimeBtn').addEventListener('click', openDowntimeForm);
    el('addLeaveTop').addEventListener('click', openLeaveForm);
    el('addLeaveBtn').addEventListener('click', openLeaveForm);
    el('exceptionPreviewBtn').addEventListener('click', openExceptionPreview);
    el('refreshBtn').addEventListener('click', load);
    load();
})();
