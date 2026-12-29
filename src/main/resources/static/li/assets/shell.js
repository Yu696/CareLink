/* Shared visual shell for Li-group formal pages (header, sidebar, footer). */
(function () {
    'use strict';
    var page = document.body.getAttribute('data-page') || 'pharmacy';
    var site = (page === 'pharmacy' || page === 'drugs') ? 'pharmacy' : 'exam';
    var siteLabel = site === 'pharmacy' ? '药房发药系统' : '检查检验系统';
    var siteAria = site === 'pharmacy' ? '药房发药系统导航' : '检查检验系统导航';
    var siteFooter = site === 'pharmacy' ? '药房发药系统' : '检查检验系统';
    var meta = {
        pharmacy: {avatar: '药', name: '药房药师', badge: '药房管理'},
        drugs: {avatar: '药', name: '药房药师', badge: '药房管理'},
        exam: {avatar: '检', name: '检查检验医生', badge: '医生工作站'},
        equipment: {avatar: '管', name: '仪器管理员', badge: '管理后台'}
    }[page] || {avatar: '药', name: '药房药师', badge: '药房管理'};
    meta = {tag: siteLabel, avatar: meta.avatar, name: meta.name, badge: meta.badge};

    var icons = {
        home: '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.9"><path d="M3 10.5 12 3l9 7.5"/><path d="M5 9.5V21h14V9.5M9.5 21v-6h5v6"/></svg>',
        pharmacy: '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.9"><path d="M4 5h16v16H4z"/><path d="M8 5V3h8v2M8 11h8M8 15h5"/></svg>',
        drugs: '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.9"><path d="M3 8l9-5 9 5-9 5-9-5z"/><path d="M3 8v8l9 5 9-5V8M12 13v8"/></svg>',
        exam: '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.9"><rect x="3" y="4" width="18" height="13" rx="2"/><path d="M8 21h8M12 17v4M6.5 10h2.6l1.6-3 2.2 5 1.4-2h3.2"/></svg>',
        equipment: '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.9"><rect x="5" y="3" width="14" height="18" rx="2"/><path d="M9 7h6M9 11h1M13 11h2M9 15h1M13 15h2M9 19h6"/></svg>'
    };
    var pharmacyNav = [
        {key: 'pharmacy', href: '/pharmacy/index.html?v=20261229c', label: '发药工作站', icon: icons.pharmacy, role: 'PHARMACIST'},
        {key: 'drugs', href: '/pharmacy/drugs.html?v=20261229c', label: '药品与库存', icon: icons.drugs, role: 'PHARMACIST'}
    ];
    var examNav = [
        {key: 'exam', href: '/exam/index.html?v=20261229c', label: '检查检验工作站', icon: icons.exam, role: 'EXAM_DOCTOR'},
        {key: 'equipment', href: '/equipment/index.html?v=20261229c', label: '仪器管理', icon: icons.equipment, role: 'ADMIN'}
    ];
    var nav = site === 'pharmacy' ? pharmacyNav : examNav;
    var promos = {
        pharmacy: ['高效调剂 · 用药安心', '审方、药费与发药一站完成'],
        drugs: ['药品底数 · 清晰可查', '库存与相互作用知识一屏掌握'],
        exam: ['高效候检 · 智慧分诊', '叫号、执行与报告一站完成'],
        equipment: ['设备在线 · 调度有据', '档案、值守与项目一体化管理']
    }[page] || (site === 'pharmacy'
        ? ['高效调剂 · 用药安心', '审方、药费与发药一站完成']
        : ['高效候检 · 智慧分诊', '叫号、执行与报告一站完成']);

    var header = document.getElementById('liHeader');
    if (header) {
        header.innerHTML = '<div class="header-brand">'
            + '<div class="header-logo" aria-hidden="true"><svg viewBox="0 0 32 32" width="28" height="28" fill="none">'
            + '<rect width="32" height="32" rx="8" fill="rgba(255,255,255,0.15)"/>'
            + '<path d="M16 8v16M8 16h16" stroke="#fff" stroke-width="2.5" stroke-linecap="round"/></svg></div>'
            + '<span class="header-title">智慧云脑诊疗平台</span>'
            + '<span class="header-portal-tag">' + meta.tag + '</span></div>'
            + '<div class="header-actions"><div class="header-user">'
            + '<div class="user-avatar">' + meta.avatar + '</div>'
            + '<div class="user-meta"><span class="user-name">' + meta.name + '</span>'
            + '<span class="verified-badge">' + meta.badge + '</span></div></div>'
            + '<button type="button" class="header-logout" id="exit" hidden>断开连接</button>'
            + '</div>';
    }

    var sidebar = document.getElementById('liSidebar');
    if (sidebar) {
        var items = nav.map(function (item) {
            return '<a class="sidebar-item' + (item.key === page ? ' active' : '') + '" href="' + item.href + '"'
                + ' data-role="' + item.role + '"'
                + (item.key === page ? ' aria-current="page"' : '') + '>'
                + '<span class="sidebar-icon">' + item.icon + '</span><span>' + item.label + '</span></a>';
        }).join('');
        sidebar.innerHTML = '<nav class="sidebar-nav" aria-label="' + siteAria + '">' + items + '</nav>'
            + '<div class="sidebar-promo"><div class="promo-icon">'
            + '<svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" stroke-width="1.9">'
            + '<path d="M3 12h4l2-6 4 12 2-6h6"/></svg></div>'
            + '<p class="promo-title">' + promos[0] + '</p><p class="promo-desc">' + promos[1] + '</p></div>';
    }

    var main = document.querySelector('.hospital-main');
    if (main && !main.querySelector('.li-mobile-nav')) {
        var mobileNav = document.createElement('nav');
        mobileNav.className = 'li-mobile-nav';
        mobileNav.setAttribute('aria-label', siteAria);
        mobileNav.innerHTML = nav.map(function (item) {
            return '<a href="' + item.href + '" data-role="' + item.role + '"' + (item.key === page ? ' class="active" aria-current="page"' : '') + '>'
                + item.label + '</a>';
        }).join('');
        var content = main.querySelector('.page-content');
        if (content) main.insertBefore(mobileNav, content); else main.appendChild(mobileNav);
    }
    if (main && !main.querySelector('.hospital-footer')) {
        var footer = document.createElement('footer');
        footer.className = 'hospital-footer';
        footer.innerHTML = '<span class="footer-cert"><svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="#52c41a" stroke-width="2">'
            + '<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="M9 12l2 2 4-4"/></svg>'
            + siteFooter + '</span><span>© 2026 CareLink</span>';
        main.appendChild(footer);
    }
})();
