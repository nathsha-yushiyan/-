(() => {
    'use strict';

    const {esc, icon} = Aps;

    async function createPreview({triggerType = 'MANUAL', note = '', parentRunId = null} = {}) {
        const body = {triggerType, note};
        if (parentRunId) body.parentRunId = parentRunId;
        const detail = await Aps.api('/api/schedule/preview', {
            method: 'POST',
            body: JSON.stringify(body)
        });
        return detail;
    }

    function openPreviewDialog({triggerType = 'MANUAL', onCreated} = {}) {
        const triggers = [
            ['MANUAL', '手动试排'],
            ['ORDER_CHANGE', '订单新增或变更后试排'],
            ['URGENT_ORDER', '急单 / 插单（仍按交期排序）'],
            ['EQUIPMENT_FAILURE', '设备故障或停机后试排'],
            ['PERSON_LEAVE', '人员请假后试排']
        ];
        const content = Aps.openModal('生成新的试排方案', `
            <form id="previewForm">
                <div class="form-grid">
                    <label class="form-field full">
                        <span class="form-label">触发原因</span>
                        <select class="select" name="triggerType">
                            ${triggers.map(([value, label]) => `<option value="${value}"${value === triggerType ? ' selected' : ''}>${label}</option>`).join('')}
                        </select>
                    </label>
                    <label class="form-field full">
                        <span class="form-label">说明（可选）</span>
                        <textarea class="input" name="note" rows="3" maxlength="512" placeholder="例如：M03 轴承加工中心计划停机 4 小时"></textarea>
                    </label>
                </div>
                <div class="form-hint preview-hint">
                    ${icon('warning')} 试排会读取最新订单、工序进度、班次、停机和请假记录，生成独立版本；不会自动覆盖当前发布计划。
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
            <button class="btn" type="button" data-modal-close>取消</button>
            <button class="btn primary" type="submit" form="previewForm">${icon('play')}开始试排</button>`);
        content.querySelectorAll('[data-modal-close]').forEach(button =>
            button.addEventListener('click', Aps.closeModal));
        const form = content.querySelector('#previewForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const submit = content.querySelector('[type="submit"][form="previewForm"]');
            Aps.setBusy(submit, true, '正在计算…');
            try {
                const data = new FormData(form);
                const detail = await createPreview({
                    triggerType: data.get('triggerType'),
                    note: String(data.get('note') || '').trim()
                });
                Aps.closeModal();
                Aps.toast(`试排方案 #${detail.run.id} 已生成`, 'success');
                if (onCreated) await onCreated(detail);
            } catch (error) {
                Aps.showFormError(content, error);
                Aps.setBusy(submit, false);
            }
        });
    }

    async function publishRun(runId, acknowledgeUnassigned = false) {
        if (!acknowledgeUnassigned && !window.confirm(
            `确认发布排产方案 #${runId}？\n\n旧发布版本会转为归档，任务快照仍保留；后续订单或报工变化不会自动修改本版本。`)) {
            return null;
        }
        try {
            const detail = await Aps.api(`/api/schedule/runs/${runId}/publish`, {
                method: 'POST',
                body: JSON.stringify({acknowledgeUnassigned})
            });
            Aps.toast(`方案 #${runId} 已发布`, 'success');
            return detail;
        } catch (error) {
            if (error.code !== 'UNASSIGNED_ACK_REQUIRED' || acknowledgeUnassigned) throw error;
            if (!window.confirm(`${error.message}\n\n未排出的工序不会被视为已派工。仍要发布这个不完整方案吗？`)) {
                return null;
            }
            return publishRun(runId, true);
        }
    }

    async function setBaseline(runId) {
        const detail = await Aps.api(`/api/schedule/runs/${runId}/baseline`, {method: 'POST'});
        Aps.toast(`方案 #${runId} 已设为比较基线`, 'success');
        return detail;
    }

    function runLabel(run) {
        return `#${run.id} · ${Aps.fmtDateTime(run.createdAt)} · ${Aps.runStatusPill(run.status)}${run.baseline ? Aps.pill('基线', 'purple') : ''}`;
    }

    function taskDetail(task) {
        const items = [
            ['生产编号', task.orderKey],
            ['订单 ID', task.orderId],
            ['工序', `${task.opIndex + 1}. ${task.operationName}`],
            ['设备', task.equipmentCode || '未分配'],
            ['人员', task.personCode || '未分配'],
            ['开始', Aps.fmtDateTime(task.startAt)],
            ['结束', Aps.fmtDateTime(task.endAt)],
            ['标准 / 排产工时', `${task.standardMinutes} / ${task.scheduledMinutes} 分钟`],
            ['数量', task.orderQty],
            ['资源方式', task.unassigned ? '未排出' : task.alternative ? '跨组替代' : task.preferred ? '首选设备组' : '其他可用设备'],
            ['锁定', task.locked ? '是' : '否']
        ];
        const body = `<div class="detail-grid">${items.map(([label, value]) =>
            `<div class="detail-item"><div class="detail-label">${esc(label)}</div><div class="detail-value">${esc(value)}</div></div>`).join('')}</div>
            ${task.unassigned ? '<div class="form-error">该工序尚未排出，请检查设备/人员资格、班次或资源冲突。未分配任务不会从版本中丢弃。</div>' : ''}`;
        Aps.openModal(`${task.orderKey} · ${task.operationName}`, body,
            '<a class="btn" href="/index.html">查看订单列表</a><button class="btn primary" type="button" data-modal-close>知道了</button>');
        const modal = document.getElementById('modalContent');
        modal.querySelector('[data-modal-close]')?.addEventListener('click', Aps.closeModal);
    }

    function comparisonSummary(comparison) {
        if (!comparison) return '<div class="empty">该版本暂无比较结果</div>';
        return `<div class="compare-grid">
            <div class="card compare-card"><div class="compare-label">发生变化的任务</div><div class="compare-values"><span class="compare-new">${comparison.changed}</span></div></div>
            <div class="card compare-card"><div class="compare-label">开始时间变化</div><div class="compare-values"><span class="compare-new">${comparison.startChanges}</span></div></div>
            <div class="card compare-card"><div class="compare-label">设备变化</div><div class="compare-values"><span class="compare-new">${comparison.machineChanges}</span></div></div>
            <div class="card compare-card"><div class="compare-label">完工/延期受影响订单</div><div class="compare-values"><span class="compare-new">${comparison.impacts.length}</span></div></div>
        </div>
        <div class="table-wrap"><table class="data-table">
            <thead><tr><th>生产编号</th><th>原预计完工</th><th>新预计完工</th><th>变化</th><th>延期分钟（前 → 后）</th></tr></thead>
            <tbody>${comparison.impacts.length ? comparison.impacts.map(impact => `<tr>
                <td class="order-number">${esc(impact.orderKey)}</td>
                <td>${Aps.fmtDateTime(impact.beforeCompletionAt)}</td>
                <td>${Aps.fmtDateTime(impact.afterCompletionAt)}</td>
                <td class="${impact.deltaMinutes > 0 ? 'text-red' : 'text-green'}">${impact.deltaMinutes == null ? '—' : `${impact.deltaMinutes > 0 ? '+' : ''}${impact.deltaMinutes} 分钟`}</td>
                <td class="num">${impact.beforeLateMinutes} → ${impact.afterLateMinutes}</td>
            </tr>`).join('') : '<tr><td colspan="5" class="empty">没有订单完工时间或延期分钟变化</td></tr>'}</tbody>
        </table></div>`;
    }

    function openComparison(comparison, title = '版本影响对比') {
        const content = Aps.openModal(title, `<div id="comparisonBody">${comparisonSummary(comparison)}</div>`,
            '<button class="btn primary" type="button" data-modal-close>关闭</button>');
        content.querySelector('[data-modal-close]')?.addEventListener('click', Aps.closeModal);
    }

    function exportTasksCsv(detail) {
        const run = detail.run;
        Aps.downloadCsv(`排产方案-${run.id}.csv`,
            ['版本', '生产编号', '订单ID', '工序序号', '工序', '设备', '人员', '开始时间', '结束时间', '标准分钟', '排产分钟', '数量', '首选', '替代', '未分配'],
            detail.tasks.map(task => [
                run.id, task.orderKey, task.orderId, task.opIndex + 1, task.operationName,
                task.equipmentCode, task.personCode, task.startAt, task.endAt,
                task.standardMinutes, task.scheduledMinutes, task.orderQty,
                task.preferred ? '是' : '否', task.alternative ? '是' : '否', task.unassigned ? '是' : '否'
            ]));
        Aps.toast('CSV 已导出', 'success');
    }

    window.ScheduleUi = {
        createPreview, openPreviewDialog, publishRun, setBaseline, runLabel,
        taskDetail, comparisonSummary, openComparison, exportTasksCsv
    };
})();
