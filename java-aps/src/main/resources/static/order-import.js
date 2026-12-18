'use strict';

document.addEventListener('DOMContentLoaded', () => {
    const button = document.getElementById('importExcelBtn');
    const fileInput = document.getElementById('importExcelFile');
    if (!button || !fileInput) return;

    button.addEventListener('click', () => fileInput.click());
    fileInput.addEventListener('change', async () => {
        const file = fileInput.files?.[0];
        if (!file) return;

        const form = new FormData();
        form.append('file', file);
        const original = button.textContent;
        button.disabled = true;
        button.textContent = '导入中…';
        try {
            const result = await Aps.api('/api/orders/import', {method: 'POST', body: form});
            if (result.success > 0) {
                document.getElementById('refreshBtn')?.click();
            }
            if (result.failed > 0) {
                const rows = (result.errors || []).map(error =>
                    `<tr><td>第 ${error.row} 行</td><td>${Aps.esc(error.message)}</td></tr>`
                ).join('');
                const body = `
                    <div class="form-hint">共读取 ${result.total} 行：成功 ${result.success} 行，失败 ${result.failed} 行。成功订单已写入，失败行未创建。</div>
                    <div class="table-wrap"><table class="data-table">
                        <thead><tr><th>位置</th><th>失败原因</th></tr></thead>
                        <tbody>${rows}</tbody>
                    </table></div>`;
                const modal = Aps.openModal('Excel 导入结果', body,
                    '<button class="btn primary" type="button" data-modal-close>知道了</button>');
                modal.querySelectorAll('[data-modal-close]').forEach(close =>
                    close.addEventListener('click', Aps.closeModal));
            } else {
                Aps.toast(`Excel 导入完成：成功 ${result.success} 张订单`, 'success');
            }
        } catch (error) {
            Aps.toast(error.message || 'Excel 导入失败', 'warn');
        } finally {
            button.disabled = false;
            button.textContent = original;
            fileInput.value = '';
        }
    });
});
