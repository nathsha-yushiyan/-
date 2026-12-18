(() => {
    'use strict';

    const GROUP_LABELS = {
        three: '三轴', four: '四轴', five: '五轴', long: '长桁',
        large: '龙门', lathe: '车铣复合', qc: '质检'
    };
    const STATUS = {
        OPEN: {label: '待处理', className: 'blue'},
        IN_PROGRESS: {label: '进行中', className: 'amber'},
        COMPLETED: {label: '已完成', className: 'green'},
        CANCELLED: {label: '已取消', className: 'gray'}
    };
    const OP_STATUS = {
        PENDING: '待加工', IN_PROGRESS: '加工中', COMPLETED: '已完成'
    };
    const SIZE_LABELS = {small: '小型', medium: '中型', long: '长件'};

    const state = {
        page: 1,
        size: 20,
        status: '',
        keyword: '',
        total: 0,
        pages: 1,
        items: [],
        lines: [],
        routes: [],
        masterLoaded: false,
        requestSeq: 0
    };

    const el = {};
    let searchTimer = null;

    document.addEventListener('DOMContentLoaded', init);

    function init() {
        cacheElements();
        bindEvents();
        const today = new Intl.DateTimeFormat('zh-CN', {
            month: 'long', day: 'numeric', weekday: 'short'
        }).format(new Date());
        el.todayLabel.textContent = `${today} · 数据统一保存`;
        loadOrders();
        const params = new URLSearchParams(window.location.search);
        if (params.get('new') === '1') {
            openCreateForm();
            window.history.replaceState({}, '', '/index.html');
        } else if (params.get('orderId')) {
            const orderId = Number(params.get('orderId'));
            if (Number.isInteger(orderId) && orderId > 0) openDetail(orderId);
        }
    }

    function cacheElements() {
        [
            'refreshBtn', 'newOrderBtn', 'keywordInput', 'statusTabs', 'pageSizeSelect',
            'resetFiltersBtn', 'orderTableBody', 'orderCards', 'resultSummary',
            'pageInfo', 'pageNumber', 'prevPageBtn', 'nextPageBtn', 'modal',
            'modalContent', 'toastWrap', 'todayLabel'
        ].forEach(id => {
            el[id] = document.getElementById(id);
        });
    }

    function bindEvents() {
        el.refreshBtn.addEventListener('click', loadOrders);
        el.newOrderBtn.addEventListener('click', openCreateForm);
        el.resetFiltersBtn.addEventListener('click', resetFilters);
        el.prevPageBtn.addEventListener('click', () => changePage(state.page - 1));
        el.nextPageBtn.addEventListener('click', () => changePage(state.page + 1));
        el.pageSizeSelect.addEventListener('change', () => {
            state.size = Number(el.pageSizeSelect.value);
            state.page = 1;
            loadOrders();
        });

        const dueFrom = document.getElementById('dueFrom');
        const dueTo = document.getElementById('dueTo');
        [dueFrom, dueTo].forEach(input => {
            input.addEventListener('change', () => {
                state.page = 1;
                loadOrders();
            });
        });

        el.keywordInput.addEventListener('input', () => {
            clearTimeout(searchTimer);
            searchTimer = setTimeout(() => {
                state.keyword = el.keywordInput.value.trim();
                state.page = 1;
                loadOrders();
            }, 350);
        });
        el.keywordInput.addEventListener('keydown', event => {
            if (event.key === 'Enter') {
                clearTimeout(searchTimer);
                state.keyword = el.keywordInput.value.trim();
                state.page = 1;
                loadOrders();
            }
        });

        el.statusTabs.addEventListener('click', event => {
            const button = event.target.closest('[data-status]');
            if (!button) return;
            state.status = button.dataset.status;
            state.page = 1;
            el.statusTabs.querySelectorAll('.filter-tab').forEach(tab => {
                tab.classList.toggle('active', tab === button);
            });
            loadOrders();
        });

        document.addEventListener('click', event => {
            const soon = event.target.closest('.soon');
            if (soon) {
                toast(`${soon.dataset.module || '该功能'}将在后续阶段接通`, 'warn');
                return;
            }
            const action = event.target.closest('[data-action]');
            if (!action) return;
            const id = Number(action.dataset.id);
            if (action.dataset.action === 'detail') openDetail(id);
            if (action.dataset.action === 'edit') {
                const row = state.items.find(item => item.id === id);
                if (row) openEditForm(row);
            }
            if (action.dataset.action === 'close-modal') closeModal();
        });

        el.modal.addEventListener('click', event => {
            if (event.target === el.modal) closeModal();
        });
    }

    async function loadOrders() {
        const requestSeq = ++state.requestSeq;
        const params = new URLSearchParams({
            page: String(state.page),
            size: String(state.size)
        });
        if (state.keyword) params.set('keyword', state.keyword);
        if (state.status) params.set('status', state.status);

        const dueFrom = document.getElementById('dueFrom');
        const dueTo = document.getElementById('dueTo');
        if (dueFrom && dueFrom.value) params.set('dueFrom', `${dueFrom.value}T00:00:00`);
        if (dueTo && dueTo.value) {
            params.set('dueTo', `${addDays(dueTo.value, 1)}T00:00:00`);
        }

        el.refreshBtn.disabled = true;
        try {
            const data = await api(`/api/orders?${params.toString()}`);
            if (requestSeq !== state.requestSeq) return;
            if (data.items.length === 0 && data.total > 0 && state.page > data.pages) {
                state.page = Math.max(1, data.pages);
                return loadOrders();
            }
            state.items = data.items;
            state.total = data.total;
            state.pages = Math.max(1, data.pages);
            state.page = data.page;
            renderOrders();
        } catch (error) {
            if (requestSeq === state.requestSeq) {
                el.orderTableBody.innerHTML = `<tr><td colspan="7" class="empty">${esc(error.message)}</td></tr>`;
                el.orderCards.innerHTML = `<div class="empty">${esc(error.message)}</div>`;
                el.resultSummary.textContent = '订单读取失败';
                toast(error.message, 'warn');
            }
        } finally {
            el.refreshBtn.disabled = false;
        }
    }

    function renderOrders() {
        const start = state.total === 0 ? 0 : (state.page - 1) * state.size + 1;
        const end = Math.min(state.total, start + state.items.length - 1);
        el.resultSummary.textContent = `共 ${formatNumber(state.total)} 单，当前显示 ${start}–${end}；列表与总数使用相同筛选条件`;
        el.pageInfo.textContent = `显示 ${start}–${end} / 共 ${formatNumber(state.total)} 单`;
        el.pageNumber.textContent = `${state.page} / ${state.pages}`;
        el.prevPageBtn.disabled = state.page <= 1;
        el.nextPageBtn.disabled = state.page >= state.pages;

        if (state.items.length === 0) {
            el.orderTableBody.innerHTML = '<tr><td colspan="7" class="empty">没有符合条件的订单，可调整搜索或筛选条件。</td></tr>';
            el.orderCards.innerHTML = '<div class="empty">没有符合条件的订单。</div>';
            return;
        }

        el.orderTableBody.innerHTML = state.items.map(order => {
            const progress = progressInfo(order);
            const status = statusMeta(order.status);
            const due = dueInfo(order);
            return `
                <tr>
                    <td>
                        <button class="order-number" data-action="detail" data-id="${order.id}">${esc(order.productionNo)}</button>
                        <div class="customer-number">${esc(order.customerOrderNo)}</div>
                    </td>
                    <td>
                        <div class="product-name">${esc(order.productName)}</div>
                        <div class="line-name" title="${esc(order.lineName)}">${esc(order.routeCode)} · ${esc(order.lineName)}</div>
                    </td>
                    <td>
                        <div class="qty-stack">
                            <div class="qty-line"><b>${formatNumber(order.qty)} 件</b><small>末道 ${formatNumber(order.completedQty)}</small></div>
                            <div class="mini-bar"><i class="${progress.percent >= 100 ? 'green' : ''}" style="width:${progress.percent}%"></i></div>
                        </div>
                    </td>
                    <td>
                        <div class="due-date">${esc(formatDateTime(order.dueAt))}</div>
                        <div class="due-state ${due.overdue ? 'overdue' : ''}">${esc(due.label)}</div>
                    </td>
                    <td><span class="pill ${status.className}">${status.label}</span></td>
                    <td>
                        <div class="ready-flags">
                            <span class="ready-flag ${order.materialReady ? '' : 'not-ready'}">${order.materialReady ? '✓ 物料就绪' : '! 物料未齐'}</span>
                            <span class="ready-flag ${order.programReady ? '' : 'not-ready'}">${order.programReady ? '✓ 程序就绪' : '! 程序未齐'}</span>
                        </div>
                    </td>
                    <td>
                        <div class="row-actions">
                            <button class="btn small" data-action="detail" data-id="${order.id}">详情</button>
                            <button class="btn small" data-action="edit" data-id="${order.id}" data-roles="ADMIN,PLANNER">改交期/数量</button>
                        </div>
                    </td>
                </tr>`;
        }).join('');

        el.orderCards.innerHTML = state.items.map(order => {
            const progress = progressInfo(order);
            const status = statusMeta(order.status);
            const due = dueInfo(order);
            return `
                <article class="order-card">
                    <div class="order-card-top">
                        <button class="order-number" data-action="detail" data-id="${order.id}">${esc(order.productionNo)}</button>
                        <span class="pill ${status.className}">${status.label}</span>
                    </div>
                    <div class="order-card-name">${esc(order.productName)} <span>${esc(order.qty)} 件</span></div>
                    <div class="order-card-meta">
                        <span>${esc(order.customerOrderNo)}</span>
                        <b>${esc(order.routeCode)}</b>
                    </div>
                    <div class="order-card-progress">
                        <span>末道工序已完成 <b>${order.completedQty} / ${order.qty}</b></span>
                        <span>${progress.percent}%</span>
                    </div>
                    <div class="mini-bar"><i class="${progress.percent >= 100 ? 'green' : ''}" style="width:${progress.percent}%"></i></div>
                    <div class="order-card-foot">
                        <span class="${due.overdue ? 'text-red' : ''}">交期 ${esc(formatDateTime(order.dueAt))} · ${esc(due.label)}</span>
                        <span class="order-card-actions">
                            <button class="btn small" data-action="detail" data-id="${order.id}">详情</button>
                            <button class="btn small" data-action="edit" data-id="${order.id}" data-roles="ADMIN,PLANNER">修改</button>
                        </span>
                    </div>
                </article>`;
        }).join('');
    }

    async function openDetail(id) {
        try {
            const [order, resources] = await Promise.all([
                api(`/api/orders/${id}`),
                Aps.hasPermission('schedule:edit') ? api('/api/master/resources') : Promise.resolve(null)
            ]);
            const equipment = resources?.equipment || [];
            const status = statusMeta(order.status);
            const progress = progressInfo(order);
            const operations = order.operations.map(op => {
                const started = op.locked || op.completedQty > 0 || op.scrapQty > 0;
                const designationEditor = Aps.hasPermission('schedule:edit') && !started ? `
                    <div class="route-designated-edit">
                        <label class="field-hint" for="designated-${op.seqNo}">临时指定机台（排产硬约束，仅影响本单）</label>
                        <select class="select" id="designated-${op.seqNo}" data-designated-select data-seq="${op.seqNo}">
                            <option value="">不指定</option>
                            ${equipment.map(eq => `<option value="${esc(eq.code)}"${eq.code === op.designatedEquipmentCode ? ' selected' : ''}>${esc(eq.code)} · ${esc(eq.name || '')}</option>`).join('')}
                        </select>
                        <button class="btn small" type="button" data-designated-save data-seq="${op.seqNo}">保存</button>
                    </div>` : `
                    <div class="route-meta">指定机台：${op.designatedEquipmentCode ? `<b>${esc(op.designatedEquipmentCode)}</b>` : '不指定'}${started ? '（已开工，不可修改）' : ''}</div>`;
                return `
                <div class="route-step">
                    <div class="route-index">${op.seqNo}</div>
                    <div>
                        <div class="route-name">${esc(op.operationName)}
                            <span class="op-status ${esc(op.status)}">${esc(OP_STATUS[op.status] || op.status)}</span>
                        </div>
                        <div class="route-meta">${esc(GROUP_LABELS[op.operationGroup] || op.operationGroup)} · 准备 ${formatMinutes(op.setupMinutes)} 分钟 · 单件 ${formatMinutes(op.unitMinutes)} 分钟</div>
                        <div class="route-meta">报工进度 ${formatNumber(op.completedQty)} / ${formatNumber(op.plannedQty)} 件${op.scrapQty ? ` · 不合格 ${op.scrapQty} 件` : ''}</div>
                        ${designationEditor}
                    </div>
                    <div class="route-time">${op.completedQty >= op.plannedQty ? '已完成' : `${Math.round(op.completedQty / op.plannedQty * 100)}%`}</div>
                </div>`;
            }).join('');

            openModal(`
                <div class="modal-head">
                    <div class="modal-title-wrap">
                        <div class="modal-title" id="modalTitle">${esc(order.productionNo)} <span class="pill ${status.className}">${status.label}</span></div>
                        <div class="modal-subtitle">${esc(order.customerOrderNo)} · 订单版本 ${order.version}</div>
                    </div>
                    <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭">
                        <svg class="icon"><use href="#i-close"/></svg>
                    </button>
                </div>
                <div class="modal-body">
                    <div class="detail-grid">
                        ${detailItem('产品名称', order.productName)}
                        ${detailItem('订单数量', `${order.qty} 件`)}
                        ${detailItem('工件尺寸', SIZE_LABELS[order.sizeCode] || order.sizeCode)}
                        ${detailItem('交期', formatDateTime(order.dueAt))}
                        ${detailItem('下单时间', formatDateTime(order.orderDate))}
                        ${detailItem('就绪时间', formatDateTime(order.readyAt))}
                        ${detailItem('产线', order.lineName)}
                        ${detailItem('工艺路线', order.routeCode)}
                        ${detailItem('物料 / 程序', `${order.materialReady ? '物料齐' : '物料未齐'} / ${order.programReady ? '程序齐' : '程序未齐'}`)}
                    </div>
                    <div class="order-progress-head" style="margin-top:16px"><span>末道工序累计合格数量</span><b>${order.completedQty} / ${order.qty} 件 · ${progress.percent}%</b></div>
                    <div class="mini-bar"><i class="${progress.percent >= 100 ? 'green' : ''}" style="width:${progress.percent}%"></i></div>
                    <div class="detail-route-block">
                        <div class="detail-section-title">订单工序快照</div>
                        <div class="route-list">${operations || '<div class="empty">没有工序</div>'}</div>
                    </div>
                </div>
                <div class="modal-foot">
                    <button class="btn" data-action="close-modal">关闭</button>
                    <button class="btn primary" id="editFromDetailBtn" data-roles="ADMIN,PLANNER">修改交期 / 数量</button>
                </div>`);
            document.getElementById('editFromDetailBtn').addEventListener('click', () => openEditForm(order));
            el.modalContent.querySelectorAll('[data-designated-save]').forEach(button => {
                button.addEventListener('click', async () => {
                    const seqNo = Number(button.dataset.seq);
                    const select = el.modalContent.querySelector(`[data-designated-select][data-seq="${seqNo}"]`);
                    const equipmentCode = select.value;
                    button.disabled = true;
                    const original = button.textContent;
                    button.textContent = '保存中…';
                    try {
                        await api(`/api/orders/${id}/operations/${seqNo}/designated-equipment`, {
                            method: 'PUT',
                            body: JSON.stringify({equipmentCode})
                        });
                        toast(equipmentCode
                            ? `已临时指定机台 ${equipmentCode}；重新试排后按硬约束锁定`
                            : '已取消该工序的指定机台', 'success');
                        await openDetail(id);
                    } catch (error) {
                        toast(error.message, 'warn');
                        button.disabled = false;
                        button.textContent = original;
                    }
                });
            });
        } catch (error) {
            toast(error.message, 'warn');
        }
    }

    async function openCreateForm() {
        if (!await ensureOrderPlanner()) return;
        try {
            if (!state.masterLoaded) await loadMasterData();
            const defaultLine = state.lines.some(line => line.code === 'flex') ? 'flex' : state.lines[0]?.code;
            const tomorrow = new Date();
            tomorrow.setDate(tomorrow.getDate() + 1);
            tomorrow.setHours(18, 0, 0, 0);

            openModal(`
                <div class="modal-head">
                    <div>
                        <div class="modal-title" id="modalTitle">新增订单</div>
                        <div class="modal-subtitle">保存时从所选工艺模板生成订单工序快照</div>
                    </div>
                    <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭"><svg class="icon"><use href="#i-close"/></svg></button>
                </div>
                <form id="createOrderForm">
                    <div class="modal-body">
                        <div class="form-error-banner" id="formError" hidden></div>
                        <div class="form-grid">
                            <div class="form-section-title">客户与产品</div>
                            ${field('customerOrderNo', '客户订单号 *', 'text', '例如：CUST-2026-001', {required: true, maxlength: 64})}
                            ${field('productionNo', '生产编号', 'text', '留空由服务端发号；手工编号需唯一', {maxlength: 64})}
                            ${field('productName', '产品名称 *', 'text', '例如：支座 A', {required: true, maxlength: 128})}
                            ${field('qty', '订单数量 *', 'number', '请输入大于 0 的整数', {required: true, min: 1, step: 1, value: 20})}
                            <div class="form-field">
                                <label class="form-label" for="sizeCode">工件尺寸 *</label>
                                <select class="select" id="sizeCode" name="sizeCode">
                                    <option value="small">小型（small）</option>
                                    <option value="medium">中型（medium）</option>
                                    <option value="long">长件（long）</option>
                                </select>
                            </div>

                            <div class="form-section-title">产线与工艺</div>
                            <div class="form-field">
                                <label class="form-label" for="lineCode">产线 *</label>
                                <select class="select" id="lineCode" name="lineCode">
                                    ${state.lines.map(line => `<option value="${esc(line.code)}" ${line.code === defaultLine ? 'selected' : ''}>${esc(line.shortName)}</option>`).join('')}
                                </select>
                            </div>
                            <div class="form-field">
                                <label class="form-label" for="routeCode">产品 / 工艺路线 *</label>
                                <select class="select" id="routeCode" name="routeCode" required></select>
                            </div>
                            <div class="form-field full">
                                <div class="form-label">工序与标准工时预览</div>
                                <div class="route-preview" id="routePreview"></div>
                                <div class="form-hint">预览按订单数量计算每道工序的准备时间 + 数量 × 单件时间，不含排队、等待和异常。</div>
                            </div>

                            <div class="form-section-title">交期与就绪状态</div>
                            ${field('dueAt', '交期 *', 'datetime-local', '', {required: true, value: toDateTimeInput(tomorrow)})}
                            ${field('readyAt', '预计就绪时间', 'datetime-local', '留空表示现在已就绪')}
                            <div class="form-field full">
                                <div class="checkbox-grid">
                                    <label class="checkbox-label"><input type="checkbox" name="materialReady" checked> 物料已齐套</label>
                                    <label class="checkbox-label"><input type="checkbox" name="programReady" checked> 程序已就绪</label>
                                </div>
                            </div>
                        </div>
                    </div>
                    <div class="modal-foot">
                        <button type="button" class="btn" data-action="close-modal">取消</button>
                        <button type="submit" class="btn primary" id="submitOrderBtn">创建订单</button>
                    </div>
                </form>`);

            const form = document.getElementById('createOrderForm');
            const lineSelect = form.elements.lineCode;
            const routeSelect = form.elements.routeCode;
            lineSelect.addEventListener('change', () => {
                fillRouteSelect(lineSelect.value);
                syncRouteProduct(form);
                updateRoutePreview(form);
            });
            routeSelect.addEventListener('change', () => {
                syncRouteProduct(form);
                updateRoutePreview(form);
            });
            form.elements.qty.addEventListener('input', () => updateRoutePreview(form));
            form.addEventListener('submit', submitCreateOrder);

            fillRouteSelect(lineSelect.value);
            syncRouteProduct(form);
            updateRoutePreview(form);
        } catch (error) {
            toast(error.message, 'warn');
        }
    }

    async function openEditForm(order) {
        if (!await ensureOrderPlanner()) return;
        openModal(`
            <div class="modal-head">
                <div>
                    <div class="modal-title" id="modalTitle">修改交期 / 数量</div>
                    <div class="modal-subtitle">${esc(order.productionNo)} · ${esc(order.productName)}</div>
                </div>
                <button class="btn ghost modal-close" data-action="close-modal" aria-label="关闭"><svg class="icon"><use href="#i-close"/></svg></button>
            </div>
            <form id="editOrderForm">
                <div class="modal-body">
                    <div class="form-error-banner" id="formError" hidden></div>
                    <div class="form-grid">
                        ${field('qty', '订单数量 *', 'number', '不能小于任一道工序已报工数量', {required: true, min: 1, step: 1, value: order.qty})}
                        ${field('dueAt', '交期 *', 'datetime-local', '', {required: true, value: toDateTimeInput(order.dueAt)})}
                        <div class="form-field full">
                            <div class="form-hint">当前末道工序已完成 ${order.completedQty} 件。修改数量不会删除历史报工；保存后形成新的订单数据，已发布排产版本不会被覆盖。</div>
                        </div>
                    </div>
                </div>
                <div class="modal-foot">
                    <button type="button" class="btn" data-action="close-modal">取消</button>
                    <button type="submit" class="btn primary" id="submitOrderBtn">保存修改</button>
                </div>
            </form>`);

        const form = document.getElementById('editOrderForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const payload = {
                qty: Number(form.elements.qty.value),
                dueAt: form.elements.dueAt.value,
                version: order.version
            };
            const submit = document.getElementById('submitOrderBtn');
            submit.disabled = true;
            submit.textContent = '保存中…';
            clearFormErrors(form);
            try {
                const updated = await api(`/api/orders/${order.id}/delivery`, {
                    method: 'PUT', body: JSON.stringify(payload)
                });
                closeModal();
                toast('订单交期和数量已保存', 'success');
                await loadOrders();
                await openDetail(updated.id);
            } catch (error) {
                showFormError(form, error);
                submit.disabled = false;
                submit.textContent = '保存修改';
            }
        });
    }

    async function submitCreateOrder(event) {
        event.preventDefault();
        const form = event.currentTarget;
        const submit = document.getElementById('submitOrderBtn');
        clearFormErrors(form);

        const payload = {
            customerOrderNo: form.elements.customerOrderNo.value.trim(),
            productionNo: form.elements.productionNo.value.trim() || null,
            productName: form.elements.productName.value.trim(),
            qty: Number(form.elements.qty.value),
            dueAt: form.elements.dueAt.value,
            readyAt: form.elements.readyAt.value || null,
            sizeCode: form.elements.sizeCode.value,
            routeCode: form.elements.routeCode.value,
            materialReady: form.elements.materialReady.checked,
            programReady: form.elements.programReady.checked
        };

        submit.disabled = true;
        submit.textContent = '创建中…';
        try {
            const created = await api('/api/orders', {
                method: 'POST', body: JSON.stringify(payload)
            });
            closeModal();
            toast('订单已创建，工序快照已生成', 'success');
            resetFilters(false);
            state.page = 1;
            await loadOrders();
            await openDetail(created.id);
            try {
                const preview = await api('/api/schedule/preview', {
                    method: 'POST',
                    body: JSON.stringify({triggerType: 'ORDER_CHANGE', note: `新订单 ${created.productionNo} 创建后自动试排`})
                });
                toast(`已生成试排草稿 #${preview.run.id}，可在排产甘特图查看`, 'success');
            } catch (previewError) {
                toast(`订单已保存，但自动试排失败：${previewError.message}`, 'warn');
            }
        } catch (error) {
            showFormError(form, error);
            submit.disabled = false;
            submit.textContent = '创建订单';
        }
    }

    async function loadMasterData() {
        const data = await api('/api/master/order-form');
        state.lines = data.lines;
        state.routes = data.routes;
        state.masterLoaded = true;
    }

    function fillRouteSelect(lineCode) {
        const select = document.getElementById('routeCode');
        const routes = state.routes.filter(route => route.lineCode === lineCode);
        select.innerHTML = routes.map(route =>
            `<option value="${esc(route.code)}">${esc(route.productName)} · ${esc(route.code)}</option>`
        ).join('');
        select.disabled = routes.length === 0;
    }

    function syncRouteProduct(form) {
        const route = currentRoute(form);
        if (route && form.elements.productName) {
            form.elements.productName.value = route.productName;
        }
    }

    function updateRoutePreview(form) {
        const preview = document.getElementById('routePreview');
        const route = currentRoute(form);
        if (!route) {
            preview.innerHTML = '<div class="empty">该产线暂无可选工艺路线</div>';
            return;
        }
        const qty = Math.max(0, Number(form.elements.qty.value) || 0);
        const rows = route.operations.map(op => {
            const minutes = Math.ceil(op.setupMinutes + qty * op.unitMinutes);
            return `<div class="preview-op">
                <span>${esc(op.seq)}. ${esc(op.name)}</span>
                <span class="preview-group">${esc(GROUP_LABELS[op.group] || op.group)}</span>
                <span class="minutes">${formatNumber(minutes)} 分钟</span>
            </div>`;
        }).join('');
        const total = route.operations.reduce((sum, op) =>
            sum + Math.ceil(op.setupMinutes + qty * op.unitMinutes), 0);
        preview.innerHTML = rows + `<div class="preview-total">合计 ${formatNumber(total)} 分钟（约 ${(total / 60).toFixed(1)} 小时）</div>`;
    }

    function currentRoute(form) {
        const code = form.elements.routeCode.value;
        return state.routes.find(route => route.code === code);
    }

    function changePage(page) {
        if (page < 1 || page > state.pages || page === state.page) return;
        state.page = page;
        loadOrders();
        document.querySelector('.orders-card')?.scrollIntoView({behavior: 'smooth', block: 'start'});
    }

    function resetFilters(reload = true) {
        state.keyword = '';
        state.status = '';
        state.page = 1;
        el.keywordInput.value = '';
        el.statusTabs.querySelectorAll('.filter-tab').forEach(tab => {
            tab.classList.toggle('active', tab.dataset.status === '');
        });
        const dueFrom = document.getElementById('dueFrom');
        const dueTo = document.getElementById('dueTo');
        if (dueFrom) dueFrom.value = '';
        if (dueTo) dueTo.value = '';
        if (reload) loadOrders();
    }

    async function api(url, options = {}) {
        return Aps.api(url, options);
    }

    async function ensureOrderPlanner() {
        const user = await Aps.whenUserReady();
        if (user && ['ADMIN', 'PLANNER'].includes(user.role)) return true;
        toast('当前账号只有查看和报工权限，不能新增或修改订单', 'warn');
        return false;
    }

    function showFormError(form, error) {
        const banner = document.getElementById('formError');
        banner.hidden = false;
        banner.textContent = error.message;
        Object.entries(error.fieldErrors || {}).forEach(([name, message]) => {
            const input = form.elements[name];
            if (!input) return;
            input.setAttribute('aria-invalid', 'true');
            const field = input.closest('.form-field');
            if (!field) return;
            let errorNode = field.querySelector('.field-error');
            if (!errorNode) {
                errorNode = document.createElement('div');
                errorNode.className = 'field-error';
                field.appendChild(errorNode);
            }
            errorNode.textContent = message;
        });
    }

    function clearFormErrors(form) {
        form.querySelectorAll('[aria-invalid="true"]').forEach(input => input.removeAttribute('aria-invalid'));
        form.querySelectorAll('.field-error').forEach(node => node.remove());
        const banner = document.getElementById('formError');
        if (banner) {
            banner.hidden = true;
            banner.textContent = '';
        }
    }

    function openModal(content) {
        el.modalContent.innerHTML = content;
        if (!el.modal.open) el.modal.showModal();
    }

    function closeModal() {
        if (el.modal.open) el.modal.close();
    }

    function toast(message, type = '') {
        const node = document.createElement('div');
        node.className = `toast ${type}`;
        node.textContent = message;
        el.toastWrap.appendChild(node);
        setTimeout(() => node.remove(), 3800);
    }

    function field(name, label, type, placeholder, options = {}) {
        const attrs = [
            `id="${name}"`, `name="${name}"`, `type="${type}"`,
            `class="input"`, placeholder ? `placeholder="${esc(placeholder)}"` : '',
            options.required ? 'required' : '',
            options.maxlength ? `maxlength="${options.maxlength}"` : '',
            options.min !== undefined ? `min="${options.min}"` : '',
            options.step !== undefined ? `step="${options.step}"` : '',
            options.value !== undefined ? `value="${esc(options.value)}"` : ''
        ].filter(Boolean).join(' ');
        return `<div class="form-field">
            <label class="form-label" for="${name}">${label}</label>
            <input ${attrs}>
        </div>`;
    }

    function detailItem(label, value) {
        return `<div class="detail-item"><div class="detail-label">${esc(label)}</div><div class="detail-value">${esc(value ?? '—')}</div></div>`;
    }

    function progressInfo(order) {
        const percent = order.qty > 0 ? Math.min(100, Math.round(order.completedQty / order.qty * 100)) : 0;
        return {percent};
    }

    function statusMeta(status) {
        return STATUS[status] || {label: status || '未知', className: 'gray'};
    }

    function dueInfo(order) {
        if (order.status === 'COMPLETED') return {label: '订单已完成', overdue: false};
        const due = new Date(order.dueAt);
        const now = new Date();
        if (due < now) return {label: '已过交期，请优先核查', overdue: true};
        const days = (due - now) / 86400000;
        if (days <= 3) return {label: '3 天内到期', overdue: false};
        return {label: '尚未到交期', overdue: false};
    }

    function formatDateTime(value) {
        if (!value) return '—';
        return String(value).replace('T', ' ').slice(0, 16);
    }

    function formatMinutes(value) {
        return Number.isInteger(value) ? String(value) : Number(value).toFixed(1);
    }

    function formatNumber(value) {
        return new Intl.NumberFormat('zh-CN').format(Number(value) || 0);
    }

    function toDateTimeInput(value) {
        if (typeof value === 'string') return value.slice(0, 16);
        const pad = number => String(number).padStart(2, '0');
        return `${value.getFullYear()}-${pad(value.getMonth() + 1)}-${pad(value.getDate())}T${pad(value.getHours())}:${pad(value.getMinutes())}`;
    }

    function addDays(dateString, days) {
        const date = new Date(`${dateString}T00:00:00`);
        date.setDate(date.getDate() + days);
        const pad = number => String(number).padStart(2, '0');
        return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
    }

    function esc(value) {
        return String(value ?? '').replace(/[&<>"']/g, char => ({
            '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
        }[char]));
    }
})();
