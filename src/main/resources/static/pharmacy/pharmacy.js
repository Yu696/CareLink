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
        pendingKeys: new Map(),
        candidates: {page: 1, size: 20, total: 0},
        payerAccounts: new Map(),
        payerLoading: new Set(),
        prescriptions: new Map(),
        prescriptionLoading: new Set()
    };
    var storage = {key: null};
    var PAYMENT_POLL_MS = 2000;
    var paymentPoll = {timer: null, key: null, inFlight: false};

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
                : state.filter ? '当前筛选条件下没有候药记录。' : '暂无候药记录，点击右上角「选择待入队处方」开始。';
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

    function effectivePayment(q) {
        var form = formFor(q.prescriptionNo);
        var payOrder = (form.payOrder || '').trim();
        var payment = state.payments.get(q.prescriptionNo);
        var dispense = state.dispenses.get(q.prescriptionNo);
        if (dispense && dispense.payStatus && payOrder && dispense.payOrderNo === payOrder) {
            return Object.assign({}, payment || {}, {
                payOrderNo: dispense.payOrderNo,
                payStatus: dispense.payStatus
            });
        }
        if (payment && (!payOrder || !payment.payOrderNo || payment.payOrderNo === payOrder)) return payment;
        return null;
    }

    function paymentPollTarget() {
        var q = selectedEntry();
        if (!q || q.queueState === 'DONE') return null;
        var form = formFor(q.prescriptionNo);
        var payOrderNo = (form.payOrder || '').trim();
        if (!payOrderNo) return null;
        var payment = effectivePayment(q);
        if (payment && payment.payStatus && payment.payStatus !== 'PENDING_PAYMENT') return null;
        return {prescriptionNo: q.prescriptionNo, payOrderNo: payOrderNo};
    }

    function stopPaymentPolling() {
        if (paymentPoll.timer) {
            clearTimeout(paymentPoll.timer);
            paymentPoll.timer = null;
        }
        paymentPoll.key = null;
    }

    function ensurePaymentPolling() {
        if (paymentPoll.inFlight) return;
        var target = paymentPollTarget();
        if (!target) {
            stopPaymentPolling();
            return;
        }
        var key = target.prescriptionNo + '|' + target.payOrderNo;
        if (paymentPoll.timer && paymentPoll.key === key) return;
        stopPaymentPolling();
        paymentPoll.key = key;
        paymentPoll.timer = setTimeout(pollPaymentStatus, PAYMENT_POLL_MS);
    }

    async function pollPaymentStatus() {
        paymentPoll.timer = null;
        var target = paymentPollTarget();
        if (!target) {
            paymentPoll.key = null;
            return;
        }
        if (paymentPoll.inFlight) {
            ensurePaymentPolling();
            return;
        }
        paymentPoll.inFlight = true;
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-payments/status?prescriptionNo='
                + encodeURIComponent(target.prescriptionNo) + '&payOrderNo=' + encodeURIComponent(target.payOrderNo));
            var data = result.data || {};
            if (!data.payStatus) return;
            var previous = state.payments.get(target.prescriptionNo);
            var wasPending = !previous || !previous.payStatus || previous.payStatus === 'PENDING_PAYMENT';
            rememberPayment(target.prescriptionNo, data.payOrderNo || target.payOrderNo, data.payStatus);
            persistState();
            if (state.selectedNo === target.prescriptionNo) {
                syncDetail();
                if (wasPending && data.payStatus !== 'PENDING_PAYMENT') {
                    var info = PAY_STATES[data.payStatus];
                    toast('缴费状态已更新：' + (info ? info.label : data.payStatus),
                        data.payStatus === 'PAID' ? 'success' : 'info', 3500);
                }
            }
        } catch (ignore) {
            // 自动轮询失败保留旧状态，不打断页面操作；手动刷新和发药时后端仍会实时核验。
        } finally {
            paymentPoll.inFlight = false;
            ensurePaymentPolling();
        }
    }

    function rememberPayment(prescriptionNo, payOrderNo, payStatus) {
        if (!prescriptionNo || !payStatus) return;
        var existing = state.payments.get(prescriptionNo) || {};
        state.payments.set(prescriptionNo, Object.assign({}, existing, {
            prescriptionNo: prescriptionNo,
            payOrderNo: payOrderNo || existing.payOrderNo || '',
            payStatus: payStatus
        }));
    }

    function updatePaymentUi(q) {
        var form = formFor(q.prescriptionNo);
        var payment = effectivePayment(q);
        var hasOrder = !!form.payOrder || !!state.payments.get(q.prescriptionNo);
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
        $('candidateRefreshBtn').disabled = busy;
        $('pharmacistId').disabled = busy;
        $('aiBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('decisionBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('createPaymentBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('finalDecision').disabled = busy || !q || q.queueState === 'DONE';
        $('finalRemark').disabled = busy || !q || q.queueState === 'DONE';
        $('payerUserId').disabled = busy || !q || q.queueState === 'DONE';
        $('payerRefreshBtn').disabled = busy || !q || q.queueState === 'DONE';
        $('rxRefreshBtn').disabled = busy || !q;
        $('payOrderNo').disabled = busy || !q || q.queueState === 'DONE';
        $('refreshPayStatusBtn').disabled = busy || !q || q.queueState === 'DONE'
            || !formFor(q.prescriptionNo).payOrder.trim();
        $('dispenseBtn').disabled = busy || !q || q.queueState === 'DONE' || !formFor(q.prescriptionNo).payOrder.trim();
        $('queueFilter').disabled = busy;
        document.querySelectorAll('[data-enqueue-rx]').forEach(function (button) { button.disabled = busy; });
        var disabledReason = q && q.queueState === 'DONE' ? '该处方流程已结束，不能继续操作' : '';
        ['aiBtn', 'decisionBtn', 'createPaymentBtn', 'dispenseBtn'].forEach(function (id) {
            $(id).title = $(id).disabled && !busy ? disabledReason : '';
        });
        updateCandidatePager();
    }

    function updateCandidatePager() {
        if (!$('candidatePage')) return;
        var total = state.candidates.total || 0;
        var totalPages = Math.max(1, Math.ceil(total / state.candidates.size));
        $('candidatePage').textContent = '第 ' + state.candidates.page + ' / ' + totalPages + ' 页';
        $('candidatePrev').disabled = state.busy || state.candidates.page <= 1;
        $('candidateNext').disabled = state.busy || total === 0 || state.candidates.page >= totalPages;
    }

    function updatePayerUi(q) {
        var input = $('payerUserId');
        var hint = $('payerHint');
        if (!q) {
            input.readOnly = false;
            hint.className = 'li-help';
            hint.textContent = '选择处方后，系统会自动带入患者本人或授权代办的余组付款账号。';
            return;
        }
        var rx = q.prescriptionNo;
        if (state.payerLoading.has(rx)) {
            input.readOnly = true;
            hint.className = 'li-help';
            hint.textContent = '正在自动匹配付款账号…';
            return;
        }
        var account = state.payerAccounts.get(rx);
        if (!account) {
            input.readOnly = false;
            hint.className = 'li-help';
            hint.textContent = '选择处方后，系统会自动带入患者本人或授权代办的余组付款账号。';
            return;
        }
        if (account.available) {
            input.readOnly = true;
            hint.className = 'li-help is-ok';
            hint.textContent = account.source === 'PRESCRIPTION'
                ? '已带入处方中记录的付款账号，无需手填。'
                : '已按本次挂号账号自动带入，无需手填。';
            return;
        }
        input.readOnly = false;
        hint.className = 'li-help is-warn';
        hint.textContent = account.error
            ? '自动匹配失败：' + account.error + ' 可点击“重新匹配”；如仍失败再按联调兜底填写，余组建单时仍会校验付款关系。'
            : '余组未返回已授权的付款账号，请点击“重新匹配”；如仍为空，请让患者或授权代办确认，不能拿患者 ID、手机号或医护账号代替。';
    }

    function ensurePayerAccount(q, force) {
        if (!q || !q.prescriptionNo) return;
        var rx = q.prescriptionNo;
        if (state.payerLoading.has(rx)) return;
        if (!force && state.payerAccounts.has(rx)) return;
        if (force) state.payerAccounts.delete(rx);
        state.payerLoading.add(rx);
        updatePayerUi(q);
        LiUI.request('/api/li/v1/pharmacy-payments/payer-account?prescriptionNo='
            + encodeURIComponent(rx))
            .then(function (result) {
                var data = result.data || {};
                var payerUserId = data.payerUserId ? String(data.payerUserId) : '';
                var account = {
                    available: !!data.available && !!payerUserId,
                    payerUserId: payerUserId,
                    source: data.source || '',
                    error: ''
                };
                state.payerAccounts.set(rx, account);
                if (account.available) {
                    formFor(rx).payer = payerUserId;
                    if (state.selectedNo === rx) $('payerUserId').value = payerUserId;
                    persistState();
                }
            })
            .catch(function (error) {
                state.payerAccounts.set(rx, {
                    available: false, payerUserId: '', source: '', error: LiUI.messageOf(error)
                });
            })
            .finally(function () {
                state.payerLoading.delete(rx);
                if (state.selectedNo === rx) {
                    updatePayerUi(selectedEntry());
                    updateControls();
                }
            });
    }

    function renderPrescriptionDetail(q) {
        var host = $('rxDetail');
        if (!host) return;
        if (!q) {
            host.innerHTML = '<p class="li-muted">选择处方后读取门诊处方。</p>';
            return;
        }
        var rx = q.prescriptionNo;
        if (state.prescriptionLoading.has(rx)) {
            host.innerHTML = '<p class="li-muted">正在读取门诊处方…</p>';
            return;
        }
        var entry = state.prescriptions.get(rx);
        if (!entry) {
            host.innerHTML = '<p class="li-muted">正在读取门诊处方…</p>';
            return;
        }
        if (!entry.ok) {
            host.innerHTML = '<div class="li-alert li-alert--danger"><strong>门诊处方读取失败</strong>'
                + '<div>' + esc(entry.error || '沈组处方接口暂时不可用') + '</div>'
                + '<div class="li-muted">可点击“刷新处方”重试。</div></div>';
            return;
        }
        var p = entry.data || {};
        var doctor = p.doctorName || p.doctorId || '—';
        var department = p.departmentName || p.departmentId || '—';
        var items = Array.isArray(p.items) ? p.items : [];
        var itemHtml = items.length ? items.map(function (item) {
            return '<div class="li-rx-item">'
                + '<div class="li-rx-item-head"><strong>' + esc(item.drugName || '未命名药品') + '</strong>'
                + '<span>× ' + esc(LiUI.quantity(item.drugNumber)) + '</span></div>'
                + (item.drugUsage
                    ? '<div class="li-rx-usage">用法用量：' + esc(item.drugUsage) + '</div>' : '')
                + '<div class="li-rx-price">单价 ' + LiUI.money(item.drugPrice)
                + ' · 金额 ' + LiUI.money(item.amount) + '</div>'
                + '</div>';
        }).join('') : '<p class="li-muted">门诊处方没有药品明细。</p>';
        host.innerHTML = '<div class="li-rx-meta"><span>开方医生 <b>' + esc(doctor) + '</b></span>'
            + '<span>科室 <b>' + esc(department) + '</b></span></div>'
            + (p.diagnosis
                ? '<div class="li-rx-diagnosis"><b>诊断：</b>' + esc(p.diagnosis) + '</div>' : '')
            + '<div class="li-rx-items">' + itemHtml + '</div>';
    }

    function ensurePrescriptionDetail(q, force) {
        if (!q || !q.prescriptionNo) return;
        var rx = q.prescriptionNo;
        if (state.prescriptionLoading.has(rx)) return;
        if (!force && state.prescriptions.has(rx)) return;
        if (force) state.prescriptions.delete(rx);
        state.prescriptionLoading.add(rx);
        renderPrescriptionDetail(q);
        LiUI.request('/api/li/v1/pharmacy-queue/prescriptions/' + encodeURIComponent(rx))
            .then(function (result) {
                state.prescriptions.set(rx, {ok: true, data: result.data || {}});
            })
            .catch(function (error) {
                state.prescriptions.set(rx, {ok: false, error: LiUI.messageOf(error)});
            })
            .finally(function () {
                state.prescriptionLoading.delete(rx);
                if (state.selectedNo === rx) {
                    renderPrescriptionDetail(selectedEntry());
                    updateControls();
                }
            });
    }

    function syncDetail() {
        var q = selectedEntry();
        $('detailEmpty').hidden = !!q;
        $('detailContent').hidden = !q;
        if (!q) {
            var hasActive = state.queue.some(function (entry) { return entry.queueState !== 'DONE'; });
            $('detailEmptyText').innerHTML = state.queue.length === 0
                ? '暂无候药记录<br>点击「选择待入队处方」入队新的候药处方'
                : (hasActive ? '从左侧队列中选择一条候药记录<br>开始审方、药费与发药流程'
                    : '当前没有待处理记录<br>可点击「选择待入队处方」新增，或在左侧点击已完成记录查看详情');
            updatePayerUi(null);
            renderPrescriptionDetail(null);
            ensurePaymentPolling();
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
        ensurePayerAccount(q, false);
        updatePayerUi(q);
        ensurePrescriptionDetail(q, false);
        renderPrescriptionDetail(q);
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
        ensurePaymentPolling();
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

    function renderCandidates(items) {
        if (!items.length) {
            $('candidateSummary').textContent = '暂无已签到的待入队处方';
            $('candidateBody').innerHTML = '<tr><td colspan="5" class="li-empty">暂无已签到的待入队处方。</td></tr>';
            return;
        }
        $('candidateSummary').textContent = '共 ' + state.candidates.total + ' 条已签到处方 · 按签到时间升序';
        $('candidateBody').innerHTML = items.map(function (item) {
            var patient = item.patientName
                ? '<div class="li-cell-main">' + esc(item.patientName) + '</div>'
                    + '<div class="li-cell-sub">患者 ID ' + esc(item.patientId) + '</div>'
                : '<div class="li-cell-main">患者 ' + esc(item.patientId) + '</div>';
            var stateTag;
            if (item.enqueued) {
                var info = queueTagValue(item.queueState);
                stateTag = '<span class="li-tag li-tag--info">已在队列' + (item.queueState ? ' · ' + esc(info.label) : '') + '</span>';
            } else {
                stateTag = '<span class="li-tag li-tag--warning">待入队</span>';
            }
            var action = item.enqueued
                ? '<button type="button" class="li-row-action" disabled title="该处方已在候药队列中">已入队</button>'
                : '<button type="button" class="li-row-action" data-enqueue-rx="' + esc(item.prescriptionNo)
                    + '">入队</button>';
            return '<tr>'
                + '<td><div class="li-cell-main is-mono">' + esc(item.prescriptionNo) + '</div>' + patient + '</td>'
                + '<td class="is-mono">' + esc(item.registrationId) + '</td>'
                + '<td>' + esc(LiUI.formatDateTime(item.checkedInAt)) + '</td>'
                + '<td class="is-center">' + stateTag + '</td>'
                + '<td class="is-center">' + action + '</td>'
                + '</tr>';
        }).join('');
    }

    async function loadCandidates(page) {
        if (state.busy) return;
        state.busy = true;
        updateControls();
        $('enqueueError').hidden = true;
        $('enqueueError').textContent = '';
        $('candidateSummary').textContent = '正在读取已签到处方…';
        $('candidateBody').innerHTML = '<tr><td colspan="5" class="li-empty">正在读取已签到处方…</td></tr>';
        try {
            var result = await LiUI.request('/api/li/v1/pharmacy-queue/candidates?page='
                + encodeURIComponent(String(page)) + '&size=' + state.candidates.size);
            var data = result.data || {};
            state.candidates.page = data.page || page;
            state.candidates.total = data.total || 0;
            renderCandidates(data.items || []);
        } catch (error) {
            state.candidates.page = page;
            state.candidates.total = 0;
            $('enqueueError').hidden = false;
            $('enqueueError').textContent = LiUI.messageOf(error);
            $('candidateSummary').textContent = '待入队列表读取失败';
            $('candidateBody').innerHTML = '<tr><td colspan="5" class="li-empty">无法读取待入队处方，请稍后重试。</td></tr>';
        } finally {
            state.busy = false;
            updateControls();
            updateCandidatePager();
        }
    }

    function openEnqueue() {
        if (state.busy) return;
        state.candidates.page = 1;
        $('enqueueDialog').showModal();
        loadCandidates(1);
    }

    async function enqueueCandidate(prescriptionNo) {
        if (!prescriptionNo || state.busy) return;
        await runAction(async function () {
            $('enqueueError').hidden = true;
            $('enqueueError').textContent = '';
            try {
                var data = await write('/api/li/v1/pharmacy-queue/enqueue',
                    {prescriptionNo: prescriptionNo}, 'enqueue');
                $('enqueueDialog').close();
                state.selectedNo = data.prescriptionNo;
                state.renderedFor = null;
                persistState();
                await refreshAfterWrite();
                toast('已入队：' + data.prescriptionNo + '（' + data.queueNumber + ' 号）');
            } catch (error) {
                $('enqueueError').hidden = false;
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
        if (!form.payer) {
            toast('付款账号尚未带入，请点击“重新匹配”或让患者/授权代办确认付款账号', 'error');
            $('payerHint').scrollIntoView({behavior: 'smooth', block: 'nearest'});
            return;
        }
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

    async function doRefreshPaymentStatus() {
        var q = selectedEntry();
        if (!q) return;
        var form = formFor(q.prescriptionNo);
        form.payOrder = $('payOrderNo').value.trim();
        if (!form.payOrder) {
            toast('请先创建或填写缴费单', 'error');
            $('payOrderNo').focus();
            return;
        }
        await runAction(async function () {
            var result = await LiUI.request('/api/li/v1/pharmacy-payments/status?prescriptionNo='
                + encodeURIComponent(q.prescriptionNo) + '&payOrderNo=' + encodeURIComponent(form.payOrder));
            var data = result.data || {};
            rememberPayment(q.prescriptionNo, data.payOrderNo || form.payOrder, data.payStatus);
            persistState();
            syncDetail();
            var info = PAY_STATES[data.payStatus];
            toast('缴费单状态：' + (info ? info.label : data.payStatus),
                data.payStatus === 'PAID' ? 'success' : 'info');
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
            rememberPayment(q.prescriptionNo, data.payOrderNo || form.payOrder, data.payStatus);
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
        window.addEventListener('pagehide', stopPaymentPolling);
        $('enqueueBtn').addEventListener('click', openEnqueue);
        $('enqueueDialog').addEventListener('click', function (event) {
            if (event.target === $('enqueueDialog') && !state.busy) $('enqueueDialog').close();
        });
        $('candidateRefreshBtn').addEventListener('click', function () {
            loadCandidates(state.candidates.page || 1);
        });
        $('candidatePrev').addEventListener('click', function () {
            if (state.candidates.page > 1) loadCandidates(state.candidates.page - 1);
        });
        $('candidateNext').addEventListener('click', function () {
            var totalPages = Math.max(1, Math.ceil((state.candidates.total || 0) / state.candidates.size));
            if (state.candidates.page < totalPages) loadCandidates(state.candidates.page + 1);
        });
        $('candidateBody').addEventListener('click', function (event) {
            var button = event.target.closest('[data-enqueue-rx]');
            if (button) enqueueCandidate(button.getAttribute('data-enqueue-rx'));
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
        $('payerRefreshBtn').addEventListener('click', function () {
            var q = selectedEntry();
            if (q) ensurePayerAccount(q, true);
        });
        $('rxRefreshBtn').addEventListener('click', function () {
            var q = selectedEntry();
            if (q) ensurePrescriptionDetail(q, true);
        });
        $('refreshPayStatusBtn').addEventListener('click', doRefreshPaymentStatus);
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
                SiteAuth.goLogin();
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
