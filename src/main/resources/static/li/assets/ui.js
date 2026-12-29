/* Shared helpers for the formal Li-group frontend. No external dependencies. */
(function () {
    'use strict';

    function esc(value) {
        return String(value === null || value === undefined ? '' : value).replace(/[&<>"']/g, function (ch) {
            return {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[ch];
        });
    }

    function pad(n) { return String(n).padStart(2, '0'); }

    function formatDateTime(value) {
        if (!value) return '—';
        var d = value instanceof Date ? value : new Date(value);
        if (Number.isNaN(d.getTime())) return String(value);
        return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()) + ' '
            + pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }

    function formatShortTime(value) {
        if (!value) return '—';
        var d = value instanceof Date ? value : new Date(value);
        if (Number.isNaN(d.getTime())) return String(value);
        return pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
    }

    function money(value) {
        if (value === null || value === undefined || value === '') return '—';
        var n = Number(value);
        return Number.isFinite(n) ? '¥' + n.toFixed(2) : String(value);
    }

    function quantity(value) {
        if (value === null || value === undefined || value === '') return '—';
        var n = Number(value);
        return Number.isFinite(n) ? String(n) : String(value);
    }

    function toast(message, type, duration) {
        type = type || 'success';
        var stack = document.getElementById('liToastStack');
        if (!stack) {
            stack = document.createElement('div');
            stack.id = 'liToastStack';
            stack.className = 'li-toast-stack';
            stack.setAttribute('aria-live', 'polite');
            document.body.appendChild(stack);
        }
        var node = document.createElement('div');
        node.className = 'li-toast' + (type === 'success' ? '' : ' ' + type);
        node.setAttribute('role', 'status');
        node.textContent = message;
        stack.appendChild(node);
        window.setTimeout(function () {
            node.classList.add('out');
            window.setTimeout(function () { node.remove(); }, 260);
        }, duration || (type === 'error' ? 5200 : 3200));
    }

    function messageOf(error) {
        var text = error && error.message ? error.message : '操作失败，请稍后重试';
        if (error && error.traceId) text += '（追踪号 ' + error.traceId + '）';
        return text;
    }

    function errorWithContext(result, response) {
        var err = new Error((result && result.message) || ('请求失败（HTTP ' + response.status + '）'));
        err.name = 'LiApiError';
        err.httpStatus = response.status;
        err.code = result && result.code;
        err.traceId = result && result.traceId;
        return err;
    }

    async function request(url, options) {
        options = options || {};
        var headers = Object.assign({Accept: 'application/json'}, options.headers || {});
        if (window.SiteAuth && typeof window.SiteAuth.token === 'function') {
            var sessionToken = window.SiteAuth.token();
            if (sessionToken) headers.Authorization = 'Bearer ' + sessionToken;
        }
        var init = {method: options.method || 'GET', headers: headers, cache: 'no-store'};
        if (window.AbortSignal && AbortSignal.timeout) init.signal = AbortSignal.timeout(105000);
        if (options.formData) {
            // 浏览器自动设置 multipart/form-data 的 boundary，不能手写 Content-Type。
            init.body = options.formData;
        } else if (options.body !== undefined) {
            headers['Content-Type'] = 'application/json';
            init.body = JSON.stringify(options.body);
        }
        if (options.key) headers['Idempotency-Key'] = options.key;
        var response;
        try {
            response = await fetch(url, init);
        } catch (cause) {
            var netErr = new Error('无法连接服务，请检查服务状态后重试');
            netErr.network = true;
            netErr.cause = cause;
            throw netErr;
        }
        var result = null;
        try { result = await response.json(); } catch (ignore) {}
        if (response.status === 401) {
            // 工作站会话过期或被停用：回余组统一登录页重新获取跳转码，而不是停在无法恢复的报错状态。
            if (window.SiteAuth && typeof window.SiteAuth.goLogin === 'function') window.SiteAuth.goLogin();
            else window.location.replace('http://101.132.170.185/login');
        }
        if (!response.ok || !result || result.code !== 200) {
            var err = errorWithContext(result, response);
            err.network = false;
            throw err;
        }
        return result;
    }

    function newKey(prefix) {
        var random = '';
        if (window.crypto && window.crypto.randomUUID) {
            random = window.crypto.randomUUID().replace(/-/g, '');
        } else {
            random = Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2);
        }
        return ((prefix || 'li') + '-' + random).slice(0, 64);
    }

    function debounce(fn, wait) {
        var timer = null;
        return function () {
            var args = arguments, ctx = this;
            window.clearTimeout(timer);
            timer = window.setTimeout(function () { fn.apply(ctx, args); }, wait || 250);
        };
    }

    window.LiUI = {
        esc: esc,
        formatDateTime: formatDateTime,
        formatShortTime: formatShortTime,
        money: money,
        quantity: quantity,
        toast: toast,
        messageOf: messageOf,
        request: request,
        newKey: newKey,
        debounce: debounce
    };
})();
