(function () {
    'use strict';
    var $ = function (id) { return document.getElementById(id); };
    var esc = LiUI.esc;
    var toast = LiUI.toast;

    var state = {
        drugs: [],
        selected: new Map(),
        busy: false,
        keyword: '',
        importFile: null,
        stockIn: {drug: null, key: null, lastSignature: null, uncertain: false},
        records: {page: 1, size: 10, total: 0}
    };

    function hasWarning(drug) {
        return drug && drug.stockWarning !== null && drug.stockWarning !== undefined
            && drug.stockQuantity !== null && drug.stockQuantity !== undefined;
    }

    function isLowStock(drug) {
        if (!hasWarning(drug)) return false;
        var stock = Number(drug.stockQuantity);
        var warning = Number(drug.stockWarning);
        return Number.isFinite(stock) && Number.isFinite(warning) && stock <= warning;
    }

    function renderCounts() {
        var count = state.selected.size;
        $('selectedCount').textContent = '已选择 ' + count + ' 种';
        $('stockCheckBtn').disabled = state.busy || count === 0;
        $('interactionCheckBtn').disabled = state.busy || count === 0;
        $('clearSelectionBtn').disabled = state.busy || count === 0;
        $('stockInRecordsBtn').disabled = state.busy;
        $('importDrugsBtn').disabled = state.busy;
        $('importSubmitBtn').disabled = state.busy || !state.importFile;
        $('stockInSubmitBtn').disabled = state.busy || !state.stockIn.drug;
        $('stockInRecordsRefresh').disabled = state.busy;
        updateStockInRecordPager();
        var all = state.drugs.length > 0 && state.drugs.every(function (d) { return state.selected.has(String(d.drugId)); });
        var some = state.drugs.some(function (d) { return state.selected.has(String(d.drugId)); });
        $('selectAll').checked = all;
        $('selectAll').indeterminate = some && !all;
        $('selectAll').disabled = state.busy || state.drugs.length === 0;
    }

    function renderDrugs() {
        if (!state.drugs.length) {
            $('drugBody').innerHTML = '<tr><td colspan="7" class="li-empty">没有找到符合条件的药品。</td></tr>';
            $('drugCount').textContent = state.keyword ? '没有匹配“' + state.keyword + '”的药品' : '药品目录为空';
            $('lowStockSummary').hidden = true;
            renderCounts();
            return;
        }
        var lowCount = state.drugs.filter(isLowStock).length;
        $('drugCount').textContent = '共 ' + state.drugs.length + ' 种在售药品'
            + (state.keyword ? '（关键词：' + state.keyword + '）' : '');
        $('lowStockSummary').hidden = lowCount === 0;
        $('lowStockSummary').textContent = lowCount
            ? '低库存提示：当前列表有 ' + lowCount + ' 种药品的库存已达到或低于预警阈值，请及时补货。' : '';
        $('drugBody').innerHTML = state.drugs.map(function (drug) {
            var id = String(drug.drugId);
            var checked = state.selected.has(id);
            var warning = hasWarning(drug);
            var low = isLowStock(drug);
            return '<tr>'
                + '<td class="is-center"><input class="li-checkbox" type="checkbox" data-drug-id="' + esc(id) + '"'
                + (checked ? ' checked' : '') + ' aria-label="选择 ' + esc(drug.drugName) + '"></td>'
                + '<td><div class="li-cell-main">' + esc(drug.drugName) + '</div>'
                + '<div class="li-cell-sub">' + esc(drug.drugFormat || '') + '</div></td>'
                + '<td class="is-mono">' + esc(drug.drugCode || id) + '</td>'
                + '<td>' + esc(drug.substituteGroup || '—') + '</td>'
                + '<td class="is-right">' + LiUI.money(drug.drugPrice) + '</td>'
                + '<td class="is-right"><div class="li-stock-value">' + esc(LiUI.quantity(drug.stockQuantity)) + '</div>'
                + (warning ? '<div class="li-stock-threshold">预警阈值 ' + esc(LiUI.quantity(drug.stockWarning)) + '</div>' : '')
                + (low ? '<div class="li-stock-cell-tag"><span class="li-tag li-tag--warning">需补货</span></div>' : '')
                + '</td>'
                + '<td class="is-center li-row-actions"><button type="button" class="li-row-action" data-stock-in-id="'
                + esc(id) + '">补货</button><button type="button" class="li-row-action" data-detail-id="'
                + esc(id) + '">详情</button></td>'
                + '</tr>';
        }).join('');
        renderCounts();
    }

    async function loadDrugs(keyword, showMessage) {
        if (state.busy) return;
        state.busy = true;
        renderCounts();
        $('drugError').hidden = true;
        $('lowStockSummary').hidden = true;
        $('drugCount').textContent = '正在读取药品目录…';
        try {
            state.keyword = keyword || '';
            var url = '/api/li/v1/pharmacy-drugs' + (state.keyword ? '?keyword=' + encodeURIComponent(state.keyword) : '');
            var result = await LiUI.request(url);
            state.drugs = result.data.items || [];
            var visible = new Set(state.drugs.map(function (d) { return String(d.drugId); }));
            Array.from(state.selected.keys()).forEach(function (id) { if (!visible.has(id)) state.selected.delete(id); });
            renderDrugs();
            if (showMessage) toast('药品目录已更新');
        } catch (error) {
            $('drugError').hidden = false;
            $('drugError').textContent = LiUI.messageOf(error);
            $('drugBody').innerHTML = '<tr><td colspan="7" class="li-empty">药品目录读取失败，请稍后重试。</td></tr>';
            $('drugCount').textContent = '读取失败';
            $('lowStockSummary').hidden = true;
            renderCounts();
        } finally {
            state.busy = false;
            renderCounts();
        }
    }

    function showResult(title, desc, html) {
        $('resultTitle').textContent = title;
        $('resultDesc').textContent = desc;
        $('resultBody').innerHTML = html;
        $('resultCard').hidden = false;
        $('resultCard').scrollIntoView({behavior: 'smooth', block: 'nearest'});
    }

    function openStockDialog() {
        if (!state.selected.size) {
            toast('请先勾选至少一种药品', 'error');
            return;
        }
        var rows = state.drugs.filter(function (d) { return state.selected.has(String(d.drugId)); }).map(function (d) {
            var id = String(d.drugId);
            return '<div class="li-stock-item"><div><div class="li-cell-main">' + esc(d.drugName) + '</div>'
                + '<div class="li-cell-sub">规格 ' + esc(d.drugFormat || '—') + ' · 当前库存 ' + esc(LiUI.quantity(d.stockQuantity)) + '</div></div>'
                + '<div class="li-field li-stock-qty"><label for="qty-' + esc(id) + '">校验数量</label>'
                + '<input class="li-input" id="qty-' + esc(id) + '" data-stock-id="' + esc(id) + '" type="number" min="0.001" step="0.001" inputmode="decimal" value="1"></div></div>';
        }).join('');
        $('stockItems').innerHTML = rows;
        $('stockError').textContent = '';
        $('stockDialog').showModal();
    }

    async function submitStock(event) {
        event.preventDefault();
        var items = [];
        var invalid = null;
        document.querySelectorAll('[data-stock-id]').forEach(function (input) {
            var value = Number(input.value);
            if (!input.value || !Number.isFinite(value) || value <= 0) {
                if (!invalid) invalid = input;
                return;
            }
            items.push({drugId: input.getAttribute('data-stock-id'), drugNumber: value});
        });
        if (invalid) {
            $('stockError').textContent = '校验数量必须是大于 0 的数字';
            invalid.focus();
            return;
        }
        if (state.busy) return;
        state.busy = true;
        $('stockSubmitBtn').disabled = true;
        $('stockError').textContent = '';
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/stock-check', {method: 'POST', body: {items: items}});
            $('stockDialog').close();
            var data = result.data;
            if (data.enough) {
                showResult('库存校验结果', '仅比较库存，未锁定、未扣减库存。',
                    '<div class="li-alert li-alert--success"><strong>库存充足</strong><div>已选药品的合计需求均可满足。</div></div>');
            } else {
                var rows = (data.shortageItems || []).map(function (item) {
                    return '<tr><td class="is-mono">' + esc(item.drugId) + '</td><td>' + esc(item.drugName) + '</td>'
                        + '<td class="is-right">' + esc(LiUI.quantity(item.drugNumber)) + '</td>'
                        + '<td class="is-right">' + esc(LiUI.quantity(item.stockQuantity)) + '</td></tr>';
                }).join('');
                showResult('库存校验结果', '仅比较库存，未锁定、未扣减库存。',
                    '<div class="li-alert li-alert--warning"><strong>库存不足</strong><div>共 ' + (data.shortageItems || []).length + ' 种药品无法满足需求。</div></div>'
                    + '<div class="li-table-wrap li-result-table"><table class="li-table"><thead><tr><th>药品 ID</th><th>药品名称</th><th class="is-right">需要数量</th><th class="is-right">当前库存</th></tr></thead><tbody>'
                    + rows + '</tbody></table></div>');
            }
        } catch (error) {
            $('stockError').textContent = LiUI.messageOf(error);
        } finally {
            state.busy = false;
            $('stockSubmitBtn').disabled = false;
            renderCounts();
        }
    }

    async function checkInteractions() {
        if (!state.selected.size) {
            toast('请先勾选至少一种药品', 'error');
            return;
        }
        if (state.busy) return;
        state.busy = true;
        renderCounts();
        try {
            var ids = Array.from(state.selected.keys());
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/interaction-check', {method: 'POST', body: {drugIds: ids}});
            var data = result.data;
            var parts = [];
            if (data.unchecked) {
                var pairs = (data.uncheckedPairs || []).map(function (p) {
                    return '<tr><td class="is-mono">' + esc(p.drugIdA) + '</td><td class="is-mono">' + esc(p.drugIdB) + '</td></tr>';
                }).join('');
                parts.push('<div class="li-alert li-alert--warning"><strong>知识未完全覆盖</strong>'
                    + '<div>有 ' + (data.uncheckedPairs || []).length + ' 个药对在当前知识库中没有记录，不能据此得出“无相互作用”的结论。</div></div>'
                    + '<div class="li-table-wrap li-result-table"><table class="li-table"><thead><tr><th>药对药品 ID A</th><th>药对药品 ID B</th></tr></thead><tbody>'
                    + pairs + '</tbody></table></div>');
            } else if ((data.interactions || []).length === 0) {
                parts.push('<div class="li-alert li-alert--success"><strong>全部药对均已覆盖</strong><div>未发现当前知识库中已记录的相互作用。</div></div>');
            }
            if ((data.interactions || []).length) {
                var hits = data.interactions.map(function (hit) {
                    return '<tr><td>' + esc(hit.drugNameA) + ' <span class="li-muted">(' + esc(hit.drugIdA) + ')</span></td>'
                        + '<td>' + esc(hit.drugNameB) + ' <span class="li-muted">(' + esc(hit.drugIdB) + ')</span></td>'
                        + '<td><span class="li-tag li-tag--warning">' + esc(hit.severity || '—') + '</span></td>'
                        + '<td>' + esc(hit.description || '—') + '</td></tr>';
                }).join('');
                parts.push('<div class="li-card-section"><h4 class="li-section-title">已记录的相互作用（' + data.interactions.length + ' 条）</h4>'
                    + '<div class="li-table-wrap"><table class="li-table"><thead><tr><th>药品 A</th><th>药品 B</th><th>严重程度</th><th>说明</th></tr></thead><tbody>'
                    + hits + '</tbody></table></div></div>');
            }
            showResult('相互作用校验结果', '已选 ' + ids.length + ' 种药品 · 结果仅供用药审核参考。', parts.join(''));
        } catch (error) {
            toast(LiUI.messageOf(error), 'error', 5200);
        } finally {
            state.busy = false;
            renderCounts();
        }
    }

    function updateStockInRecordPager() {
        if (!$('stockInRecordsPage')) return;
        var total = state.records.total || 0;
        var totalPages = Math.max(1, Math.ceil(total / state.records.size));
        $('stockInRecordsPage').textContent = '第 ' + state.records.page + ' / ' + totalPages + ' 页';
        $('stockInRecordsPrev').disabled = state.busy || state.records.page <= 1;
        $('stockInRecordsNext').disabled = state.busy || total === 0 || state.records.page >= totalPages;
    }

    function renderStockInRecords(items) {
        if (!items.length) {
            $('stockInRecordsSummary').textContent = '暂无补货记录';
            $('stockInRecordsBody').innerHTML = '<tr><td colspan="7" class="li-empty">暂无补货记录。</td></tr>';
            return;
        }
        $('stockInRecordsSummary').textContent = '共 ' + state.records.total + ' 条补货记录 · 按补货时间倒序';
        $('stockInRecordsBody').innerHTML = items.map(function (item) {
            var batchParts = [];
            if (item.batchNo) batchParts.push('批号 ' + esc(item.batchNo));
            if (item.expiryDate) batchParts.push('效期至 ' + esc(item.expiryDate));
            return '<tr>'
                + '<td>' + esc(LiUI.formatDateTime(item.createdAt)) + '</td>'
                + '<td><div class="li-cell-main">' + esc(item.drugName || '—') + '</div>'
                + '<div class="li-cell-sub">' + esc(item.drugCode || '—') + ' · ID ' + esc(item.drugId) + '</div></td>'
                + '<td class="is-right"><strong>' + esc(LiUI.quantity(item.quantity)) + '</strong></td>'
                + '<td class="is-right"><span class="li-muted">' + esc(LiUI.quantity(item.stockBefore)) + '</span> → '
                + '<strong>' + esc(LiUI.quantity(item.stockAfter)) + '</strong></td>'
                + '<td>' + (batchParts.length ? batchParts.join('<br>') : '—') + '</td>'
                + '<td><div class="li-cell-main">' + esc(item.operatorName || '—') + '</div>'
                + '<div class="li-cell-sub">药师 ID ' + esc(item.operatorDoctorId || '—') + '</div></td>'
                + '<td>' + esc(item.remark || '—') + '</td>'
                + '</tr>';
        }).join('');
    }

    async function loadStockInRecords(page) {
        if (state.busy) return;
        state.busy = true;
        renderCounts();
        $('stockInRecordsError').hidden = true;
        $('stockInRecordsError').textContent = '';
        $('stockInRecordsSummary').textContent = '正在读取补货记录…';
        $('stockInRecordsBody').innerHTML = '<tr><td colspan="7" class="li-empty">正在读取补货记录…</td></tr>';
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/stock-ins?page='
                + encodeURIComponent(String(page)) + '&size=' + state.records.size);
            var data = result.data || {};
            state.records.page = data.page || page;
            state.records.total = data.total || 0;
            renderStockInRecords(data.items || []);
        } catch (error) {
            $('stockInRecordsError').hidden = false;
            $('stockInRecordsError').textContent = LiUI.messageOf(error);
            $('stockInRecordsSummary').textContent = '补货记录读取失败';
            $('stockInRecordsBody').innerHTML = '<tr><td colspan="7" class="li-empty">补货记录读取失败，请稍后重试。</td></tr>';
        } finally {
            state.busy = false;
            renderCounts();
            updateStockInRecordPager();
        }
    }

    function openStockInRecords() {
        if (state.busy) return;
        state.records.page = 1;
        $('stockInRecordsDialog').showModal();
        loadStockInRecords(1);
    }

    function stockInSummary(drug) {
        return '<div><div class="li-cell-main">' + esc(drug.drugName) + '</div>'
            + '<div class="li-cell-sub">' + esc(drug.drugCode || '—') + ' · 规格 ' + esc(drug.drugFormat || '—') + '</div></div>'
            + '<div class="li-stock-in-summary-nums"><span>当前库存 <strong>'
            + esc(LiUI.quantity(drug.stockQuantity)) + '</strong></span>'
            + (hasWarning(drug)
                ? '<span>预警阈值 <strong>' + esc(LiUI.quantity(drug.stockWarning)) + '</strong></span>'
                : '<span>未设置预警阈值</span>') + '</div>';
    }

    function updateStockInPreview() {
        var drug = state.stockIn.drug;
        var preview = $('stockInPreview');
        preview.classList.remove('is-warning');
        if (!drug) {
            preview.textContent = '补货后库存：—';
            return;
        }
        var raw = $('stockInQuantity').value.trim();
        if (!/^\d+(\.\d{1,3})?$/.test(raw) || Number(raw) <= 0) {
            preview.textContent = '补货后库存：—';
            return;
        }
        var after = Math.round((Number(drug.stockQuantity) + Number(raw)) * 1000) / 1000;
        if (after > 999999999.999) {
            preview.textContent = '补货后库存超出允许范围';
            preview.classList.add('is-warning');
            return;
        }
        var stillLow = hasWarning(drug) && after <= Number(drug.stockWarning);
        preview.textContent = '补货后库存：' + LiUI.quantity(drug.stockQuantity) + ' → ' + LiUI.quantity(after)
            + (stillLow ? '，仍不高于预警阈值 ' + LiUI.quantity(drug.stockWarning) : '');
        preview.classList.toggle('is-warning', stillLow);
    }

    function openStockIn(drugId) {
        if (state.busy) return;
        var id = String(drugId);
        var drug = state.drugs.find(function (item) { return String(item.drugId) === id; });
        if (!drug) {
            toast('当前列表未找到该药品，请刷新后重试', 'error');
            return;
        }
        state.stockIn = {drug: drug, key: LiUI.newKey('stockin'), lastSignature: null, uncertain: false};
        $('stockInForm').reset();
        $('stockInDrugSummary').innerHTML = stockInSummary(drug);
        $('stockInError').textContent = '';
        $('stockInPreview').textContent = '补货后库存：—';
        $('stockInPreview').classList.remove('is-warning');
        $('stockInDialog').showModal();
        renderCounts();
        $('stockInQuantity').focus();
    }

    function resetStockInDialog() {
        state.stockIn = {drug: null, key: null, lastSignature: null, uncertain: false};
        $('stockInForm').reset();
        $('stockInDrugSummary').innerHTML = '';
        $('stockInError').textContent = '';
        $('stockInPreview').textContent = '补货后库存：—';
        $('stockInPreview').classList.remove('is-warning');
        renderCounts();
    }

    async function submitStockIn(event) {
        event.preventDefault();
        if (state.busy) return;
        var drug = state.stockIn.drug;
        if (!drug) return;
        var errorBox = $('stockInError');
        errorBox.textContent = '';
        var rawQuantity = $('stockInQuantity').value.trim();
        if (!/^\d+(\.\d{1,3})?$/.test(rawQuantity) || Number(rawQuantity) <= 0) {
            errorBox.textContent = '补货数量必须是大于 0 的数字，最多保留 3 位小数';
            $('stockInQuantity').focus();
            return;
        }
        if (Number(rawQuantity) > 999999999.999) {
            errorBox.textContent = '补货数量超出允许范围';
            $('stockInQuantity').focus();
            return;
        }
        var batchNo = $('stockInBatchNo').value.trim();
        var expiryDate = $('stockInExpiryDate').value;
        var remark = $('stockInRemark').value.trim();
        if (batchNo.length > 64) {
            errorBox.textContent = '批号不能超过 64 个字符';
            return;
        }
        if (remark.length > 255) {
            errorBox.textContent = '备注不能超过 255 个字符';
            return;
        }
        var body = {
            quantity: Number(rawQuantity),
            batchNo: batchNo || null,
            expiryDate: expiryDate || null,
            remark: remark || null
        };
        var signature = String(drug.drugId) + '|' + JSON.stringify(body);
        if (state.stockIn.uncertain && state.stockIn.lastSignature !== null
            && state.stockIn.lastSignature !== signature) {
            errorBox.textContent = '上次补货结果不确定。请取消后刷新药品目录核对库存，再重新填写。';
            return;
        }
        if (state.stockIn.lastSignature !== null && state.stockIn.lastSignature !== signature) {
            state.stockIn.key = LiUI.newKey('stockin');
        }
        if (!state.stockIn.key) state.stockIn.key = LiUI.newKey('stockin');
        state.stockIn.lastSignature = signature;
        state.stockIn.uncertain = false;
        state.busy = true;
        renderCounts();

        var submitted = null;
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/'
                + encodeURIComponent(String(drug.drugId)) + '/stock-in',
                {method: 'POST', body: body, key: state.stockIn.key});
            submitted = result.data;
        } catch (error) {
            if (error && error.network === false && error.httpStatus < 500) {
                // 服务端已明确拒绝，未执行补货；下次提交使用新的幂等键。
                state.stockIn.key = LiUI.newKey('stockin');
                state.stockIn.lastSignature = null;
                state.stockIn.uncertain = false;
                errorBox.textContent = LiUI.messageOf(error);
            } else {
                // 网络中断或 5xx：结果不确定，保留原幂等键，内容不变时重试可安全复用首次结果。
                state.stockIn.uncertain = true;
                errorBox.textContent = '提交结果不确定。请保持内容不变重试，或取消后刷新库存核对。'
                    + LiUI.messageOf(error);
            }
        } finally {
            state.busy = false;
            renderCounts();
        }
        if (!submitted) return;
        var warning = drug.stockWarning;
        state.stockIn.uncertain = false;
        if ($('stockInDialog').open) $('stockInDialog').close();
        toast('补货成功：' + drug.drugName + ' 库存 '
            + LiUI.quantity(submitted.stockBefore) + ' → ' + LiUI.quantity(submitted.stockAfter), 'success', 4200);
        await loadDrugs(state.keyword, false);
        var stillLow = warning !== null && warning !== undefined
            && Number(submitted.stockAfter) <= Number(warning);
        showResult('补货完成', '当前库存已增加，补货记录已保存。',
            '<div class="li-alert li-alert--success"><strong>补货成功</strong><div>'
            + esc(drug.drugName) + '：补货前 ' + esc(LiUI.quantity(submitted.stockBefore))
            + ' → 补货后 ' + esc(LiUI.quantity(submitted.stockAfter)) + '，本次增加 '
            + esc(LiUI.quantity(submitted.quantity)) + '。</div></div>'
            + (stillLow
                ? '<div class="li-alert li-alert--warning"><strong>仍需补货</strong><div>当前库存 '
                    + esc(LiUI.quantity(submitted.stockAfter)) + ' 仍不高于预警阈值 '
                    + esc(LiUI.quantity(warning)) + '，请继续补货或核对预警设置。</div></div>'
                : '')
            + '<p class="li-muted">本次操作已写入补货记录，可在页面右上角“补货记录”查看操作人、时间和补货前后库存。</p>');
    }

    function formatFileSize(size) {
        if (!size && size !== 0) return '';
        if (size < 1024) return size + ' B';
        if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB';
        return (size / 1024 / 1024).toFixed(2) + ' MB';
    }

    function rejectImportFile(message) {
        state.importFile = null;
        $('importFile').value = '';
        $('importFileName').textContent = '尚未选择文件';
        $('importError').textContent = message;
        $('importErrors').hidden = true;
        $('importErrorBody').innerHTML = '';
        $('importErrorSummary').textContent = '';
        renderCounts();
    }

    function resetImportDialog() {
        state.importFile = null;
        $('importFile').value = '';
        $('importFileName').textContent = '尚未选择文件';
        $('importError').textContent = '';
        $('importErrors').hidden = true;
        $('importErrorSummary').textContent = '';
        $('importErrorBody').innerHTML = '';
        $('importDrop').classList.remove('is-dragover');
        $('importCancelBtn').disabled = false;
        $('importPickBtn').disabled = false;
        renderCounts();
    }

    function setImportFile(file) {
        if (!file) {
            rejectImportFile('');
            return;
        }
        var name = String(file.name || '');
        if (!/\.(xlsx|xls)$/i.test(name)) {
            rejectImportFile('只支持 .xlsx 或 .xls 格式的 Excel 文件');
            return;
        }
        if (file.size > 5 * 1024 * 1024) {
            rejectImportFile('Excel 文件不能超过 5MB');
            return;
        }
        state.importFile = file;
        // 清空 input，允许用户修正后再次选择同名文件。
        $('importFile').value = '';
        $('importFileName').textContent = name + ' · ' + formatFileSize(file.size);
        $('importError').textContent = '';
        $('importErrors').hidden = true;
        $('importErrorSummary').textContent = '';
        $('importErrorBody').innerHTML = '';
        renderCounts();
    }

    function openImportDialog() {
        if (state.busy) return;
        resetImportDialog();
        $('importDialog').showModal();
    }

    function showImportErrors(errors, totalRows) {
        var rows = errors.map(function (error) {
            return '<tr><td>' + esc(String(error.row || '—')) + '</td>'
                + '<td>' + esc(error.field || '—') + '</td>'
                + '<td>' + esc(error.message || '未知错误') + '</td></tr>';
        }).join('');
        $('importErrorSummary').textContent = '共 ' + errors.length + ' 条问题'
            + (totalRows ? '，文件共 ' + totalRows + ' 行数据' : '');
        $('importErrorBody').innerHTML = rows || '<tr><td colspan="3" class="li-empty">没有可显示的错误明细。</td></tr>';
        $('importErrors').hidden = false;
        $('importErrors').scrollIntoView({behavior: 'smooth', block: 'nearest'});
    }

    async function submitImport(event) {
        event.preventDefault();
        if (state.busy) return;
        if (!state.importFile) {
            $('importError').textContent = '请选择要导入的 Excel 文件';
            return;
        }
        state.busy = true;
        $('importError').textContent = '';
        $('importErrors').hidden = true;
        $('importCancelBtn').disabled = true;
        $('importPickBtn').disabled = true;
        renderCounts();
        var formData = new FormData();
        formData.append('file', state.importFile);
        var imported = null;
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/import', {method: 'POST', formData: formData});
            var data = result.data || {};
            if (!data.imported) {
                showImportErrors(data.errors || [], data.totalRows || 0);
                return;
            }
            imported = data;
        } catch (error) {
            $('importError').textContent = LiUI.messageOf(error);
        } finally {
            state.busy = false;
            $('importCancelBtn').disabled = false;
            $('importPickBtn').disabled = false;
            renderCounts();
        }
        if (!imported) return;
        if ($('importDialog').open) $('importDialog').close();
        resetImportDialog();
        toast('导入完成：共 ' + imported.totalRows + ' 条，新增 ' + imported.createdCount
            + ' 条，更新 ' + imported.updatedCount + ' 条', 'success', 4200);
        $('keyword').value = '';
        await loadDrugs('', false);
        showResult('药品批量导入完成', 'Excel 文件已通过校验并写入药品目录。',
            '<div class="li-alert li-alert--success"><strong>导入成功</strong><div>共导入 '
            + esc(String(imported.totalRows)) + ' 条：新增 ' + esc(String(imported.createdCount))
            + ' 条，更新 ' + esc(String(imported.updatedCount)) + ' 条。</div></div>');
    }

    async function showDetail(id) {
        if (state.busy) return;
        state.busy = true;
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/' + encodeURIComponent(id));
            var drug = result.data;
            $('detailTitle').textContent = drug.drugName;
            $('detailBody').innerHTML = '<div class="li-kv-grid">'
                + '<div class="li-kv"><span class="label">药品 ID</span><span class="value">' + esc(drug.drugId) + '</span></div>'
                + '<div class="li-kv"><span class="label">药品编码</span><span class="value">' + esc(drug.drugCode || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">药品名称</span><span class="value">' + esc(drug.drugName) + '</span></div>'
                + '<div class="li-kv"><span class="label">规格</span><span class="value">' + esc(drug.drugFormat || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">包装单位</span><span class="value">' + esc(drug.drugUnit || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">生产厂家</span><span class="value">' + esc(drug.manufacturer || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">替代组</span><span class="value">' + esc(drug.substituteGroup || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">单价</span><span class="value">' + LiUI.money(drug.drugPrice) + '</span></div>'
                + '<div class="li-kv"><span class="label">当前库存</span><span class="value">' + esc(LiUI.quantity(drug.stockQuantity)) + '</span></div>'
                + '<div class="li-kv"><span class="label">预警阈值</span><span class="value">' + esc(LiUI.quantity(drug.stockWarning)) + '</span></div>'
                + '<div class="li-kv"><span class="label">状态</span><span class="value">' + (drug.enabled === false ? '停用' : '启用') + '</span></div>'
                + '<div class="li-kv"><span class="label">用药提示</span><span class="value">' + esc(drug.usageNotice || '—') + '</span></div>'
                + '</div>';
            $('detailDialog').showModal();
        } catch (error) {
            toast(LiUI.messageOf(error), 'error', 5200);
        } finally {
            state.busy = false;
            renderCounts();
        }
    }

    function bindEvents() {
        document.querySelectorAll('[data-dialog-close]').forEach(function (button) {
            button.addEventListener('click', function () {
                var dialog = button.closest('dialog');
                var locked = state.busy && dialog && (dialog.id === 'importDialog'
                    || dialog.id === 'stockInDialog' || dialog.id === 'stockInRecordsDialog');
                if (dialog && !locked) dialog.close();
            });
        });
        document.querySelectorAll('dialog').forEach(function (dialog) {
            dialog.addEventListener('click', function (event) {
                var locked = state.busy && (dialog.id === 'importDialog'
                    || dialog.id === 'stockInDialog' || dialog.id === 'stockInRecordsDialog');
                if (event.target === dialog && !locked) dialog.close();
            });
        });
        $('searchBtn').addEventListener('click', function () { loadDrugs($('keyword').value.trim(), true); });
        $('resetSearchBtn').addEventListener('click', function () {
            $('keyword').value = '';
            loadDrugs('', true);
        });
        $('keyword').addEventListener('keydown', function (event) {
            if (event.key === 'Enter') {
                event.preventDefault();
                loadDrugs($('keyword').value.trim(), true);
            }
        });
        $('drugBody').addEventListener('change', function (event) {
            var checkbox = event.target.closest('[data-drug-id]');
            if (checkbox) {
                var id = checkbox.getAttribute('data-drug-id');
                if (checkbox.checked) state.selected.set(id, 1); else state.selected.delete(id);
                renderCounts();
            }
        });
        $('drugBody').addEventListener('click', function (event) {
            var stockInButton = event.target.closest('[data-stock-in-id]');
            if (stockInButton) {
                openStockIn(stockInButton.getAttribute('data-stock-in-id'));
                return;
            }
            var detailButton = event.target.closest('[data-detail-id]');
            if (detailButton) showDetail(detailButton.getAttribute('data-detail-id'));
        });
        $('selectAll').addEventListener('change', function (event) {
            state.selected.clear();
            if (event.target.checked) {
                state.drugs.forEach(function (drug) { state.selected.set(String(drug.drugId), 1); });
            }
            renderDrugs();
        });
        $('clearSelectionBtn').addEventListener('click', function () {
            state.selected.clear();
            renderDrugs();
        });
        $('stockCheckBtn').addEventListener('click', openStockDialog);
        $('stockForm').addEventListener('submit', submitStock);
        $('interactionCheckBtn').addEventListener('click', checkInteractions);
        $('clearResultBtn').addEventListener('click', function () {
            $('resultCard').hidden = true;
            $('resultBody').innerHTML = '';
        });
        $('importDrugsBtn').addEventListener('click', openImportDialog);
        $('importPickBtn').addEventListener('click', function () {
            if (!state.busy) $('importFile').click();
        });
        $('importFile').addEventListener('change', function () {
            if (this.files && this.files[0]) setImportFile(this.files[0]);
        });
        $('importDrop').addEventListener('click', function (event) {
            if (state.busy || event.target.closest('button')) return;
            $('importFile').click();
        });
        ['dragenter', 'dragover'].forEach(function (name) {
            $('importDrop').addEventListener(name, function (event) {
                event.preventDefault();
                if (!state.busy) $('importDrop').classList.add('is-dragover');
            });
        });
        ['dragleave', 'drop'].forEach(function (name) {
            $('importDrop').addEventListener(name, function (event) {
                event.preventDefault();
                $('importDrop').classList.remove('is-dragover');
            });
        });
        $('importDrop').addEventListener('drop', function (event) {
            if (state.busy) return;
            var files = event.dataTransfer && event.dataTransfer.files;
            if (files && files[0]) setImportFile(files[0]);
        });
        $('importForm').addEventListener('submit', submitImport);
        $('importDialog').addEventListener('cancel', function (event) {
            if (state.busy) event.preventDefault();
        });
        $('importDialog').addEventListener('close', function () {
            if (!state.busy) resetImportDialog();
        });
        $('stockInRecordsBtn').addEventListener('click', openStockInRecords);
        $('stockInRecordsRefresh').addEventListener('click', function () {
            loadStockInRecords(state.records.page || 1);
        });
        $('stockInRecordsPrev').addEventListener('click', function () {
            if (state.records.page > 1) loadStockInRecords(state.records.page - 1);
        });
        $('stockInRecordsNext').addEventListener('click', function () {
            var totalPages = Math.max(1, Math.ceil((state.records.total || 0) / state.records.size));
            if (state.records.page < totalPages) loadStockInRecords(state.records.page + 1);
        });
        $('stockInQuantity').addEventListener('input', updateStockInPreview);
        $('stockInForm').addEventListener('input', function () {
            $('stockInError').textContent = '';
        });
        $('stockInForm').addEventListener('submit', submitStockIn);
        $('stockInDialog').addEventListener('cancel', function (event) {
            if (state.busy) event.preventDefault();
        });
        $('stockInDialog').addEventListener('close', function () {
            var uncertain = state.stockIn.uncertain;
            resetStockInDialog();
            if (uncertain && !state.busy) loadDrugs(state.keyword, false);
        });
        $('stockInRecordsDialog').addEventListener('cancel', function (event) {
            if (state.busy) event.preventDefault();
        });
    }

    (async function initialize() {
        try {
            var account = await SiteAuth.session();
            if (!account) {
                SiteAuth.goLogin();
                return;
            }
            if (!SiteAuth.hasRole(account, 'PHARMACIST')) {
                $('drugError').hidden = false;
                $('drugError').textContent = '当前账号没有药房药师岗位权限，请联系管理员分配角色';
                return;
            }
            SiteAuth.applyHeader(account);
            SiteAuth.bindLogout();
        } catch (error) {
            $('drugError').hidden = false;
            $('drugError').textContent = error.message;
            return;
        }
        bindEvents();
        loadDrugs('', false);
    })();
})();
