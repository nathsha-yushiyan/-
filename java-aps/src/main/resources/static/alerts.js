(() => {
    'use strict';

    const SEVERITY = {
        CRITICAL: ['严重', 'red'],
        WARNING: ['警告', 'amber'],
        INFO: ['提示', 'blue']
    };

    const state = {user: null, view: null, optionsReady: false, busyKey: null};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'ackNotice', 'thresholdSub', 'summaryText', 'statTotal', 'statCritical', 'statWarning',
            'statInfo', 'statAck', 'sourceStatus', 'listSub', 'lineFilter', 'categoryFilter', 'severityFilter',
            'statusFilter', 'keywordFilter', 'searchBtn', 'resetBtn', 'alertRows', 'truncateNote']
            .forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', () => load());
        el.searchBtn.addEventListener('click', () => load());
        el.lineFilter.addEventListener('change', () => load());
        el.categoryFilter.addEventListener('change', () => load());
        el.severityFilter.addEventListener('change', () => load());
        el.statusFilter.addEventListener('change', () => load());
        el.keywordFilter.addEventListener('keydown', event => {
            if (event.key === 'Enter') load();
        });
        el.resetBtn.addEventListener('click', () => {
            el.lineFilter.value = '';
            el.categoryFilter.value = '';
            el.severityFilter.value = '';
            el.statusFilter.value = 'open';
            el.keywordFilter.value = '';
            load();
        });
        el.alertRows.addEventListener('click', onClickRows);
        state.user = await Aps.whenUserReady();
        if (!state.user) return;
        await load();
    }

    async function load() {
        el.refreshBtn.disabled = true;
        const query = new URLSearchParams({limit: '200'});
        if (el.lineFilter.value) query.set('lineCode', el.lineFilter.value);
        if (el.categoryFilter.value) query.set('category', el.categoryFilter.value);
        if (el.severityFilter.value) query.set('severity', el.severityFilter.value);
        if (el.statusFilter.value) query.set('status', el.statusFilter.value);
        const keyword = el.keywordFilter.value.trim();
        if (keyword) query.set('keyword', keyword);
        try {
            const view = await Aps.api(`/api/alerts?${query}`);
            state.view = view;
            syncOptions(view);
            render(view);
        } catch (error) {
            state.view = null;
            el.alertRows.innerHTML = `<tr><td colspan="8" class="empty">${Aps.esc(error.message)}</td></tr>`;
            el.summaryText.textContent = '读取失败';
            el.listSub.textContent = '读取失败';
        } finally {
            el.refreshBtn.disabled = false;
        }
    }

    function syncOptions(view) {
        fillSelect(el.lineFilter, view.lines || [], 'code', item => `${item.name}（${item.code}）`, '全部可见产线');
        const categories = Object.entries(view.categories || {});
        fillSelect(el.categoryFilter, categories, item => item[0], item => item[1], '全部分类');
        el.thresholdSub.textContent = `聚合交期、齐套准备、产能瓶颈、设备异常、保养、外协、质量检验与审批待办；`
            + `交期/准备预警阈值：紧急 ${view.urgentDays} 天内、临期 ${view.warningDays} 天内。`;
        el.ackNotice.textContent = view.acknowledgementNotice || '';
        el.ackNotice.hidden = view.acknowledgementAvailable === false;
    }

    function fillSelect(select, items, valueOf, labelOf, placeholder) {
        const current = select.value;
        const options = [`<option value="">${Aps.esc(placeholder)}</option>`];
        items.forEach(item => {
            const value = valueOf(item);
            options.push(`<option value="${Aps.esc(value)}">${Aps.esc(labelOf(item))}</option>`);
        });
        select.innerHTML = options.join('');
        if (items.some(item => valueOf(item) === current)) select.value = current;
    }

    function render(view) {
        const summary = view.summary;
        el.statTotal.textContent = summary.totalOpen;
        el.statCritical.textContent = summary.criticalOpen;
        el.statWarning.textContent = summary.warningOpen;
        el.statInfo.textContent = summary.infoOpen;
        el.statAck.textContent = summary.acknowledged;
        el.summaryText.textContent = `当前可见未关闭预警 ${summary.totalOpen} 条；筛选后 ${summary.matched} 条，返回 ${summary.returned} 条；`
            + `生成时间 ${Aps.fmtDateTime(view.generatedAt)}`;
        renderSources(view);
        renderRows(view);
    }

    function renderSources(view) {
        const chips = (view.sources || []).map(source => {
            const count = source.alertCount;
            if (!source.available) {
                return `<span class="source-chip off" title="${Aps.esc(source.reason || '')}">${Aps.esc(source.label)}：不可用</span>`;
            }
            if (source.reason) {
                return `<span class="source-chip off" title="${Aps.esc(source.reason)}">${Aps.esc(source.label)}：${count} · ${Aps.esc(source.reason)}</span>`;
            }
            const cls = count > 0 ? 'source-chip warn' : 'source-chip';
            return `<span class="${cls}">${Aps.esc(source.label)}：${count}</span>`;
        });
        el.sourceStatus.innerHTML = chips.join('');
    }

    function renderRows(view) {
        const items = view.items || [];
        if (!items.length) {
            el.alertRows.innerHTML = '<tr><td colspan="8" class="empty">当前筛选条件下没有预警</td></tr>';
            el.listSub.textContent = '没有符合条件的预警';
            el.truncateNote.hidden = true;
            return;
        }
        el.listSub.textContent = `显示 ${view.summary.returned} 条，共匹配 ${view.summary.matched} 条；按严重程度与时间排序`;
        const canAck = view.acknowledgementAvailable !== false;
        el.alertRows.innerHTML = items.map(item => {
            const sev = SEVERITY[item.severity] || [item.severity, 'gray'];
            const categoryLabel = (view.categories || {})[item.category] || item.category;
            const location = [item.lineName || item.lineCode, item.equipmentCode
                ? `${item.equipmentCode}${item.equipmentName ? ' ' + item.equipmentName : ''}` : '']
                .filter(Boolean).join(' / ') || '-';
            const time = [Aps.fmtDateTime(item.occurredAt), item.timeLabel].filter(Boolean).join(' · ') || '-';
            const ackText = item.acknowledged
                ? `${Aps.pill('已确认', 'green')}<div class="alert-meta">${Aps.esc(item.acknowledgedByName || '')} ${Aps.esc(Aps.fmtDateTime(item.acknowledgedAt))}</div>`
                : Aps.pill('未确认', 'gray');
            const ackButton = canAck
                ? (item.acknowledged
                    ? `<button class="btn small" type="button" data-action="unack" data-key="${Aps.esc(item.alertKey)}">取消确认</button>`
                    : `<button class="btn small" type="button" data-action="ack" data-key="${Aps.esc(item.alertKey)}">确认已读</button>`)
                : '';
            const linkButton = item.link
                ? `<a class="btn small" href="${Aps.esc(item.link)}">查看</a>` : '';
            return `<tr>
                <td>${Aps.pill(sev[0], sev[1])}</td>
                <td><div class="alert-title">${Aps.esc(item.title)}</div><div class="alert-message">${Aps.esc(item.message)}</div></td>
                <td>${Aps.esc(categoryLabel)}<div class="alert-meta">${Aps.esc(item.type)}</div></td>
                <td>${Aps.esc(location)}</td>
                <td>${Aps.esc(time)}<div class="alert-time-label">${Aps.esc(item.handlingLabel || '')}</div></td>
                <td>${Aps.esc(item.handlingLabel || '-')}</td>
                <td>${ackText}</td>
                <td><div class="alert-actions">${ackButton}${linkButton}</div></td>
            </tr>`;
        }).join('');
        if (view.summary.truncated) {
            el.truncateNote.hidden = false;
            el.truncateNote.textContent = `匹配 ${view.summary.matched} 条，仅返回前 ${view.summary.returned} 条；请缩小产线、分类、级别或关键词范围后再查看。`;
        } else {
            el.truncateNote.hidden = true;
        }
    }

    async function onClickRows(event) {
        const button = event.target.closest('button[data-action]');
        if (!button || !state.view) return;
        const key = button.dataset.key;
        const action = button.dataset.action;
        if (state.busyKey) return;
        state.busyKey = key;
        button.disabled = true;
        const url = action === 'ack' ? '/api/alerts/acknowledge' : '/api/alerts/unacknowledge';
        try {
            const result = await Aps.api(url, {method: 'POST', body: JSON.stringify({alertKey: key})});
            Aps.toast(result.message || (action === 'ack' ? '已确认' : '已取消确认'), 'ok');
            await load();
        } catch (error) {
            Aps.toast(error.message || '操作失败', 'error');
            button.disabled = false;
        } finally {
            state.busyKey = null;
        }
    }
})();
