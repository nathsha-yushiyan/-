(() => {
    'use strict';

    const LOT_STATUS = {
        PENDING: ['待生产', 'gray'],
        IN_PROGRESS: ['生产中', 'amber'],
        COMPLETED: ['已完成', 'green'],
        CANCELLED: ['已取消', 'gray']
    };
    const OP_STATUS = {
        PENDING: ['待加工', 'gray'],
        IN_PROGRESS: ['加工中', 'amber'],
        COMPLETED: ['已完成', 'green']
    };
    const state = {orders: [], order: null, lots: []};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'splitBtn', 'orderSelect', 'batchSummary', 'lotList', 'deliveryLink']
            .forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', reloadLots);
        el.splitBtn.addEventListener('click', openSplitDialog);
        el.orderSelect.addEventListener('change', () => selectOrder(Number(el.orderSelect.value)));
        const user = await Aps.whenUserReady();
        if (!user) return;
        await loadOrders();
    }

    async function loadOrders() {
        try {
            const data = await Aps.api('/api/orders?page=1&size=100');
            state.orders = data.items || [];
            const requestedOrderId = Number(new URLSearchParams(location.search).get('orderId'));
            if (requestedOrderId > 0 && !state.orders.some(order => order.id === requestedOrderId)) {
                try {
                    const detail = await Aps.api(`/api/orders/${requestedOrderId}`);
                    state.orders.unshift(detail);
                } catch (error) {
                    Aps.toast(error.message, 'warn');
                }
            }
            if (!state.orders.length) {
                el.orderSelect.innerHTML = '<option value="">暂无订单</option>';
                el.lotList.innerHTML = '<div class="empty-state">请先在“订单与交期”中创建订单。</div>';
                return;
            }
            el.orderSelect.innerHTML = state.orders.map(order =>
                `<option value="${order.id}">${Aps.esc(order.productionNo)} · ${Aps.esc(order.productName)} · ${order.qty} 件</option>`).join('');
            const selected = state.orders.some(order => order.id === requestedOrderId)
                ? requestedOrderId : state.orders[0].id;
            el.orderSelect.value = String(selected);
            await selectOrder(selected);
        } catch (error) {
            el.lotList.innerHTML = `<div class="empty-state">${Aps.esc(error.message)}</div>`;
        }
    }

    async function selectOrder(orderId) {
        state.order = state.orders.find(order => order.id === orderId) || null;
        const url = new URL(location.href);
        if (orderId) url.searchParams.set('orderId', String(orderId));
        history.replaceState({}, '', url);
        el.deliveryLink.href = `/deliveries.html?orderId=${orderId}`;
        await reloadLots();
    }

    async function reloadLots() {
        if (!state.order) return;
        el.splitBtn.hidden = !Aps.hasPermission('batch:edit');
        el.batchSummary.innerHTML = `<strong>${Aps.esc(state.order.productionNo)}</strong>
            <span>${Aps.esc(state.order.productName)}</span>
            <span>订单数量 <b>${state.order.qty}</b></span>
            <span>客户交期 ${Aps.fmtDateTime(state.order.dueAt)}</span>`;
        el.lotList.innerHTML = '<div class="empty-state">正在读取批次…</div>';
        try {
            state.lots = await Aps.api(`/api/batches?orderId=${state.order.id}`);
            renderLots();
        } catch (error) {
            el.lotList.innerHTML = `<div class="empty-state">${Aps.esc(error.message)}</div>`;
        }
    }

    function renderLots() {
        const allocated = state.lots.reduce((sum, lot) => sum + lot.qty, 0);
        const remaining = Math.max(0, state.order.qty - allocated);
        el.batchSummary.innerHTML += `<span>已分批次 <b>${allocated}</b></span><span>未分配 <b>${remaining}</b></span>`;
        if (!state.lots.length) {
            el.lotList.innerHTML = '<div class="empty-state">该订单还没有生产批次；请先核对订单工艺并创建默认批次。</div>';
            return;
        }
        el.lotList.innerHTML = state.lots.map(lot => {
            const status = LOT_STATUS[lot.status] || [lot.status, 'gray'];
            const progress = lot.qty ? Math.min(100, lot.completedQty / lot.qty * 100) : 0;
            const rows = (lot.operations || []).map(op => {
                const opStatus = OP_STATUS[op.status] || [op.status, 'gray'];
                return `<tr>
                    <td>${op.seqNo}. ${Aps.esc(op.operationName)}<div class="cell-sub">${Aps.esc(op.operationGroup)}</div></td>
                    <td>${op.plannedQty}</td><td>${op.completedQty}</td><td>${op.scrapQty}</td>
                    <td>${op.reworkQty}</td><td>${Aps.pill(opStatus[0], opStatus[1])}</td>
                    <td>${Aps.esc([op.actualEquipmentCode, op.actualPersonCode].filter(Boolean).join(' / ') || '—')}</td>
                </tr>`;
            }).join('');
            return `<article class="card lot-card">
                <header class="lot-head">
                    <div><div class="lot-no">${Aps.esc(lot.lotNo)}</div>
                        <div class="cell-sub">批次 #${lot.id} · 实际开始 ${Aps.fmtDateTime(lot.actualStartAt)} · 完工 ${Aps.fmtDateTime(lot.actualEndAt)}</div></div>
                    <div class="lot-numbers"><span>数量 <b>${lot.qty}</b></span><span>已合格 <b>${lot.completedQty}</b></span>
                        <span>报废 <b>${lot.scrapQty}</b></span>${Aps.pill(status[0], status[1])}</div>
                </header>
                <div class="progress-track"><span style="width:${progress.toFixed(1)}%"></span></div>
                <div class="table-wrap"><table class="data-table">
                    <thead><tr><th>工序</th><th>计划</th><th>合格</th><th>报废</th><th>返工</th><th>状态</th><th>实际设备 / 人员</th></tr></thead>
                    <tbody>${rows || '<tr><td colspan="7" class="empty">没有工序快照</td></tr>'}</tbody>
                </table></div>
            </article>`;
        }).join('');
    }

    function openSplitDialog() {
        if (!state.order || !state.lots.length) {
            Aps.toast('该订单没有可拆分的来源批次', 'warn');
            return;
        }
        const allocated = state.lots.reduce((sum, lot) => sum + lot.qty, 0);
        const unallocated = Math.max(0, state.order.qty - allocated);
        const content = Aps.openModal('拆分生产批次', `
            <form id="splitForm">
                <div class="form-grid">
                    <label class="form-field full"><span>来源批次</span>
                        <select class="select" name="sourceLotId" id="sourceLot">
                            ${state.lots.map(lot => `<option value="${lot.id}">${Aps.esc(lot.lotNo)} · 数量 ${lot.qty} · 已合格 ${lot.completedQty}</option>`).join('')}
                            ${unallocated > 0 ? `<option value="">未分配数量（${unallocated} 件）</option>` : ''}
                        </select>
                        <span class="field-hint">从已有批次移出数量时，来源批次及各工序计划数量同步减少；已完成数量不得超过拆分后的剩余量。</span>
                    </label>
                    <label class="form-field"><span>新批次数量 *</span><input class="input" type="number" name="qty" id="splitQty" min="1" step="1" required></label>
                    <label class="form-field"><span>新批次号（可选）</span><input class="input" name="lotNo" maxlength="64" placeholder="留空自动使用 L02、L03…"></label>
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="splitForm">确认拆分</button>`);
        const form = content.querySelector('#splitForm');
        const source = content.querySelector('#sourceLot');
        const qty = content.querySelector('#splitQty');

        function syncMax() {
            const lot = state.lots.find(item => item.id === Number(source.value));
            const max = lot ? lot.qty - 1 : unallocated;
            qty.max = String(Math.max(1, max));
            qty.value = String(Math.max(1, max));
        }
        source.addEventListener('change', syncMax);
        syncMax();
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const value = Number(qty.value);
            if (!Number.isInteger(value) || value < 1) {
                Aps.showFormError(content, new Error('批次数量必须是正整数'));
                return;
            }
            const payload = {qty: value, sourceLotId: source.value ? Number(source.value) : null,
                lotNo: form.elements.lotNo.value.trim() || null};
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '提交中…');
            try {
                await Aps.api(`/api/batches/orders/${state.order.id}/split`, {
                    method: 'POST', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast('生产批次已创建', 'success');
                await reloadLots();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }
})();
