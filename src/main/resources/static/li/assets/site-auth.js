(function () {
    'use strict';

    function siteForPage() {
        var page = document.body.getAttribute('data-page');
        return (page === 'pharmacy' || page === 'drugs') ? 'PHARMACY' : 'EXAM';
    }

    var site = siteForPage();
    var cookieName = site === 'PHARMACY' ? 'carelink_pharmacy_session' : 'carelink_exam_session';
    var loginUrl = 'http://101.132.170.185/login';
    var homePath = site === 'PHARMACY' ? '/pharmacy/index.html?v=20261230e' : '/exam/index.html?v=20261230e';
    var equipmentPath = '/equipment/index.html?v=20261230e';

    function rolesOf(account) {
        return account && Array.isArray(account.roles) ? account.roles : [];
    }

    function hasRole(account, role) {
        return rolesOf(account).indexOf(role) !== -1;
    }

    /** 登录成功后的落点：管理员进仪器管理；检查医生进工作站；药师进药房工作站。 */
    function homeFor(account) {
        if (site === 'PHARMACY') return homePath;
        if (hasRole(account, 'ADMIN')) return equipmentPath;
        return homePath;
    }

    function readCookie(name) {
        var prefix = name + '=';
        var parts = document.cookie ? document.cookie.split('; ') : [];
        for (var i = 0; i < parts.length; i++) {
            if (parts[i].indexOf(prefix) === 0) {
                try { return decodeURIComponent(parts[i].slice(prefix.length)); }
                catch (ignore) { return parts[i].slice(prefix.length); }
            }
        }
        return '';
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
            throw new Error('无法连接服务，请确认服务已启动后重试');
        }
        var result = null;
        try { result = await response.json(); } catch (ignore) {}
        if (!response.ok || !result || result.code !== 200) {
            var message = result && result.message ? result.message : '登录状态读取失败';
            if (result && result.traceId) message += ' · 追踪号 ' + result.traceId;
            throw new Error(message);
        }
        return result.data;
    }

    async function session() {
        return await request('session');
    }

    function token() {
        return readCookie(cookieName);
    }

    function goLogin() {
        window.location.replace(loginUrl);
    }

    async function loadLoginUrl() {
        try {
            var auth = await request('config');
            if (auth && auth.loginUrl) loginUrl = auth.loginUrl;
        } catch (ignore) {
            // 保留默认的余组登录地址。
        }
    }

    function applyHeader(account) {
        if (!account) return;
        var name = document.querySelector('.header-user .user-name');
        if (name && account.displayName) name.textContent = account.displayName;
        var roles = rolesOf(account);
        document.querySelectorAll('[data-role]').forEach(function (el) {
            el.hidden = roles.indexOf(el.getAttribute('data-role')) === -1;
        });
    }

    function clearPharmacyUiState() {
        try {
            for (var i = sessionStorage.length - 1; i >= 0; i--) {
                var key = sessionStorage.key(i);
                if (key && key.indexOf('carelink.pharmacy.') === 0) sessionStorage.removeItem(key);
            }
        } catch (ignore) {}
    }

    function notify(message) {
        if (window.LiUI && typeof window.LiUI.toast === 'function') window.LiUI.toast(message, 'error', 5200);
        else window.alert(message);
    }

    function bindLogout() {
        var button = document.getElementById('exit');
        if (!button) return;
        button.hidden = false;
        button.onclick = async function () {
            if (button.disabled) return;
            button.disabled = true;
            try {
                await request('logout', 'POST');
            } catch (error) {
                // 退出请求没有成功时不能假装已退出；恢复按钮并保留页面会话。
                button.disabled = false;
                notify('退出登录失败：' + error.message);
                return;
            }
            clearPharmacyUiState();
            goLogin();
        };
    }

    window.SiteAuth = {
        site: site,
        session: session,
        token: token,
        rolesOf: rolesOf,
        hasRole: hasRole,
        homeFor: homeFor,
        applyHeader: applyHeader,
        bindLogout: bindLogout,
        loginUrl: function () { return loginUrl; },
        goLogin: goLogin,
        homePath: homePath,
        equipmentPath: equipmentPath
    };

    loadLoginUrl();
})();
