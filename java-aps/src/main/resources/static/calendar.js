(() => {
    'use strict';

    const API = '/api/master/calendar';
    const MINUTES_PER_DAY = 1440;
    const MAX_END_MINUTE = 2880;
    const WEEKDAYS = [
        {value: 1, label: '周一'},
        {value: 2, label: '周二'},
        {value: 3, label: '周三'},
        {value: 4, label: '周四'},
        {value: 5, label: '周五'},
        {value: 6, label: '周六'},
        {value: 7, label: '周日'}
    ];
    const OVERNIGHT_HINT = '跨夜规则：结束时间早于开始表示次日；结束时间等于开始时也按次日计算。'
        + '若次日结束的钟面时间仍晚于开始，请选择“次日结束”。开始可为 00:00，结束总分钟数最大为 2880（48:00）。';

    const state = {
        directory: null,
        canManage: false,
        loadError: ''
    };

    const el = id => document.getElementById(id);

    function pad(value) {
        return String(value).padStart(2, '0');
    }

    function parseTimeInput(value) {
        const match = /^(\d{2}):(\d{2})$/.exec(String(value || ''));
        if (!match) return NaN;
        const hour = Number(match[1]);
        const minute = Number(match[2]);
        if (hour > 23 || minute > 59) return NaN;
        return hour * 60 + minute;
    }

    function timeInputValue(minutes) {
        const value = Number(minutes);
        if (!Number.isInteger(value) || value < 0) return '';
        const clock = ((value % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY;
        return `${pad(Math.floor(clock / 60))}:${pad(clock % 60)}`;
    }

    function formatMinutes(minutes) {
        const value = Number(minutes);
        if (!Number.isInteger(value) || value < 0) return '—';
        return `${pad(Math.floor(value / 60))}:${pad(value % 60)}`;
    }

    function formatEndMinutes(minutes) {
        const value = Number(minutes);
        const absolute = formatMinutes(value);
        if (!Number.isInteger(value) || value < MINUTES_PER_DAY) return absolute;
        if (value < MAX_END_MINUTE) {
            return `${absolute}（次日 ${formatMinutes(value - MINUTES_PER_DAY)}）`;
        }
        return `${absolute}（钟面 ${formatMinutes(value - MAX_END_MINUTE)}）`;
    }

    function formatDuration(minutes) {
        if (!Number.isInteger(minutes) || minutes <= 0) return '—';
        const hours = Math.floor(minutes / 60);
        const rest = minutes % 60;
        if (hours && rest) return `${hours} 小时 ${rest} 分`;
        if (hours) return `${hours} 小时`;
        return `${rest} 分钟`;
    }

    function normalizeDirectory(data) {
        return {
            shifts: Array.isArray(data?.shifts) ? data.shifts : [],
            exceptions: Array.isArray(data?.exceptions) ? data.exceptions : []
        };
    }

    function weekdayLabel(value) {
        return WEEKDAYS.find(item => item.value === Number(value))?.label || `星期 ${value}`;
    }

    function emptyRow(message, colspan) {
        return `<tr><td class="empty" colspan="${colspan}">${Aps.esc(message)}</td></tr>`;
    }

    function syncPermissionUi() {
        el('createShiftBtn').hidden = !state.canManage;
        el('createExceptionBtn').hidden = !state.canManage;
        el('shiftActionHead').hidden = !state.canManage;
        el('exceptionActionHead').hidden = !state.canManage;
    }

    function render() {
        const actionColumns = state.canManage ? 1 : 0;
        if (!state.directory) {
            const message = state.loadError
                ? `日历读取失败：${state.loadError}`
                : '正在读取…';
            el('shiftSub').textContent = state.loadError ? '读取失败' : '正在读取…';
            el('shiftBody').innerHTML = emptyRow(message, 5 + actionColumns);
            el('exceptionBody').innerHTML = emptyRow(message, 4 + actionColumns);
            return;
        }

        const shifts = [...state.directory.shifts].sort((a, b) =>
            Number(a.weekday) - Number(b.weekday)
            || Number(a.startMinute) - Number(b.startMinute)
            || Number(a.id) - Number(b.id));
        const activeCount = shifts.filter(shift => shift.active).length;
        el('shiftSub').textContent = `共 ${shifts.length} 条周班次，${activeCount} 条启用；跨夜结束显示为 24:00 以上的绝对时间。`;
        el('shiftBody').innerHTML = shifts.length ? shifts.map(shift => {
            const actions = state.canManage ? `<td class="row-actions">
                <button class="btn small" type="button" data-edit-shift="${Aps.esc(shift.id)}">编辑</button>
            </td>` : '';
            return `<tr>
                <td><strong>${Aps.esc(weekdayLabel(shift.weekday))}</strong></td>
                <td>${Aps.esc(formatMinutes(shift.startMinute))}</td>
                <td>${Aps.esc(formatEndMinutes(shift.endMinute))}</td>
                <td>${Aps.esc(formatDuration(Number(shift.endMinute) - Number(shift.startMinute)))}</td>
                <td>${Aps.pill(shift.active ? '启用' : '停用', shift.active ? 'green' : 'gray')}</td>
                ${actions}
            </tr>`;
        }).join('') : emptyRow('暂无周班次，请先新建', 5 + actionColumns);

        const exceptions = [...state.directory.exceptions].sort((a, b) =>
            String(a.exceptionDate || '').localeCompare(String(b.exceptionDate || ''))
            || Number(a.id) - Number(b.id));
        el('exceptionBody').innerHTML = exceptions.length ? exceptions.map(exception => {
            const working = Boolean(exception.working);
            let workTime = '<span class="muted">—</span>';
            if (working && exception.startMinute != null && exception.endMinute != null) {
                workTime = `${Aps.esc(formatMinutes(exception.startMinute))} 至 ${Aps.esc(formatEndMinutes(exception.endMinute))}`;
            } else if (working) {
                workTime = '<span class="text-red">时段不完整</span>';
            }
            const note = exception.note
                ? Aps.esc(exception.note)
                : '<span class="muted">—</span>';
            const actions = state.canManage ? `<td class="row-actions">
                <div class="form-check-row">
                    <button class="btn small" type="button" data-edit-exception="${Aps.esc(exception.id)}">编辑</button>
                    <button class="btn small danger-ghost" type="button" data-delete-exception="${Aps.esc(exception.id)}">删除</button>
                </div>
            </td>` : '';
            return `<tr>
                <td><span class="machine-code">${Aps.esc(Aps.fmtDate(exception.exceptionDate))}</span></td>
                <td>${Aps.pill(working ? '工作日' : '非工作日', working ? 'green' : 'gray')}</td>
                <td>${workTime}</td>
                <td>${note}</td>
                ${actions}
            </tr>`;
        }).join('') : emptyRow('暂无日期例外；未列出的日期按周班次执行', 4 + actionColumns);
    }

    async function load() {
        const refresh = el('refreshBtn');
        state.loadError = '';
        Aps.setBusy(refresh, true, '读取中…');
        try {
            state.directory = normalizeDirectory(await Aps.api(API));
            render();
        } catch (error) {
            state.loadError = error.message || '请稍后重试';
            Aps.toast(error.message || '日历读取失败', 'warn');
            render();
        } finally {
            Aps.setBusy(refresh, false);
        }
    }

    function validationError(message, fieldName) {
        const error = new Error(message);
        if (fieldName) error.fieldErrors = {[fieldName]: message};
        return error;
    }

    function endDayOptions(selected) {
        const options = [
            ['auto', '自动判断（结束不晚于开始时加 1440 分钟）'],
            ['1440', '次日结束（结束钟面 + 1440 分钟）'],
            ['2880', '48:00 上限（结束钟面 + 2880 分钟，通常选 00:00）']
        ];
        return options.map(([value, label]) =>
            `<option value="${value}"${value === selected ? ' selected' : ''}>${label}</option>`).join('');
    }

    function selectedEndMode(endMinute) {
        const end = Number(endMinute);
        if (Number.isInteger(end) && end >= MAX_END_MINUTE) return '2880';
        if (Number.isInteger(end) && end >= MINUTES_PER_DAY) return '1440';
        return 'auto';
    }

    function calculateEndMinute(startMinute, endClockMinute, mode) {
        if (mode === '1440') return endClockMinute + MINUTES_PER_DAY;
        if (mode === '2880') return endClockMinute + MAX_END_MINUTE;
        return endClockMinute <= startMinute
            ? endClockMinute + MINUTES_PER_DAY
            : endClockMinute;
    }

    function readStartMinute(form) {
        const value = parseTimeInput(form.elements.startMinute.value);
        if (!Number.isInteger(value) || value < 0 || value > 1439) {
            throw validationError('开始时间必须是 00:00 至 23:59', 'startMinute');
        }
        return value;
    }

    function readEndMinute(form, startMinute) {
        const clock = parseTimeInput(form.elements.endMinute.value);
        if (!Number.isInteger(clock) || clock < 0 || clock > 1439) {
            throw validationError('结束时间必须是有效的 HH:mm 时间', 'endMinute');
        }
        const mode = form.elements.endDayOffset.value;
        const end = calculateEndMinute(startMinute, clock, mode);
        if (end <= startMinute) {
            throw validationError('结束时间必须晚于开始时间；跨夜结束请按次日口径填写', 'endMinute');
        }
        if (end > MAX_END_MINUTE) {
            throw validationError('结束总分钟数不能超过 2880；48:00 口径通常只搭配 00:00', 'endMinute');
        }
        return end;
    }

    function refreshTimePreview(form) {
        const preview = form.querySelector('[data-time-preview]');
        if (!preview) return;
        if (form.elements.working && !form.elements.working.checked) {
            preview.textContent = '非工作日提交时会清空开始和结束时间。';
            return;
        }
        const start = parseTimeInput(form.elements.startMinute.value);
        const endClock = parseTimeInput(form.elements.endMinute.value);
        if (!Number.isInteger(start) || !Number.isInteger(endClock)) {
            preview.textContent = '填写开始和结束时间后，这里显示换算后的分钟数与实际时长。';
            return;
        }
        const end = calculateEndMinute(start, endClock, form.elements.endDayOffset.value);
        if (end <= start || end > MAX_END_MINUTE) {
            preview.textContent = '当前结束口径无效，请检查跨夜选项和 2880 分钟上限。';
            return;
        }
        preview.textContent = `提交换算：开始 ${start} 分钟，结束 ${end} 分钟（${formatEndMinutes(end)}），时长 ${formatDuration(end - start)}。`;
    }

    function bindTimePreview(form) {
        ['startMinute', 'endMinute', 'endDayOffset'].forEach(name => {
            const field = form.elements[name];
            field.addEventListener('input', () => refreshTimePreview(form));
            field.addEventListener('change', () => refreshTimePreview(form));
        });
        refreshTimePreview(form);
    }

    function submitForm(content, form, url, method, successMessage, buildPayload) {
        const submit = content.querySelector('.modal-foot [type="submit"]');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            if (!form.reportValidity()) return;

            let payload;
            try {
                payload = buildPayload(form);
            } catch (error) {
                Aps.showFormError(content, error);
                return;
            }

            Aps.setBusy(submit, true, '保存中…');
            try {
                const data = await Aps.api(url, {
                    method,
                    body: JSON.stringify(payload)
                });
                state.directory = normalizeDirectory(data);
                state.loadError = '';
                Aps.closeModal();
                Aps.toast(successMessage, 'success');
                render();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function openShiftEditor(shift) {
        if (!state.canManage) return;
        const creating = !shift;
        const current = shift || {
            weekday: 1,
            startMinute: null,
            endMinute: null,
            active: true
        };
        const endMode = selectedEndMode(current.endMinute);
        const body = `
            <div class="form-error" data-form-error hidden></div>
            <form id="shiftForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field"><span>星期 *</span>
                        <select class="input" name="weekday" required>
                            ${WEEKDAYS.map(item => `<option value="${item.value}"${Number(current.weekday) === item.value ? ' selected' : ''}>${item.label}</option>`).join('')}
                        </select>
                    </label>
                    <label class="form-field"><span>状态</span>
                        <span class="check-item compact"><input type="checkbox" name="active" ${current.active ? 'checked' : ''}><span>启用该周班次</span></span>
                    </label>
                    <label class="form-field"><span>开始时间 *</span>
                        <input class="input" type="time" name="startMinute" min="00:00" max="23:59" step="60" required value="${Aps.esc(timeInputValue(current.startMinute))}">
                    </label>
                    <label class="form-field"><span>结束时间 *</span>
                        <input class="input" type="time" name="endMinute" min="00:00" max="23:59" step="60" required value="${Aps.esc(timeInputValue(current.endMinute))}">
                    </label>
                    <label class="form-field full"><span>结束日期口径</span>
                        <select class="input" name="endDayOffset">${endDayOptions(endMode)}</select>
                        <small class="form-hint">${OVERNIGHT_HINT}</small>
                    </label>
                </div>
                <div class="form-hint" data-time-preview></div>
            </form>`;
        const content = Aps.openModal(creating ? '新建周班次' : '编辑周班次', body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="shiftForm">${creating ? '创建班次' : '保存班次'}</button>`);
        const form = content.querySelector('#shiftForm');
        bindTimePreview(form);

        const url = creating
            ? `${API}/shifts`
            : `${API}/shifts/${encodeURIComponent(shift.id)}`;
        submitForm(content, form, url, creating ? 'POST' : 'PUT',
            creating ? '周班次已创建' : '周班次已保存', formElement => {
                const start = readStartMinute(formElement);
                const end = readEndMinute(formElement, start);
                return {
                    weekday: Number(formElement.elements.weekday.value),
                    startMinute: start,
                    endMinute: end,
                    active: formElement.elements.active.checked
                };
            });
    }

    function openExceptionEditor(exception) {
        if (!state.canManage) return;
        const creating = !exception;
        const current = exception || {
            exceptionDate: '',
            working: false,
            startMinute: null,
            endMinute: null,
            note: ''
        };
        const working = Boolean(current.working);
        const endMode = selectedEndMode(current.endMinute);
        const body = `
            <div class="form-error" data-form-error hidden></div>
            <form id="exceptionForm" autocomplete="off">
                <div class="form-grid">
                    <label class="form-field"><span>日期 *</span>
                        <input class="input" type="date" name="exceptionDate" required maxlength="10" value="${Aps.esc(Aps.fmtDate(current.exceptionDate) === '—' ? '' : current.exceptionDate)}">
                    </label>
                    <label class="form-field"><span>安排类型</span>
                        <span class="check-item compact"><input type="checkbox" name="working" ${working ? 'checked' : ''}><span>工作日；不勾选则为非工作日</span></span>
                    </label>
                </div>
                <div class="form-grid" id="exceptionTimeFields">
                    <label class="form-field"><span>开始时间 *</span>
                        <input class="input" type="time" name="startMinute" min="00:00" max="23:59" step="60" value="${working ? Aps.esc(timeInputValue(current.startMinute)) : ''}">
                    </label>
                    <label class="form-field"><span>结束时间 *</span>
                        <input class="input" type="time" name="endMinute" min="00:00" max="23:59" step="60" value="${working ? Aps.esc(timeInputValue(current.endMinute)) : ''}">
                    </label>
                    <label class="form-field full"><span>结束日期口径</span>
                        <select class="input" name="endDayOffset">${endDayOptions(endMode)}</select>
                        <small class="form-hint">${OVERNIGHT_HINT}</small>
                    </label>
                </div>
                <label class="form-field"><span>说明（最多 256 字）</span>
                    <textarea class="input" name="note" rows="3" maxlength="256" placeholder="例如：设备检修、法定节假日、临时加班">${Aps.esc(current.note || '')}</textarea>
                </label>
                <div class="form-hint" data-time-preview></div>
            </form>`;
        const content = Aps.openModal(creating ? '新建日期例外' : '编辑日期例外', body,
            `<button class="btn" type="button" data-modal-close>取消</button>
             <button class="btn primary" type="submit" form="exceptionForm">${creating ? '创建例外' : '保存例外'}</button>`);
        const form = content.querySelector('#exceptionForm');
        const workingCheckbox = form.elements.working;
        const timeFields = content.querySelector('#exceptionTimeFields');
        const timeControls = ['startMinute', 'endMinute', 'endDayOffset']
            .map(name => form.elements[name]);

        function syncWorkingFields() {
            const isWorking = workingCheckbox.checked;
            timeFields.hidden = !isWorking;
            form.elements.startMinute.required = isWorking;
            form.elements.endMinute.required = isWorking;
            timeControls.forEach(control => {
                control.disabled = !isWorking;
            });
            if (!isWorking) {
                form.elements.startMinute.value = '';
                form.elements.endMinute.value = '';
                form.elements.endDayOffset.value = 'auto';
            }
            refreshTimePreview(form);
        }

        workingCheckbox.addEventListener('change', syncWorkingFields);
        bindTimePreview(form);
        syncWorkingFields();

        const url = creating
            ? `${API}/exceptions`
            : `${API}/exceptions/${encodeURIComponent(exception.id)}`;
        submitForm(content, form, url, creating ? 'POST' : 'PUT',
            creating ? '日期例外已创建' : '日期例外已保存', formElement => {
                const isWorking = formElement.elements.working.checked;
                const note = formElement.elements.note.value.trim();
                if (note.length > 256) {
                    throw validationError('说明不能超过 256 字', 'note');
                }
                const exceptionDate = formElement.elements.exceptionDate.value;
                if (!/^\d{4}-\d{2}-\d{2}$/.test(exceptionDate)) {
                    throw validationError('请选择有效日期（YYYY-MM-DD）', 'exceptionDate');
                }
                const payload = {
                    exceptionDate,
                    working: isWorking,
                    startMinute: null,
                    endMinute: null,
                    note: note || null
                };
                if (isWorking) {
                    const start = readStartMinute(formElement);
                    payload.startMinute = start;
                    payload.endMinute = readEndMinute(formElement, start);
                }
                return payload;
            });
    }

    async function deleteException(exception, button) {
        if (!state.canManage || !exception) return;
        const date = Aps.fmtDate(exception.exceptionDate);
        if (!window.confirm(`确认删除 ${date} 的日期例外？删除后该日期将按周班次执行。`)) return;

        Aps.setBusy(button, true, '删除中…');
        try {
            const data = await Aps.api(`${API}/exceptions/${encodeURIComponent(exception.id)}`, {
                method: 'DELETE'
            });
            state.directory = normalizeDirectory(data);
            state.loadError = '';
            Aps.toast('日期例外已删除', 'success');
            render();
        } catch (error) {
            Aps.toast(error.message || '删除失败，请稍后重试', 'warn');
        } finally {
            Aps.setBusy(button, false);
        }
    }

    function bindEvents() {
        el('refreshBtn').addEventListener('click', load);
        el('createShiftBtn').addEventListener('click', () => openShiftEditor(null));
        el('createExceptionBtn').addEventListener('click', () => openExceptionEditor(null));

        el('shiftBody').addEventListener('click', event => {
            if (!state.canManage) return;
            const button = event.target.closest('[data-edit-shift]');
            if (!button) return;
            const shift = state.directory?.shifts.find(item =>
                String(item.id) === button.dataset.editShift);
            if (shift) openShiftEditor(shift);
        });

        el('exceptionBody').addEventListener('click', event => {
            if (!state.canManage) return;
            const editButton = event.target.closest('[data-edit-exception]');
            if (editButton) {
                const exception = state.directory?.exceptions.find(item =>
                    String(item.id) === editButton.dataset.editException);
                if (exception) openExceptionEditor(exception);
                return;
            }
            const deleteButton = event.target.closest('[data-delete-exception]');
            if (!deleteButton) return;
            const exception = state.directory?.exceptions.find(item =>
                String(item.id) === deleteButton.dataset.deleteException);
            deleteException(exception, deleteButton);
        });
    }

    bindEvents();
    syncPermissionUi();
    load();
    Aps.whenUserReady().then(() => {
        state.canManage = Aps.hasPermission('master:edit');
        syncPermissionUi();
        render();
    });
})();
