(function () {
    'use strict';

    var site = document.body.getAttribute('data-auth-site');
    if (site !== 'PHARMACY' && site !== 'EXAM') return;
    var config = site === 'PHARMACY' ? {
        login: '/pharmacy/login.html',
        workbench: '/pharmacy/index.html?v=20261227j'
    } : {
        login: '/exam/login.html',
        workbench: '/exam/index.html?v=20261227j',
        equipment: '/equipment/index.html?v=20261227j'
    };

    function targetFor(account) {
        if (site === 'EXAM' && account && Array.isArray(account.roles) && account.roles.indexOf('ADMIN') !== -1) {
            return config.equipment;
        }
        return config.workbench;
    }

    var form = document.getElementById('authForm');
    var errorBox = document.getElementById('authError');
    var noticeBox = document.getElementById('authNotice');
    var submit = document.getElementById('authSubmit');
    if (!form || !submit) return;

    function setError(message) {
        if (errorBox) errorBox.textContent = message || '';
    }

    function setNotice(message) {
        if (!noticeBox) return;
        noticeBox.textContent = message || '';
        noticeBox.hidden = !message;
    }

    function setBusy(busy) {
        submit.disabled = busy;
        submit.textContent = busy ? '正在登录…' : '登录';
        form.setAttribute('aria-busy', busy ? 'true' : 'false');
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

    async function redirectIfSignedIn() {
        try {
            var session = await request('session');
            if (session) {
                window.location.replace(targetFor(session));
                return true;
            }
        } catch (ignore) {
            // Leave the login form usable; the real login request will show a concrete error.
        }
        return false;
    }

    var query = new URLSearchParams(window.location.search);
    if (query.get('changed') === '1') {
        setNotice('账号密码或状态已由管理员更新，请使用最新信息登录。');
    }
    setBusy(false);
    redirectIfSignedIn();
    form.addEventListener('submit', async function (event) {
        event.preventDefault();
        setError('');
        var username = form.elements.username.value.trim();
        var password = form.elements.password.value;
        if (!username || !password) {
            setError('请输入登录名和密码');
            return;
        }
        setBusy(true);
        try {
            var result = await request('login', 'POST', {username: username, password: password});
            window.location.replace(targetFor(result && result.account));
        } catch (error) {
            setError(error.message);
            setBusy(false);
        }
    });
})();
