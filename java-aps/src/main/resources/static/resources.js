(() => {
    'use strict';

    const state = {directory: null, detail: null, type: 'equipment'};
    const el = id => document.getElementById(id);

    async function load() {
        try {
            state.directory = await Aps.api('/api/master/resources');
        } catch (error) {
            Aps.toast(error.message, 'warn');
        }
        try {
            state.detail = await Aps.api('/api/schedule/runs/latest');
        } catch (error) {
            state.detail = error.status === 404 ? null : null;
            if (error.status !== 404) Aps.toast(error.message, 'warn');
        }
        render();
    }

    function render() {
        const equipment = state.directory?.equipment || [];
        const people = state.directory?.people || [];
        const metrics = state.detail?.run?.metrics;
        el('resourceKpis').innerHTML = [
            ['可用设备', equipment.length, '台', '已启用并参与资格/产线装配', 'capacity'],
            ['可用人员', people.length, '人', '人员资格从数据库读取', 'user'],
            ['高负荷设备', metrics?.bottleneckCount ?? '—', '台', '未来 3 天利用率 ≥ 85%', 'warning'],
            ['跨组替代任务', metrics?.altTasks ?? '—', '道', metrics ? `共 ${metrics.totalTasks} 道任务` : '生成试排后统计', 'compare']
        ].map(([label, value, unit, foot, icon]) => `<section class="card kpi">
            <div class="kpi-top"><span>${label}</span><span class="kpi-icon">${Aps.icon(icon)}</span></div>
            <div class="kpi-value">${value}<small>${unit}</small></div><div class="kpi-foot">${foot}</div>
        </section>`).join('');

        if (!state.detail) {
            el('loadRunContext').innerHTML = `<div class="run-banner empty-banner"><div><strong>尚无负荷快照</strong>
                <span>资源清单仍可查看；生成试排后显示设备与人员占用。</span></div>
                <button class="btn primary" id="resourcePreviewBtn" type="button">生成试排</button></div>`;
            el('resourcePreviewBtn').addEventListener('click', () => ScheduleUi.openPreviewDialog({onCreated: load}));
        } else {
            const run = state.detail.run;
            el('loadRunContext').innerHTML = `<div class="run-banner"><div class="run-banner-main">
                <div class="run-banner-title">负荷来自版本 #${run.id} ${Aps.runStatusPill(run.status)} ${run.baseline ? Aps.pill('基线', 'purple') : ''}</div>
                <div class="run-banner-sub">${Aps.fmtDateTime(run.createdAt)} · ${Aps.esc(run.note || '未填写说明')}</div>
            </div><div class="run-banner-actions"><a class="btn small" href="/gantt.html?run=${run.id}">在甘特图中查看</a></div></div>`;
        }
        renderTable();
    }

    function loadsFor(type) {
        const loads = type === 'equipment'
            ? state.detail?.run?.metrics?.machineLoads
            : state.detail?.run?.metrics?.peopleLoads;
        return new Map((loads || []).map(load => [load.code, load]));
    }

    function renderTable() {
        const type = state.type;
        const rows = type === 'equipment' ? state.directory?.equipment || [] : state.directory?.people || [];
        const loads = loadsFor(type);
        el('resourceSub').textContent = type === 'equipment'
            ? `共 ${rows.length} 台启用设备；按当前版本未来 3 天占用排序`
            : `共 ${rows.length} 名启用人员；资格必须与工序设备匹配`;
        if (type === 'equipment') {
            el('resourceHead').innerHTML = `<tr><th>设备编号</th><th>名称</th><th>设备组</th><th>规格 / 最大尺寸</th><th>所属产线</th><th>排产分钟</th><th>3 天利用率</th></tr>`;
        } else {
            el('resourceHead').innerHTML = `<tr><th>人员编号</th><th>姓名</th><th>技能等级</th><th>可操作设备</th><th>资格数量</th><th>排产分钟</th><th>3 天利用率</th></tr>`;
        }
        const sorted = [...rows].sort((a, b) => (loads.get(b.code)?.utilization || 0) - (loads.get(a.code)?.utilization || 0)
            || a.code.localeCompare(b.code));
        el('resourceBody').innerHTML = sorted.length ? sorted.map(resource => {
            const load = loads.get(resource.code);
            const percent = load ? Math.round(load.utilization * 100) : null;
            const level = percent >= 85 ? 'red' : percent >= 70 ? 'amber' : 'green';
            const utilization = percent == null ? '<span class="muted">待排产</span>' : `<div class="util-cell">
                <div class="mini-bar"><i class="${level}" style="width:${Math.min(100, percent)}%"></i></div>
                <span class="${percent >= 85 ? 'text-red' : ''}">${percent}%</span></div>`;
            const detail = type === 'equipment'
                ? `<td><span class="machine-code">${Aps.esc(resource.code)}</span></td>
                   <td>${Aps.esc(resource.name || '—')}</td>
                   <td>${Aps.pill(resource.machineGroup || '—', 'blue')}</td>
                   <td>${Aps.esc([resource.spec, resource.maxSize].filter(Boolean).join(' / ') || '—')}</td>
                   <td>${Aps.esc((resource.lineCodes || []).join(', ') || '—')}</td>`
                : `<td><span class="machine-code">${Aps.esc(resource.code)}</span></td>
                   <td>${Aps.esc(resource.name || '—')}</td>
                   <td>${Aps.esc(resource.skillLevel || '—')}</td>
                   <td class="qualification-cell" title="${Aps.esc((resource.equipmentCodes || []).join(', '))}">${Aps.esc((resource.equipmentCodes || []).join(', ') || '—')}</td>
                   <td class="num">${(resource.equipmentCodes || []).length}</td>`;
            return `<tr>${detail}<td class="num">${load ? Aps.fmtNumber(load.scheduledMinutes) : '—'}</td><td>${utilization}</td></tr>`;
        }).join('') : '<tr><td class="empty">暂无启用资源，请先在数据库主数据中维护</td></tr>';
    }

    el('resourceTabs').addEventListener('click', event => {
        const button = event.target.closest('[data-type]');
        if (!button) return;
        state.type = button.dataset.type;
        el('resourceTabs').querySelectorAll('.filter-tab').forEach(tab => tab.classList.toggle('active', tab === button));
        renderTable();
    });
    el('refreshBtn').addEventListener('click', load);
    load();
})();
