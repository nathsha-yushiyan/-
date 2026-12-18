(() => {
    'use strict';

    const ORDER_STATUS = {
        PLANNED: ['待发出', 'gray'], SENT: ['已发出', 'blue'],
        PARTIALLY_RETURNED: ['部分返厂', 'amber'], RETURNED: ['已全部返厂', 'green'],
        ACCEPTED: ['已验收', 'green'], CANCELLED: ['已取消', 'gray']
    };
    const REWORK_STATUS = {
        SUGGESTED: ['待计划员确认', 'red'],
        OPEN: ['待处理', 'amber'], IN_PROGRESS: ['返工中', 'blue'],
        CLOSED: ['已关闭', 'green'], CANCELLED: ['已取消', 'gray']
    };
    const REWORK_SCHEDULING = {
        PENDING_PLANNER_CONFIRMATION: '检验已判定返工，待计划员确认后追加任务',
        DEMAND_INCLUDED: '已计入排产需求，占用设备产能',
        CLOSED: '返工已完成关闭',
        CANCELLED: '已驳回/取消，不占用产能'
    };
    const EVENT_LABELS = {SENT: '发出', RETURNED: '返厂', ACCEPTED: '验收'};
    const DISPOSITIONS = {RELEASE: '最终放行', CONCESSION: '让步接收', SCRAP: '报废', REWORK: '返工', HOLD: '暂缓'};
    const state = {
        user: null, orders: [], vendors: [], rework: [], suggestions: [], orderOptions: [],
        contexts: new Map()
    };
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'newVendorBtn', 'newOrderBtn', 'newReworkBtn', 'searchBtn', 'resetBtn',
            'productionNoFilter', 'statusFilter', 'vendorFilter', 'orderRows', 'orderSummary',
            'reworkCard', 'reworkRows', 'reworkStatusFilter', 'vendorRows'].forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', refreshAll);
        el.searchBtn.addEventListener('click', loadOrders);
        el.resetBtn.addEventListener('click', resetFilters);
        el.reworkStatusFilter.addEventListener('change', loadRework);
        el.newVendorBtn.addEventListener('click', () => openVendor());
        el.newOrderBtn.addEventListener('click', () => openCreateOrder());
        el.newReworkBtn.addEventListener('click', () => openCreateRework());
        el.orderRows.addEventListener('click', handleOrderAction);
        el.vendorRows.addEventListener('click', handleVendorAction);
        el.reworkRows.addEventListener('click', handleReworkAction);

        state.user = await Aps.whenUserReady();
        if (!state.user) return;
        el.newVendorBtn.hidden = !Aps.hasPermission('outsourcing:edit');
        el.newOrderBtn.hidden = !Aps.hasPermission('outsourcing:edit');
        el.newReworkBtn.hidden = !Aps.hasPermission('rework:manage');
        if (!Aps.hasPermission('rework:manage') && !Aps.hasPermission('quality:view')
            && !Aps.hasPermission('schedule:view')) {
            el.reworkCard.hidden = true;
        }
        await loadVendors();
        await Promise.all([loadOrders(), loadRework()]);

        const params = new URLSearchParams(window.location.search);
        if (params.get('action') === 'rework' && Aps.hasPermission('rework:manage')) {
            await openCreateRework({
                orderId: numberValue(params.get('orderId')),
                lotId: numberValue(params.get('lotId')),
                operationId: numberValue(params.get('operationId')),
                qualityInspectionId: numberValue(params.get('inspectionId'))
            });
        }
    }

    async function refreshAll() {
        await loadVendors();
        await Promise.all([loadOrders(), loadRework()]);
    }

    async function loadVendors() {
        try {
            state.vendors = await Aps.api('/api/outsourcing/vendors?includeInactive=true');
            const selected = el.vendorFilter.value;
            el.vendorFilter.innerHTML = '<option value="">全部厂商</option>' + state.vendors.map(vendor =>
                `<option value="${vendor.id}">${Aps.esc(vendor.name)}${vendor.active ? '' : '（停用）'}</option>`).join('');
            if (selected) el.vendorFilter.value = selected;
            renderVendors();
        } catch (error) {
            el.vendorRows.innerHTML = `<tr><td colspan="5" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function renderVendors() {
        if (!state.vendors.length) {
            el.vendorRows.innerHTML = '<tr><td colspan="5" class="empty">尚无外协厂商</td></tr>';
            return;
        }
        const canEdit = Aps.hasPermission('outsourcing:edit');
        el.vendorRows.innerHTML = state.vendors.map(vendor => `<tr>
            <td><strong>${Aps.esc(vendor.name)}</strong><div class="outsource-sub">#${vendor.id}</div></td>
            <td>${Aps.esc(vendor.contact || '—')}<div class="outsource-sub">${Aps.esc(vendor.phone || '')}</div></td>
            <td>${Aps.esc(vendor.defaultLeadDays)}</td>
            <td>${vendor.active ? Aps.pill('启用', 'green') : Aps.pill('停用', 'gray')}</td>
            <td><div class="outsource-actions">
                ${canEdit ? `<button class="btn small ghost" type="button" data-edit-vendor="${vendor.id}">编辑</button>` : ''}
                ${canEdit && vendor.active ? `<button class="btn small danger-ghost" type="button" data-deactivate-vendor="${vendor.id}">停用</button>` : ''}
            </div></td>
        </tr>`).join('');
    }

    async function loadOrders() {
        const query = new URLSearchParams({limit: '300'});
        if (el.productionNoFilter.value.trim()) query.set('productionNo', el.productionNoFilter.value.trim());
        if (el.statusFilter.value) query.set('status', el.statusFilter.value);
        if (el.vendorFilter.value) query.set('vendorId', el.vendorFilter.value);
        el.orderRows.innerHTML = '<tr><td colspan="7" class="empty">正在读取…</td></tr>';
        try {
            state.orders = await Aps.api(`/api/outsourcing/orders?${query}`);
            renderOrders();
        } catch (error) {
            state.orders = [];
            el.orderRows.innerHTML = `<tr><td colspan="7" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function renderOrders() {
        el.orderSummary.textContent = `本次读取 ${state.orders.length} 张外协单；周期按首次发出到首次返厂计算，内部设备不重复占用。`;
        if (!state.orders.length) {
            el.orderRows.innerHTML = '<tr><td colspan="7" class="empty">没有符合条件的外协单</td></tr>';
            return;
        }
        const canEdit = Aps.hasPermission('outsourcing:edit');
        const canInspect = Aps.hasPermission('quality:inspect');
        el.orderRows.innerHTML = state.orders.map(order => {
            const status = ORDER_STATUS[order.status] || [order.status, 'gray'];
            const returned = ['PARTIALLY_RETURNED', 'RETURNED', 'ACCEPTED'].includes(order.status);
            return `<tr>
                <td><strong>${Aps.esc(order.outsourcingNo)}</strong><div class="outsource-sub">${Aps.esc(order.vendorName)}</div></td>
                <td>${Aps.esc(order.productionNo)}<div class="outsource-sub">${Aps.esc(order.lotNo || '—')} / ${order.seqNo ?? '—'} ${Aps.esc(order.operationName || '')}</div></td>
                <td>${order.qty}<div class="outsource-sub">发出 ${order.sentQty} / 返回 ${order.returnedQty}</div></td>
                <td>${Aps.fmtDateTime(order.sentAt)}<div class="outsource-sub">预计 ${Aps.fmtDateTime(order.expectedReturnAt)}${order.overdue ? ' · 已逾期' : ''}</div></td>
                <td>${Aps.fmtDateTime(order.returnedAt)}<div class="outsource-sub">${order.cycleDays == null ? '周期 —' : `周期 ${order.cycleDays} 天`}</div></td>
                <td>${Aps.pill(status[0] + (order.overdue ? ' · 逾期' : ''), order.overdue ? 'red' : status[1])}<div class="outsource-sub">费用 ${formatMoney(order.cost)}</div></td>
                <td><div class="outsource-actions">
                    <button class="btn small ghost" type="button" data-order-detail="${order.id}">详情</button>
                    ${canEdit && ['PLANNED', 'SENT'].includes(order.status) && order.sentQty < order.qty ? `<button class="btn small" type="button" data-send="${order.id}">登记发出</button>` : ''}
                    ${canEdit && ['SENT', 'PARTIALLY_RETURNED'].includes(order.status) && order.returnedQty < order.sentQty ? `<button class="btn small" type="button" data-return="${order.id}">登记返厂</button>` : ''}
                    ${canEdit && order.status === 'RETURNED' ? `<button class="btn small" type="button" data-accept="${order.id}">验收</button>` : ''}
                    ${canInspect && returned ? `<button class="btn small primary" type="button" data-return-inspection="${order.id}">回厂复检</button>` : ''}
                    ${canEdit ? `<button class="btn small ghost" type="button" data-commercial="${order.id}">费用/交期</button>` : ''}
                </div></td>
            </tr>`;
        }).join('');
    }

    async function loadRework() {
        if (el.reworkCard.hidden) return;
        const canManage = Aps.hasPermission('rework:manage');
        if (!canManage && !Aps.hasPermission('quality:view')
            && !Aps.hasPermission('schedule:view')) return;
        const jobs = [];
        if (canManage || Aps.hasPermission('quality:view')) {
            const endpoint = canManage ? '/api/rework' : '/api/quality/rework';
            const query = new URLSearchParams({limit: '300'});
            if (el.reworkStatusFilter.value) query.set('status', el.reworkStatusFilter.value);
            jobs.push(Aps.api(`${endpoint}?${query}`).then(items => {
                state.rework = items;
            }));
        } else {
            state.rework = [];
        }
        if (Aps.hasPermission('schedule:view')) {
            jobs.push(Aps.api('/api/rework/suggestions?limit=300').then(items => {
                state.suggestions = items;
            }).catch(() => {
                state.suggestions = [];
            }));
        } else {
            state.suggestions = [];
        }
        try {
            await Promise.all(jobs);
            renderRework();
        } catch (error) {
            el.reworkRows.innerHTML = `<tr><td colspan="7" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function mergedReworkTasks() {
        const seen = new Set();
        const merged = [];
        state.suggestions.forEach(task => {
            if (!seen.has(task.id)) {
                seen.add(task.id);
                merged.push(task);
            }
        });
        state.rework.forEach(task => {
            if (!seen.has(task.id)) {
                seen.add(task.id);
                merged.push(task);
            }
        });
        return merged;
    }

    function renderRework() {
        const tasks = mergedReworkTasks();
        if (!tasks.length) {
            el.reworkRows.innerHTML = '<tr><td colspan="7" class="empty">没有符合条件的返工任务</td></tr>';
            return;
        }
        const canManage = Aps.hasPermission('rework:manage');
        const canSchedule = Aps.hasPermission('schedule:edit');
        el.reworkRows.innerHTML = tasks.map(task => {
            const status = REWORK_STATUS[task.status] || [task.status, 'gray'];
            const scheduling = REWORK_SCHEDULING[task.schedulingStatus] || task.schedulingStatus || '';
            return `<tr>
                <td>${Aps.fmtDateTime(task.createdAt)}<div class="outsource-sub">${Aps.esc(task.productionNo)} · #${task.id}</div></td>
                <td>${Aps.esc(task.lotNo || task.lotId)}<div class="outsource-sub">${task.orderOperationId} / lot_operation ${task.lotOperationId ?? '—'}</div></td>
                <td>数量 ${task.qty}<div class="outsource-sub" title="${Aps.esc(task.reason)}">${Aps.esc(task.reason)}</div></td>
                <td>${formatMoney(task.qualityLoss)}<div class="outsource-sub">准备 ${task.setupMinutes ?? 0} / 单件 ${task.unitMinutes ?? 0} 分钟</div></td>
                <td>报工 ${task.sourceReportId ? `#${task.sourceReportId}` : '—'}<div class="outsource-sub">检验 ${task.qualityInspectionId ? `#${task.qualityInspectionId}` : '—'}</div></td>
                <td>${Aps.pill(status[0], status[1])}<div class="outsource-sub">${Aps.esc(scheduling)}</div></td>
                <td><div class="outsource-actions">
                    ${canSchedule && task.status === 'SUGGESTED' ? `<button class="btn small primary" type="button" data-rework-confirm="${task.id}">确认并追加</button><button class="btn small danger-ghost" type="button" data-rework-reject="${task.id}">驳回</button>` : ''}
                    ${canManage && task.status === 'OPEN' ? `<button class="btn small" type="button" data-rework-status="${task.id}" data-next-status="IN_PROGRESS">开始返工</button>` : ''}
                    ${canManage && ['OPEN', 'IN_PROGRESS'].includes(task.status) ? `<button class="btn small primary" type="button" data-rework-status="${task.id}" data-next-status="CLOSED">关闭</button>` : ''}
                    ${canManage && ['OPEN', 'IN_PROGRESS'].includes(task.status) ? `<button class="btn small danger-ghost" type="button" data-rework-status="${task.id}" data-next-status="CANCELLED">取消</button>` : ''}
                </div></td>
            </tr>`;
        }).join('');
    }

    async function handleOrderAction(event) {
        const detail = event.target.closest('[data-order-detail]');
        const send = event.target.closest('[data-send]');
        const returned = event.target.closest('[data-return]');
        const accept = event.target.closest('[data-accept]');
        const inspect = event.target.closest('[data-return-inspection]');
        const commercial = event.target.closest('[data-commercial]');
        if (detail) await openOrderDetail(Number(detail.dataset.orderDetail));
        if (send) openEvent(Number(send.dataset.send), 'SENT');
        if (returned) openEvent(Number(returned.dataset.return), 'RETURNED');
        if (accept) openEvent(Number(accept.dataset.accept), 'ACCEPTED');
        if (inspect) openReturnInspection(Number(inspect.dataset.returnInspection));
        if (commercial) openCommercial(Number(commercial.dataset.commercial));
    }

    async function handleVendorAction(event) {
        const edit = event.target.closest('[data-edit-vendor]');
        const deactivate = event.target.closest('[data-deactivate-vendor]');
        if (edit) openVendor(state.vendors.find(vendor => vendor.id === Number(edit.dataset.editVendor)));
        if (deactivate) {
            const id = Number(deactivate.dataset.deactivateVendor);
            if (!window.confirm('停用后不能用于新建外协单，历史记录仍保留。确认停用？')) return;
            try {
                await Aps.api(`/api/outsourcing/vendors/${id}/deactivate`, {method: 'POST'});
                Aps.toast('厂商已停用', 'success');
                await loadVendors();
            } catch (error) {
                Aps.toast(error.message, 'error');
            }
        }
    }

    async function handleReworkAction(event) {
        const confirmBtn = event.target.closest('[data-rework-confirm]');
        const rejectBtn = event.target.closest('[data-rework-reject]');
        if (confirmBtn) {
            const task = state.suggestions.find(item => item.id === Number(confirmBtn.dataset.reworkConfirm));
            if (task) openConfirmRework(task);
            return;
        }
        if (rejectBtn) {
            const id = Number(rejectBtn.dataset.reworkReject);
            const task = mergedReworkTasks().find(item => item.id === id);
            if (!task) return;
            if (!window.confirm('驳回后该返工建议作废且不占用产能（检验处置记录保留）。确认驳回？')) return;
            try {
                await Aps.api(`/api/rework/${id}/reject?expectedStatus=SUGGESTED`, {method: 'POST'});
                Aps.toast('返工建议已驳回', 'success');
                await loadRework();
            } catch (error) {
                Aps.toast(error.message, 'error');
            }
            return;
        }
        const button = event.target.closest('[data-rework-status]');
        if (!button) return;
        const id = Number(button.dataset.reworkStatus);
        const nextStatus = button.dataset.nextStatus;
        const task = state.rework.find(item => item.id === id);
        if (!task) return;
        const labels = {IN_PROGRESS: '开始返工', CLOSED: '关闭返工', CANCELLED: '取消返工'};
        if (!window.confirm(`确认执行“${labels[nextStatus]}”？状态将按 ${task.status} 并发校验并写审计。`)) return;
        try {
            await Aps.api(`/api/rework/${id}/status`, {
                method: 'POST',
                body: JSON.stringify({status: nextStatus, expectedStatus: task.status})
            });
            Aps.toast('返工状态已更新', 'success');
            await loadRework();
        } catch (error) {
            Aps.toast(error.message, 'error');
        }
    }

    async function openOrderDetail(id) {
        try {
            const order = await Aps.api(`/api/outsourcing/orders/${id}`);
            const status = ORDER_STATUS[order.status] || [order.status, 'gray'];
            Aps.openModal(`外协单 ${order.outsourcingNo}`, `
                <dl class="outsource-detail-grid">
                    <div><dt>厂商</dt><dd>${Aps.esc(order.vendorName)}</dd></div>
                    <div><dt>状态</dt><dd>${Aps.pill(status[0], status[1])}</dd></div>
                    <div><dt>数量 / 发出 / 返回</dt><dd>${order.qty} / ${order.sentQty} / ${order.returnedQty}</dd></div>
                    <div><dt>生产订单</dt><dd>${Aps.esc(order.productionNo)} (#${order.orderId})</dd></div>
                    <div><dt>批次 / 工序</dt><dd>${Aps.esc(order.lotNo || '—')} / ${order.seqNo} ${Aps.esc(order.operationName || '')}</dd></div>
                    <div><dt>费用</dt><dd>${formatMoney(order.cost)}</dd></div>
                    <div><dt>发出时间</dt><dd>${Aps.fmtDateTime(order.sentAt)}</dd></div>
                    <div><dt>预计返回</dt><dd>${Aps.fmtDateTime(order.expectedReturnAt)}</dd></div>
                    <div><dt>实际返回 / 验收</dt><dd>${Aps.fmtDateTime(order.returnedAt)} / ${Aps.fmtDateTime(order.acceptedAt)}</dd></div>
                    <div><dt>周期</dt><dd>${order.cycleDays == null ? '—' : order.cycleDays + ' 天'}</dd></div>
                    <div><dt>创建人 / 时间</dt><dd>#${order.createdBy ?? '—'} / ${Aps.fmtDateTime(order.createdAt)}</dd></div>
                    <div><dt>备注</dt><dd>${Aps.esc(order.note || '—')}</dd></div>
                </dl>
                <div class="outsource-warning">${Aps.esc(order.capacityHandling || '不重复占用内部设备')}</div>
                <h3>发出 / 返回 / 验收事件</h3>
                <div class="table-wrap outsource-events"><table class="data-table">
                    <thead><tr><th>时间</th><th>事件</th><th>数量</th><th>备注</th><th>登记人</th></tr></thead>
                    <tbody>${order.events.length ? order.events.map(event => `<tr>
                        <td>${Aps.fmtDateTime(event.eventAt)}</td><td>${Aps.esc(EVENT_LABELS[event.eventType] || event.eventType)}</td>
                        <td>${event.qty ?? '—'}</td><td>${Aps.esc(event.note || '—')}</td>
                        <td>${Aps.esc(event.createdByName || event.createdBy || '—')}</td>
                    </tr>`).join('') : '<tr><td colspan="5" class="empty">尚无事件</td></tr>'}</tbody>
                </table></div>`, `<button class="btn primary" type="button" data-modal-close>关闭</button>`);
        } catch (error) {
            Aps.toast(error.message, 'error');
        }
    }

    function openEvent(id, type) {
        const order = state.orders.find(item => item.id === id);
        if (!order) return;
        const maximum = type === 'SENT' ? order.qty - order.sentQty
            : type === 'RETURNED' ? order.sentQty - order.returnedQty : order.returnedQty;
        const title = {SENT: '登记外协发出', RETURNED: '登记外协返厂', ACCEPTED: '外协验收'}[type];
        const acceptHint = type === 'ACCEPTED'
            ? '<p class="form-hint" style="margin:0 0 10px;color:#b45309;">验收前须先登记「回厂复检」且结论为 PASS（或条件合格并作让步接收），否则系统将拒绝验收闭环。</p>'
            : '';
        const content = Aps.openModal(`${title} · ${order.outsourcingNo}`, `
            ${acceptHint}
            <form id="eventForm"><div class="form-grid">
                <label class="form-field"><span>事件时间</span><input class="input" type="datetime-local" name="eventAt" value="${Aps.toDateTimeInput()}" required></label>
                ${type === 'ACCEPTED' ? '' : `<label class="form-field"><span>本次${EVENT_LABELS[type]}数量（最多 ${maximum}）</span><input class="input" type="number" name="qty" min="1" max="${maximum}" value="${maximum}" required></label>`}
                <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="3" maxlength="512"></textarea></label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="eventForm">确认${EVENT_LABELS[type]}</button>`);
        const form = content.querySelector('#eventForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(form);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '提交中…');
            try {
                const endpoint = type === 'SENT' ? 'send' : type === 'RETURNED' ? 'return' : 'accept';
                await Aps.api(`/api/outsourcing/orders/${id}/${endpoint}`, {
                    method: 'POST',
                    body: JSON.stringify({
                        eventAt: values.get('eventAt') || null,
                        qty: type === 'ACCEPTED' ? null : numberValue(values.get('qty')),
                        note: values.get('note') || null
                    })
                });
                Aps.closeModal();
                Aps.toast('外协事件已登记', 'success');
                await loadOrders();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    function openCommercial(id) {
        const order = state.orders.find(item => item.id === id);
        if (!order) return;
        const content = Aps.openModal(`费用与预计返回 · ${order.outsourcingNo}`, `
            <form id="commercialForm"><div class="form-grid">
                <label class="form-field"><span>外协费用</span><input class="input" type="number" name="cost" min="0" step="0.01" value="${order.cost ?? ''}"></label>
                <label class="form-field"><span>预计返回时间</span><input class="input" type="datetime-local" name="expectedReturnAt" value="${dateTimeInput(order.expectedReturnAt)}"></label>
                <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="3" maxlength="512">${Aps.esc(order.note || '')}</textarea></label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="commercialForm">保存</button>`);
        content.querySelector('#commercialForm').addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(event.currentTarget);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '保存中…');
            try {
                await Aps.api(`/api/outsourcing/orders/${id}/commercial`, {
                    method: 'POST',
                    body: JSON.stringify({
                        cost: numberValue(values.get('cost')),
                        expectedReturnAt: values.get('expectedReturnAt') || null,
                        note: values.get('note') || null
                    })
                });
                Aps.closeModal();
                Aps.toast('外协费用和交期已更新', 'success');
                await loadOrders();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    async function openReturnInspection(id) {
        const order = state.orders.find(item => item.id === id);
        if (!order) return;
        let people = [];
        try {
            people = await Aps.api('/api/quality/people?limit=500');
        } catch (error) {
            people = [];
        }
        const canDisposition = Aps.hasPermission('quality:disposition');
        const content = Aps.openModal(`回厂复检 · ${order.outsourcingNo}`, `
            <div class="outsource-warning">订单 #${order.orderId}、批次 #${order.lotId}、工序 #${order.orderOperationId} 和外协单关系由后端强制校验，不能通过页面改写。</div>
            <form id="returnInspectionForm"><div class="form-grid">
                <label class="form-field"><span>检验结论 *</span><select class="select" name="result" required>
                    <option value="PASS">PASS / 合格</option><option value="FAIL">FAIL / 不合格</option><option value="PENDING">PENDING / 待判定</option><option value="CONDITIONAL_PASS">CONDITIONAL_PASS / 有条件通过</option>
                </select></label>
                <label class="form-field"><span>检验员</span><select class="select" name="inspectorPersonCode"><option value="">不指定</option>
                    ${people.map(person => `<option value="${Aps.esc(person.code)}">${Aps.esc(person.name)}（${Aps.esc(person.code)}）</option>`).join('')}
                </select></label>
                <label class="form-field"><span>检验时间</span><input class="input" type="datetime-local" name="inspectedAt" value="${Aps.toDateTimeInput()}"></label>
                <label class="form-field"><span>缺陷原因</span><input class="input" name="defectReason" maxlength="256"></label>
                <label class="form-field"><span>图号</span><input class="input" name="drawingNo" maxlength="128"></label>
                ${canDisposition ? `<label class="form-field"><span>最终处置（需独立权限）</span><select class="select" name="disposition"><option value="">暂不处置</option>
                    ${Object.entries(DISPOSITIONS).map(([value, label]) => `<option value="${value}">${Aps.esc(label)}</option>`).join('')}
                </select></label>` : ''}
                <label class="form-field full"><span>实测值 JSON</span><textarea class="input" name="measuredValues" rows="4" placeholder='{"dimension":"10.02","unit":"mm"}'></textarea></label>
                <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="2" maxlength="512"></textarea></label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="returnInspectionForm">保存复检</button>`);
        content.querySelector('#returnInspectionForm').addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(event.currentTarget);
            let measuredValues = null;
            const text = String(values.get('measuredValues') || '').trim();
            if (text) {
                try {
                    measuredValues = JSON.parse(text);
                    if (!measuredValues || typeof measuredValues !== 'object') throw new Error('顶层必须是对象或数组');
                } catch (parseError) {
                    Aps.showFormError(content, new Error(`实测值 JSON 无效：${parseError.message}`));
                    return;
                }
            }
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '保存中…');
            try {
                const inspection = await Aps.api(`/api/outsourcing/orders/${id}/return-inspection`, {
                    method: 'POST',
                    body: JSON.stringify({
                        result: values.get('result'),
                        measuredValues,
                        defectReason: values.get('defectReason') || null,
                        disposition: values.get('disposition') || null,
                        inspectorPersonCode: values.get('inspectorPersonCode') || null,
                        inspectedAt: values.get('inspectedAt') || null,
                        note: values.get('note') || null,
                        drawingNo: values.get('drawingNo') || null
                    })
                });
                Aps.closeModal();
                Aps.toast(`回厂复检 #${inspection.id} 已保存`, 'success');
                await loadOrders();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    function openVendor(vendor) {
        const editing = Boolean(vendor);
        const content = Aps.openModal(editing ? `编辑厂商 #${vendor.id}` : '新增外协厂商', `
            <form id="vendorForm"><div class="form-grid">
                <label class="form-field full"><span>厂商名称 *</span><input class="input" name="name" maxlength="128" required value="${editing ? Aps.esc(vendor.name) : ''}"></label>
                <label class="form-field"><span>联系人</span><input class="input" name="contact" maxlength="64" value="${editing ? Aps.esc(vendor.contact || '') : ''}"></label>
                <label class="form-field"><span>电话</span><input class="input" name="phone" maxlength="32" value="${editing ? Aps.esc(vendor.phone || '') : ''}"></label>
                <label class="form-field"><span>默认周期（天）</span><input class="input" type="number" name="defaultLeadDays" min="0" max="3650" step="0.01" value="${editing ? vendor.defaultLeadDays : 3}"></label>
                <label class="form-field check-label"><input type="checkbox" name="active" ${!editing || vendor.active ? 'checked' : ''}> 启用</label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="vendorForm">保存</button>`);
        content.querySelector('#vendorForm').addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(event.currentTarget);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '保存中…');
            try {
                const payload = {
                    name: values.get('name'), contact: values.get('contact') || null,
                    phone: values.get('phone') || null,
                    defaultLeadDays: numberValue(values.get('defaultLeadDays')),
                    active: values.get('active') === 'on'
                };
                await Aps.api(editing ? `/api/outsourcing/vendors/${vendor.id}` : '/api/outsourcing/vendors', {
                    method: editing ? 'PUT' : 'POST', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast('厂商已保存', 'success');
                await loadVendors();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    async function openCreateOrder() {
        try {
            state.orderOptions = await Aps.api('/api/outsourcing/orders/options?limit=500');
        } catch (error) {
            Aps.toast(`订单读取失败：${error.message}`, 'error');
            return;
        }
        if (!state.orderOptions.length) {
            Aps.toast('当前没有可访问订单', 'error');
            return;
        }
        const preferredOrder = Number(new URLSearchParams(window.location.search).get('orderId')) || null;
        const content = Aps.openModal('新建外协单', `
            <form id="createOrderForm"><div class="form-grid">
                <label class="form-field"><span>生产订单 *</span><select class="select" name="orderId" id="outOrder" required>${orderOptionHtml(preferredOrder || state.orderOptions[0].id)}</select></label>
                <label class="form-field"><span>厂商档案</span><select class="select" name="vendorId" id="outVendor"><option value="">使用临时厂商名称</option>
                    ${state.vendors.filter(vendor => vendor.active).map(vendor => `<option value="${vendor.id}">${Aps.esc(vendor.name)} · 默认 ${vendor.defaultLeadDays} 天</option>`).join('')}
                </select></label>
                <label class="form-field"><span>临时厂商名称（无档案时必填）</span><input class="input" name="vendorName" maxlength="128"></label>
                <label class="form-field"><span>外协单号（留空自动生成）</span><input class="input" name="outsourcingNo" maxlength="64"></label>
                <label class="form-field"><span>生产批次 *</span><select class="select" name="lotId" id="outLot" required><option value="">请选择批次</option></select></label>
                <label class="form-field"><span>订单工序 *</span><select class="select" name="orderOperationId" id="outOperation" required><option value="">请选择工序</option></select></label>
                <label class="form-field"><span>外协数量 *</span><input class="input" type="number" name="qty" min="1" value="1" required></label>
                <label class="form-field"><span>发出时间（填写后按整单数量登记发出）</span><input class="input" type="datetime-local" name="sentAt"></label>
                <label class="form-field"><span>预计返回时间</span><input class="input" type="datetime-local" name="expectedReturnAt"></label>
                <label class="form-field"><span>费用</span><input class="input" type="number" name="cost" min="0" step="0.01"></label>
                <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="2" maxlength="512"></textarea></label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="createOrderForm">创建外协单</button>`);
        content.querySelector('#outOrder').addEventListener('change', () => fillOrderContext(content));
        await fillOrderContext(content);
        content.querySelector('#createOrderForm').addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(event.currentTarget);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '创建中…');
            try {
                await Aps.api('/api/outsourcing/orders', {
                    method: 'POST',
                    body: JSON.stringify({
                        orderId: numberValue(values.get('orderId')),
                        lotId: numberValue(values.get('lotId')),
                        orderOperationId: numberValue(values.get('orderOperationId')),
                        vendorId: numberValue(values.get('vendorId')),
                        vendorName: values.get('vendorName') || null,
                        outsourcingNo: values.get('outsourcingNo') || null,
                        qty: numberValue(values.get('qty')),
                        sentAt: values.get('sentAt') || null,
                        expectedReturnAt: values.get('expectedReturnAt') || null,
                        cost: numberValue(values.get('cost')),
                        note: values.get('note') || null
                    })
                });
                Aps.closeModal();
                Aps.toast('外协单已创建', 'success');
                await loadOrders();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    async function openCreateRework(prefill = {}) {
        try {
            state.orderOptions = await Aps.api('/api/outsourcing/orders/options?limit=500');
        } catch (error) {
            Aps.toast(`订单读取失败：${error.message}`, 'error');
            return;
        }
        if (!state.orderOptions.length) {
            Aps.toast('当前没有可访问订单', 'error');
            return;
        }
        const selectedOrderId = prefill.orderId || state.orderOptions[0].id;
        const requestId = globalThis.crypto?.randomUUID?.()
            || `rework-${Date.now()}-${Math.random().toString(16).slice(2)}`;
        const content = Aps.openModal('登记返工任务', `
            <div class="outsource-warning">返工不创建销售订单；保存后增加 lot_operation.rework_qty，并随下次排产计入该批次工序的产能需求。</div>
            <form id="createReworkForm"><div class="form-grid">
                <label class="form-field"><span>原生产订单 *</span><select class="select" name="orderId" id="reworkOrder" required>${orderOptionHtml(selectedOrderId)}</select></label>
                <label class="form-field"><span>原批次 *</span><select class="select" name="lotId" id="reworkLot" required><option value="">请选择批次</option></select></label>
                <label class="form-field"><span>原订单工序 *</span><select class="select" name="orderOperationId" id="reworkOperation" required><option value="">请选择工序</option></select></label>
                <label class="form-field"><span>原报工 ID（可选，必须属于同批次工序）</span><input class="input" type="number" name="sourceReportId" min="1" value="${prefill.sourceReportId || ''}"></label>
                <label class="form-field"><span>质量检验 ID（可选，须有 REWORK 处置）</span><input class="input" type="number" name="qualityInspectionId" min="1" value="${prefill.qualityInspectionId || ''}"></label>
                <label class="form-field"><span>返工数量 *</span><input class="input" type="number" name="qty" min="1" value="${prefill.qty || 1}" required></label>
                <label class="form-field"><span>质量损失金额</span><input class="input" type="number" name="qualityLoss" min="0" step="0.01" value="0"></label>
                <label class="form-field"><span>返工路线代码（留空用原订单路线）</span><input class="input" name="routeCode" maxlength="32"></label>
                <label class="form-field"><span>准备工时（分钟，留空取原工序）</span><input class="input" type="number" name="setupMinutes" min="0" step="0.01"></label>
                <label class="form-field"><span>单件工时（分钟，留空取原工序）</span><input class="input" type="number" name="unitMinutes" min="0" step="0.01"></label>
                <label class="form-field full"><span>返工原因 *</span><textarea class="input" name="reason" rows="3" maxlength="512" required></textarea></label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="createReworkForm">保存返工单</button>`);
        content.querySelector('#reworkOrder').addEventListener('change', () => fillOrderContext(content));
        await fillOrderContext(content, prefill.lotId, prefill.operationId);
        content.querySelector('#createReworkForm').addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(event.currentTarget);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '保存中…');
            try {
                await Aps.api('/api/rework', {
                    method: 'POST',
                    body: JSON.stringify({
                        orderId: numberValue(values.get('orderId')),
                        lotId: numberValue(values.get('lotId')),
                        orderOperationId: numberValue(values.get('orderOperationId')),
                        sourceReportId: numberValue(values.get('sourceReportId')),
                        qualityInspectionId: numberValue(values.get('qualityInspectionId')),
                        requestId,
                        reason: values.get('reason'),
                        qty: numberValue(values.get('qty')),
                        qualityLoss: numberValue(values.get('qualityLoss')),
                        routeCode: values.get('routeCode') || null,
                        setupMinutes: numberValue(values.get('setupMinutes')),
                        unitMinutes: numberValue(values.get('unitMinutes'))
                    })
                });
                Aps.closeModal();
                Aps.toast('返工单已创建；排产接入状态保持“待处理”', 'success');
                await loadRework();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    function openConfirmRework(task) {
        const content = Aps.openModal(`确认返工建议 #${task.id}`, `
            <div class="outsource-warning">检验 #${task.qualityInspectionId ?? '—'} 已判定返工（${Aps.esc(task.productionNo)} · 批次 ${Aps.esc(task.lotNo || task.lotId)} · 工序 ${task.orderOperationId}）。确认后返工数量计入该批次工序需求，随下次排产占用设备产能；不创建销售订单。</div>
            <form id="confirmReworkForm"><div class="form-grid">
                <label class="form-field"><span>返工数量 *（不超过批次工序计划数）</span><input class="input" type="number" name="qty" min="1" value="${task.qty}" required></label>
                <label class="form-field"><span>质量损失金额</span><input class="input" type="number" name="qualityLoss" min="0" step="0.01" value="${task.qualityLoss ?? 0}"></label>
                <label class="form-field"><span>返工路线代码（留空用建议值）</span><input class="input" name="routeCode" maxlength="32" value="${Aps.esc(task.routeCode || '')}"></label>
                <label class="form-field"><span>准备工时（分钟）</span><input class="input" type="number" name="setupMinutes" min="0" step="0.01" value="${task.setupMinutes ?? 0}"></label>
                <label class="form-field"><span>单件工时（分钟）</span><input class="input" type="number" name="unitMinutes" min="0" step="0.01" value="${task.unitMinutes ?? 0}"></label>
                <label class="form-field full"><span>返工原因</span><textarea class="input" name="reason" rows="3" maxlength="512">${Aps.esc(task.reason || '')}</textarea></label>
            </div><div class="form-error" data-form-error hidden></div></form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="confirmReworkForm">确认并追加任务</button>`);
        content.querySelector('#confirmReworkForm').addEventListener('submit', async event => {
            event.preventDefault();
            const values = new FormData(event.currentTarget);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '确认中…');
            try {
                await Aps.api(`/api/rework/${task.id}/confirm`, {
                    method: 'POST',
                    body: JSON.stringify({
                        qty: numberValue(values.get('qty')),
                        qualityLoss: numberValue(values.get('qualityLoss')),
                        routeCode: values.get('routeCode') || null,
                        setupMinutes: numberValue(values.get('setupMinutes')),
                        unitMinutes: numberValue(values.get('unitMinutes')),
                        reason: values.get('reason') || null,
                        expectedStatus: 'SUGGESTED'
                    })
                });
                Aps.closeModal();
                Aps.toast('返工建议已确认，已计入排产需求', 'success');
                await loadRework();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    async function fillOrderContext(content, preferredLotId = null, preferredOperationId = null) {
        const orderId = Number(content.querySelector('#outOrder, #reworkOrder').value);
        const lotSelect = content.querySelector('#outLot, #reworkLot');
        const operationSelect = content.querySelector('#outOperation, #reworkOperation');
        lotSelect.innerHTML = '<option value="">请选择批次</option>';
        operationSelect.innerHTML = '<option value="">请选择工序</option>';
        if (!orderId) return;
        try {
            if (!state.contexts.has(orderId)) {
                state.contexts.set(orderId, await Aps.api(`/api/outsourcing/orders/context/${orderId}`));
            }
            const context = state.contexts.get(orderId);
            lotSelect.innerHTML += context.lots.map(lot => `<option value="${lot.id}" ${lot.id === preferredLotId ? 'selected' : ''}>${Aps.esc(lot.lotNo)}（${lot.qty}）</option>`).join('');
            operationSelect.innerHTML += context.operations.map(operation =>
                `<option value="${operation.id}" ${operation.id === preferredOperationId ? 'selected' : ''}>${operation.seqNo} ${Aps.esc(operation.operationName)}${operation.executionMode === 'OUTSOURCING' ? ' · 外协工序' : ''}</option>`).join('');
            if (preferredOperationId) operationSelect.value = String(preferredOperationId);
        } catch (error) {
            Aps.showFormError(content, error);
        }
    }

    function orderOptionHtml(selected) {
        return state.orderOptions.map(order => `<option value="${order.id}" ${order.id === selected ? 'selected' : ''}>${Aps.esc(order.productionNo)} · ${Aps.esc(order.productName)}</option>`).join('');
    }

    function resetFilters() {
        el.productionNoFilter.value = '';
        el.statusFilter.value = '';
        el.vendorFilter.value = '';
        loadOrders();
    }

    function numberValue(value) {
        if (value === null || value === undefined || String(value).trim() === '') return null;
        const number = Number(value);
        return Number.isFinite(number) ? number : null;
    }

    function formatMoney(value) {
        return value === null || value === undefined ? '—' : `¥ ${Number(value).toFixed(2)}`;
    }

    function dateTimeInput(value) {
        return value ? String(value).slice(0, 16) : '';
    }
})();
