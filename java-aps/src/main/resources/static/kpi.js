(() => {
    'use strict';

    const e = value => Aps.esc(value);
    const $ = id => document.getElementById(id);

    const DETAIL_TYPES = new Set(['delivery', 'report', 'rework', 'inspection', 'outsourcing']);
    const NUMERIC_DETAIL_KEYS = new Set([
        'qty', 'goodQty', 'scrapQty', 'actualMinutes', 'reportDelayHours', 'lateCalendarDays',
        'lateElapsedDays', 'qualityLoss'
    ]);

    const METRIC_GROUPS = [
        {
            title: '交付与订单延期',
            sub: '实际签收与订单口径；不是排产预测',
            codes: ['actualOnTimeDeliveryRate', 'receivedBatchCount', 'lateOrderCount',
                'lateOrderCalendarDays', 'lateOrderElapsedDays']
        },
        {
            title: '生产报工与人员产出',
            sub: '工序件次与报工覆盖；不是最终订单产量',
            codes: ['scrapQty', 'scrapRate', 'reportTimelyRate', 'outputPerReporter',
                'outputPerActivePerson']
        },
        {
            title: '质量、返工与外协',
            sub: '区分检验结论、已记录金额和实际返回',
            codes: ['reworkTaskCount', 'reworkQty', 'recordedQualityLoss',
                'inspectionFailureRate', 'pendingInspectionCount', 'outsourcingOnTimeReturnRate']
        },
        {
            title: '计划负荷与主数据',
            sub: '计划分钟不等于实际工时，完整性只覆盖已声明检查项',
            codes: ['publishedScheduleMinutes', 'equipmentUtilization', 'personUtilization',
                'masterDataCompleteness']
        }
    ];

    function number(value) {
        if (value === null || value === undefined || value === '') return null;
        const result = Number(value);
        return Number.isFinite(result) ? result : null;
    }

    function ratio(numerator, denominator) {
        const n = number(numerator);
        const d = number(denominator);
        if (n === null || d === null || d <= 0) return null;
        return n / d * 100;
    }

    function field(key, label, unit, kind = 'count') {
        return {key, label, unit, kind};
    }

    function rateField(key, label, numeratorKey, denominatorKey) {
        return {
            key,
            label,
            unit: '%',
            kind: 'rate',
            numeratorKey,
            denominatorKey,
            get: row => ratio(row[numeratorKey], row[denominatorKey])
        };
    }

    const TREND_METRICS = {
        delivery: {
            label: '交付',
            measureKeys: ['onTimeRate', 'receivedBatchCount', 'lateBatchCount', 'lateBatchCalendarDays'],
            fields: {
                period: field('period', '期间', ''),
                onTimeRate: rateField('onTimeRate', '实际准时交付率（批次，计算值）',
                    'onTimeBatchCount', 'receivedBatchCount'),
                receivedBatchCount: field('receivedBatchCount', '已签收批次', '批'),
                onTimeBatchCount: field('onTimeBatchCount', '准时批次', '批'),
                lateBatchCount: field('lateBatchCount', '延期批次', '批'),
                lateBatchCalendarDays: field('lateBatchCalendarDays', '延期批次自然日合计', '天')
            },
            columns: ['period', 'onTimeRate', 'receivedBatchCount', 'onTimeBatchCount',
                'lateBatchCount', 'lateBatchCalendarDays']
        },
        production: {
            label: '生产报工',
            measureKeys: ['reportTimelyRate', 'goodQty', 'scrapQty', 'reportCount'],
            fields: {
                period: field('period', '期间', ''),
                reportTimelyRate: rateField('reportTimelyRate', '报工及时率（计算值）',
                    'timelyReportCount', 'eligibleTimelyCount'),
                reportCount: field('reportCount', '报工流水', '条'),
                goodQty: field('goodQty', '合格件次', '件次'),
                scrapQty: field('scrapQty', '报废件次', '件次'),
                eligibleTimelyCount: field('eligibleTimelyCount', '有效结束时间报工', '条'),
                timelyReportCount: field('timelyReportCount', '24 小时内报工', '条')
            },
            columns: ['period', 'reportCount', 'goodQty', 'scrapQty', 'eligibleTimelyCount',
                'timelyReportCount', 'reportTimelyRate']
        },
        rework: {
            label: '返工',
            measureKeys: ['reworkTaskCount', 'reworkQty', 'qualityLoss'],
            fields: {
                period: field('period', '期间', ''),
                reworkTaskCount: field('reworkTaskCount', '返工单数', '单'),
                reworkQty: field('reworkQty', '返工数量', '件次'),
                qualityLoss: field('qualityLoss', '已记录质量损失金额', '元')
            },
            columns: ['period', 'reworkTaskCount', 'reworkQty', 'qualityLoss']
        },
        inspection: {
            label: '检验',
            measureKeys: ['failureRate', 'inspectionCount', 'failedCount'],
            fields: {
                period: field('period', '期间', ''),
                failureRate: rateField('failureRate', '检验不合格率（计算值）',
                    'failedCount', 'conclusiveCount'),
                inspectionCount: field('inspectionCount', '检验记录', '条'),
                conclusiveCount: field('conclusiveCount', '已有最终结论记录', '条'),
                failedCount: field('failedCount', '不合格记录', '条')
            },
            columns: ['period', 'inspectionCount', 'conclusiveCount', 'failedCount', 'failureRate']
        },
        outsourcing: {
            label: '外协返回',
            measureKeys: ['onTimeReturnRate', 'outsourcingReturnCount', 'expectedReturnCount',
                'onTimeReturnCount'],
            fields: {
                period: field('period', '期间', ''),
                onTimeReturnRate: rateField('onTimeReturnRate', '外协准时返回率（计算值）',
                    'onTimeReturnCount', 'expectedReturnCount'),
                outsourcingReturnCount: field('outsourcingReturnCount', '实际返回外协单', '单'),
                expectedReturnCount: field('expectedReturnCount', '有期望返回时间', '单'),
                onTimeReturnCount: field('onTimeReturnCount', '准时返回外协单', '单')
            },
            columns: ['period', 'outsourcingReturnCount', 'expectedReturnCount', 'onTimeReturnCount',
                'onTimeReturnRate']
        }
    };

    const state = {
        user: null,
        filters: {from: '', to: '', lineCode: '', customer: '', groupCode: ''},
        summary: null,
        summaryRequest: 0,
        trendMetric: 'delivery',
        trendMeasure: 'onTimeRate',
        trendGranularity: 'day',
        trendData: null,
        trendRequest: 0,
        detailType: 'delivery',
        detailPage: 1,
        detailSize: 50,
        detailData: null,
        detailRequest: 0,
        resourceKind: 'equipment'
    };

    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        [
            'filterForm', 'datePreset', 'fromInput', 'toInput', 'lineSelect', 'customerSelect',
            'groupSelect', 'filterContext', 'generatedAt', 'applyFiltersBtn', 'resetFiltersBtn',
            'refreshBtn', 'exportBtn', 'dataNotice', 'metricSections', 'trendMetric', 'trendMeasure',
            'trendGranularity', 'trendTitle', 'trendSub', 'trendBasis', 'trendChartWrap',
            'trendChart', 'trendTooltip', 'trendTableHead', 'trendTableBody', 'groupSub',
            'groupBody', 'masterSub', 'masterBody', 'resourceKind', 'resourceSub', 'resourceBody',
            'detailType', 'detailSize', 'detailBasis', 'detailMeta', 'detailTableHead',
            'detailTableBody', 'pageInfo', 'prevPageBtn', 'nextPageBtn'
        ].forEach(id => {
            el[id] = $(id);
        });

        bindEvents();
        state.user = await Aps.whenUserReady();
        if (!state.user) {
            el.metricSections.innerHTML = '<div class="empty kpi-loading-panel">登录身份尚未加载，无法读取 KPI。</div>';
            return;
        }
        el.exportBtn.hidden = !Aps.hasPermission('kpi:export');
        configureTrendMeasures();
        await loadFilterOptions();
        await applyFilters();
    }

    function bindEvents() {
        el.filterForm.addEventListener('submit', event => {
            event.preventDefault();
            applyFilters();
        });
        el.resetFiltersBtn.addEventListener('click', () => {
            el.filterForm.reset();
            el.datePreset.value = 'all';
            applyFilters();
        });
        el.datePreset.addEventListener('change', () => {
            const preset = el.datePreset.value;
            if (preset === 'custom') return;
            if (preset === 'all') {
                el.fromInput.value = '';
                el.toInput.value = '';
            } else {
                const days = Number(preset);
                if (!Number.isInteger(days) || days <= 0) return;
                const to = new Date();
                const from = new Date();
                from.setDate(to.getDate() - days + 1);
                el.fromInput.value = localDate(from);
                el.toInput.value = localDate(to);
            }
            applyFilters();
        });
        [el.fromInput, el.toInput].forEach(input => input.addEventListener('change', () => {
            el.datePreset.value = 'custom';
        }));
        el.refreshBtn.addEventListener('click', async () => {
            Aps.setBusy(el.refreshBtn, true, '刷新中…');
            try {
                await applyFilters();
            } finally {
                Aps.setBusy(el.refreshBtn, false);
            }
        });
        el.exportBtn.addEventListener('click', exportCsv);
        el.metricSections.addEventListener('click', event => {
            const button = event.target.closest('[data-metric-info]');
            if (button) openMetricDefinition(button.dataset.metricInfo);
        });

        el.trendMetric.addEventListener('change', () => {
            state.trendMetric = el.trendMetric.value;
            state.trendMeasure = TREND_METRICS[state.trendMetric].measureKeys[0];
            configureTrendMeasures();
            loadTrend();
        });
        el.trendMeasure.addEventListener('change', () => {
            state.trendMeasure = el.trendMeasure.value;
            if (state.trendData) renderTrend(state.trendData);
        });
        el.trendGranularity.addEventListener('change', () => {
            state.trendGranularity = el.trendGranularity.value;
            loadTrend();
        });

        el.resourceKind.addEventListener('change', () => {
            state.resourceKind = el.resourceKind.value;
            renderResourceLoad();
        });

        el.detailType.addEventListener('change', () => {
            if (!DETAIL_TYPES.has(el.detailType.value)) return;
            state.detailType = el.detailType.value;
            state.detailPage = 1;
            loadDetails();
        });
        el.detailSize.addEventListener('change', () => {
            state.detailSize = Math.min(200, Math.max(1, Number(el.detailSize.value) || 50));
            state.detailPage = 1;
            loadDetails();
        });
        el.prevPageBtn.addEventListener('click', () => {
            if (state.detailPage > 1) {
                state.detailPage -= 1;
                loadDetails();
            }
        });
        el.nextPageBtn.addEventListener('click', () => {
            if (state.detailData && state.detailPage < state.detailData.pages) {
                state.detailPage += 1;
                loadDetails();
            }
        });
    }

    function localDate(date) {
        const year = date.getFullYear();
        const month = String(date.getMonth() + 1).padStart(2, '0');
        const day = String(date.getDate()).padStart(2, '0');
        return `${year}-${month}-${day}`;
    }

    function readFilters() {
        const filters = {
            from: el.fromInput.value || '',
            to: el.toInput.value || '',
            lineCode: el.lineSelect.value || '',
            customer: el.customerSelect.value || '',
            groupCode: el.groupSelect.value || ''
        };
        if (filters.from && filters.to && filters.from > filters.to) {
            throw new Error('开始日期不能晚于结束日期');
        }
        return filters;
    }

    function baseQuery(filters = state.filters) {
        const query = new URLSearchParams();
        Object.entries(filters).forEach(([key, value]) => {
            if (value) query.set(key, value);
        });
        return query;
    }

    async function applyFilters() {
        let filters;
        try {
            filters = readFilters();
        } catch (error) {
            Aps.toast(error.message, 'warn');
            return;
        }
        state.filters = filters;
        state.detailPage = 1;
        await Promise.all([loadSummary(), loadTrend(), loadDetails()]);
    }

    async function loadFilterOptions() {
        try {
            const options = await Aps.api('/api/kpi/filters');
            fillOptions(el.lineSelect, options.lines, '全部产线');
            fillOptions(el.customerSelect, options.customers, '全部客户');
            fillOptions(el.groupSelect, options.groups, '全部班组');
        } catch (error) {
            Aps.toast(`筛选选项读取失败：${error.message}`, 'warn');
        }
    }

    function fillOptions(select, options, allLabel) {
        const current = select.value;
        const rows = Array.isArray(options) ? options : [];
        select.innerHTML = `<option value="">${e(allLabel)}</option>` + rows.map(option => {
            const code = option.code || '';
            const name = option.name || code;
            const label = name && name !== code ? `${name}（${code}）` : code;
            return `<option value="${e(code)}">${e(label)}</option>`;
        }).join('');
        if ([...select.options].some(option => option.value === current)) select.value = current;
    }

    function setLoading(node, loading) {
        if (!node) return;
        node.classList.toggle('kpi-loading', loading);
        node.setAttribute('aria-busy', String(loading));
    }

    async function loadSummary() {
        const requestId = ++state.summaryRequest;
        setLoading(el.metricSections, true);
        try {
            const data = await Aps.api(`/api/kpi/summary?${baseQuery()}`);
            if (requestId !== state.summaryRequest) return;
            state.summary = data;
            renderSummary(data);
        } catch (error) {
            if (requestId !== state.summaryRequest) return;
            state.summary = null;
            renderSummaryError(error);
        } finally {
            if (requestId === state.summaryRequest) setLoading(el.metricSections, false);
        }
    }

    function renderSummaryError(error) {
        el.metricSections.innerHTML = `<div class="empty kpi-loading-panel">Summary 读取失败：${e(error.message)}</div>`;
        el.generatedAt.textContent = 'summary 读取失败';
        el.groupBody.innerHTML = `<tr><td colspan="10" class="empty">${e(error.message)}</td></tr>`;
        el.masterBody.innerHTML = `<div class="empty">${e(error.message)}</div>`;
        el.resourceBody.innerHTML = `<tr><td colspan="6" class="empty">${e(error.message)}</td></tr>`;
        renderFilterContext(null);
    }

    function renderSummary(data) {
        renderFilterContext(data.filters);
        el.generatedAt.textContent = `生成于 ${Aps.fmtDateTime(data.generatedAt)}`;
        renderDataNotice(data.dataNotice);
        renderMetricGroups(data.metrics || {});
        renderGroupOutput(data.groupOutput || []);
        renderMasterData(data.masterData, data.metrics || {});
        renderResourceLoad();
    }

    function renderFilterContext(filterView) {
        const view = filterView || {};
        const from = view.from || state.filters.from || '不限';
        const to = view.to || state.filters.to || '不限';
        const line = view.lineCode ?? state.filters.lineCode;
        const customer = view.customer ?? state.filters.customer;
        const group = view.groupCode ?? state.filters.groupCode;
        const exclusive = view.toExclusive ? `；后端结束边界为 ${view.toExclusive}（不含）` : '';
        el.filterContext.textContent = `已应用：${from} 至 ${to}；产线 ${line || '全部'}；客户 ${customer || '全部'}；班组 ${group || '全部'}${exclusive}。账号数据范围仍由后端强制限制；主数据和当前在册人数有额外快照规则。`;
    }

    function renderDataNotice(notice) {
        if (!notice) {
            el.dataNotice.hidden = true;
            el.dataNotice.textContent = '';
            return;
        }
        const demo = Boolean(notice.containsDemoOrders);
        el.dataNotice.hidden = false;
        el.dataNotice.className = `kpi-notice${demo ? ' warning' : ''}`;
        el.dataNotice.innerHTML = `${Aps.icon(demo ? 'warning' : 'clock')}
            <div><strong>${demo ? '检测到 DEMO 演示订单' : '数据真实性提示'}</strong>${e(notice.message || '')}</div>`;
    }

    function formatNumber(value, maximumFractionDigits = 2) {
        const n = number(value);
        if (n === null) return '—';
        return new Intl.NumberFormat('zh-CN', {maximumFractionDigits}).format(n);
    }

    function formatMetricValue(metric) {
        if (metric.state === 'NO_DATA' || metric.value === null || metric.value === undefined) return '暂无';
        if (number(metric.value) === null) return e(metric.value);
        return formatNumber(metric.value, 2);
    }

    function stateMeta(state) {
        return {
            OK: {label: '已计算', className: 'blue'},
            PARTIAL: {label: 'PARTIAL · 口径受限', className: 'amber'},
            NO_DATA: {label: 'NO_DATA · 无可靠数据', className: 'gray'}
        }[state] || {label: state || 'UNKNOWN', className: 'gray'};
    }

    function renderMetricGroups(metrics) {
        const used = new Set();
        const sections = METRIC_GROUPS.map(group => {
            const cards = group.codes.filter(code => metrics[code]).map(code => {
                used.add(code);
                return renderMetricCard(metrics[code]);
            }).join('');
            if (!cards) return '';
            return `<section class="kpi-group" aria-labelledby="group-${e(group.title)}">
                <div class="kpi-group-head"><h2 id="group-${e(group.title)}">${e(group.title)}</h2>
                    <span>${e(group.sub)}</span></div>
                <div class="kpi-metric-grid">${cards}</div>
            </section>`;
        }).join('');

        const extras = Object.keys(metrics).filter(code => !used.has(code));
        const extraCards = extras.map(code => renderMetricCard(metrics[code])).join('');
        const extraSection = extraCards ? `<section class="kpi-group">
            <div class="kpi-group-head"><h2>其他后端指标</h2><span>summary.metrics 中未预先分组的字段</span></div>
            <div class="kpi-metric-grid">${extraCards}</div>
        </section>` : '';
        el.metricSections.innerHTML = sections + extraSection;
    }

    function renderMetricCard(metric) {
        const meta = stateMeta(metric.state);
        const unavailable = metric.state === 'NO_DATA' || metric.value === null || metric.value === undefined;
        const ratio = metric.numerator !== null && metric.numerator !== undefined
            && metric.denominator !== null && metric.denominator !== undefined
            ? `<div class="kpi-metric-ratio">分子 ${formatNumber(metric.numerator, 0)} · 分母 ${formatNumber(metric.denominator, 0)}</div>`
            : '';
        const message = metric.message || metric.definition || '后端未提供补充说明。';
        return `<article class="kpi-metric" data-state="${e(metric.state || 'UNKNOWN')}">
            <div class="kpi-metric-top">
                <div class="kpi-metric-label">${e(metric.label || metric.code)}</div>
                <span class="pill ${e(meta.className)} kpi-state">${e(meta.label)}</span>
            </div>
            <div class="kpi-value">${formatMetricValue(metric)}${unavailable && !metric.unit ? '' : `<small>${e(metric.unit || '')}</small>`}</div>
            ${ratio}
            <p class="kpi-metric-message">${e(message)}</p>
            <button class="kpi-definition-btn" type="button" data-metric-info="${e(metric.code)}">查看完整定义与日期口径</button>
        </article>`;
    }

    function openMetricDefinition(code) {
        const metric = state.summary?.metrics?.[code];
        if (!metric) return;
        const numerator = metric.numerator ?? '—';
        const denominator = metric.denominator ?? '—';
        const content = Aps.openModal(metric.label || code, `<div class="kpi-definition-dialog">
            <section><h3>计算公式 / 定义</h3><p>${e(metric.definition || '后端未提供定义')}</p></section>
            <section><h3>当前提示</h3><p>${e(metric.message || '无额外数据质量提示')}</p></section>
            <section><h3>日期与数据范围</h3><p>${e(metric.dateBasis || '后端未提供日期口径')}</p></section>
            <div class="kpi-definition-values">
                <div>分子<strong>${e(numerator)}</strong></div>
                <div>分母<strong>${e(denominator)}</strong></div>
            </div>
            <section><h3>返回代码与状态</h3><p><code>${e(metric.code)}</code> · ${e(metric.state || 'UNKNOWN')} · 单位 ${e(metric.unit || '—')}</p></section>
        </div>`, '<button class="btn primary" type="button" data-modal-close>关闭</button>');
        content.querySelector('[data-modal-close]')?.focus();
    }

    function dashIfNull(value, formatter) {
        if (value === null || value === undefined) return '<span class="kpi-null">—</span>';
        return formatter ? formatter(value) : e(value);
    }

    function renderGroupOutput(rows) {
        el.groupSub.textContent = `当前返回 ${rows.length} 个聚合行，仅包含筛选范围内有报工的班组；active 人数是当前档案快照，不受日期和客户筛选。分组人均字段直接取后端值，不与整体指标强行对账或加总。`;
        if (!rows.length) {
            el.groupBody.innerHTML = '<tr><td colspan="10" class="empty">当前筛选范围没有班组报工聚合；未返回行不代表所有数量均为 0。</td></tr>';
            return;
        }
        el.groupBody.innerHTML = rows.map(row => {
            const name = row.groupName || (row.groupCode ? row.groupCode : '未分组');
            const code = row.groupCode || 'groupCode 为空';
            const minutes = number(row.minuteReportCount) > 0
                ? formatNumber(row.reportedMinutes, 2)
                : '<span class="kpi-null">—</span>';
            return `<tr>
                <td><div class="kpi-group-name">${e(name)}</div><div class="kpi-group-code">${e(code)}</div></td>
                <td class="num">${formatNumber(row.goodQty, 0)}</td>
                <td class="num">${formatNumber(row.scrapQty, 0)}</td>
                <td class="num">${formatNumber(row.reportCount, 0)}</td>
                <td class="num">${formatNumber(row.reporterCount, 0)}</td>
                <td class="num">${dashIfNull(row.activePersonCount, value => formatNumber(value, 0))}</td>
                <td class="num">${dashIfNull(row.outputPerReporter, value => formatNumber(value, 2))}</td>
                <td class="num">${dashIfNull(row.outputPerActivePerson, value => formatNumber(value, 2))}</td>
                <td class="num">${minutes}</td>
                <td class="num">${formatNumber(row.minuteReportCount, 0)}</td>
            </tr>`;
        }).join('');
    }

    function renderMasterData(master, metrics) {
        if (!master) {
            el.masterBody.innerHTML = '<div class="empty">后端未返回 masterData。</div>';
            return;
        }
        const overall = metrics.masterDataCompleteness;
        const overallValue = overall?.value === null || overall?.value === undefined
            ? '—'
            : `${formatNumber(overall.value, 2)}%`;
        const categories = Array.isArray(master.categories) ? master.categories : [];
        const rows = categories.map(category => {
            const completeness = category.completeness === null || category.completeness === undefined
                ? '<span class="kpi-null">—</span>'
                : `${formatNumber(category.completeness, 2)}%`;
            return `<tr>
                <td>${e(category.label || category.code)}<span class="kpi-category-message">${e(category.code || '')}</span></td>
                <td class="num">${formatNumber(category.total, 0)}</td>
                <td class="num">${formatNumber(category.complete, 0)}</td>
                <td class="num">${formatNumber(category.incomplete, 0)}</td>
                <td class="num">${completeness}${category.message ? `<span class="kpi-category-message">${e(category.message)}</span>` : ''}</td>
            </tr>`;
        }).join('');
        el.masterSub.textContent = `适用对象 ${formatNumber(master.totalApplicableObjects, 0)}，完整对象 ${formatNumber(master.completeObjects, 0)}。日期和客户不作用于主数据快照。`;
        el.masterBody.innerHTML = `<div class="kpi-master-overall">
                <strong>${overallValue}</strong><span>整体主数据完整率${overall?.state === 'PARTIAL' ? ' · PARTIAL' : overall?.state === 'NO_DATA' ? ' · NO_DATA' : ''}</span>
            </div>
            <table class="kpi-master-table">
                <thead><tr><th>类别</th><th>适用</th><th>完整</th><th>不完整</th><th>完整率 / 提示</th></tr></thead>
                <tbody>${rows || `<tr><td colspan="5">当前范围没有主数据类别。</td></tr>`}</tbody>
            </table>
            <p class="kpi-master-note">${e(master.note || overall?.message || '')}</p>`;
    }

    function renderResourceLoad() {
        if (!state.summary) return;
        const equipment = state.resourceKind === 'equipment';
        const rows = equipment ? state.summary.equipmentLoad : state.summary.personLoad;
        const data = Array.isArray(rows) ? rows : [];
        el.resourceSub.textContent = `${equipment ? '设备' : '人员'}计划负荷：当前显示 ${data.length} 条；仅当前 PUBLISHED 版本中 start_at 落入范围的任务，最多 500 条并按计划分钟降序。不是实际工时，也不是利用率。`;
        if (!data.length) {
            el.resourceBody.innerHTML = '<tr><td colspan="6" class="empty">当前筛选没有已发布排产任务的资源负荷；这不等于设备或人员实际空闲。</td></tr>';
            return;
        }
        el.resourceBody.innerHTML = data.map(row => `<tr>
            <td><code>${e(row.resourceCode)}</code></td>
            <td><span class="kpi-resource-name">${e(row.resourceName || '—')}</span></td>
            <td>${e(row.groupCode || '—')}</td>
            <td class="num">${formatNumber(row.taskCount, 0)}</td>
            <td class="num">${formatNumber(row.scheduledMinutes, 2)}</td>
            <td class="num">${formatNumber(row.allocatedQty, 0)}</td>
        </tr>`).join('');
    }

    function configureTrendMeasures() {
        const definition = TREND_METRICS[state.trendMetric];
        el.trendMeasure.innerHTML = definition.measureKeys.map(key => {
            const item = definition.fields[key];
            return `<option value="${e(key)}">${e(item.label)}</option>`;
        }).join('');
        if (!definition.measureKeys.includes(state.trendMeasure)) {
            state.trendMeasure = definition.measureKeys[0];
        }
        el.trendMeasure.value = state.trendMeasure;
    }

    async function loadTrend() {
        const requestId = ++state.trendRequest;
        // 保留当前 DOM 作为加载旧帧，但禁止旧数据按新主题/粒度在本地重算。
        state.trendData = null;
        setLoading(el.trendChartWrap, true);
        el.trendTableBody.closest('.kpi-table-wrap')?.classList.add('kpi-loading');
        const query = baseQuery();
        query.set('metric', state.trendMetric);
        query.set('granularity', state.trendGranularity);
        try {
            const data = await Aps.api(`/api/kpi/trend?${query}`);
            if (requestId !== state.trendRequest) return;
            state.trendData = data;
            renderTrend(data);
        } catch (error) {
            if (requestId !== state.trendRequest) return;
            state.trendData = null;
            el.trendBasis.textContent = `趋势读取失败：${error.message}`;
            el.trendChart.innerHTML = `<div class="kpi-chart-empty">${e(error.message)}</div>`;
            el.trendTableHead.innerHTML = '';
            el.trendTableBody.innerHTML = `<tr><td class="empty">${e(error.message)}</td></tr>`;
        } finally {
            if (requestId === state.trendRequest) {
                setLoading(el.trendChartWrap, false);
                el.trendTableBody.closest('.kpi-table-wrap')?.classList.remove('kpi-loading');
            }
        }
    }

    function trendValue(row, item) {
        return item.get ? item.get(row) : row[item.key];
    }

    function trendPeriod(value, granularity, axis = false) {
        const text = String(value ?? '—');
        if (granularity === 'month' && /^\d{4}-\d{2}/.test(text)) return text.slice(0, 7);
        if (axis && granularity === 'day' && /^\d{4}-\d{2}-\d{2}/.test(text)) return text.slice(5, 10);
        if (axis && granularity === 'week' && /^\d{4}-\d{2}-\d{2}/.test(text)) return `${text.slice(5, 10)} 起`;
        return text.slice(0, 10);
    }

    function renderTrend(data) {
        const definition = TREND_METRICS[state.trendMetric];
        const measure = definition.fields[state.trendMeasure] || definition.fields[definition.measureKeys[0]];
        const rows = Array.isArray(data.items) ? data.items : [];
        el.trendTitle.textContent = `${definition.label}趋势 · ${measure.label}`;
        el.trendSub.textContent = `粒度：${state.trendGranularity}；图表和下表使用同一批 items。比率由同期间分子/分母计算，零分母留空。`;
        el.trendBasis.textContent = `日期口径：${data.periodBasis || '后端未返回 periodBasis'}；未返回的期间不补零。`;

        el.trendTableHead.innerHTML = `<tr>${definition.columns.map(key => {
            const column = definition.fields[key];
            const numeric = key !== 'period';
            return `<th class="${numeric ? 'num' : ''}">${e(column.label)}</th>`;
        }).join('')}</tr>`;

        if (!rows.length) {
            const colspan = definition.columns.length;
            el.trendTableBody.innerHTML = `<tr><td colspan="${colspan}" class="empty">当前筛选没有趋势记录；未返回期间不补零，也不能据此断言为 0。</td></tr>`;
        } else {
            el.trendTableBody.innerHTML = rows.map(row => `<tr>${definition.columns.map(key => {
                const column = definition.fields[key];
                if (key === 'period') {
                    return `<td class="kpi-period-cell">${e(trendPeriod(row.period, state.trendGranularity))}</td>`;
                }
                const raw = trendValue(row, column);
                const value = number(raw);
                const content = value === null || raw === null || raw === undefined
                    ? '<span class="kpi-null">—</span>'
                    : formatNumber(value, 4);
                return `<td class="num" title="${e(`${column.label}：${raw ?? '—'} ${column.unit}`)}">${content}${column.unit === '%' && value !== null ? '%' : ''}</td>`;
            }).join('')}</tr>`).join('');
        }
        renderTrendChart(rows, measure, definition);
    }

    function niceMaximum(value, fixedHundred) {
        if (fixedHundred && value <= 100) return 100;
        if (!Number.isFinite(value) || value <= 0) return 1;
        const exponent = 10 ** Math.floor(Math.log10(value));
        const fraction = value / exponent;
        const niceFraction = fraction <= 1 ? 1 : fraction <= 2 ? 2 : fraction <= 5 ? 5 : 10;
        return niceFraction * exponent;
    }

    function compactAxis(value) {
        return new Intl.NumberFormat('zh-CN', {
            notation: 'compact', maximumFractionDigits: 1
        }).format(value);
    }

    function barPath(x, y, width, baseline) {
        const height = Math.max(0, baseline - y);
        if (height <= 0) return '';
        const radius = Math.min(4, height, width / 2);
        return `M ${x.toFixed(2)} ${baseline.toFixed(2)}
            L ${x.toFixed(2)} ${(y + radius).toFixed(2)}
            Q ${x.toFixed(2)} ${y.toFixed(2)} ${(x + radius).toFixed(2)} ${y.toFixed(2)}
            L ${(x + width - radius).toFixed(2)} ${y.toFixed(2)}
            Q ${(x + width).toFixed(2)} ${y.toFixed(2)} ${(x + width).toFixed(2)} ${(y + radius).toFixed(2)}
            L ${(x + width).toFixed(2)} ${baseline.toFixed(2)} Z`;
    }

    function renderTrendChart(allRows, measure, definition) {
        el.trendTooltip.hidden = true;
        if (!allRows.length) {
            el.trendChart.innerHTML = '<div class="kpi-chart-empty">当前筛选没有可绘制的趋势记录。<br>无记录不等于该期间指标为 0。</div>';
            return;
        }
        const allPoints = allRows.map(row => ({row, value: number(trendValue(row, measure))}));
        if (!allPoints.some(point => point.value !== null)) {
            el.trendChart.innerHTML = `<div class="kpi-chart-empty">返回了 ${allRows.length} 个期间，但“${e(measure.label)}”均缺少有效分子/分母或字段。<br>比率零分母不绘制为 0%，请查看数据表中的原始计数字段。</div>`;
            return;
        }

        const limited = allPoints.length > 120;
        const points = limited ? allPoints.slice(-120) : allPoints;
        const values = points.filter(point => point.value !== null).map(point => point.value);
        const fixedHundred = measure.kind === 'rate' && Math.max(...values) <= 100;
        const max = niceMaximum(Math.max(...values), fixedHundred);
        const width = 920;
        const height = 286;
        const margin = {top: 24, right: 24, bottom: 48, left: 62};
        const plotWidth = width - margin.left - margin.right;
        const plotHeight = height - margin.top - margin.bottom;
        const baseline = margin.top + plotHeight;
        const band = plotWidth / points.length;
        const xAt = index => margin.left + band * (index + 0.5);
        const yAt = value => baseline - Math.max(0, Math.min(value, max)) / max * plotHeight;
        const ticks = Array.from({length: 5}, (_, index) => max * index / 4);
        const parts = [];

        parts.push(`<svg viewBox="0 0 ${width} ${height}" role="group" aria-label="${e(`${definition.label}${measure.label}趋势图，使用键盘左右Tab可逐点查看，完整值见下方数据表`)}">`);
        ticks.forEach(tick => {
            const y = yAt(tick);
            parts.push(`<line class="kpi-grid-line" x1="${margin.left}" y1="${y.toFixed(2)}" x2="${width - margin.right}" y2="${y.toFixed(2)}"></line>`);
            const suffix = measure.unit === '%' ? '%' : '';
            parts.push(`<text class="kpi-axis-text" x="${margin.left - 9}" y="${(y + 3).toFixed(2)}" text-anchor="end">${e(`${compactAxis(tick)}${suffix}`)}</text>`);
        });
        parts.push(`<line class="kpi-axis-line" x1="${margin.left}" y1="${baseline}" x2="${width - margin.right}" y2="${baseline}"></line>`);

        const labelStep = Math.max(1, Math.ceil(points.length / 8));
        points.forEach((point, index) => {
            if (index % labelStep !== 0 && index !== points.length - 1) return;
            const x = xAt(index);
            const label = trendPeriod(point.row.period, state.trendGranularity, true);
            const anchor = index === points.length - 1 && index % labelStep === 0 ? 'end' : 'middle';
            parts.push(`<text class="kpi-axis-text" x="${x.toFixed(2)}" y="${baseline + 20}" text-anchor="${anchor}">${e(label)}</text>`);
        });

        if (measure.kind === 'rate') {
            let path = '';
            let connected = false;
            points.forEach((point, index) => {
                if (point.value === null) {
                    connected = false;
                    return;
                }
                const command = connected ? 'L' : 'M';
                path += `${command}${xAt(index).toFixed(2)},${yAt(point.value).toFixed(2)} `;
                connected = true;
            });
            parts.push(`<path class="kpi-series-line" d="${path.trim()}"></path>`);
            points.forEach((point, index) => {
                if (point.value === null) return;
                parts.push(`<circle class="kpi-series-dot" data-active-mark="${index}" cx="${xAt(index).toFixed(2)}" cy="${yAt(point.value).toFixed(2)}" r="4"></circle>`);
            });
        } else {
            const barWidth = Math.min(24, Math.max(2, band * 0.56));
            points.forEach((point, index) => {
                if (point.value === null) return;
                const x = xAt(index) - barWidth / 2;
                const y = yAt(point.value);
                const path = barPath(x, y, barWidth, baseline);
                if (path) parts.push(`<path class="kpi-series-mark kpi-bar-mark" data-active-mark="${index}" d="${path}"></path>`);
            });
        }

        const lastValid = points.reduce((last, point, index) => point.value !== null ? index : last, -1);
        if (lastValid >= 0) {
            const point = points[lastValid];
            const x = xAt(lastValid);
            const y = yAt(point.value);
            const label = `${formatNumber(point.value, 1)}${measure.unit === '%' ? '%' : ''}`;
            const anchor = x > width - 110 ? 'end' : 'middle';
            const labelY = Math.max(12, y - 8);
            parts.push(`<text class="kpi-end-label" x="${x.toFixed(2)}" y="${labelY.toFixed(2)}" text-anchor="${anchor}">${e(label)}</text>`);
        }

        parts.push(`<line id="trendCrosshair" class="kpi-crosshair" x1="0" y1="${margin.top}" x2="0" y2="${baseline}" visibility="hidden"></line>`);
        points.forEach((point, index) => {
            const x = margin.left + index * band;
            const valueText = point.value === null ? '无法计算' : `${formatNumber(point.value, 4)}${measure.unit}`;
            const label = `${trendPeriod(point.row.period, state.trendGranularity)} ${measure.label} ${valueText}`;
            parts.push(`<rect class="kpi-hit" data-chart-index="${index}" data-chart-x="${xAt(index).toFixed(2)}"
                x="${x.toFixed(2)}" y="${margin.top}" width="${Math.max(1, band).toFixed(2)}" height="${plotHeight}"
                tabindex="0" aria-label="${e(label)}"></rect>`);
        });
        parts.push('</svg>');
        if (limited) {
            parts.push(`<div class="kpi-basis">点较多，图表仅显示最近 120 个返回期间；上方数据表保留全部 ${allRows.length} 行。</div>`);
        }
        el.trendChart.innerHTML = parts.join('');
        bindChartTooltip(points, measure, width);
    }

    function bindChartTooltip(points, measure, svgWidth) {
        const svg = el.trendChart.querySelector('svg');
        if (!svg) return;
        const hits = [...svg.querySelectorAll('[data-chart-index]')];
        const crosshair = svg.querySelector('#trendCrosshair');
        let activeHit = null;

        function hide() {
            if (activeHit) {
                const index = activeHit.dataset.chartIndex;
                svg.querySelector(`[data-active-mark="${index}"]`)?.classList.remove('is-active');
                activeHit.classList.remove('is-active');
            }
            activeHit = null;
            el.trendTooltip.hidden = true;
            if (crosshair) crosshair.setAttribute('visibility', 'hidden');
        }

        function show(hit) {
            hide();
            activeHit = hit;
            const index = Number(hit.dataset.chartIndex);
            const point = points[index];
            hit.classList.add('is-active');
            svg.querySelector(`[data-active-mark="${index}"]`)?.classList.add('is-active');
            if (crosshair) {
                crosshair.setAttribute('x1', hit.dataset.chartX);
                crosshair.setAttribute('x2', hit.dataset.chartX);
                crosshair.setAttribute('visibility', 'visible');
            }

            const row = point.row;
            el.trendTooltip.replaceChildren();
            const period = document.createElement('div');
            period.className = 'kpi-tooltip-period';
            period.textContent = trendPeriod(row.period, state.trendGranularity);
            const value = document.createElement('div');
            value.className = 'kpi-tooltip-value';
            value.textContent = point.value === null
                ? '无法计算'
                : `${formatNumber(point.value, 4)} ${measure.unit}`;
            const label = document.createElement('div');
            label.className = 'kpi-tooltip-extra';
            label.textContent = measure.label;
            el.trendTooltip.append(period, value, label);
            if (measure.numeratorKey) {
                const extra = document.createElement('div');
                extra.className = 'kpi-tooltip-extra';
                extra.textContent = `分子 ${formatNumber(row[measure.numeratorKey], 0)} / 分母 ${formatNumber(row[measure.denominatorKey], 0)}`;
                el.trendTooltip.append(extra);
            }
            el.trendTooltip.hidden = false;

            const svgRect = svg.getBoundingClientRect();
            const wrapRect = el.trendChartWrap.getBoundingClientRect();
            const center = svgRect.left - wrapRect.left
                + Number(hit.dataset.chartX) / svgWidth * svgRect.width;
            const halfTooltip = Math.min(125, el.trendTooltip.offsetWidth / 2 || 90);
            el.trendTooltip.style.left = `${Math.max(halfTooltip + 4, Math.min(wrapRect.width - halfTooltip - 4, center))}px`;
            el.trendTooltip.style.top = '10px';
        }

        hits.forEach(hit => {
            hit.addEventListener('pointerenter', () => show(hit));
            hit.addEventListener('focus', () => show(hit));
            hit.addEventListener('blur', hide);
            hit.addEventListener('keydown', event => {
                if (event.key === 'Escape') {
                    hide();
                    hit.blur();
                }
            });
        });
        svg.addEventListener('pointerleave', hide);
    }

    async function loadDetails() {
        const requestId = ++state.detailRequest;
        el.prevPageBtn.disabled = true;
        el.nextPageBtn.disabled = true;
        setLoading(el.detailTableBody.closest('.kpi-table-wrap'), true);
        const query = baseQuery();
        query.set('type', state.detailType);
        query.set('page', String(state.detailPage));
        query.set('size', String(state.detailSize));
        try {
            const data = await Aps.api(`/api/kpi/details?${query}`);
            if (requestId !== state.detailRequest) return;
            state.detailData = data;
            renderDetails(data);
        } catch (error) {
            if (requestId !== state.detailRequest) return;
            state.detailData = null;
            el.detailTableHead.innerHTML = '';
            el.detailTableBody.innerHTML = `<tr><td class="empty">明细读取失败：${e(error.message)}</td></tr>`;
            el.detailMeta.textContent = `明细读取失败：${error.message}`;
            el.pageInfo.textContent = '共 — 条';
            el.prevPageBtn.disabled = true;
            el.nextPageBtn.disabled = true;
        } finally {
            if (requestId === state.detailRequest) {
                setLoading(el.detailTableBody.closest('.kpi-table-wrap'), false);
            }
        }
    }

    function detailValueHtml(key, value) {
        if (value === null || value === undefined) {
            if (key === 'onTime' || key === 'timely24h') {
                return '<span class="kpi-null">无法计算</span>';
            }
            return '<span class="kpi-null">—</span>';
        }
        if (key === 'onTime' || key === 'timely24h') {
            if (value === true || value === 1 || value === '1' || value === 'true') return '是';
            if (value === false || value === 0 || value === '0' || value === 'false') return '否';
        }
        if (typeof value === 'boolean') return value ? '是' : '否';
        if (key === 'id') return e(String(value));
        if (NUMERIC_DETAIL_KEYS.has(key) || typeof value === 'number') {
            const maximum = key === 'lateElapsedDays' || key === 'reportDelayHours' ? 4 : 2;
            return formatNumber(value, maximum);
        }
        if (/_at$/.test(key) || /At$/.test(key)) {
            return `<span class="nowrap">${e(Aps.fmtDateTime(value))}</span>`;
        }
        return e(String(value));
    }

    function renderDetails(data) {
        const columns = Array.isArray(data.columns) ? data.columns : [];
        const rows = Array.isArray(data.items) ? data.items : [];
        const total = number(data.total) || 0;
        const pages = number(data.pages) || 0;
        const page = number(data.page) || state.detailPage;
        el.detailBasis.textContent = `${data.typeLabel || data.type || state.detailType} · 日期口径：${data.dateBasis || '后端未返回'}`;
        el.detailMeta.textContent = `当前筛选共 ${formatNumber(total, 0)} 条；本页返回 ${rows.length} 条。明细列名与顺序直接使用 details.columns。`;
        el.detailTableHead.innerHTML = `<tr>${columns.map(column => {
            const numeric = NUMERIC_DETAIL_KEYS.has(column.key) || column.key === 'id';
            return `<th class="${numeric ? 'num' : ''}">${e(column.label)}</th>`;
        }).join('')}</tr>`;
        if (!columns.length) {
            el.detailTableBody.innerHTML = '<tr><td class="empty">后端未返回明细列定义。</td></tr>';
        } else if (!rows.length) {
            el.detailTableBody.innerHTML = `<tr><td colspan="${columns.length}" class="empty">当前筛选和明细类型没有记录。空结果不代表业务数量为 0，请核对日期口径与筛选条件。</td></tr>`;
        } else {
            el.detailTableBody.innerHTML = rows.map(row => `<tr>${columns.map(column => {
                const raw = row[column.key];
                const numeric = NUMERIC_DETAIL_KEYS.has(column.key) || column.key === 'id';
                const isDate = /At$/.test(column.key);
                const title = typeof raw === 'string' && raw.length > 32 ? ` title="${e(raw)}"` : '';
                return `<td class="${numeric ? 'num ' : ''}${isDate ? 'nowrap' : ''}"${title}>${detailValueHtml(column.key, raw)}</td>`;
            }).join('')}</tr>`).join('');
        }
        el.pageInfo.textContent = total === 0
            ? '共 0 条 · 无分页'
            : `第 ${page} / ${pages} 页 · 每页 ${formatNumber(data.size, 0)} 条 · 共 ${formatNumber(total, 0)} 条`;
        el.prevPageBtn.disabled = page <= 1 || total === 0;
        el.nextPageBtn.disabled = total === 0 || page >= pages;
        state.detailPage = page;
        state.detailSize = number(data.size) || state.detailSize;
    }

    async function exportCsv() {
        if (!Aps.hasPermission('kpi:export')) {
            Aps.toast('当前账号没有 kpi:export 权限', 'warn');
            return;
        }
        const button = el.exportBtn;
        Aps.setBusy(button, true, '导出中…');
        try {
            const query = baseQuery();
            query.set('type', state.detailType);
            // /api/kpi/export 是 GET，使用同源会话 Cookie；GET 不需要 CSRF 请求头。
            // Aps.api 会按 JSON 解析响应体，因此 CSV 二进制下载在这里使用 fetch + Blob。
            const response = await fetch(`/api/kpi/export?${query}`, {
                method: 'GET',
                credentials: 'same-origin'
            });
            if (response.status === 401) {
                const next = encodeURIComponent(window.location.pathname + window.location.search);
                window.location.assign(`/login.html?next=${next}`);
                return;
            }
            if (!response.ok) {
                let message = `导出失败（HTTP ${response.status}）`;
                try {
                    const body = await response.json();
                    message = body.message || message;
                } catch (ignored) {
                    // 非 JSON 错误响应保留 HTTP 状态提示。
                }
                throw new Error(message);
            }
            const blob = await response.blob();
            const disposition = response.headers.get('Content-Disposition') || '';
            const match = disposition.match(/filename="?([^";]+)"?/i);
            const filename = (match ? match[1] : `kpi-${state.detailType}.csv`)
                .split(/[\\/]/).pop();
            const url = URL.createObjectURL(blob);
            const link = document.createElement('a');
            link.href = url;
            link.download = filename;
            document.body.appendChild(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
            Aps.toast('后端 CSV 已生成，下载已开始', 'success');
        } catch (error) {
            Aps.toast(error.message, 'error');
        } finally {
            Aps.setBusy(button, false);
        }
    }
})();
