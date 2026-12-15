'use strict';

let latestResult = null;

const $ = (id) => document.getElementById(id);

function esc(value) {
    return String(value ?? '')
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;')
        .replaceAll("'", '&#039;');
}

function fmtTime(value) {
    return value ? String(value).slice(5, 16).replace('T', ' ') : '—';
}

function fmtAxisTime(date) {
    const pad = value => String(value).padStart(2, '0');
    return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function toLocalInput(date) {
    const pad = value => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function renderDueWarnings(result) {
    const banner = $('dueBanner');
    const due3 = Number(result.due3Orders ?? 0);
    const due7 = Number(result.due7Orders ?? 0);
    if (due7 > 0) {
        banner.hidden = false;
        banner.textContent = `交期预警：7 天内到期 ${due7} 张，其中 3 天内特急 ${due3} 张；请优先检查产能、人员和物料准备。`;
    } else {
        banner.hidden = true;
        banner.textContent = '';
    }
}

function applyRun(result) {
    latestResult = result;
    renderMetrics(result);
    renderDueWarnings(result);
    renderGantt(result.tasks);
    renderOrders(result.orders);
    renderTasks(result.tasks);
    $('exportBtn').disabled = false;
}

function showError(message) {
    const banner = $('errorBanner');
    banner.hidden = false;
    banner.textContent = message;
}

function clearError() {
    const banner = $('errorBanner');
    banner.hidden = true;
    banner.textContent = '';
}

function renderMetrics(result) {
    $('metricOrders').textContent = result.orderCount ?? 0;
    $('metricAssigned').textContent = `${result.assignedTasks ?? 0} / ${result.totalTasks ?? 0}`;
    $('metricUnassigned').textContent = result.unassignedTasks ?? 0;
    $('metricLate').textContent = result.lateOrders ?? 0;
    const onTimeRate = Number(result.onTimeRate ?? 0);
    const onTimePercent = onTimeRate <= 1 ? onTimeRate * 100 : onTimeRate;
    $('metricOnTime').textContent = `${onTimePercent.toFixed(1)}%`;
    const runLabel = result.runId ? `；运行编号 #${result.runId}` : '；历史版本未保存';
    $('ganttSub').textContent = `生成时间：${fmtTime(result.generatedAt)}；共 ${result.orderCount} 张订单${runLabel}。`;
    $('taskSummary').textContent = `共 ${result.tasks.length} 条工序记录；无法安排 ${result.unassignedTasks} 条。`;
}

function renderGantt(tasks) {
    const assigned = tasks.filter(task => task.startAt && task.endAt && task.machineCode);
    if (!assigned.length) {
        $('gantt').innerHTML = '<div class="empty-state">没有可绘制的已安排工序</div>';
        return;
    }
    const machines = [...new Set(assigned.map(task => task.machineCode))].sort();
    const starts = assigned.map(task => new Date(task.startAt).getTime());
    const ends = assigned.map(task => new Date(task.endAt).getTime());
    const min = Math.min(...starts);
    const max = Math.max(...ends);
    const span = Math.max(max - min, 30 * 60 * 1000);

    const rows = machines.map(machine => {
        const bars = assigned.filter(task => task.machineCode === machine).map(task => {
            const start = new Date(task.startAt).getTime();
            const end = new Date(task.endAt).getTime();
            const left = Math.max(0, (start - min) / span * 100);
            const width = Math.max(0.35, (end - start) / span * 100);
            const kind = task.alternative ? 'alternative' : 'preferred';
            const title = `${task.orderKey} ${task.operationName || ''}\n`
                + `${fmtTime(task.startAt)} → ${fmtTime(task.endAt)}\n`
                + `人员：${task.personCode || '—'}`;
            const label = width > 7 ? `${esc(task.orderKey)} · ${esc(task.operationName)}` : '';
            return `<div class="gantt-bar ${kind}" style="left:${left}%;width:${Math.min(width, 100 - left)}%" title="${esc(title)}">${label}</div>`;
        }).join('');
        return `<div class="gantt-row"><div class="gantt-machine">${esc(machine)}</div><div class="gantt-track">${bars}</div></div>`;
    }).join('');

    $('gantt').innerHTML = `
        <div class="gantt-canvas">
            <div class="gantt-axis"><span>${esc(fmtAxisTime(new Date(min)))}</span><span>${esc(fmtAxisTime(new Date(max)))}</span></div>
            ${rows}
        </div>`;
}

function renderOrders(orders) {
    if (!orders.length) {
        $('orderRiskBody').innerHTML = '<tr><td colspan="5" class="empty">没有订单结果</td></tr>';
        return;
    }
    const sorted = [...orders].sort((a, b) => (b.lateMinutes ?? -1) - (a.lateMinutes ?? -1));
    $('orderRiskBody').innerHTML = sorted.map(order => {
        const riskMap = {
            late: '<span class="tag late">延期</span>',
            urgent: '<span class="risk-urgent">3 天内到期</span>',
            soon: '<span class="risk-soon">7 天内到期</span>',
            normal: '<span>正常</span>',
            done: '<span class="tag">已完成</span>'
        };
        const risk = riskMap[order.risk] || esc(order.risk || '正常');
        return `<tr>
            <td>${esc(order.orderKey)}</td>
            <td>${esc(order.remainingQty)}</td>
            <td>${esc(fmtTime(order.completionAt))}</td>
            <td>${order.lateMinutes == null ? '—' : esc(order.lateMinutes)}</td>
            <td>${risk}</td>
        </tr>`;
    }).join('');
}

function renderTasks(tasks) {
    if (!tasks.length) {
        $('taskBody').innerHTML = '<tr><td colspan="9" class="empty">没有工序记录</td></tr>';
        return;
    }
    $('taskBody').innerHTML = tasks.map(task => {
        const flags = [];
        if (task.unassigned) flags.push('<span class="tag late">无法安排</span>');
        if (task.alternative) flags.push('<span class="tag alt">替代设备</span>');
        if (task.locked) flags.push('<span class="tag">锁定</span>');
        return `<tr class="${task.unassigned ? 'task-unassigned' : ''}">
            <td>${esc(task.orderKey)}</td>
            <td>${esc(task.operationIndex + 1)}. ${esc(task.operationName)}</td>
            <td>${esc(task.machineCode || '—')}</td>
            <td>${esc(task.personCode || '—')}</td>
            <td>${esc(fmtTime(task.startAt))}</td>
            <td>${esc(fmtTime(task.endAt))}</td>
            <td>${esc(task.durationMinutes ?? 0)}</td>
            <td>${esc(task.qty ?? 0)}</td>
            <td>${flags.join('') || '—'}</td>
        </tr>`;
    }).join('');
}

function csvCell(value) {
    const text = String(value ?? '');
    return `"${text.replaceAll('"', '""')}"`;
}

function exportCsv() {
    if (!latestResult) return;
    const headers = ['生产编号', '工序序号', '工序名称', '设备', '人员', '开始时间', '结束时间', '工时(分)', '数量', '无法安排', '替代设备'];
    const rows = latestResult.tasks.map(task => [
        task.orderKey, task.operationIndex + 1, task.operationName,
        task.machineCode, task.personCode, task.startAt, task.endAt,
        task.durationMinutes, task.qty, task.unassigned, task.alternative
    ]);
    const csv = [headers, ...rows].map(row => row.map(csvCell).join(',')).join('\r\n');
    const blob = new Blob(['﻿' + csv], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `排产结果_${new Date().toISOString().slice(0, 10)}.csv`;
    link.click();
    URL.revokeObjectURL(url);
}

async function runSchedule() {
    clearError();
    const button = $('runBtn');
    button.disabled = true;
    button.textContent = '排产中…';
    $('exportBtn').disabled = true;
    try {
        const response = await fetch('/api/schedule/run', { method: 'POST' });
        const body = await response.json().catch(() => ({}));
        if (!response.ok) {
            throw new Error(body.message || body.error || `排产请求失败（HTTP ${response.status}）`);
        }
        applyRun(body);
        $('comparisonBox').hidden = true;
    } catch (error) {
        showError(`排产失败：${error.message}\n请检查 MySQL、Flyway 迁移和后端日志。`);
        $('gantt').innerHTML = '<div class="empty-state">排产未完成</div>';
    } finally {
        button.disabled = false;
        button.textContent = '重新排产';
    }
}

function renderComparison(comparison) {
    const box = $('comparisonBox');
    if (!comparison) {
        box.hidden = true;
        return;
    }
    box.hidden = false;
    box.textContent = `重排变化：${comparison.changedTasks} 道工序；设备变化 ${comparison.machineChanges} 道；开始时间变化 ${comparison.startChanges} 道；受影响订单 ${comparison.impacts.length} 张。固定任务保持原设备、人员和开始时间。`;
}

async function submitReplan(event, url, payload) {
    event.preventDefault();
    clearError();
    const button = event.submitter || event.target.querySelector('button[type="submit"]');
    const original = button.textContent;
    button.disabled = true;
    button.textContent = '重排中…';
    try {
        const response = await fetch(url, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(payload)
        });
        const body = await response.json().catch(() => ({}));
        if (!response.ok) {
            throw new Error(body.message || body.error || `重排请求失败（HTTP ${response.status}）`);
        }
        applyRun(body.run);
        renderComparison(body.comparison);
    } catch (error) {
        showError(`重排失败：${error.message}`);
    } finally {
        button.disabled = false;
        button.textContent = original;
    }
}

async function loadMasterData() {
    try {
        const [routesResponse, resourcesResponse] = await Promise.all([
            fetch('/api/master/routes'),
            fetch('/api/master/resources')
        ]);
        if (!routesResponse.ok || !resourcesResponse.ok) {
            throw new Error('基础资料读取失败');
        }
        const routes = await routesResponse.json();
        const resources = await resourcesResponse.json();
        $('urgentRoute').innerHTML = routes.map(route =>
            `<option value="${esc(route.code)}">${esc(route.label || route.productName)} · ${esc(route.code)}</option>`
        ).join('');
        $('failureMachine').innerHTML = (resources.equipment || []).map(machine =>
            `<option value="${esc(machine.code)}">${esc(machine.code)} · ${esc(machine.name)}</option>`
        ).join('');

        const now = new Date();
        const due = new Date(now);
        due.setDate(due.getDate() + 3);
        due.setHours(18, 0, 0, 0);
        const start = new Date(now);
        start.setMinutes(0, 0, 0);
        const end = new Date(start.getTime() + 4 * 3600 * 1000);
        $('urgentDue').value = toLocalInput(due);
        $('failureStart').value = toLocalInput(start);
        $('failureEnd').value = toLocalInput(end);
    } catch (error) {
        showError(`基础资料加载失败：${error.message}`);
    }
}

const runTypeLabels = { MANUAL: '初始排产', FAILURE: '故障重排', URGENT: '紧急插单' };

async function loadHistory() {
    try {
        const response = await fetch('/api/schedule/runs');
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        const runs = await response.json();
        if (!runs.length) {
            $('historyBody').innerHTML = '<tr><td colspan="6" class="empty">暂无已保存运行</td></tr>';
            return;
        }
        $('historyBody').innerHTML = runs.map(run => `<tr>
            <td>#${run.id}${run.baseline ? ' · 基准' : ''}</td>
            <td>${esc(runTypeLabels[run.triggerType] || run.triggerType)}</td>
            <td>${esc(String(run.createdAt || '').replace('T', ' ').slice(0, 16))}</td>
            <td>${run.taskCount}</td>
            <td>${run.unassignedCount}</td>
            <td><button class="btn small history-load" data-run-id="${run.id}">查看任务</button></td>
        </tr>`).join('');
    } catch (error) {
        $('historyBody').innerHTML = `<tr><td colspan="6" class="empty">历史读取失败：${esc(error.message)}</td></tr>`;
    }
}

async function loadRunDetail(runId) {
    clearError();
    try {
        const response = await fetch(`/api/schedule/runs/${runId}`);
        const body = await response.json().catch(() => ({}));
        if (!response.ok) throw new Error(body.message || `HTTP ${response.status}`);
        const tasks = body.tasks || [];
        const assigned = tasks.filter(task => task.startAt).length;
        latestResult = { tasks };
        renderGantt(tasks);
        renderTasks(tasks);
        renderOrders([]);
        $('metricOrders').textContent = '—';
        $('metricAssigned').textContent = `${assigned} / ${tasks.length}`;
        $('metricUnassigned').textContent = tasks.length - assigned;
        $('metricLate').textContent = '—';
        $('metricOnTime').textContent = '—';
        $('dueBanner').hidden = true;
        $('comparisonBox').hidden = true;
        $('exportBtn').disabled = false;
        $('ganttSub').textContent = `正在查看历史运行 #${body.id}（${runTypeLabels[body.triggerType] || body.triggerType}），创建于 ${fmtTime(body.createdAt)}。`;
        $('taskSummary').textContent = `历史版本共 ${tasks.length} 条工序；此视图只回放任务，不包含当时的订单风险指标。`;
    } catch (error) {
        showError(`历史版本读取失败：${error.message}`);
    }
}

async function loadReports() {
    try {
        const [operationsResponse, recentResponse] = await Promise.all([
            fetch('/api/reports/operations'),
            fetch('/api/reports/recent')
        ]);
        if (!operationsResponse.ok || !recentResponse.ok) throw new Error('报工数据读取失败');
        const operationsBody = await operationsResponse.json();
        const recentBody = await recentResponse.json();
        const previous = $('reportOperation').value;
        const operations = operationsBody.operations || [];
        $('reportOperation').innerHTML = operations.map(op =>
            `<option value="${op.orderOperationId}">${esc(op.orderKey)} / OP${op.seqNo} ${esc(op.operationName)} · 已报 ${op.completedQty}/${op.plannedQty}</option>`
        ).join('');
        if (previous && [...$('reportOperation').options].some(option => option.value === previous)) {
            $('reportOperation').value = previous;
        }
        const reports = recentBody.reports || [];
        $('reportBody').innerHTML = reports.length ? reports.map(report => `<tr>
            <td>${esc(report.orderKey)}</td>
            <td>OP${report.seqNo} ${esc(report.operationName)}</td>
            <td>${report.goodQty}</td>
            <td>${report.scrapQty}</td>
            <td>${report.actualMinutes == null ? '—' : report.actualMinutes}</td>
            <td>${esc(report.equipmentCode || '—')} / ${esc(report.personCode || '—')}</td>
            <td>${esc(String(report.reportedAt || '').replace('T', ' ').slice(0, 16))}</td>
        </tr>`).join('') : '<tr><td colspan="7" class="empty">暂无报工记录</td></tr>';
    } catch (error) {
        showError(`报工数据加载失败：${error.message}`);
    }
}

async function submitReport(event) {
    event.preventDefault();
    clearError();
    const button = event.submitter || event.target.querySelector('button[type="submit"]');
    const original = button.textContent;
    button.disabled = true;
    button.textContent = '提交中…';
    try {
        const response = await fetch('/api/reports', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                orderOperationId: Number($('reportOperation').value),
                goodQty: Number($('reportGoodQty').value),
                scrapQty: Number($('reportScrapQty').value),
                actualMinutes: $('reportMinutes').value ? Number($('reportMinutes').value) : null,
                equipmentCode: $('reportMachine').value || null,
                personCode: $('reportPerson').value || null
            })
        });
        const body = await response.json().catch(() => ({}));
        if (!response.ok) throw new Error(body.message || `HTTP ${response.status}`);
        const message = $('reportMessage');
        message.hidden = false;
        message.textContent = `报工 #${body.reportId} 已保存；工序累计合格 ${body.completedQty}，状态 ${body.status}。重新排产后会按新进度固定该工序。`;
        await loadReports();
    } catch (error) {
        showError(`报工失败：${error.message}`);
    } finally {
        button.disabled = false;
        button.textContent = original;
    }
}

$('historyBody').addEventListener('click', event => {
    const button = event.target.closest('.history-load');
    if (button) loadRunDetail(Number(button.dataset.runId));
});
$('reportForm').addEventListener('submit', submitReport);
$('refreshHistoryBtn').addEventListener('click', loadHistory);
$('runBtn').addEventListener('click', runSchedule);
$('exportBtn').addEventListener('click', exportCsv);
$('urgentForm').addEventListener('submit', event => submitReplan(
    event,
    '/api/schedule/replan/urgent',
    {
        orderKey: $('urgentOrderKey').value,
        routeCode: $('urgentRoute').value,
        quantity: Number($('urgentQty').value),
        dueAt: $('urgentDue').value
    }
));
$('failureForm').addEventListener('submit', event => submitReplan(
    event,
    '/api/schedule/replan/failure',
    {
        machineCode: $('failureMachine').value,
        startAt: $('failureStart').value,
        endAt: $('failureEnd').value,
        reason: $('failureReason').value
    }
));
loadMasterData();
loadHistory();
loadReports();
runSchedule();
