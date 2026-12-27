(function () {
    'use strict';

    var $ = function (id) { return document.getElementById(id); };
    var esc = LiUI.esc;
    var toast = LiUI.toast;

    var QUEUE_STATES = {
        WAITING: {label: '待叫号', tone: 'warning'},
        CALLING: {label: '已叫号', tone: 'primary'},
        SERVING: {label: '发药中', tone: 'success'},
        DONE: {label: '已完成', tone: 'info'}
    };
    var AI_STATES = {
        PASS: {label: '建议通过', tone: 'success'},
        REJECT: {label: '建议驳回', tone: 'danger'},
        UNCHECKED: {label: '未能给出建议', tone: 'warning'}
    };
    var PAY_STATES = {
        PENDING_PAYMENT: {label: '待支付', tone: 'warning'},
        PAID: {label: '已支付', tone: 'success'},
        REFUNDED: {label: '已退款', tone: 'danger'},
        CLOSED: {label: '已关闭', tone: 'info'}
    };
    var ALLERGY_STATES = {
        NONE_KNOWN: '无已知过敏',
        HAS_ALLERGY: '有过敏史',
        UNKNOWN: '过敏状态未知'
    };

    var state = {
        queue: [],
        filter: '',
        selectedNo: null,
        renderedFor: null,
        busy: false,
        queueError: '',
        forms: new Map(),
        ai: new Map(),
        decisions: new Map(),
        payments: new Map(),
        dispenses: new Map(),
        pendingKeys: new Map()
    };
    var storage = {key: null};

    /**
     * 刷新页面后恢复本页已确认的真实响应与未提交填写的表单。
     * 仅存于当前标签页的 sessionStorage、按账号隔离；退出登录即清除。
     */
    function persistState() {
        if (!storage.key) return;
        try {
            sessionStorage.setItem(storage.key, JSON.stringify({
                selectedNo: state.selectedNo,
                forms: Array.from(state.forms.entries()),
                ai: Array.from(state.ai.entries()),
                decisions: Array.from(state.decisions.entries()),
                payments: Array.from(state.payments.entries()),
                dispenses: Array.from(state.dispenses.entries()),
                pendingKeys: Array.from(state.pendingKeys.entries())
            }));
        } catch (ignore) {}
    }

    function restoreState(accountId) {
        if (!accountId) return;
        storage.key = 'carelink.pharmacy.workstate.' + accountId;
        try {
            var raw = sessionStorage.getItem(storage.key);
            if (!raw) return;
            var saved = JSON.parse(raw);
            if (!saved || typeof saved !== 'object') return;
            if (typeof saved.selectedNo === 'string') state.selectedNo = saved.selectedNo;
            if (Array.isArray(saved.forms)) {
                saved.forms.forEach(function (entry) {
                    if (!Array.isArray(entry) || entry.length !== 2 || typeof entry[0] !== 'string' || !entry[1]) return;
                    var value = entry[1];
                    state.forms.set(entry[0], {
                        decision: String(value.decision || ''),
                        remark: String(value.remark || ''),
                        payer: String(value.payer || ''),
                        payOrder: String(value.payOrder || '')
                    });
                });
            }
            ['ai', 'decisions', 'payments', 'dispenses'].forEach(function (name) {
                if (!Array.isArray(saved[name])) return;
                saved[name].forEach(function (entry) {
                    if (Array.isArray(entry) && entry.length === 2 && typeof entry[0] === 'string'
                        && entry[1] && typeof entry[1] === 'object') state[name].set(entry[0], entry[1]);
                });
            });
            if (Array.isArray(saved.pendingKeys)) {
                saved.pendingKeys.forEach(function (entry) {
                    if (Array.isArray(entry) && entry.length === 2 && typeof entry[0] === 'string'
                        && typeof entry[1] === 'string') state.pendingKeys.set(entry[0], entry[1]);
                });
            }
        } catch (ignore) {}
    }

    function formFor(prescriptionNo) {
        if (!state.forms.has(prescriptionNo)) {
            state.forms.set(prescriptionNo, {decision: '', remark: '', payer: '', payOrder: ''});
        }
        return state.forms.get(prescriptionNo);
    }

    function selectedEntry() {
        if (!state.selectedNo) return null;
        return state.queue.find(function (q) { return q.prescriptionNo === state.selectedNo; }) || null;
    }

    function toneClass(prefix, tone) {
        return prefix + ' li-tag--' + tone;
    }

    function queueTag(queueState) {
        var info = QUEUE_STATES[queueState] || {label: queueState || '未知', tone: 'info'};
        return '<span class="li-tag li-tag--' + info.tone + '">' + esc(info.label) + '</span>';
    }

    function queueTagValue(queueState) {
        return QUEUE_STATES[queueState] || {label: queueState || '未知', tone: 'info'};
    }

    function writeKey(path, body, prefix) {
        var signature = path + '|' + JSON.stringify(body);
        if (!state.pendingKeys.has(signature)) {
            state.pendingKeys.set(signature, LiUI.newKey(prefix || 'pharmacy'));
        }
        return state.pendingKeys.get(signature);
    }

    async function write(path, body, prefix) {
        var signature = path + '|' + JSON.stringify(body);
        var key = writeKey(path, body, prefix);
        persistState();
        try {
            var result = await LiUI.request(path, {method: 'POST', body: body, key: key});
            state.pendingKeys.delete(signature);
            persistState();
            return result.data;
        } catch (error) {
            // Keep the key for uncertain outcomes (network failure or 5xx) so retries are idempotent.
            if (error && error.network === false && error.httpStatus < 500) state.pendingKeys.delete(signature);
            persistState();
            throw error;
        }
    }

    function readPharmacist() {
        var raw = $('pharmacistId').value.trim();
        if (!/^[1-9][0-9]{0,18}$/.test(raw)) {
            toast('当前药师登录信息异常，请重新登录', 'error');
            $('pharmacistId').focus();
            return null;
        }
        return raw;
    }

    function ensureSelection() {
        if (state.queue.some(function (q) { return q.prescriptionNo === state.selectedNo; })) return;
        var active = state.queue.filter(function (q) { return q.queueState !== 'DONE'; });
        var picked = active.find(function (q) { return q.queueState === 'CALLING'; })
            || active.find(function (q) { return q.queueState === 'SERVING'; })
            || active.find(function (q) { return q.queueState === 'WAITING'; })
            || active[0]
            || (state.filter === 'DONE' ? state.queue.find(function (q) { return q.queueState === 'DONE'; }) : null)
            || null;
        state.selectedNo = picked ? picked.prescriptionNo : null;
        state.renderedFor = null;
    }

    function renderQueue() {
        var all = state.queue;
        var active = all.filter(function (q) { return q.queueState !== 'DONE'; });
        $('statTotal').textContent = String(active.length);
        $('statWaiting').textContent = String(active.filter(function (q) { return q.queueState === 'WAITING'; }).length);
        $('statCalling').textContent = String(active.filter(function (q) { return q.queueState === 'CALLING'; }).length);
        $('statServing').textContent = String(active.filter(function (q) { return q.queueState === 'SERVING'; }).length);

        var rows = all.filter(function (q) { return !state.filter || q.queueState === state.filter; });
        $('queueCount').textContent = '显示 ' + rows.length + ' 条 · 全部 ' + all.length + ' 条';
        $('queueError').hidden = !state.queueError;
        $('queueError').textContent = state.queueError || '';

        if (!rows.length) {
            var empty = state.queueError ? '暂时无法读取药房队列，请稍后刷新重试。'
                : state.filter ? '当前筛选条件下没有候药记录。' : '暂无候药记录，点击右上角「入队登记」开始。';
            $('queueBody').innerHTML = '<tr><td colspan="7" class="li-empty">' + esc(empty) + '</td></tr>';
            return;
        }

        $('queueBody').innerHTML = rows.map(function (q) {
            var called = q.callTime ? '叫号 ' + LiUI.formatDateTime(q.callTime) : '';
            var finished = q.finishTime ? '完成 ' + LiUI.formatDateTime(q.finishTime) : '';
            var timeText = [called, finished].filter(Boolean).join('<br>') || '—';
            return '<tr data-rx="' + esc(q.prescriptionNo) + '"' + (q.prescriptionNo === state.selectedNo ? ' class="is-selected"' : '') + '>'
                + '<td class="is-center">' + esc(q.queueNumber) + '</td>'
                + '<td><div class="li-cell-main">' + esc(q.prescriptionNo) + '</div><div class="li-cell-sub">患者 ' + esc(q.patientId) + '</div></td>'
                + '<td class="is-mono">' + esc(q.registrationId) + '</td>'
                + '<td>' + queueTag(q.queueState) + '</td>'
                + '<td>' + esc(LiUI.formatDateTime(q.checkInTime)) + '</td>'
                + '<td>' + timeText + '</td>'
                + '<td class="is-center"><button type="button" class="li-row-action">查看</button></td></tr>';
        }).join('');
    }

    function updateAiResult(q) {
        var host = $('aiResult');
        var result = state.ai.get(q.prescriptionNo);
        if (!result) {
            host.innerHTML = '';
            return;
        }
        var info = AI_STATES[result.aiSuggestion] || {label: result.aiSuggestion || '未知', tone: 'info'};
        var warnings = (result.warnings || []).map(function (w) { return '<li>' + esc(w) + '</li>'; }).join('');
        var allergyLabel = result.allergyFetched ? (ALLERGY_STATES[result.allergyStatus] || result.allergyStatus || '未知状态') : '未获取';
        host.innerHTML = '<div class="li-alert li-alert--' + info.tone + '">'
            + '<strong>AI 建议：' + esc(info.label) + '</strong>'
            + '<div>' + esc(result.aiRemark || '') + '</div></div>'
            + '<div class="li-detail-list">'
            + '<div class="li-detail-line"><span>过敏史</span><span>' + esc(allergyLabel) + '</span></div>'
            + '<div class="li-detail-line"><span>相互作用知识</span><span>' + (result.interactionUnchecked ? '未完全覆盖' : '已覆盖') + '</span></div>'
            + '</div>'
            + (warnings ? '<ul class="li-warning-list">' + warnings + '</ul>' : '');
    }

    function updateDecisionResult(q) {
        var host = $('decisionResult');
        var result = state.decisions.get(q.prescriptionNo);
        if (!result) {
            host.innerHTML = '';
            return;
        }
        var passed = result.finalDecision === 'PASS';
        host.innerHTML = '<div class="li-alert li-alert--' + (passed ? 'success' : 'danger') + '">'
            + '<strong>药师最终决定：' + (passed ? 'PASS · 同意发药' : 'REJECT · 驳回处方') + '</strong>'
            + '<div>' + esc(result.finalRemark || '') + '</div>'
            + '<div class="li-muted">审方药师：' + esc(result.pharmacistId) + ' · '
            + esc(LiUI.formatDateTime(result.reviewedAt)) + '</div></div>';
    }

    function updatePaymentUi(q) {
        var form = formFor(q.prescriptionNo);
        var payment = state.payments.get(q.prescriptionNo);
        var hasOrder = !!form.payOrder || !!payment;
        $('paymentBox').hidden = !hasOrder;
        if (!hasOrder) {
            $('payStatusTag').innerHTML = '';
            return;
        }
        $('payOrderNo').value = form.payOrder || '';
        var raw = payment ? payment.payStatus : null;
        var info = raw ? (PAY_STATES[raw] || {label: raw, tone: 'warning'}) : {label: '状态待核验', tone: 'warning'};
        $('payStatusTag').className = 'li-tag li-tag--' + info.tone;
        $('payStatusTag').textContent = raw ? '缴费单状态：' + info.label : '缴费单待校验';
    }

    function updateDispenseResult(q) {
        var host = $('dispenseResult');
        var result = state.dispenses.get(q.prescriptionNo);
        if (!result) {
            host.innerHTML = '';
            return;
        }
        var success = result.pharmacyStatus === 'DISPENSED';
        var items = (result.items || []).map(function (item) {
            return '<li>' + esc(item.drugName) + ' × ' + esc(LiUI.quantity(item.quantity))
                + ' · 库存 ' + esc(LiUI.quantity(item.stockBefore)) + ' → ' + esc(LiUI.quantity(item.stockAfter)) + '</li>';
        }).join('');
        var shortages = (result.shortages || []).map(function (item) {
            return '<li>药品 ' + esc(item.drugId) + ' 需 ' + esc(LiUI.quantity(item.requiredQuantity))
                + '，库存 ' + esc(LiUI.quantity(item.stockQuantity)) + '</li>';
        }).join('');
        host.innerHTML = '<div class="li-alert li-alert--' + (success ? 'success' : 'warning') + '">'
            + '<strong>' + (success ? '发药完成，库存已扣减' : '处方已退回') + '</strong>'
            + '<div>处方状态 ' + esc(result.pharmacyStatus) + ' · 缴费状态 ' + esc(result.payStatus)
            + (result.refundNo ? ' · 退款单号 ' + esc(result.refundNo) : '') + '</div>'
            + (result.returnReason ? '<div>' + esc(result.returnReason) + '</div>' : '')
            + '</div>'
            + (items ? '<ul class="li-dispense-items">' + items + '</ul>' : '')
            + (shortages ? '<ul class="li-dispense-shortages">' + shortages + '</ul>' : '');
    }

    function updateControls() {
        var q = selectedEntry();
        var busy = state.busy;
        var hasWaiting = state.queue.some(function (entry) { return entry.queueState === 'WAITING'; });
        $('refreshBtn').disabled = busy;
        $('callNextBtn').disabled = busy || !hasWaiting;
        $('callNextBtn').title = hasWaiting ? '' : '当前没有等待叫号的候药患者';
        $('enqueueBtn').disabled = busy;
        $('enqueueSubmitBtn').disabled = busy;
        $('pharmacistId').disabled = busy;
        $('aiBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('decisionBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('createPaymentBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('finalDecision').disabled = busy || !q || q.queueState === 'DONE';
        $('finalRemark').disabled = busy || !q || q.queueState === 'DONE';
        $('payerUserId').disabled = busy || !q || q.queueState === 'DONE';
        $('payOrderNo').disabled = busy || !q || q.queueState === 'DONE';
        $('dispenseBtn').disabled = busy || !q || q.queueState === 'DONE' || !formFor(q.prescriptionNo).payOrder.trim();
        $('queueFilter').disabled = busy;
        var disabledReason = q && q.queueState === 'DONE' ? '该处方流程已结束，不能继续操作' : '';
        ['aiBtn', 'decisionBtn', 'createPaymentBtn', 'dispenseBtn'].forEach(function (id) {
            $(id).title = $(id).disabled && !busy ? disabledReason : '';
        });
    }

    function syncDetail() {
        var q = selectedEntry();
        $('detailEmpty').hidden = !!q;
        $('detailContent').hidden = !q;
        if (!q) {
            var hasActive = state.queue.some(function (entry) { return entry.queueState !== 'DONE'; });
            $('detailEmptyText').innerHTML = state.queue.length === 0
                ? '暂无候药记录<br>点击「入队登记」登记新的候药处方'
                : (hasActive ? '从左侧队列中选择一条候药记录<br>开始审方、药费与发药流程'
                    : '当前没有待处理记录<br>可点击「入队登记」新增，或在左侧点击已完成记录查看详情');
            updateControls();
            return;
        }
        if (state.renderedFor !== q.prescriptionNo) {
            state.renderedFor = q.prescriptionNo;
            var form = formFor(q.prescriptionNo);
            $('finalDecision').value = form.decision;
            $('finalRemark').value = form.remark;
            $('finalRemark').placeholder = form.decision === 'REJECT' ? '请填写驳回原因（REJECT 必填）' : '可填写审方意见';
            $('payerUserId').value = form.payer;
        }
        $('detailRxNo').textContent = q.prescriptionNo;
        var info = queueTagValue(q.queueState);
        $('detailState').className = 'li-tag li-tag--' + info.tone;
        $('detailState').textContent = info.label;
        $('readonlyHint').hidden = q.queueState !== 'DONE';
        $('detailPatient').textContent = q.patientId;
        $('detailRegistration').textContent = q.registrationId;
        $('detailCheckIn').textContent = LiUI.formatDateTime(q.checkInTime);
        var seen = [];
        if (q.callTime) seen.push('叫号 ' + LiUI.formatDateTime(q.callTime));
        if (q.finishTime) seen.push('完成 ' + LiUI.formatDateTime(q.finishTime));
        $('detailCall').textContent = seen.join(' · ') || '—';
        updateAiResult(q);
        updateDecisionResult(q);
        updatePaymentUi(q);
        updateDispenseResult(q);
        updateControls();
    }

    async function loadQueue() {
        var result = await LiUI.request('/api/li/v1/pharmacy-queue');
        state.queue = result.data.items || [];
        state.queueError = '';
        ensureSelection();
        renderQueue();
        syncDetail();
    }

    async function refreshAfterWrite() {
        try {
            await loadQueue();
        } catch (error) {
            state.queueError = LiUI.messageOf(error);
            renderQueue();
            updateControls();
            toast('操作已返回，但队列刷新失败：' + LiUI.messageOf(error), 'info', 5000);
        }
    }

    function selectEntry(prescriptionNo) {
        if (!prescriptionNo || state.busy) return;
        if (prescriptionNo === state.selectedNo) {
            renderQueue();
            syncDetail();
            return;
        }
        state.selectedNo = prescriptionNo;
        state.renderedFor = null;
        persistState();
        renderQueue();
        syncDetail();
    }

    async function runAction(work) {
        if (state.busy) return;
        state.busy = true;
        updateControls();
        try {
            await work();
        } catch (error) {
            toast(LiUI.messageOf(error), 'error', 5200);
        } finally {
            state.busy = false;
            updateControls();
        }
    }

    function openEnqueue() {
        if (state.busy) return;
        $('enqueueForm').reset();
        $('enqueueError').textContent = '';
        $('enqueueDialog').showModal();
        window.setTimeout(function () { $('enqueuePrescriptionNo').focus(); }, 10);
    }

    async function doEnqueue(event) {
        if (event) event.preventDefault();
        var raw = $('enqueuePrescriptionNo').value.trim();
        if (!raw) {
            $('enqueueError').textContent = '请输入处方号';
            return;
        }
        if (raw.length > 32) {
            $('enqueueError').textContent = '处方号长度不能超过 32';
            return;
        }
        await runAction(async function () {
            try {
                var data = await write('/api/li/v1/pharmacy-queue/enqueue', {prescriptionNo: raw}, 'enqueue');
                $('enqueueDialog').close();
                state.selectedNo = data.prescriptionNo;
                state.renderedFor = null;
                persistState();
                await refreshAfterWrite();
                toast('已入队：' + data.prescriptionNo + '（' + data.queueNumber + ' 号）');
            } catch (error) {
                $('enqueueError').textContent = LiUI.messageOf(error);
            }
        });
    }

    async function doCallNext() {
        var pharmacistId = readPharmacist();
        if (!pharmacistId) return;
        await runAction(async function () {
            var data = await write('/api/li/v1/pharmacy-queue/call', {doctorId: pharmacistId}, 'call');
            state.selectedNo = data.prescriptionNo;
            state.renderedFor = null;
            persistState();
            await refreshAfterWrite();
            toast('已叫号：' + data.prescriptionNo + '（' + data.queueNumber + ' 号）');
        });
    }

    async function doAiReview() {
        var q = selectedEntry();
        if (!q) return;
        await runAction(async function () {
            var data = await write('/api/li/v1/pharmacy-reviews/ai', {prescriptionNo: q.prescriptionNo}, 'review');
            state.ai.set(q.prescriptionNo, data);
            persistState();
            syncDetail();
            var info = AI_STATES[data.aiSuggestion] || {label: data.aiSuggestion};
            toast('AI 审方意见已生成：' + info.label, data.aiSuggestion === 'REJECT' ? 'info' : 'success');
        });
    }

    async function doDecision() {
        var q = selectedEntry();
        if (!q) return;
        var pharmacistId = readPharmacist();
        if (!pharmacistId) return;
        var form = formFor(q.prescriptionNo);
        form.decision = $('finalDecision').value;
        form.remark = $('finalRemark').value.trim();
        if (!form.decision) {
            toast('请选择最终决定（PASS 或 REJECT）', 'error');
            $('finalDecision').focus();
            return;
        }
        if (form.remark.length > 500) {
            toast('药师备注不能超过 500 字', 'error');
            return;
        }
        if (form.decision === 'REJECT' && !form.remark) {
            toast('REJECT 必须填写药师备注作为驳回原因', 'error');
            $('finalRemark').focus();
            return;
        }
        await runAction(async function () {
            var body = {prescriptionNo: q.prescriptionNo, pharmacistId: pharmacistId,
                finalDecision: form.decision, finalRemark: form.remark || null};
            var data = await write('/api/li/v1/pharmacy-reviews/decision', body, 'decision');
            state.decisions.set(q.prescriptionNo, data);
            persistState();
            await refreshAfterWrite();
            toast('药师最终决定已提交：' + data.finalDecision);
        });
    }

    async function doCreatePayment() {
        var q = selectedEntry();
        if (!q) return;
        var form = formFor(q.prescriptionNo);
        form.payer = $('payerUserId').value.trim();
        if (!/^[1-9][0-9]{0,18}$/.test(form.payer)) {
            toast('请输入有效的付款账号', 'error');
            $('payerUserId').focus();
            return;
        }
        await runAction(async function () {
            var data = await write('/api/li/v1/pharmacy-payments', {
                prescriptionNo: q.prescriptionNo, payerUserId: form.payer
            }, 'payment');
            state.payments.set(q.prescriptionNo, data);
            form.payOrder = data.payOrderNo;
            persistState();
            syncDetail();
            toast('药费单已创建：' + data.payOrderNo + '（' + data.payStatus + '）', 'success', 4200);
        });
    }

    async function doDispense() {
        var q = selectedEntry();
        if (!q) return;
        var pharmacistId = readPharmacist();
        if (!pharmacistId) return;
        var form = formFor(q.prescriptionNo);
        form.payOrder = $('payOrderNo').value.trim();
        if (!form.payOrder) {
            toast('请填写或创建缴费单', 'error');
            $('payOrderNo').focus();
            return;
        }
        if (!window.confirm('确认已核对缴费状态，为处方 ' + q.prescriptionNo + ' 发药并扣减库存？\n该操作会生成发药记录。')) return;
        await runAction(async function () {
            var data = await write('/api/li/v1/pharmacy-dispenses', {
                prescriptionNo: q.prescriptionNo, payOrderNo: form.payOrder, pharmacistId: pharmacistId
            }, 'dispense');
            state.dispenses.set(q.prescriptionNo, data);
            persistState();
            await refreshAfterWrite();
            if (data.pharmacyStatus === 'DISPENSED') {
                toast('发药完成，库存已扣减');
            } else {
                toast('处方已退回：' + data.payStatus + (data.refundNo ? '，退款单 ' + data.refundNo : ''), 'info', 5200);
            }
        });
    }

    function bindEvents() {
        $('enqueueBtn').addEventListener('click', openEnqueue);
        $('enqueueForm').addEventListener('submit', doEnqueue);
        $('enqueueDialog').addEventListener('click', function (event) {
            if (event.target === $('enqueueDialog') && !state.busy) $('enqueueDialog').close();
        });
        document.querySelectorAll('[data-dialog-close]').forEach(function (button) {
            button.addEventListener('click', function () {
                var dialog = button.closest('dialog');
                if (dialog && !state.busy) dialog.close();
            });
        });
        $('refreshBtn').addEventListener('click', function () {
            runAction(async function () {
                await loadQueue();
                toast('队列已刷新');
            });
        });
        $('callNextBtn').addEventListener('click', doCallNext);
        $('aiBtn').addEventListener('click', doAiReview);
        $('decisionBtn').addEventListener('click', doDecision);
        $('createPaymentBtn').addEventListener('click', doCreatePayment);
        $('dispenseBtn').addEventListener('click', doDispense);

        $('queueFilter').addEventListener('change', function () {
            state.filter = $('queueFilter').value;
            if (state.filter) {
                var visible = state.queue.filter(function (q) { return q.queueState === state.filter; });
                if (!visible.some(function (q) { return q.prescriptionNo === state.selectedNo; })) {
                    state.selectedNo = visible[0] ? visible[0].prescriptionNo : null;
                    state.renderedFor = null;
                    persistState();
                }
            }
            renderQueue();
            syncDetail();
        });
        $('queueBody').addEventListener('click', function (event) {
            var row = event.target.closest('tr[data-rx]');
            if (row) selectEntry(row.getAttribute('data-rx'));
        });
        $('finalDecision').addEventListener('change', function () {
            var q = selectedEntry();
            if (!q) return;
            formFor(q.prescriptionNo).decision = $('finalDecision').value;
            $('finalRemark').placeholder = $('finalDecision').value === 'REJECT' ? '请填写驳回原因（REJECT 必填）' : '可填写审方意见';
            persistState();
        });
        $('finalRemark').addEventListener('input', function () {
            var q = selectedEntry();
            if (q) formFor(q.prescriptionNo).remark = $('finalRemark').value;
            persistState();
        });
        $('payerUserId').addEventListener('input', function () {
            var q = selectedEntry();
            if (q) formFor(q.prescriptionNo).payer = $('payerUserId').value;
            persistState();
        });
        $('payOrderNo').addEventListener('input', function () {
            var q = selectedEntry();
            if (q) {
                formFor(q.prescriptionNo).payOrder = $('payOrderNo').value;
                updateControls();
                persistState();
            }
        });
    }

    async function initialize() {
        try {
            var account = await SiteAuth.session();
            if (!account) {
                window.location.replace('/pharmacy/login.html');
                return;
            }
            if (!SiteAuth.hasRole(account, 'PHARMACIST')) {
                $('queueError').hidden = false;
                $('queueError').textContent = '当前账号没有药房药师岗位权限，请联系管理员分配角色';
                return;
            }
            SiteAuth.applyHeader(account);
            SiteAuth.bindLogout();
            restoreState(account.accountId);
            $('pharmacistId').value = account.doctorId;
            $('pharmacistId').readOnly = true;
            $('pharmacistId').title = '当前登录：' + account.displayName;
        } catch (error) {
            $('queueError').hidden = false;
            $('queueError').textContent = error.message;
            return;
        }
        bindEvents();
        state.busy = true;
        updateControls();
        try {
            await loadQueue();
        } catch (error) {
            state.queueError = LiUI.messageOf(error);
            renderQueue();
            syncDetail();
        } finally {
            state.busy = false;
            updateControls();
        }
    }

    initialize();
})();
