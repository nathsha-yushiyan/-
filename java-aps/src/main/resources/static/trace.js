(() => {
    'use strict';

    const TYPE_LABELS = {
        IQC: '来料 IQC', FIRST_ARTICLE: '首件', SELF: '自检', FINAL: '终检',
        OUTSOURCING_RETURN: '外协回厂复检'
    };
    const STATUS_LABELS = {
        OPEN: '待处理', IN_PROGRESS: '进行中', PENDING: '待处理', COMPLETED: '已完成',
        CANCELLED: '已取消', PLANNED: '计划/待发出', SENT: '已发出',
        PARTIALLY_RETURNED: '部分返厂', RETURNED: '已返厂', ACCEPTED: '已验收',
        CLOSED: '已关闭', DRAFT: '草稿', PUBLISHED: '已发布'
    };
    const state = {trace: null};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['traceForm', 'productionNoInput', 'orderIdInput', 'traceError', 'loadingBox',
            'printArea', 'traceContent', 'printBtn', 'printMeta'].forEach(id => el[id] = document.getElementById(id));
        el.traceForm.addEventListener('submit', search);
        el.printBtn.addEventListener('click', printTraveler);
        await Aps.whenUserReady();
        const params = new URLSearchParams(window.location.search);
        const orderId = params.get('orderId');
        const productionNo = params.get('productionNo');
        if (orderId) el.orderIdInput.value = orderId;
        if (productionNo) el.productionNoInput.value = productionNo;
        if (orderId || productionNo) await load(orderId, productionNo);
    }

    async function search(event) {
        event.preventDefault();
        const orderId = el.orderIdInput.value.trim();
        const productionNo = el.productionNoInput.value.trim();
        if (!orderId && !productionNo) {
            showError('请输入完整生产编号或订单 ID；本页面不提供全厂订单列表。');
            return;
        }
        const query = new URLSearchParams();
        if (orderId) query.set('orderId', orderId);
        if (!orderId && productionNo) query.set('productionNo', productionNo);
        window.history.replaceState({}, '', `/trace.html?${query}`);
        await load(orderId || null, productionNo || null);
    }

    async function load(orderId, productionNo) {
        el.traceError.hidden = true;
        el.printArea.hidden = true;
        el.printBtn.hidden = true;
        el.loadingBox.hidden = false;
        try {
            const url = orderId ? `/api/trace/orders/${encodeURIComponent(orderId)}`
                : `/api/trace?productionNo=${encodeURIComponent(productionNo)}`;
            state.trace = await Aps.api(url);
            render();
            el.loadingBox.hidden = true;
            el.printArea.hidden = false;
            el.printBtn.hidden = false;
        } catch (error) {
            state.trace = null;
            el.loadingBox.hidden = true;
            showError(error.message);
        }
    }

    function showError(message) {
        el.traceError.hidden = false;
        el.traceError.textContent = message;
    }

    function render() {
        const trace = state.trace;
        const order = trace.order;
        el.printMeta.textContent = `生产编号 ${order.productionNo}｜客户单号 ${order.customerOrderNo}`
            + `｜产品 ${order.productName}｜订单 ${order.qty} 件｜路线 ${order.routeCode}`
            + `｜产线 ${order.lineCode}｜打印时间 ${Aps.fmtDateTime(Aps.toDateTimeInput())}`;
        document.title = `${order.productionNo} 追溯 · 机加智能排产`;

        el.traceContent.innerHTML = `
            <section class="card">
                <div class="card-head"><div><div class="card-title"><span class="bar"></span>订单与生产流水卡</div>
                    <div class="card-sub">订单 #${order.id} · ${Aps.esc(order.customerOrderNo)} · ${Aps.esc(order.productName)} · 路线 ${Aps.esc(order.routeCode)} · 产线 ${Aps.esc(order.lineCode)}</div></div>
                    ${statusPill(order.status)}</div>
                <div class="trace-summary">
                    <div class="trace-stat"><div class="label">生产编号</div><div class="value">${Aps.esc(order.productionNo)}</div></div>
                    <div class="trace-stat"><div class="label">订单数量 / 尺寸</div><div class="value">${order.qty} 件 · ${Aps.esc(order.sizeCode)}</div></div>
                    <div class="trace-stat"><div class="label">交期 / 计划交期</div><div class="value">${Aps.fmtDate(order.dueAt)}<div class="trace-time">${Aps.fmtDate(order.plannedDueAt)}</div></div></div>
                    <div class="trace-stat"><div class="label">下单 / 就绪</div><div class="value">${Aps.fmtDate(order.orderDate)}<div class="trace-time">${Aps.fmtDateTime(order.readyAt)}</div></div></div>
                </div>
                ${table('生产批次', '生产批次数量、累计报废、返工和实际进度',
                    ['批次', '数量', '合格 / 报废 / 返工', '状态', '计划开始', '实际开始', '实际完成'],
                    trace.lots.map(lot => `<tr>
                        <td><strong>${Aps.esc(lot.lotNo)}</strong><div class="trace-time">#${lot.id}</div></td>
                        <td>${lot.qty}</td><td>${lot.completedQty} / ${lot.scrapQty} / ${lot.reworkQty}</td>
                        <td>${statusPill(lot.status)}</td><td>${Aps.fmtDateTime(lot.plannedStartAt)}</td>
                        <td>${Aps.fmtDateTime(lot.actualStartAt)}</td><td>${Aps.fmtDateTime(lot.actualEndAt)}</td>
                    </tr>`), 7)}
                ${table('路线 / 订单工序', 'firstArticleRequired=1 的工序在首件 PASS 前限制批量合格报工；默认仍为 0',
                    ['序号', '工序 / 组', '执行模式', '首件 / 检验', '计划 / 合格 / 报废', '状态', '实际设备 / 人员', '开始 / 完成'],
                    trace.operations.map(operation => `<tr>
                        <td>${operation.seqNo}</td><td>${Aps.esc(operation.operationName)}<div class="trace-time">${Aps.esc(operation.operationGroup)}</div></td>
                        <td>${Aps.esc(operation.executionMode || 'INTERNAL')}</td>
                        <td>${yesNo(operation.firstArticleRequired, '首件')}<br>${yesNo(operation.inspectionRequired, '检验')}</td>
                        <td>${operation.plannedQty} / ${operation.completedQty} / ${operation.scrapQty}</td>
                        <td>${statusPill(operation.status)}</td>
                        <td>${Aps.esc(operation.actualEquipmentCode || '—')}<div class="trace-time">${Aps.esc(operation.actualPersonCode || '')}</div></td>
                        <td>${Aps.fmtDateTime(operation.actualStartAt)}<div class="trace-time">${Aps.fmtDateTime(operation.actualEndAt)}</div></td>
                    </tr>`), 8)}
            </section>

            ${table('批次工序 lot_operation', '订单—批次—工序的唯一归属，是报工、检验和返工并发校验的基础',
                ['lot_operation', '批次', '工序', '计划 / 合格 / 报废 / 返工', '状态', '实际设备 / 人员', '实际开始 / 完成'],
                trace.lotOperations.map(row => `<tr>
                    <td>#${row.id}</td><td>#${row.lotId}</td><td>${row.seqNo} ${Aps.esc(row.operationName)}<div class="trace-time">#${row.orderOperationId}</div></td>
                    <td>${row.plannedQty} / ${row.completedQty} / ${row.scrapQty} / ${row.reworkQty}</td>
                    <td>${statusPill(row.status)}</td><td>${Aps.esc(row.actualEquipmentCode || '—')} / ${Aps.esc(row.actualPersonCode || '—')}</td>
                    <td>${Aps.fmtDateTime(row.actualStartAt)}<div class="trace-time">${Aps.fmtDateTime(row.actualEndAt)}</div></td>
                </tr>`), 7, 'trace-section')}

            ${table('最新已发布排产任务', '仅读取当前最新 PUBLISHED 排产版本；无任务时不代表没有生产记录',
                ['任务 / 版本', '批次 / 工序', '拆分 / 分配量', '设备 / 人员', '计划开始 / 完成', '状态'],
                trace.scheduleTasks.map(task => `<tr>
                    <td>#${task.id}<div class="trace-time">run #${task.runId} · ${Aps.fmtDateTime(task.publishedAt)}</div></td>
                    <td>批次 #${task.lotId} / 工序 ${task.seqNo}<div class="trace-time">#${task.orderOperationId}</div></td>
                    <td>${task.splitNo} / ${task.allocatedQty}</td>
                    <td>${Aps.esc(task.equipmentCode || '未分配')}<div class="trace-time">${Aps.esc(task.personName || task.personCode || '')}</div></td>
                    <td>${Aps.fmtDateTime(task.startAt)}<div class="trace-time">${Aps.fmtDateTime(task.endAt)}</div></td>
                    <td>${task.unassigned ? Aps.pill('未分配', 'amber') : Aps.pill('已排产', 'green')}${task.alternative ? '<div class="trace-time">替代设备</div>' : ''}${task.frozen ? '<div class="trace-time">冻结</div>' : ''}</td>
                </tr>`), 6, 'trace-section')}

            ${table('生产报工流水', '每笔报工保留原批次工序、合格/报废数量、缺陷原因、设备人员和时间',
                ['报工 / 时间', '批次 / 工序', '合格 / 报废', '缺陷原因', '设备 / 人员', '实际工时', '开始 / 结束'],
                trace.workReports.map(report => `<tr>
                    <td>#${report.id}<div class="trace-time">${Aps.fmtDateTime(report.reportedAt)} · ${Aps.esc(report.reporterName || '')}</div></td>
                    <td>#${report.lotId ?? '—'} / ${report.seqNo} ${Aps.esc(report.operationName)}<div class="trace-time">lot_operation #${report.lotOperationId ?? '—'}</div></td>
                    <td>${report.goodQty} / ${report.scrapQty}</td><td>${Aps.esc(report.defectReason || '—')}</td>
                    <td>${Aps.esc(report.equipmentCode || '—')}<div class="trace-time">${Aps.esc(report.personCode || '')}</div></td>
                    <td>${report.actualMinutes == null ? '—' : report.actualMinutes + ' 分钟'}</td>
                    <td>${Aps.fmtDateTime(report.startedAt)}<div class="trace-time">${Aps.fmtDateTime(report.endedAt)}</div></td>
                </tr>`), 7, 'trace-section')}

            ${table('质量检验与处置', '首件重检以新增记录保留；处置与检验结论分权，附件只显示数量，不通过追溯接口下载',
                ['检验 / 时间', '类型 / 结论', '批次 / 工序', '缺陷 / 图号', '检验员', '处置', '实测值 / 附件'],
                trace.inspections.map(inspection => `<tr>
                    <td>#${inspection.id}<div class="trace-time">${Aps.fmtDateTime(inspection.inspectedAt)}</div></td>
                    <td>${Aps.esc(TYPE_LABELS[inspection.inspectionType] || inspection.inspectionType)}<div style="margin-top:4px">${resultPill(inspection.result)}</div></td>
                    <td>${Aps.esc(inspection.lotNo || '订单级')} / ${inspection.seqNo ?? '—'} ${Aps.esc(inspection.operationName || '')}</td>
                    <td>${Aps.esc(inspection.defectReason || '—')}<div class="trace-time">图号：${Aps.esc(inspection.drawingNo || '—')}</div></td>
                    <td>${Aps.esc(inspection.inspectorName || inspection.inspectorPersonCode || '—')}</td>
                    <td>${inspection.disposition ? Aps.pill(inspection.disposition, 'amber') : '—'}</td>
                    <td>${measuredDetails(inspection)}<div class="trace-time">附件 ${inspection.attachmentCount || 0} 个</div></td>
                </tr>`), 7, 'trace-section')}

            ${table('返工记录', '返工数量已累计到原 lot_operation；追加排产任务尚未接入',
                ['返工 / 创建时间', '批次 / 工序', '原因 / 数量', '质量损失 / 路线', '原报工 / 检验', '状态', '产能接入'],
                trace.reworkTasks.map(task => `<tr>
                    <td>#${task.id}<div class="trace-time">${Aps.fmtDateTime(task.createdAt)}</div></td>
                    <td>${Aps.esc(task.lotNo || task.lotId)} / #${task.orderOperationId}<div class="trace-time">lot_operation #${task.lotOperationId ?? '—'}</div></td>
                    <td>${Aps.esc(task.reason)}<div class="trace-time">数量 ${task.qty}</div></td>
                    <td>${formatMoney(task.qualityLoss)}<div class="trace-time">${Aps.esc(task.routeCode || '—')}</div></td>
                    <td>${task.sourceReportId ? '#' + task.sourceReportId : '—'} / ${task.qualityInspectionId ? '#' + task.qualityInspectionId : '—'}</td>
                    <td>${statusPill(task.status)}</td>
                    <td>${Aps.pill('待排产接入', 'amber')}<div class="trace-time">未创建 schedule_task</div></td>
                </tr>`), 7, 'trace-section')}

            ${table('外协订单与事件', '实际资源占用由排产的 OUTSOURCING 工序处理，不重复扣内部设备',
                ['外协单 / 厂商', '批次 / 工序', '数量 / 发出 / 返回', '时间 / 周期', '状态 / 费用', '事件'],
                trace.outsourcingOrders.map(orderView => `<tr>
                    <td>${Aps.esc(orderView.outsourcingNo)}<div class="trace-time">${Aps.esc(orderView.vendorName)}</div></td>
                    <td>${Aps.esc(orderView.lotNo || orderView.lotId)} / ${orderView.seqNo} ${Aps.esc(orderView.operationName || '')}</td>
                    <td>${orderView.qty} / ${orderView.sentQty} / ${orderView.returnedQty}</td>
                    <td>发出 ${Aps.fmtDateTime(orderView.sentAt)}<div class="trace-time">返厂 ${Aps.fmtDateTime(orderView.returnedAt)} · ${orderView.cycleDays == null ? '周期 —' : orderView.cycleDays + ' 天'}</div></td>
                    <td>${statusPill(orderView.status)}<div class="trace-time">${formatMoney(orderView.cost)}</div></td>
                    <td><details><summary>${orderView.events.length} 个事件</summary><div class="trace-json">${orderView.events.map(event =>
                        `${Aps.fmtDateTime(event.eventAt)} ${Aps.esc(event.eventType)} × ${event.qty ?? '—'} ${Aps.esc(event.note || '')}`).join('\n')}</div></details></td>
                </tr>`), 6, 'trace-section')}

            ${table('交付与签收', '交付批次可关联生产批次；实际发货和签收进入统一时间线',
                ['交付单 / 批次', '数量', '计划发货', '实际发货', '签收时间 / 人', '状态', '备注'],
                trace.deliveries.map(delivery => `<tr>
                    <td>${Aps.esc(delivery.deliveryNo)}<div class="trace-time">${Aps.esc(delivery.lotNo || '未指定生产批次')}</div></td>
                    <td>${delivery.qty}</td><td>${Aps.fmtDateTime(delivery.plannedShipAt)}</td>
                    <td>${Aps.fmtDateTime(delivery.actualShipAt)}</td>
                    <td>${Aps.fmtDateTime(delivery.receivedAt)}<div class="trace-time">${Aps.esc(delivery.receiver || '')}</div></td>
                    <td>${statusPill(delivery.status)}</td><td>${Aps.esc(delivery.note || '—')}</td>
                </tr>`), 7, 'trace-section')}

            <section class="card trace-section">
                <div class="card-head"><div><div class="card-title"><span class="bar"></span>全链路时间线</div>
                    <div class="card-sub">按业务时间升序合并订单、批次、排产、报工、检验、返工、外协和交付事件</div></div></div>
                <ol class="trace-timeline">
                    ${trace.timeline.map(event => `<li>
                        <div class="trace-time">${Aps.fmtDateTime(event.at)} · ${Aps.esc(event.category)}${event.entityId ? ' #' + event.entityId : ''}</div>
                        <div class="trace-event-title">${Aps.esc(event.title)} ${event.status ? Aps.pill(event.status, 'gray') : ''}</div>
                        <div class="trace-event-detail">${Aps.esc(event.detail || '')}</div>
                    </li>`).join('')}
                </ol>
            </section>

            <section class="card trace-section no-print">
                <div class="card-head"><div><div class="card-title"><span class="bar"></span>关联限制与待接续项</div></div></div>
                <ul class="trace-limitations">${trace.pendingIntegrations.map(item => `<li>${Aps.esc(item)}</li>`).join('')}</ul>
            </section>`;
    }

    function table(title, subtitle, headers, rows, columnCount, extraClass = '') {
        const body = rows.length ? rows.join('') : `<tr><td colspan="${columnCount}" class="empty">暂无记录</td></tr>`;
        return `<section class="card ${extraClass}">
            <div class="card-head"><div><div class="card-title"><span class="bar"></span>${Aps.esc(title)}</div>
                <div class="card-sub">${Aps.esc(subtitle)}</div></div></div>
            <div class="table-wrap"><table class="data-table"><thead><tr>${headers.map(header => `<th>${Aps.esc(header)}</th>`).join('')}</tr></thead>
                <tbody>${body}</tbody></table></div>
        </section>`;
    }

    function measuredDetails(inspection) {
        let text = '未填写';
        try {
            if (inspection.measuredValues) text = JSON.stringify(inspection.measuredValues, null, 2);
            else if (inspection.measuredValuesJson) text = JSON.stringify(JSON.parse(inspection.measuredValuesJson), null, 2);
        } catch (error) {
            text = inspection.measuredValuesJson || '无法解析';
        }
        return `<details><summary>查看实测 JSON</summary><pre class="trace-json">${Aps.esc(text)}</pre></details>`;
    }

    function statusPill(status) {
        return Aps.pill(STATUS_LABELS[status] || status || '—',
            ['COMPLETED', 'CLOSED', 'ACCEPTED', 'RETURNED', 'PUBLISHED'].includes(status) ? 'green'
                : ['CANCELLED'].includes(status) ? 'gray'
                    : ['OPEN', 'PENDING', 'PARTIALLY_RETURNED', 'IN_PROGRESS'].includes(status) ? 'amber' : 'blue');
    }

    function resultPill(result) {
        return Aps.pill(result || '—', result === 'PASS' ? 'green' : result === 'FAIL' ? 'red' : 'amber');
    }

    function yesNo(value, label) {
        return value ? `${label} <strong>要求</strong>` : `${label} 不要求`;
    }

    function formatMoney(value) {
        return value == null ? '—' : `¥ ${Number(value).toFixed(2)}`;
    }

    function printTraveler() {
        document.querySelectorAll('#traceContent details').forEach(detail => {
            detail.open = true;
        });
        window.print();
    }
})();
