(() => {
    'use strict';

    const TYPE_LABELS = {
        IQC: '来料 IQC', FIRST_ARTICLE: '首件', SELF: '自检', FINAL: '终检',
        OUTSOURCING_RETURN: '外协回厂复检'
    };
    const RESULT_STYLES = {
        PASS: ['PASS', 'green'], FAIL: ['FAIL', 'red'], PENDING: ['PENDING', 'amber'],
        CONDITIONAL_PASS: ['有条件通过', 'blue']
    };
    const DISPOSITION_LABELS = {
        RELEASE: '最终放行', CONCESSION: '让步接收', SCRAP: '报废', REWORK: '返工', HOLD: '暂缓'
    };
    const state = {user: null, orders: [], people: [], contexts: new Map(), inspections: [], inspectionPage: 1};
    const el = {};

    document.addEventListener('DOMContentLoaded', init);

    async function init() {
        ['refreshBtn', 'newInspectionBtn', 'filterOrder', 'filterLot', 'filterOperation',
            'filterType', 'filterResult', 'filterProductionNo', 'searchBtn', 'resetFilterBtn',
            'inspectionRows', 'resultSummary', 'inspectionPager']
            .forEach(id => el[id] = document.getElementById(id));
        el.refreshBtn.addEventListener('click', refresh);
        el.searchBtn.addEventListener('click', () => loadInspections(1));
        el.resetFilterBtn.addEventListener('click', resetFilters);
        el.filterOrder.addEventListener('change', () => loadFilterContext());
        el.filterProductionNo.addEventListener('keydown', event => {
            if (event.key === 'Enter') loadInspections();
        });
        el.newInspectionBtn.addEventListener('click', () => openCreateInspection());
        el.inspectionRows.addEventListener('click', handleRowClick);

        state.user = await Aps.whenUserReady();
        if (!state.user) return;
        await loadOrders();
        await loadPeople();
        const params = new URLSearchParams(window.location.search);
        const orderId = Number(params.get('orderId'));
        if (orderId > 0 && state.orders.some(order => order.id === orderId)) {
            el.filterOrder.value = String(orderId);
            await loadFilterContext();
            const lotId = Number(params.get('lotId'));
            const operationId = Number(params.get('operationId'));
            if (lotId > 0) el.filterLot.value = String(lotId);
            if (operationId > 0) el.filterOperation.value = String(operationId);
        }
        if (params.get('productionNo')) el.filterProductionNo.value = params.get('productionNo');
        if (params.get('type')) el.filterType.value = params.get('type');
        await loadInspections();
    }

    async function refresh() {
        await loadOrders();
        await loadFilterContext();
        await Promise.all([loadPeople(), loadInspections()]);
    }

    async function loadOrders() {
        try {
            state.orders = await Aps.api('/api/quality/orders?limit=500');
            const selected = el.filterOrder.value;
            el.filterOrder.innerHTML = '<option value="">全部可访问订单</option>'
                + state.orders.map(order => `<option value="${order.id}">${Aps.esc(order.productionNo)} · ${Aps.esc(order.productName)}</option>`).join('');
            if (selected && state.orders.some(order => String(order.id) === selected)) {
                el.filterOrder.value = selected;
            }
        } catch (error) {
            Aps.toast(`订单读取失败：${error.message}`, 'error');
        }
    }

    async function loadPeople() {
        try {
            state.people = await Aps.api('/api/quality/people?limit=500');
        } catch (error) {
            state.people = [];
        }
    }

    async function contextFor(orderId) {
        if (!orderId) return null;
        if (!state.contexts.has(orderId)) {
            state.contexts.set(orderId, await Aps.api(`/api/quality/orders/${orderId}/context`));
        }
        return state.contexts.get(orderId);
    }

    async function loadFilterContext() {
        const orderId = Number(el.filterOrder.value);
        el.filterLot.innerHTML = '<option value="">全部批次</option>';
        el.filterOperation.innerHTML = '<option value="">全部工序</option>';
        el.filterLot.disabled = true;
        el.filterOperation.disabled = true;
        if (!orderId) return;
        try {
            const context = await contextFor(orderId);
            el.filterLot.innerHTML = '<option value="">全部批次</option>' + lotOptions(context.lots);
            el.filterOperation.innerHTML = '<option value="">全部工序</option>' + operationOptions(context.operations);
            el.filterLot.disabled = false;
            el.filterOperation.disabled = false;
        } catch (error) {
            Aps.toast(`订单归属信息读取失败：${error.message}`, 'error');
        }
    }

    async function loadInspections(page = state.inspectionPage) {
        state.inspectionPage = page;
        const query = new URLSearchParams({page: String(page), size: '20'});
        addQuery(query, 'orderId', el.filterOrder.value);
        addQuery(query, 'lotId', el.filterLot.value);
        addQuery(query, 'orderOperationId', el.filterOperation.value);
        addQuery(query, 'inspectionType', el.filterType.value);
        addQuery(query, 'result', el.filterResult.value);
        addQuery(query, 'productionNo', el.filterProductionNo.value.trim());
        el.inspectionRows.innerHTML = '<tr><td colspan="9" class="empty">正在读取…</td></tr>';
        try {
            const result = await Aps.api(`/api/quality/inspections?${query}`);
            state.inspections = result.items;
            state.inspectionPages = result;
            Aps.renderPager(el.inspectionPager, result, target => loadInspections(target));
            renderInspections();
        } catch (error) {
            state.inspections = [];
            Aps.renderPager(el.inspectionPager, null, () => {});
            el.inspectionRows.innerHTML = `<tr><td colspan="9" class="empty">${Aps.esc(error.message)}</td></tr>`;
        }
    }

    function renderInspections() {
        el.resultSummary.textContent = `共 ${state.inspectionPages?.total ?? state.inspections.length} 条记录，当前第 ${state.inspectionPages?.page ?? 1} 页；列表按检验时间和记录 ID 倒序。`;
        if (!state.inspections.length) {
            el.inspectionRows.innerHTML = '<tr><td colspan="9" class="empty">没有符合条件的检验记录</td></tr>';
            return;
        }
        el.inspectionRows.innerHTML = state.inspections.map(inspection => {
            const result = RESULT_STYLES[inspection.result] || [inspection.result || '—', 'gray'];
            const canDisposition = Aps.hasPermission('quality:disposition');
            const canRework = Aps.hasPermission('rework:manage') && inspection.disposition === 'REWORK';
            return `<tr>
                <td>${Aps.esc(Aps.fmtDateTime(inspection.inspectedAt))}<div class="quality-subline">#${inspection.id}</div></td>
                <td><strong>${Aps.esc(inspection.productionNo)}</strong><div class="quality-subline">${Aps.esc(inspection.lotNo || '订单级')} · ${Aps.esc(inspection.customerOrderNo || '')}</div></td>
                <td>${inspection.seqNo == null ? '—' : Aps.esc(inspection.seqNo)} ${Aps.esc(inspection.operationName || '')}</td>
                <td>${Aps.esc(TYPE_LABELS[inspection.inspectionType] || inspection.inspectionType)}<div style="margin-top:4px">${Aps.pill(result[0], result[1])}</div></td>
                <td>${Aps.esc(inspection.defectReason || '—')}<div class="quality-subline">图号：${Aps.esc(inspection.drawingNo || '—')}</div></td>
                <td>${inspection.disposition ? Aps.pill(DISPOSITION_LABELS[inspection.disposition] || inspection.disposition, inspection.disposition === 'SCRAP' ? 'red' : 'amber') : '<span class="muted">未处置</span>'}</td>
                <td>${Aps.esc(inspection.inspectorName || inspection.inspectorPersonCode || '—')}</td>
                <td>${inspection.attachmentCount || 0} 个</td>
                <td><div class="quality-actions">
                    <button class="btn small ghost" type="button" data-detail="${inspection.id}">详情/附件</button>
                    ${canDisposition ? `<button class="btn small" type="button" data-disposition="${inspection.id}">处置</button>` : ''}
                    ${canRework ? `<button class="btn small" type="button" data-rework="${inspection.id}">登记返工</button>` : ''}
                </div></td>
            </tr>`;
        }).join('');
    }

    async function handleRowClick(event) {
        const detail = event.target.closest('[data-detail]');
        const disposition = event.target.closest('[data-disposition]');
        const rework = event.target.closest('[data-rework]');
        if (detail) await openDetail(Number(detail.dataset.detail));
        if (disposition) openDisposition(Number(disposition.dataset.disposition));
        if (rework) {
            const inspection = state.inspections.find(item => item.id === Number(rework.dataset.rework));
            if (!inspection) return;
            const params = new URLSearchParams({action: 'rework'});
            if (inspection.orderId) params.set('orderId', inspection.orderId);
            if (inspection.lotId) params.set('lotId', inspection.lotId);
            if (inspection.orderOperationId) params.set('operationId', inspection.orderOperationId);
            params.set('inspectionId', inspection.id);
            window.location.assign(`/outsourcing.html?${params}`);
        }
    }

    async function openDetail(id) {
        try {
            const [inspection, attachments] = await Promise.all([
                Aps.api(`/api/quality/inspections/${id}`),
                Aps.api(`/api/quality/inspections/${id}/attachments`)
            ]);
            const canAttachment = Aps.hasPermission('quality:attachment');
            const measured = prettyMeasured(inspection);
            const content = Aps.openModal(`检验 #${inspection.id}`, `
                <dl class="quality-detail-grid">
                    <div><dt>生产编号</dt><dd>${Aps.esc(inspection.productionNo)}</dd></div>
                    <div><dt>批次 / 工序</dt><dd>${Aps.esc(inspection.lotNo || '订单级')} / ${Aps.esc(inspection.seqNo == null ? '—' : inspection.seqNo + ' ' + (inspection.operationName || ''))}</dd></div>
                    <div><dt>类型 / 结论</dt><dd>${Aps.esc(TYPE_LABELS[inspection.inspectionType] || inspection.inspectionType)} / ${Aps.esc(inspection.result)}</dd></div>
                    <div><dt>检验员 / 时间</dt><dd>${Aps.esc(inspection.inspectorName || inspection.inspectorPersonCode || '—')}<br>${Aps.fmtDateTime(inspection.inspectedAt)}</dd></div>
                    <div><dt>图号</dt><dd>${Aps.esc(inspection.drawingNo || '—')}</dd></div>
                    <div><dt>保留至</dt><dd>${Aps.fmtDateTime(inspection.retentionUntil)}</dd></div>
                    <div><dt>缺陷 / 报废原因</dt><dd>${Aps.esc(inspection.defectReason || '—')}</dd></div>
                    <div><dt>处置</dt><dd>${Aps.esc(inspection.disposition || '未处置')}</dd></div>
                    <div><dt>备注</dt><dd>${Aps.esc(inspection.note || '—')}</dd></div>
                </dl>
                <h3>实测值 JSON</h3>
                <pre class="quality-measured">${Aps.esc(measured)}</pre>
                <h3>附件证据（${attachments.length}）</h3>
                ${attachments.length ? `<div class="table-wrap"><table class="data-table"><thead><tr><th>文件名</th><th>类型 / 大小</th><th>SHA-256</th><th>保留至</th><th>操作</th></tr></thead><tbody>
                    ${attachments.map(file => `<tr>
                        <td class="quality-evidence-name">${Aps.esc(file.originalName)}</td>
                        <td>${Aps.esc(file.contentType)}<div class="quality-subline">${formatBytes(file.fileSize)}</div></td>
                        <td><code>${Aps.esc(file.sha256.slice(0, 16))}…</code></td>
                        <td>${Aps.fmtDateTime(file.retentionUntil)}</td>
                        <td>${canAttachment ? `<button class="btn small ghost" type="button" data-download="${file.id}">下载</button>` : '<span class="muted">仅元数据</span>'}</td>
                    </tr>`).join('')}
                </tbody></table></div>` : '<div class="muted">暂无附件。</div>'}
                ${canAttachment ? `<div class="quality-upload">
                    <label class="form-field"><span>选择附件（PDF/图片/TXT/CSV/JSON，最大 10MB）</span><input class="input" id="attachmentFile" type="file" accept=".pdf,.jpg,.jpeg,.png,.webp,.txt,.csv,.json"></label>
                    <label class="form-field"><span>保留至（可选，不得短于系统最低年限）</span><input class="input" id="attachmentRetention" type="datetime-local"></label>
                    <button class="btn primary" id="uploadAttachmentBtn" type="button">上传附件</button>
                </div>` : '<div class="quality-warning">当前账号可查看附件元数据，但下载和上传需要 quality:attachment。</div>'}
                <div class="form-error" data-form-error hidden></div>`, `
                    ${Aps.hasPermission('quality:disposition') ? '<button class="btn" id="detailDispositionBtn" type="button">登记/更新处置</button>' : ''}
                    <button class="btn primary" type="button" data-modal-close>关闭</button>`);
            content.querySelectorAll('[data-download]').forEach(button => {
                button.addEventListener('click', () => downloadAttachment(Number(button.dataset.download)));
            });
            const upload = content.querySelector('#uploadAttachmentBtn');
            if (upload) upload.addEventListener('click', () => uploadAttachment(id, content));
            const dispositionButton = content.querySelector('#detailDispositionBtn');
            if (dispositionButton) {
                dispositionButton.addEventListener('click', () => openDisposition(id, inspection));
            }
        } catch (error) {
            Aps.toast(error.message, 'error');
        }
    }

    async function uploadAttachment(inspectionId, content) {
        const fileInput = content.querySelector('#attachmentFile');
        const retention = content.querySelector('#attachmentRetention').value;
        if (!fileInput.files || !fileInput.files[0]) {
            Aps.showFormError(content, new Error('请先选择非空附件'));
            return;
        }
        const data = new FormData();
        data.append('file', fileInput.files[0]);
        if (retention) data.append('retentionUntil', retention);
        const button = content.querySelector('#uploadAttachmentBtn');
        Aps.setBusy(button, true, '上传中…');
        try {
            await Aps.api(`/api/quality/inspections/${inspectionId}/attachments`, {method: 'POST', body: data});
            Aps.toast('附件已上传并计算 SHA-256', 'success');
            await loadInspections();
            await openDetail(inspectionId);
        } catch (error) {
            Aps.showFormError(content, error);
        } finally {
            Aps.setBusy(button, false);
        }
    }

    async function downloadAttachment(id) {
        try {
            const response = await fetch(`/api/quality/attachments/${id}/download`, {credentials: 'same-origin'});
            if (!response.ok) {
                let message = `下载失败（HTTP ${response.status}）`;
                try {
                    const body = await response.json();
                    message = body.message || message;
                } catch (ignored) {
                    // Keep the HTTP fallback message for non-JSON errors.
                }
                throw new Error(message);
            }
            const disposition = response.headers.get('Content-Disposition') || '';
            const match = disposition.match(/filename\*=UTF-8''([^;]+)/i);
            const filename = match ? decodeURIComponent(match[1]) : `quality-attachment-${id}`;
            const blob = await response.blob();
            const url = URL.createObjectURL(blob);
            const link = document.createElement('a');
            link.href = url;
            link.download = filename;
            document.body.appendChild(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
        } catch (error) {
            Aps.toast(error.message, 'error');
        }
    }

    function openDisposition(id, knownInspection) {
        const inspection = knownInspection || state.inspections.find(item => item.id === id);
        if (!inspection) {
            openDetail(id).then(() => {
                const current = state.inspections.find(item => item.id === id);
                if (current) openDisposition(id, current);
            });
            return;
        }
        const current = inspection.disposition || '';
        const content = Aps.openModal(`质量处置 · 检验 #${id}`, `
            <form id="dispositionForm">
                <div class="form-grid">
                    <label class="form-field full"><span>处置结论</span><select class="select" name="disposition" required>
                        ${Object.entries(DISPOSITION_LABELS).map(([value, label]) => `<option value="${value}" ${value === current ? 'selected' : ''}>${Aps.esc(label)}（${value}）</option>`).join('')}
                        ${current && !DISPOSITION_LABELS[current] ? `<option value="${Aps.esc(current)}" selected>${Aps.esc(current)}</option>` : ''}
                    </select></label>
                    <label class="form-field full"><span>处置说明（写入审计摘要，不写入附件或实测值）</span><textarea class="input" name="note" rows="3" maxlength="512" placeholder="说明最终放行、让步、报废或返工依据"></textarea></label>
                </div>
                ${current ? `<div class="quality-warning">已有处置 <strong>${Aps.esc(current)}</strong>。本次提交会携带原值进行并发校验，所有变更均写审计，不会静默覆盖。</div>` : ''}
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="dispositionForm">确认处置</button>`);
        const form = content.querySelector('#dispositionForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '提交中…');
            const values = new FormData(form);
            try {
                await Aps.api(`/api/quality/inspections/${id}/disposition`, {
                    method: 'POST',
                    body: JSON.stringify({
                        disposition: values.get('disposition'),
                        note: values.get('note'),
                        expectedDisposition: inspection.disposition || null
                    })
                });
                Aps.closeModal();
                Aps.toast('质量处置已记录并写审计', 'success');
                await loadInspections();
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    async function openCreateInspection() {
        if (!state.orders.length) {
            Aps.toast('当前没有可访问订单，或订单尚未读取', 'error');
            return;
        }
        const defaultOrderId = Number(el.filterOrder.value) || state.orders[0].id;
        const content = Aps.openModal('登记质量检验', `
            <form id="inspectionForm">
                <div class="form-grid">
                    <label class="form-field"><span>订单 *</span><select class="select" name="orderId" id="createOrder" required>${orderOptions(state.orders, defaultOrderId)}</select></label>
                    <label class="form-field"><span>生产批次（首件/自检/回厂复检必选）</span><select class="select" name="lotId" id="createLot"><option value="">请选择批次</option></select></label>
                    <label class="form-field"><span>订单工序（首件/自检/回厂复检必选）</span><select class="select" name="orderOperationId" id="createOperation"><option value="">请选择工序</option></select></label>
                    <label class="form-field"><span>检验类型 *</span><select class="select" name="inspectionType" id="createType" required>
                        ${Object.entries(TYPE_LABELS).map(([value, label]) => `<option value="${value}" ${value === el.filterType.value ? 'selected' : ''}>${Aps.esc(label)}</option>`).join('')}
                    </select></label>
                    <label class="form-field"><span>检验结论 *</span><select class="select" name="result" required>
                        <option value="PASS">PASS / 合格</option><option value="FAIL">FAIL / 不合格</option><option value="PENDING">PENDING / 待判定</option><option value="CONDITIONAL_PASS">CONDITIONAL_PASS / 有条件通过</option>
                    </select></label>
                    <label class="form-field"><span>检验时间</span><input class="input" type="datetime-local" name="inspectedAt" value="${Aps.toDateTimeInput()}"></label>
                    <label class="form-field"><span>检验人员</span><select class="select" name="inspectorPersonCode"><option value="">不指定</option>
                        ${state.people.map(person => `<option value="${Aps.esc(person.code)}">${Aps.esc(person.name)}（${Aps.esc(person.code)}）</option>`).join('')}
                    </select></label>
                    <label class="form-field"><span>生产编号/图号关联</span><input class="input" name="drawingNo" maxlength="128" placeholder="图号或图纸版本（不要填写涉密图纸内容）"></label>
                    <label class="form-field"><span>缺陷 / 报废原因</span><input class="input" name="defectReason" maxlength="256"></label>
                    <label class="form-field full" id="outsourcingField" hidden><span>外协单 ID（回厂复检必须为已返厂外协单）</span><input class="input" name="outsourcingOrderId" type="number" min="1"></label>
                    <label class="form-field full"><span>实测值 JSON（对象或数组，最大 32768 字符）</span><textarea class="input" name="measuredValues" rows="5" placeholder='{"dimension":"10.02","unit":"mm","result":"OK"}'></textarea></label>
                    <label class="form-field full"><span>备注</span><textarea class="input" name="note" rows="2" maxlength="512"></textarea></label>
                    <label class="form-field"><span>保留至（可选）</span><input class="input" name="retentionUntil" type="datetime-local"></label>
                    ${Aps.hasPermission('quality:disposition') ? `<label class="form-field"><span>最终处置（需要独立处置权限）</span><select class="select" name="disposition"><option value="">暂不处置</option>
                        ${Object.entries(DISPOSITION_LABELS).map(([value, label]) => `<option value="${value}">${Aps.esc(label)}</option>`).join('')}
                    </select></label>` : ''}
                </div>
                <div class="form-error" data-form-error hidden></div>
            </form>`, `
                <button class="btn" type="button" data-modal-close>取消</button>
                <button class="btn primary" type="submit" form="inspectionForm">保存检验记录</button>`);

        const orderSelect = content.querySelector('#createOrder');
        const typeSelect = content.querySelector('#createType');
        orderSelect.addEventListener('change', () => fillCreateContext(content));
        typeSelect.addEventListener('change', () => toggleOutsourcingField(content));
        await fillCreateContext(content);
        toggleOutsourcingField(content);

        const form = content.querySelector('#inspectionForm');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            Aps.clearFormErrors(content);
            const values = new FormData(form);
            let measuredValues = null;
            const measuredText = String(values.get('measuredValues') || '').trim();
            if (measuredText) {
                try {
                    measuredValues = JSON.parse(measuredText);
                    if (!measuredValues || typeof measuredValues !== 'object') {
                        throw new Error('实测值 JSON 顶层必须是对象或数组');
                    }
                } catch (error) {
                    Aps.showFormError(content, new Error(`实测值 JSON 无效：${error.message}`));
                    return;
                }
            }
            const type = values.get('inspectionType');
            const payload = {
                orderId: numberValue(values.get('orderId')),
                lotId: numberValue(values.get('lotId')),
                orderOperationId: numberValue(values.get('orderOperationId')),
                inspectionType: type,
                result: values.get('result'),
                measuredValues,
                defectReason: values.get('defectReason') || null,
                disposition: values.get('disposition') || null,
                inspectorPersonCode: values.get('inspectorPersonCode') || null,
                inspectedAt: values.get('inspectedAt') || null,
                note: values.get('note') || null,
                retentionUntil: values.get('retentionUntil') || null,
                outsourcingOrderId: type === 'OUTSOURCING_RETURN'
                    ? numberValue(values.get('outsourcingOrderId')) : null,
                drawingNo: values.get('drawingNo') || null
            };
            const button = content.querySelector('[type="submit"]');
            Aps.setBusy(button, true, '保存中…');
            try {
                const created = await Aps.api('/api/quality/inspections', {
                    method: 'POST', body: JSON.stringify(payload)
                });
                Aps.closeModal();
                Aps.toast('检验记录已保存', 'success');
                await loadInspections();
                await openDetail(created.id);
            } catch (error) {
                Aps.showFormError(content, error);
            } finally {
                Aps.setBusy(button, false);
            }
        });
    }

    async function fillCreateContext(content) {
        const orderId = Number(content.querySelector('#createOrder').value);
        const lotSelect = content.querySelector('#createLot');
        const operationSelect = content.querySelector('#createOperation');
        lotSelect.innerHTML = '<option value="">请选择批次</option>';
        operationSelect.innerHTML = '<option value="">请选择工序</option>';
        if (!orderId) return;
        try {
            const context = await contextFor(orderId);
            lotSelect.innerHTML += lotOptions(context.lots);
            operationSelect.innerHTML += operationOptions(context.operations, true);
        } catch (error) {
            Aps.showFormError(content, error);
        }
    }

    function toggleOutsourcingField(content) {
        const visible = content.querySelector('#createType').value === 'OUTSOURCING_RETURN';
        const field = content.querySelector('#outsourcingField');
        field.hidden = !visible;
        const input = field.querySelector('input');
        input.required = visible;
        if (!visible) input.value = '';
    }

    function resetFilters() {
        el.filterOrder.value = '';
        el.filterLot.innerHTML = '<option value="">全部批次</option>';
        el.filterOperation.innerHTML = '<option value="">全部工序</option>';
        el.filterLot.disabled = true;
        el.filterOperation.disabled = true;
        el.filterType.value = '';
        el.filterResult.value = '';
        el.filterProductionNo.value = '';
        loadInspections(1);
    }

    function addQuery(query, key, value) {
        if (value !== null && value !== undefined && String(value).trim()) query.set(key, String(value).trim());
    }

    function numberValue(value) {
        return value === null || value === undefined || String(value).trim() === ''
            ? null : Number(value);
    }

    function orderOptions(orders, selected) {
        return orders.map(order => `<option value="${order.id}" ${order.id === selected ? 'selected' : ''}>${Aps.esc(order.productionNo)} · ${Aps.esc(order.productName)}</option>`).join('');
    }

    function lotOptions(lots) {
        return lots.map(lot => `<option value="${lot.id}">${Aps.esc(lot.lotNo)}（${lot.qty} 件）</option>`).join('');
    }

    function operationOptions(operations, showGate = false) {
        return operations.map(operation => `<option value="${operation.id}">${operation.seqNo} ${Aps.esc(operation.operationName)}${showGate && operation.firstArticleRequired ? ' · 首件门' : ''}</option>`).join('');
    }

    function prettyMeasured(inspection) {
        try {
            if (inspection.measuredValues) return JSON.stringify(inspection.measuredValues, null, 2);
            if (inspection.measuredValuesJson) {
                return JSON.stringify(JSON.parse(inspection.measuredValuesJson), null, 2);
            }
        } catch (error) {
            return inspection.measuredValuesJson || String(inspection.measuredValues);
        }
        return '未填写实测值';
    }

    function formatBytes(bytes) {
        const value = Number(bytes) || 0;
        if (value < 1024) return `${value} B`;
        if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`;
        return `${(value / 1024 / 1024).toFixed(2)} MB`;
    }
})();
