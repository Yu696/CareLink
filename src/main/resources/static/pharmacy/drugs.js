(function () {
    'use strict';
    var $ = function (id) { return document.getElementById(id); };
    var esc = LiUI.esc;
    var toast = LiUI.toast;

    var state = {
        drugs: [],
        selected: new Map(),
        busy: false,
        keyword: ''
    };

    function renderCounts() {
        var count = state.selected.size;
        $('selectedCount').textContent = '已选择 ' + count + ' 种';
        $('stockCheckBtn').disabled = state.busy || count === 0;
        $('interactionCheckBtn').disabled = state.busy || count === 0;
        $('clearSelectionBtn').disabled = state.busy || count === 0;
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
            renderCounts();
            return;
        }
        $('drugCount').textContent = '共 ' + state.drugs.length + ' 种在售药品'
            + (state.keyword ? '（关键词：' + state.keyword + '）' : '');
        $('drugBody').innerHTML = state.drugs.map(function (drug) {
            var id = String(drug.drugId);
            var checked = state.selected.has(id);
            return '<tr>'
                + '<td class="is-center"><input class="li-checkbox" type="checkbox" data-drug-id="' + esc(id) + '"'
                + (checked ? ' checked' : '') + ' aria-label="选择 ' + esc(drug.drugName) + '"></td>'
                + '<td><div class="li-cell-main">' + esc(drug.drugName) + '</div>'
                + '<div class="li-cell-sub">' + esc(drug.drugFormat || '') + '</div></td>'
                + '<td class="is-mono">' + esc(id) + '</td>'
                + '<td>' + esc(drug.substituteGroup || '—') + '</td>'
                + '<td class="is-right">' + LiUI.money(drug.drugPrice) + '</td>'
                + '<td class="is-right">' + esc(LiUI.quantity(drug.stockQuantity)) + '</td>'
                + '<td class="is-center"><button type="button" class="li-row-action" data-detail-id="' + esc(id) + '">详情</button></td>'
                + '</tr>';
        }).join('');
        renderCounts();
    }

    async function loadDrugs(keyword, showMessage) {
        if (state.busy) return;
        state.busy = true;
        renderCounts();
        $('drugError').hidden = true;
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

    async function showDetail(id) {
        if (state.busy) return;
        state.busy = true;
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-drugs/' + encodeURIComponent(id));
            var drug = result.data;
            $('detailTitle').textContent = drug.drugName;
            $('detailBody').innerHTML = '<div class="li-kv-grid">'
                + '<div class="li-kv"><span class="label">药品 ID</span><span class="value">' + esc(drug.drugId) + '</span></div>'
                + '<div class="li-kv"><span class="label">药品名称</span><span class="value">' + esc(drug.drugName) + '</span></div>'
                + '<div class="li-kv"><span class="label">规格</span><span class="value">' + esc(drug.drugFormat || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">替代组</span><span class="value">' + esc(drug.substituteGroup || '—') + '</span></div>'
                + '<div class="li-kv"><span class="label">单价</span><span class="value">' + LiUI.money(drug.drugPrice) + '</span></div>'
                + '<div class="li-kv"><span class="label">当前库存</span><span class="value">' + esc(LiUI.quantity(drug.stockQuantity)) + '</span></div>'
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
                if (dialog) dialog.close();
            });
        });
        document.querySelectorAll('dialog').forEach(function (dialog) {
            dialog.addEventListener('click', function (event) {
                if (event.target === dialog) dialog.close();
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
    }

    (async function initialize() {
        try {
            var account = await SiteAuth.session();
            if (!account) {
                window.location.replace('/pharmacy/login.html');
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
