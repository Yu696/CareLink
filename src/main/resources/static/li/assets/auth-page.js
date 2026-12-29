(function () {
    'use strict';

    var site = document.body.getAttribute('data-auth-site');
    if (site !== 'PHARMACY' && site !== 'EXAM') return;
    var config = site === 'PHARMACY' ? {
        workbench: '/pharmacy/index.html?v=20261229b'
    } : {
        workbench: '/exam/index.html?v=20261229b',
        equipment: '/equipment/index.html?v=20261229b'
    };
    var loginUrl = 'http://101.132.170.185/login';

    function targetFor(account) {
        if (site === 'EXAM' && account && Array.isArray(account.roles) && account.roles.indexOf('ADMIN') !== -1) {
            return config.equipment;
        }
        return config.workbench;
    }

    // 一次性码只在当前脚本内存中使用：先同步清除地址栏参数，再发起任何异步请求。
    // 余组要求在接收页用 history.replaceState 立刻清除 code/target，避免历史记录与 Referer 泄露。
    var query = new URLSearchParams(window.location.search);
    var code = query.get('code');
    var hasTarget = query.get('target') !== null;
    if (code !== null || hasTarget) {
        try {
            window.history.replaceState(null, '', window.location.pathname);
        } catch (ignore) {
            // 极旧浏览器不支持 replaceState 时仍继续；页面本身已设置 Referrer-Policy: no-referrer。
        }
    }

    var errorBox = document.getElementById('authError');
    var noticeBox = document.getElementById('authNotice');
    var loginLink = document.getElementById('authLoginLink');

    function setError(message) {
        if (errorBox) errorBox.textContent = message || '';
    }

    function setNotice(message) {
        if (!noticeBox) return;
        noticeBox.textContent = message || '';
        noticeBox.hidden = !message;
    }

    function applyLoginLink(url) {
        loginUrl = url || loginUrl;
        if (!loginLink) return;
        loginLink.href = loginUrl;
        loginLink.hidden = false;
    }

    async function request(path, method, body) {
        var response;
        try {
            response = await fetch('/api/li/v1/site-auth/' + path, {
                method: method || 'GET',
                credentials: 'same-origin',
                cache: 'no-store',
                headers: body === undefined ? {Accept: 'application/json'}
                    : {Accept: 'application/json', 'Content-Type': 'application/json'},
                body: body === undefined ? undefined : JSON.stringify(body)
            });
        } catch (ignore) {
            throw new Error('无法连接登录服务，请确认服务已启动后重试');
        }
        var result = null;
        try { result = await response.json(); } catch (ignore) {}
        if (!response.ok || !result || result.code !== 200) {
            var message = result && result.message ? result.message : '操作失败，请稍后重试';
            if (result && result.traceId) message += ' · 追踪号 ' + result.traceId;
            throw new Error(message);
        }
        return result.data;
    }

    async function loadLoginUrl() {
        try {
            var auth = await request('config');
            if (auth && auth.loginUrl) applyLoginLink(auth.loginUrl);
        } catch (ignore) {
            // 配置读取失败时保留默认余组登录地址，接收页仍可展示错误并让用户重试。
        }
    }

    async function redirectIfSignedIn() {
        try {
            var session = await request('session');
            if (session) {
                window.location.replace(targetFor(session));
                return true;
            }
        } catch (ignore) {
            // 会话检查失败不阻止统一登录接收；错误会由真正需要的请求展示。
        }
        return false;
    }

    async function main() {
        if (loginLink) loginLink.hidden = true;
        setError('');
        loadLoginUrl();
        if (code !== null) {
            if (!code) {
                setError('统一登录跳转码缺失，请从医院统一登录入口重新进入。');
                applyLoginLink();
                return;
            }
            setNotice('正在验证统一登录，请稍候…');
            try {
                // 只把 code 交给本端后端；不发送地址栏的 target，后端以余组返回的 user.target 和实时角色为准。
                var account = await request('sso/exchange', 'POST', {code: code});
                window.location.replace(targetFor(account));
            } catch (error) {
                setNotice('');
                setError(error.message || '统一登录失败，请重新登录');
                applyLoginLink();
            }
            return;
        }
        var signedIn = await redirectIfSignedIn();
        if (signedIn) return;
        applyLoginLink();
        setNotice('请从医院统一登录入口登录后进入本工作站。');
    }

    main();
})();
