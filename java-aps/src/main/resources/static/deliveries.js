(() => {
    'use strict';

    const STATUS = {
        PLANNED: ['待发货', 'amber'],
        SHIPPED: ['已发货', 'blue'],
        RECEIVED: ['已签收', 'green'],
        CANCELLED: ['已取消', 'gray']
    };
    const state = {orders: [], order: null, lots: [], deliveries: []};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'createBtn', 'orderSelect', 'orderSummary', 'deliveryStats', 'deliveryRows', 'batchLink']
            .forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', reload);
        el.createBtn.addEventListener('click', openCreateDialog);
        el.orderSelect.addEventListener('change', () => selectOrder(Number(el.orderSelect.value)));
        const user = await Aps.whenUserReady();
        if (!user) return;
        await loadOrders();
    }

    async function loadOrders() {
        try {
            const data = await Aps.api('/api/orders?page=1&size=100');
            state.orders = data.items || [];
            const requested = Number(new URLSearchParams(location.search).get('orderId'));
            if (requested > 0 && !state.orders.some(order => order.id === requested)) {
                try {
                    state.orders.unshift(await Aps.api(`/api/orders/${requested}`));
                } catch (error) {
                    Aps.toast(error.message, 'warn');
                }
            }
            el.orderSelect.innerHTML = '<option value="0">全部订单</option>' + state.orders.map(order =>
                `<option value="${order.id}">${Aps.esc(order.productionNo)} · ${Aps.esc(order.productName)}</option>`).join('');
            const selected = state.orders.some(order => order.id === requested) ? requested : 0;
            el.orderSelect.value = String(selected);
            await selectOrder(selected);
        } catch (error) {
            el.deliveryRows.innerHTML = `<tr><td colspan="10" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    async function selectOrder(orderId) {
        state.order = state.orders.find(order => order.id === orderId) || null;
        const url = new URL(location.href);
        if (orderId) url.searchParams.set('orderId', String(orderId));
        else url.searchParams.delete('orderId');
        history.replaceState({}, '', url);
        el.batchLink.href = orderId ? `/batches.html?orderId=${orderId}` : '/batches.html';
        el.createBtn.hidden = !(orderId && Aps.hasPermission('delivery:edit'));
        await reload();
    }

    async function reload() {
        const orderId = state.order ? state.order.id : 0;
        el.createBtn.hidden = !(orderId && Aps.hasPermission('delivery:edit'));
        try {
            const query = orderId ? `?orderId=${orderId}` : '';
            const [deliveries, lots] = await Promise.all([
                Aps.api(`/api/deliveries${query}`),
                orderId ? Aps.api(`/api/batches?orderId=${orderId}`) : Promise.resolve([])
            ]);
            state.deliveries = deliveries;
            state.lots = lots;
            render();
        } catch (error) {
            el.deliveryRows.innerHTML = `<tr><td colspan="10" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function render() {
        const order = state.order;
        const plannedQty = state.deliveries.reduce((sum, item) => sum + item.qty, 0);
        const shippedQty = state.deliveries.filter(item => item.status === 'SHIPPED' || item.status === 'RECEIVED')
            .reduce((sum, item) => sum + item.qty, 0);
        const receivedQty = state.deliveries.filter(item => item.status === 'RECEIVED')
            .reduce((sum, item) => sum + item.qty, 0);
        const outstanding = order ? Math.max(0, order.qty - plannedQty) : null;
        el.orderSummary.innerHTML = order
            ? `<strong>${Aps.esc(order.productionNo)}</strong><span>订单 ${order.qty} 件</span>
               <span>已登记交付 <b>${plannedQty}</b></span><span>未登记 <b>${outstanding}</b></span>
               <span>客户交期 ${Aps.fmtDateTime(order.dueAt)}</span>`
            : '<strong>全部订单</strong><span>可按订单筛选后登记新的交付批次</span>';
        const stats = [
            ['登记交付', plannedQty, order ? `订单共 ${order.qty} 件` : '当前筛选范围'],
            ['已发货', shippedQty, '含已签收'],
            ['已签收', receivedQty, '以实际签收时间为准'],
            ['待发货', Math.max(0, plannedQty - shippedQty), '已登记但尚未发货']
        ];
        el.deliveryStats.innerHTML = stats.map(([label, value, foot]) =>
            `<article class="card delivery-stat"><div class="label">${label}</div>
             <div class="value">${value}<small> 件</small></div><div class="cell-sub">${foot}</div></article>`).join('');
        if (!state.deliveries.length) {
            el.deliveryRows.innerHTML = '<tr><td colspan="10" class="empty">暂无交付记录</td></tr>';
            return;
        }
        const canEdit = Aps.hasPermission('delivery:edit');
        el.deliveryRows.innerHTML = state.deliveries.map(item => {
            const order = state.orders.find(candidate => candidate.id === item.orderId);
            const lot = state.lots.find(candidate => candidate.id === item.lotId);
            const status = STATUS[item.status] || [item.status, 'gray'];
            let actions = '<span class="muted">—</span>';
            if (canEdit && item.status === 'PLANNED') {
                actions = `<div class="delivery-actions"><button class="btn small primary" data-action="ship" data-id="${item.id}">登记发货</button></div>`;
            } else if (canEdit && item.status === 'SHIPPED') {
                actions = `<div class="delivery-actions"><button class="btn small primary" data-action="receive" data-id="${item.id}">登记签收</button></div>`;
            }
            return `<tr>
                <td><span class="delivery-no">${Aps.esc(item.deliveryNo)}</span><div class="cell-sub">#${item.id}</div></td>
                <td>${Aps.esc(order ? order.productionNo : `订单 #${item.orderId}`)}
                    <div class="cell-sub">${Aps.esc(order && order.customerOrderNo || '—')}</div></td>
                <td>${Aps.esc(lot ? lot.lotNo : item.lotId ? `批次 #${item.lotId}` : '不指定')}</td>
                <td class="num"><b>${item.qty}</b></td>
                <td>${Aps.fmtDateTime(item.plannedShipAt)}</td>
                <td>${Aps.fmtDateTime(item.actualShipAt)}</td>
                <td>${Aps.fmtDateTime(item.receivedAt)}<div class="cell-sub receiver-name">${Aps.esc(item.receiver || '')}</div></td>
                <td>${Aps.pill(status[0], status[1])}</td>
                <td>${Aps.esc(item.note || '—')}</td><td>${actions}</td>
            </tr>`;
        }).join('');
        el.deliveryRows.querySelectorAll('button[data-action]').forEach(button => {
            button.addEventListener('click', () => {
                const item = state.deliveries.find(delivery => delivery.id === Number(button.dataset.id));
                if (button.dataset.action === 'ship') openShipDialog(item);
                else openReceiveDialog(item);
            });
        });
    }

    function openCreateDialog() {
        if (!state.order) return;
        const planned = state.deliveries.reduce((sum, item) => sum + item.qty, 0);
        const remaining = Math.max(1, state.order.qty - planned);
        const content = Aps.openModal('登记分批交付', `
            <form id="deliveryForm"><div class="form-grid">
                <label class="form-field"><span>交付数量 *</span><input class="input" type="number" name="qty" min="1" max="${remaining}" value="${remaining}" required></label>
                <label class="form-field"><span>关联生产批次</span><select class="select" name="lotId">
                    <option value="">不指定批次</option>
                    ${state.lots.map(lot => `<option value="${lot.id}">${Aps.esc(lot.lotNo)} · ${lot.qty} 件 · 已合格 ${lot.completedQty}</option>`).join('')}
                </select></label>
                <label class="form-field full"><span>计划发货时间</span><input class="input" type="datetime-local" name="plannedShipAt"></label>
                <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="3" maxlength="512" placeholder="送货单、物流或客户要求等"></textarea></label>
                <div class="form-error full" data-form-error hidden></div>
            </div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="deliveryForm">保存交付计划</button>`);
        const form = content.querySelector('#deliveryForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            await submitAction(content, form, `/api/deliveries/orders/${state.order.id}`, {
                qty: Number(form.elements.qty.value),
                lotId: optionalId(form.elements.lotId.value),
                plannedShipAt: optionalDateTime(form.elements.plannedShipAt.value),
                note: form.elements.note.value.trim() || null
            }, '交付计划已保存');
        });
    }

    function openShipDialog(item) {
        const content = Aps.openModal(`登记发货 · ${item.deliveryNo}`, `
            <form id="shipForm"><div class="form-grid">
                <label class="form-field full"><span>实际发货时间</span><input class="input" type="datetime-local" name="actualShipAt">
                    <span class="field-hint">留空使用服务器当前时间。补录历史发货时请填写实际时间。</span></label>
                <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="3" maxlength="512">${Aps.esc(item.note || '')}</textarea></label>
                <div class="form-error full" data-form-error hidden></div>
            </div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="shipForm">确认已发货 ${item.qty} 件</button>`);
        const form = content.querySelector('#shipForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            await submitAction(content, form, `/api/deliveries/${item.id}/ship`, {
                actualShipAt: optionalDateTime(form.elements.actualShipAt.value),
                note: form.elements.note.value.trim() || null
            }, '发货状态已更新');
        });
    }

    function openReceiveDialog(item) {
        const content = Aps.openModal(`登记签收 · ${item.deliveryNo}`, `
            <form id="receiveForm"><div class="form-grid">
                <label class="form-field full"><span>实际签收时间</span><input class="input" type="datetime-local" name="receivedAt">
                    <span class="field-hint">留空使用服务器当前时间。准时交付率按客户承诺交期与实际签收时间计算。</span></label>
                <label class="form-field full"><span>签收人</span><input class="input" name="receiver" maxlength="128" placeholder="客户签收人或本系统登记人"></label>
                <div class="form-error full" data-form-error hidden></div>
            </div></form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="receiveForm">确认签收</button>`);
        const form = content.querySelector('#receiveForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            await submitAction(content, form, `/api/deliveries/${item.id}/receive`, {
                receivedAt: optionalDateTime(form.elements.receivedAt.value),
                receiver: form.elements.receiver.value.trim() || null
            }, '签收记录已保存');
        });
    }

    async function submitAction(content, form, url, payload, successMessage) {
        Aps.clearFormErrors(content);
        const submit = content.querySelector('[type="submit"]');
        Aps.setBusy(submit, true, '提交中…');
        try {
            await Aps.api(url, {method: 'POST', body: JSON.stringify(payload)});
            Aps.closeModal();
            Aps.toast(successMessage, 'success');
            await reload();
        } catch (error) {
            Aps.showFormError(content, error);
        } finally {
            Aps.setBusy(submit, false);
        }
    }

    function optionalId(value) {
        return value ? Number(value) : null;
    }

    function optionalDateTime(value) {
        return value || null;
    }
})();
