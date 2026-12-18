(() => {
    'use strict';

    const OP_STATUS = {
        PENDING: ['待加工', 'gray'],
        IN_PROGRESS: ['加工中', 'amber'],
        COMPLETED: ['已完成', 'green']
    };
    const ORDER_STATUS = {
        OPEN: ['待处理', 'blue'],
        IN_PROGRESS: ['进行中', 'amber'],
        COMPLETED: ['已完成', 'green'],
        CANCELLED: ['已取消', 'gray']
    };
    const AUDIT_ACTIONS = {
        LOGIN: '登录成功', LOGOUT: '退出登录', LOGIN_FAILED: '登录失败',
        PASSWORD_CHANGED: '修改密码', ORDER_CREATED: '新建订单', ORDER_UPDATED: '修改订单',
        ROUTE_HOURS_UPDATED: '修改工艺工时', SCHEDULE_PREVIEWED: '生成试排',
        SCHEDULE_PUBLISHED: '发布排产', BASELINE_SET: '设置基线',
        DOWNTIME_CREATED: '登记停机', DOWNTIME_RELEASED: '恢复设备',
        LEAVE_CREATED: '登记请假', LEAVE_RELEASED: '恢复人员', WORK_REPORTED: '工序报工',
        USER_CREATED: '新增账号', USER_UPDATED: '修改账号', USER_PASSWORD_RESET: '重置密码'
    };
    const ROLE_LABELS = {ADMIN: '管理员', PLANNER: '计划员', OPERATOR: '操作员'};

    const params = new URLSearchParams(window.location.search);
    const requestedOrderId = Number(params.get('orderId'));
    const state = {
        orderId: Number.isInteger(requestedOrderId) && requestedOrderId > 0 ? requestedOrderId : null,
        operations: [],
        reports: [],
        resources: {equipment: [], people: []},
        user: Aps.getUser(),
        users: [],
        auditLoaded: false,
        usersLoaded: false
    };

    const el = {};
    let searchTimer = null;

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'newReportBtn', 'operationBody', 'reportBody', 'keywordInput',
            'includeCompleted', 'searchBtn', 'operationSummary', 'orderFilterChip',
            'reportIdentity', 'exportReportsBtn', 'auditBody', 'auditEntity', 'auditPager',
            'auditRefreshBtn', 'userBody', 'newUserBtn', 'operationCardTitle',
            'reportCardTitle', 'reportCardSub'].forEach(id => el[id] = document.getElementById(id));

        el.refreshBtn.addEventListener('click', refreshAll);
        el.newReportBtn.addEventListener('click', () => openReportDialog());
        el.searchBtn.addEventListener('click', loadOperations);
        el.includeCompleted.addEventListener('change', loadOperations);
        el.keywordInput.addEventListener('input', () => {
            clearTimeout(searchTimer);
            searchTimer = setTimeout(loadOperations, 350);
        });
        el.keywordInput.addEventListener('keydown', event => {
            if (event.key === 'Enter') {
                clearTimeout(searchTimer);
                loadOperations();
            }
        });
        el.operationBody.addEventListener('click', event => {
            const button = event.target.closest('[data-report-id]');
            if (button) openReportDialog(Number(button.dataset.reportId));
            const orderLink = event.target.closest('[data-order-id]');
            if (orderLink && !button) {
                window.location.assign(`/index.html?orderId=${orderLink.dataset.orderId}`);
            }
        });
        el.exportReportsBtn.addEventListener('click', exportReports);
        el.auditRefreshBtn.addEventListener('click', () => loadAudit(1));
        el.auditEntity.addEventListener('change', () => loadAudit(1));
        el.newUserBtn.addEventListener('click', () => openUserDialog());
        el.userBody.addEventListener('click', event => {
            const edit = event.target.closest('[data-edit-user]');
            const reset = event.target.closest('[data-reset-user]');
            if (edit) {
                const user = state.users.find(item => item.id === Number(edit.dataset.editUser));
                if (user) openUserDialog(user);
            }
            if (reset) {
                const user = state.users.find(item => item.id === Number(reset.dataset.resetUser));
                if (user) openPasswordResetDialog(user);
            }
        });

        if (state.orderId) {
            el.orderFilterChip.hidden = false;
            el.orderFilterChip.innerHTML = `仅看订单 #${state.orderId} <button type="button" aria-label="清除订单筛选">×</button>`;
            el.orderFilterChip.querySelector('button').addEventListener('click', () => {
                state.orderId = null;
                const url = new URL(window.location.href);
                url.searchParams.delete('orderId');
                window.history.replaceState({}, '', url);
                el.orderFilterChip.hidden = true;
                refreshAll();
            });
        }

        state.user = await Aps.whenUserReady();
        if (!state.user) return;
        handleUser(state.user);
        await refreshAll();
    }

    function handleUser(user) {
        state.user = user;
        const isOperator = user.role === 'OPERATOR';
        el.newReportBtn.hidden = !Aps.hasPermission('report:create');
        const person = user.personCode ? `绑定人员 ${Aps.esc(user.personCode)}` : '未绑定生产人员档案';
        el.reportIdentity.innerHTML = `<svg class="icon"><use href="#i-user"/></svg>
            <div>当前账号：<strong>${Aps.esc(user.displayName || user.username)}</strong>
            （${Aps.esc(Aps.roleLabel(user.role))}，${person}）。报工人由后端登录上下文确定。</div>`;
        if (isOperator) {
            el.operationCardTitle.textContent = '我的可报工任务';
            el.operationSummary.textContent = '仅显示本人有资格、设备与工序兼容的未完成工序';
            el.reportCardTitle.textContent = '我的报工记录';
            el.reportCardSub.textContent = '仅显示实际操作人员为本人的流水；计划员或管理员代录也会归入本人记录';
            el.includeCompleted.checked = false;
        }
    }

    async function loadResources() {
        if (state.user?.role === 'OPERATOR') {
            state.resources = {equipment: [], people: []};
            return;
        }
        try {
            state.resources = await Aps.api('/api/master/resources');
        } catch (error) {
            Aps.toast(`资源档案读取失败：${error.message}`, 'error');
        }
    }

    async function refreshAll() {
        await loadResources();
        await Promise.all([loadOperations(), loadReports()]);
        if (state.user?.role === 'ADMIN') {
            await loadUsers();
            loadAudit();
        }
    }

    async function loadOperations() {
        if (state.user?.role === 'OPERATOR' && !state.user.personCode) {
            state.operations = [];
            el.operationBody.innerHTML = '<tr><td colspan="8" class="empty">当前账号未绑定人员档案，请联系管理员绑定后再查看可报工任务。</td></tr>';
            return;
        }
        const includeCompleted = state.user?.role !== 'OPERATOR' && el.includeCompleted.checked;
        const query = new URLSearchParams({
            includeCompleted: String(includeCompleted),
            limit: '300'
        });
        if (state.orderId) query.set('orderId', String(state.orderId));
        const keyword = el.keywordInput.value.trim();
        if (keyword) query.set('keyword', keyword);
        try {
            state.operations = await Aps.api(`/api/reports/operations?${query}`);
            renderOperations();
        } catch (error) {
            el.operationBody.innerHTML = `<tr><td colspan="8" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function renderOperations() {
        const isOperator = state.user?.role === 'OPERATOR';
        el.operationSummary.textContent = `共 ${state.operations.length} 道${isOperator ? '本人可报工' : ''}工序；剩余数量 = 计划数量 − 累计合格数量`;
        if (!state.operations.length) {
            el.operationBody.innerHTML = `<tr><td colspan="8" class="empty">${isOperator
                ? '当前没有符合条件的可报工工序。请联系管理员核对人员设备资格，或清空搜索关键字。'
                : '没有符合条件的工序。可尝试清空关键字或勾选“包含已完成”。'}</td></tr>`;
            return;
        }
        el.operationBody.innerHTML = state.operations.map(op => {
            const status = OP_STATUS[op.status] || [op.status, 'gray'];
            const orderStatus = ORDER_STATUS[op.orderStatus] || [op.orderStatus, 'gray'];
            const canReport = op.remainingQty > 0 && op.orderStatus !== 'COMPLETED' && op.orderStatus !== 'CANCELLED';
            const actual = [op.actualEquipmentCode, op.actualPersonCode].filter(Boolean).join(' / ');
            const production = isOperator
                ? `<strong>${Aps.esc(op.productionNo)}</strong>`
                : `<button class="order-number production-link" type="button" data-order-id="${op.orderId}">${Aps.esc(op.productionNo)}</button>`;
            return `<tr>
                <td>${production}
                    <div class="cell-sub">${Aps.esc(op.customerOrderNo)} · ${Aps.esc(op.productName)}</div></td>
                <td><strong>${op.seqNo}. ${Aps.esc(op.operationName)}</strong>
                    <div class="cell-sub">${Aps.esc(op.operationGroup)} · 第 ${op.seqNo}/${op.lastSeqNo} 道</div></td>
                <td><span class="nowrap">${Aps.fmtNumber(op.completedQty)} / ${Aps.fmtNumber(op.plannedQty)}</span>
                    <div class="progress-track"><span style="width:${Math.min(100, op.completedQty / op.plannedQty * 100).toFixed(1)}%"></span></div></td>
                <td><strong class="remaining-qty">${canReport ? op.remainingQty : '—'}</strong></td>
                <td class="nowrap">${Aps.fmtDateTime(op.dueAt).slice(0, 10)}<div class="cell-sub">${Aps.pill(orderStatus[0], orderStatus[1])}</div></td>
                <td>${actual ? `<span class="nowrap">${Aps.esc(actual)}</span>` : '<span class="muted">尚未开工</span>'}</td>
                <td>${Aps.pill(status[0], status[1])}</td>
                <td>${canReport
                    ? `<button class="btn small primary" type="button" data-report-id="${op.id}">报工</button>`
                    : '<span class="muted">不可报工</span>'}</td>
            </tr>`;
        }).join('');
    }

    async function loadReports() {
        if (state.user?.role === 'OPERATOR' && !state.user.personCode) {
            state.reports = [];
            el.reportBody.innerHTML = '<tr><td colspan="6" class="empty">绑定人员档案后才能查看本人报工记录。</td></tr>';
            return;
        }
        const query = new URLSearchParams({limit: '150'});
        if (state.orderId) query.set('orderId', String(state.orderId));
        try {
            state.reports = await Aps.api(`/api/reports?${query}`);
            renderReports();
        } catch (error) {
            el.reportBody.innerHTML = `<tr><td colspan="6" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function renderReports() {
        const isOperator = state.user?.role === 'OPERATOR';
        el.exportReportsBtn.hidden = isOperator || state.reports.length === 0;
        if (!state.reports.length) {
            el.reportBody.innerHTML = `<tr><td colspan="6" class="empty">${isOperator ? '你还没有报工记录' : '还没有报工记录'}</td></tr>`;
            return;
        }
        el.reportBody.innerHTML = state.reports.map(report => `<tr>
            <td class="nowrap">${Aps.fmtDateTime(report.reportedAt)}</td>
            <td><strong>${Aps.esc(report.productionNo)}</strong><div class="cell-sub">${report.seqNo}. ${Aps.esc(report.operationName)} · 批次 ${Aps.esc(report.lotNo || report.lotId || '—')}</div></td>
            <td class="nowrap"><span class="good-qty">合格 ${report.goodQty}</span> / <span class="scrap-qty">报废 ${report.scrapQty}</span></td>
            <td>${report.actualMinutes == null ? '—' : `${Number(report.actualMinutes).toFixed(1)} 分钟`}</td>
            <td>${Aps.esc(report.equipmentName || report.equipmentCode || '—')}<div class="cell-sub">${Aps.esc(report.personName || report.personCode || '—')}</div></td>
            <td>${Aps.esc(report.reporterName || report.reporterUserId || '—')}</td>
        </tr>`).join('');
    }

    function openReportDialog(operationId = null) {
        if (!state.user) {
            Aps.toast('登录身份尚未加载，请稍后重试', 'warn');
            return;
        }
        if (state.user.role === 'OPERATOR' && !state.user.personCode) {
            Aps.toast('当前账号未关联人员档案，请联系管理员绑定后再报工', 'error');
            return;
        }
        const reportable = state.operations.filter(op => op.remainingQty > 0
            && op.orderStatus !== 'COMPLETED' && op.orderStatus !== 'CANCELLED');
        if (!reportable.length) {
            Aps.toast('当前筛选下没有可报工的工序，请先清除筛选或勾选包含已完成', 'warn');
            return;
        }
        const operation = reportable.find(op => op.id === operationId) || reportable[0];
        const idempotencyKey = newIdempotencyKey();
        const isOperator = state.user.role === 'OPERATOR';
        const ownPerson = requiresOwnPerson();
        const people = state.resources.people || [];
        const defaultPerson = ownPerson
            ? people.find(person => person.code === state.user.personCode)
            : people[0];

        const personField = ownPerson
            ? `<label class="form-field"><span>实际操作人员</span>
                <input class="input" value="${Aps.esc(defaultPerson?.name || state.user.personCode)}（${Aps.esc(state.user.personCode)}）" disabled>
                <input type="hidden" name="personCode" value="${Aps.esc(state.user.personCode)}">
                <span class="field-hint">由登录账号强制确定，不能替其他人员报工。</span></label>`
            : `<label class="form-field"><span>实际操作人员 *</span>
                <select class="select" name="personCode" id="reportPerson" required>
                    ${people.map(person => `<option value="${Aps.esc(person.code)}">${Aps.esc(person.name)}（${Aps.esc(person.code)}）</option>`).join('')}
                </select></label>`;

        const content = Aps.openModal('工序报工', `
            <form id="reportForm">
                <div class="form-grid">
                    <label class="form-field full"><span>选择工序 *</span>
                        <select class="select" name="operationId" id="reportOperation" required>
                            ${reportable.map(op => `<option value="${op.id}" ${op.id === operation.id ? 'selected' : ''}>${Aps.esc(op.productionNo)} · ${op.seqNo}. ${Aps.esc(op.operationName)} · 剩余 ${op.remainingQty}</option>`).join('')}
                        </select>
                    </label>
                    <div class="report-op-info full" id="reportOpInfo"></div>
                    <label class="form-field"><span>生产批次 *</span>
                        <select class="select" name="lotId" id="reportLot" required disabled>
                            <option value="">正在加载批次…</option>
                        </select>
                        <span class="field-hint">合格数量按所选批次累计，不超过该批次剩余量。</span>
                    </label>
                    ${personField}
                    <label class="form-field"><span>实际设备 *</span>
                        <select class="select" name="equipmentCode" id="reportEquipment" required></select>
                    </label>
                    <label class="form-field"><span>本次合格数量 *</span>
                        <input class="input" type="number" name="goodQty" id="reportGoodQty" min="0" step="1" required>
                        <span class="field-hint" id="goodQtyHint"></span>
                    </label>
                    <label class="form-field"><span>本次报废数量</span>
                        <input class="input" type="number" name="scrapQty" id="reportScrapQty" min="0" step="1" value="0" required>
                    </label>
                    <label class="form-field"><span>实际加工分钟（可选）</span>
                        <input class="input" type="number" name="actualMinutes" min="0" step="0.01" placeholder="不填则只记录数量">
                    </label>
                    <label class="form-field"><span>实际开始时间（可选）</span>
                        <input class="input" type="datetime-local" name="startedAt">
                        <span class="field-hint">留空取本次提交时间。</span>
                    </label>
                    <label class="form-field"><span>实际结束时间（可选）</span>
                        <input class="input" type="datetime-local" name="endedAt">
                    </label>
                    <label class="form-field full"><span>缺陷 / 报废原因（可选）</span>
                        <input class="input" name="defectReason" maxlength="256" placeholder="例如：尺寸超差、振纹、材料缺陷">
                    </label>
                </div>
                <div class="form-error" data-form-error hidden></div>
                <div class="idempotency-hint">提交编号：<code>${Aps.esc(idempotencyKey)}</code><br>网络超时后请直接重试，不要关闭窗口或重复生成提交；服务端会防止重复累计。</div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="reportForm">确认报工</button>`);

        const form = content.querySelector('#reportForm');
        const operationSelect = content.querySelector('#reportOperation');
        const personSelect = content.querySelector('#reportPerson');
        const equipmentSelect = content.querySelector('#reportEquipment');
        const lotSelect = content.querySelector('#reportLot');
        const goodInput = content.querySelector('#reportGoodQty');
        let currentOperation = operation;
        let currentLot = null;
        let operationLots = [];

        let equipmentRequestVersion = 0;
        let lotRequestVersion = 0;

        async function rebuildEquipment(preferredCode = null) {
            const requestVersion = ++equipmentRequestVersion;
            const operationAtRequest = currentOperation;
            const personCode = ownPerson ? state.user.personCode : personSelect?.value;
            if (!personCode) {
                equipmentSelect.innerHTML = '<option value="">请选择实际操作人员</option>';
                equipmentSelect.disabled = true;
                return;
            }
            const query = new URLSearchParams({operationId: String(operationAtRequest.id)});
            if (!ownPerson) query.set('personCode', personCode);
            equipmentSelect.disabled = true;
            equipmentSelect.innerHTML = '<option value="">正在加载兼容设备…</option>';
            try {
                const equipment = await Aps.api(`/api/reports/equipment?${query}`);
                if (requestVersion !== equipmentRequestVersion || currentOperation !== operationAtRequest) return;
                if (!equipment.length) {
                    equipmentSelect.innerHTML = '<option value="">没有兼容且具备资格的设备，请核对工艺、产线、尺寸和人员资格</option>';
                    return;
                }
                equipmentSelect.innerHTML = equipment.map(machine =>
                    `<option value="${Aps.esc(machine.code)}">${Aps.esc(machine.name)}（${Aps.esc(machine.code)} · ${Aps.esc(machine.machineGroup)}）</option>`).join('');
                const desired = preferredCode || operationAtRequest.actualEquipmentCode;
                if (desired && equipment.some(machine => machine.code === desired)) equipmentSelect.value = desired;
                equipmentSelect.disabled = false;
            } catch (error) {
                if (requestVersion !== equipmentRequestVersion) return;
                equipmentSelect.innerHTML = `<option value="">${Aps.esc(error.message)}</option>`;
            }
        }

        function configureOperation(op) {
            currentOperation = op;
            currentLot = null;
            operationLots = [];
            content.querySelector('#reportOpInfo').innerHTML = `
                <span>${Aps.esc(op.productName)}</span>
                <span>客户单：${Aps.esc(op.customerOrderNo)}</span>
                <span>工序：${op.seqNo}/${op.lastSeqNo}</span>
                <span>计划 ${op.plannedQty} · 已合格 ${op.completedQty} · 报废 ${op.scrapQty}</span>
                <span>交期 ${Aps.fmtDateTime(op.dueAt)}</span>`;
            goodInput.value = '';
            goodInput.removeAttribute('max');
            content.querySelector('#goodQtyHint').textContent = '正在读取所选工序的生产批次…';
            rebuildLots();
            rebuildEquipment();
        }

        async function rebuildLots() {
            const requestVersion = ++lotRequestVersion;
            const operationAtRequest = currentOperation;
            lotSelect.disabled = true;
            lotSelect.innerHTML = '<option value="">正在加载批次…</option>';
            try {
                const lots = await Aps.api(`/api/reports/operations/${operationAtRequest.id}/lots`);
                if (requestVersion !== lotRequestVersion || currentOperation !== operationAtRequest) return;
                operationLots = lots.filter(lot => lot.remainingQty > 0 && lot.status !== 'COMPLETED');
                if (!operationLots.length) {
                    lotSelect.innerHTML = '<option value="">该工序没有可报工批次</option>';
                    content.querySelector('#goodQtyHint').textContent = '所有批次均已报满；如属报废补产，请先由计划员处理批次数量。';
                    return;
                }
                lotSelect.innerHTML = operationLots.map(lot =>
                    `<option value="${lot.lotId}">${Aps.esc(lot.lotNo)} · 剩余 ${lot.remainingQty} / ${lot.plannedQty}</option>`).join('');
                lotSelect.disabled = false;
                configureLot(operationLots[0]);
            } catch (error) {
                if (requestVersion !== lotRequestVersion) return;
                lotSelect.innerHTML = '<option value="">批次加载失败</option>';
                content.querySelector('#goodQtyHint').textContent = error.message;
            }
        }

        function configureLot(lot) {
            currentLot = lot;
            goodInput.max = String(lot.remainingQty);
            goodInput.value = lot.remainingQty;
            content.querySelector('#goodQtyHint').textContent =
                `${lot.lotNo} 本批次最多还可报 ${lot.remainingQty} 件合格品；批次已合格 ${lot.completedQty}，报废 ${lot.scrapQty}。`;
        }

        operationSelect.addEventListener('change', () => {
            const next = reportable.find(op => op.id === Number(operationSelect.value));
            if (next) configureOperation(next);
        });
        lotSelect.addEventListener('change', () => {
            const next = operationLots.find(lot => lot.lotId === Number(lotSelect.value));
            if (next) configureLot(next);
        });
        personSelect?.addEventListener('change', () => rebuildEquipment());
        configureOperation(operation);

        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const goodQty = Number(goodInput.value);
            const scrapQty = Number(form.elements.scrapQty.value);
            if (!Number.isInteger(goodQty) || !Number.isInteger(scrapQty) || goodQty < 0 || scrapQty < 0) {
                Aps.showFormError(content, new Error('合格数和报废数必须是非负整数'));
                return;
            }
            if (goodQty === 0 && scrapQty === 0) {
                Aps.showFormError(content, new Error('合格数和报废数至少填写一项大于 0'));
                return;
            }
            if (!currentLot || !lotSelect.value || lotSelect.disabled) {
                Aps.showFormError(content, new Error('请选择仍有剩余数量的生产批次'));
                return;
            }
            if (goodQty > currentLot.remainingQty) {
                Aps.showFormError(content, new Error(`合格数不能超过该批次剩余 ${currentLot.remainingQty} 件`));
                return;
            }
            if (!equipmentSelect.value || equipmentSelect.disabled) {
                Aps.showFormError(content, new Error('请等待可用设备加载完成，并选择有效设备'));
                return;
            }
            const startedAt = form.elements.startedAt.value || null;
            const endedAt = form.elements.endedAt.value || null;
            if (startedAt && endedAt && new Date(endedAt) < new Date(startedAt)) {
                Aps.showFormError(content, new Error('实际结束时间不能早于开始时间'));
                return;
            }
            const actualMinutesText = form.elements.actualMinutes.value;
            const payload = {
                operationId: currentOperation.id,
                lotId: currentLot.lotId,
                goodQty,
                scrapQty,
                actualMinutes: actualMinutesText === '' ? null : Number(actualMinutesText),
                equipmentCode: equipmentSelect.value,
                personCode: ownPerson ? state.user.personCode : personSelect.value,
                idempotencyKey,
                startedAt,
                endedAt,
                defectReason: form.elements.defectReason.value.trim() || null
            };
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '提交中…');
            try {
                const result = await Aps.api('/api/reports', {method: 'POST', body: JSON.stringify(payload)});
                Aps.closeModal();
                Aps.toast(result.duplicate
                    ? `该提交已处理（#${result.report.id}），未重复增加数量`
                    : `报工成功：${result.report.productionNo} / ${result.report.operationName}`, 'success');
                await Promise.all([loadOperations(), loadReports()]);
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    async function loadUsers() {
        if (state.user?.role !== 'ADMIN') return;
        state.usersLoaded = true;
        try {
            state.users = await Aps.api('/api/admin/users');
            renderUsers();
        } catch (error) {
            state.usersLoaded = false;
            el.userBody.innerHTML = `<tr><td colspan="7" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function renderUsers() {
        if (!state.users.length) {
            el.userBody.innerHTML = '<tr><td colspan="7" class="empty">还没有登录账号</td></tr>';
            return;
        }
        const people = state.resources.people || [];
        el.userBody.innerHTML = state.users.map(user => {
            const person = people.find(item => item.code === user.personCode);
            const personText = user.personCode
                ? `${person?.name || '人员档案'}（${user.personCode}）`
                : '不绑定';
            return `<tr>
                <td><strong>${Aps.esc(user.username)}</strong>${user.id === state.user.id ? '<div class="cell-sub">当前账号</div>' : ''}</td>
                <td>${Aps.esc(user.displayName)}</td>
                <td>${Aps.esc(ROLE_LABELS[user.role] || user.role)}<div class="cell-sub">${Aps.esc(user.role)}</div></td>
                <td>${Aps.esc(personText)}</td>
                <td>${Aps.pill(user.active ? '启用' : '停用', user.active ? 'green' : 'gray')}</td>
                <td class="nowrap">${Aps.fmtDateTime(user.createdAt).slice(0, 10)}</td>
                <td><div class="table-actions">
                    <button class="btn small" type="button" data-edit-user="${user.id}">编辑</button>
                    <button class="btn small ghost" type="button" data-reset-user="${user.id}">重置密码</button>
                </div></td>
            </tr>`;
        }).join('');
    }

    function openUserDialog(user = null) {
        const editing = Boolean(user);
        const people = state.resources.people || [];
        const role = user?.role || 'OPERATOR';
        const personOptions = selected => `<option value="">不绑定人员</option>` + people.map(person =>
            `<option value="${Aps.esc(person.code)}" ${person.code === selected ? 'selected' : ''}>${Aps.esc(person.name)}（${Aps.esc(person.code)}）</option>`).join('');
        const content = Aps.openModal(editing ? `编辑账号 · ${user.username}` : '新增登录账号', `
            <form id="userForm">
                <div class="form-grid">
                    <label class="form-field"><span>登录用户名 *</span>
                        <input class="input" name="username" value="${Aps.esc(user?.username || '')}"
                               pattern="[A-Za-z0-9_.-]{3,64}" ${editing ? 'disabled' : 'required'}
                               placeholder="3—64 位字母、数字、点、下划线或短横线">
                    </label>
                    <label class="form-field"><span>显示姓名 *</span>
                        <input class="input" name="displayName" maxlength="64" required
                               value="${Aps.esc(user?.displayName || '')}" placeholder="例如：操作员 B">
                    </label>
                    <label class="form-field"><span>角色 *</span>
                        <select class="select" name="role" id="userRole" required>
                            ${Object.entries(ROLE_LABELS).map(([value, label]) =>
                                `<option value="${value}" ${value === role ? 'selected' : ''}>${label}（${value}）</option>`).join('')}
                        </select>
                    </label>
                    <label class="form-field"><span>绑定生产人员</span>
                        <select class="select" name="personCode" id="userPerson">${personOptions(user?.personCode)}</select>
                        <span class="field-hint" id="userPersonHint">操作员必须绑定；计划员和管理员可不绑定。</span>
                    </label>
                    ${editing ? `<label class="form-field full check-field"><span class="check-label">
                        <input type="checkbox" name="active" ${user.active ? 'checked' : ''}> 账号启用（取消勾选可停用登录）</span></label>`
                        : `<label class="form-field full"><span>初始密码 *</span>
                            <input class="input" type="password" name="password" minlength="8" maxlength="72" required autocomplete="new-password">
                            <span class="field-hint">至少 8 位。请通过安全方式告知本人，并要求登录后修改。</span></label>`}
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="userForm">${editing ? '保存修改' : '创建账号'}</button>`);

        const form = content.querySelector('#userForm');
        const roleSelect = content.querySelector('#userRole');
        const personSelect = content.querySelector('#userPerson');

        function syncPersonRequirement() {
            const operator = roleSelect.value === 'OPERATOR';
            personSelect.required = operator;
            content.querySelector('#userPersonHint').textContent = operator
                ? '操作员必须绑定人员档案；报工设备资格也取自该人员。'
                : '非操作员账号可不绑定人员；如代录报工，仍需选择实际操作人员。';
        }
        roleSelect.addEventListener('change', syncPersonRequirement);
        syncPersonRequirement();

        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const payload = {
                displayName: form.elements.displayName.value.trim(),
                role: roleSelect.value,
                personCode: personSelect.value || null
            };
            if (editing) payload.active = form.elements.active.checked;
            else {
                payload.username = form.elements.username.value.trim();
                payload.password = form.elements.password.value;
            }
            if (!payload.displayName) {
                Aps.showFormError(content, new Error('显示姓名不能为空'));
                return;
            }
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '保存中…');
            try {
                await Aps.api(editing ? `/api/admin/users/${user.id}` : '/api/admin/users', {
                    method: editing ? 'PUT' : 'POST',
                    body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast(editing ? '账号已更新；角色或停用状态在该账号下次登录时生效' : '账号已创建', 'success');
                await loadUsers();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    function openPasswordResetDialog(user) {
        const content = Aps.openModal(`重置密码 · ${user.username}`, `
            <form id="resetPasswordForm">
                <div class="form-grid">
                    <label class="form-field full"><span>新密码 *</span>
                        <input class="input" type="password" name="newPassword" minlength="8" maxlength="72" required autocomplete="new-password">
                        <span class="field-hint">至少 8 位，最长 72 位。重置后请安全告知账号使用人。</span>
                    </label>
                    <label class="form-field full"><span>确认新密码 *</span>
                        <input class="input" type="password" name="confirmPassword" minlength="8" maxlength="72" required autocomplete="new-password">
                    </label>
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="resetPasswordForm">确认重置</button>`);
        const form = content.querySelector('#resetPasswordForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const password = form.elements.newPassword.value;
            if (password !== form.elements.confirmPassword.value) {
                Aps.showFormError(content, new Error('两次输入的新密码不一致'));
                return;
            }
            const submit = content.querySelector('[type="submit"]');
            Aps.setBusy(submit, true, '提交中…');
            try {
                await Aps.api(`/api/admin/users/${user.id}/reset-password`, {
                    method: 'POST', body: JSON.stringify({newPassword: password})
                });
                Aps.closeModal();
                Aps.toast(`已重置 ${user.username} 的密码`, 'success');
                loadAudit();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(submit, false);
            }
        });
    }

    async function loadAudit(page = state.auditPage || 1) {
        if (state.user?.role !== 'ADMIN') return;
        state.auditLoaded = true;
        state.auditPage = page;
        const query = new URLSearchParams({page: String(page), size: '20'});
        const entityType = el.auditEntity.value;
        if (entityType) query.set('entityType', entityType);
        try {
            const result = await Aps.api(`/api/audit?${query}`);
            const records = result.items;
            Aps.renderPager(el.auditPager, result, target => loadAudit(target));
            if (!records.length) {
                el.auditBody.innerHTML = '<tr><td colspan="7" class="empty">当前筛选下没有审计记录</td></tr>';
                return;
            }
            el.auditBody.innerHTML = records.map(row => `<tr>
                <td class="nowrap">${Aps.fmtDateTime(row.createdAt)}</td>
                <td>${Aps.esc(row.actorName || row.actorUsername || '匿名 / 登录失败')}</td>
                <td><strong>${Aps.esc(AUDIT_ACTIONS[row.action] || row.action)}</strong><div class="cell-sub">${Aps.esc(row.action)}</div></td>
                <td>${Aps.esc(row.entityType)}</td>
                <td>${Aps.esc(row.entityId || '—')}</td>
                <td class="audit-detail">${Aps.esc(formatAuditDetail(row.detailJson))}</td>
                <td class="nowrap">${Aps.esc(row.ipAddress || '—')}</td>
            </tr>`).join('');
        } catch (error) {
            state.auditLoaded = false;
            Aps.renderPager(el.auditPager, null, () => {});
            el.auditBody.innerHTML = `<tr><td colspan="7" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function formatAuditDetail(json) {
        if (!json) return '—';
        try {
            const value = JSON.parse(json);
            return Object.entries(value).map(([key, item]) => `${key}: ${item}`).join(' · ');
        } catch (error) {
            return String(json);
        }
    }

    function exportReports() {
        if (state.user?.role === 'OPERATOR') return;
        Aps.downloadCsv(`报工流水-${Aps.toDateTimeInput(new Date()).slice(0, 10)}.csv`,
            ['报工时间', '生产编号', '客户订单号', '工序序号', '工序', '合格数', '报废数', '实际分钟', '设备', '人员', '报工人'],
            state.reports.map(row => [row.reportedAt, row.productionNo, row.customerOrderNo,
                row.seqNo, row.operationName, row.goodQty, row.scrapQty, row.actualMinutes,
                row.equipmentName || row.equipmentCode, row.personName || row.personCode,
                row.reporterName || row.reporterUserId]));
    }

    function requiresOwnPerson() {
        const user = state.user;
        return user.role === 'OPERATOR'
            || user.dataScope === 'SELF'
            || user.dataScope === 'LINE_SELF'
            || !Aps.hasPermission('report:view-all');
    }

    function newIdempotencyKey() {
        if (window.crypto?.randomUUID) return window.crypto.randomUUID();
        return `wr-${Date.now()}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;
    }
})();
