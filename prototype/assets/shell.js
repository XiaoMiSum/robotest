/**
 * 演示页布局壳注入（V1.1 顶栏重设计）
 * 依据 <body> data-shell/data-mode/data-active/data-workspace/data-project
 * 渲染：业务模式 = 品牌 + 上下文切换器 + 主导航 + 收敛工具区；管理模式 = 品牌 + 模式标签 + 进入工作台 + 用户菜单。
 * 页面跳转只注册在 ROUTES / SIDES；菜单真相源仍为本文件 MENUS/SIDES（与真实路由 meta.menu 同构）。
 */
(function () {
  const body = document.body;

  const shell = body.getAttribute('data-shell');
  if (!shell || shell === 'bare' || !window.RTIcons) return;

  const BASE = new URL('../', document.currentScript.src);
  const mode = body.getAttribute('data-mode') || 'none';
  const active = body.getAttribute('data-active') || '';
  const workspace = body.getAttribute('data-workspace') || '';
  const project = body.getAttribute('data-project') || '';

  function icon(name) {
    return '<span data-icon="' + name + '"></span>';
  }

  const ROUTES = {
    'my-workspaces': 'workspace/list.html',
    'my-projects': 'workspace/projects.html',
    'workspace-manage': 'workspace/info.html',
    'system-admin': 'admin/dashboard.html',
    'project-home': 'project/dashboard.html',
    info: 'workspace/info.html',
    members: 'workspace/members.html',
    projects: 'workspace/projects.html',
    ft: 'project/functional-testing.html',
    bugs: 'project/bugs.html',
    api: 'project/api-testing.html',
    dashboard: 'admin/dashboard.html',
    users: 'admin/users.html',
    roles: 'admin/roles.html',
    workspaces: 'admin/workspaces.html',
    files: 'admin/files.html',
    'storage-config': 'admin/storage-config.html',
    'ai-config': 'admin/ai-config.html',
    'ft-cases': 'project/functional-testing.html',
    'ft-reviews': 'project/reviews.html',
    'ft-plans': 'project/plans.html',
    'ft-requirements': 'project/requirements.html',
    'ft-environments': 'project/ft-environments.html',
    'api-debug': 'project/api-debug.html',
    'api-interfaces': 'project/api-testing.html',
    'api-mocks': 'project/api-mocks.html',
    'api-scenes': 'project/api-scenes.html',
    'api-reports': 'project/api-reports.html',
    'api-schedules': 'project/api-schedules.html',
    'api-environments': 'project/api-environments.html',
    'api-gitlab': 'project/api-gitlab.html',
    'api-functions': 'project/api-functions.html',
    'api-components': 'project/api-components.html',
    'ai-task-center': 'project/ai-task-center.html',
    'ai-task-detail': 'project/ai-task-detail.html',
  };

  function href(key) {
    return new URL(ROUTES[key], BASE).href;
  }

  const MENUS = {
    workspace: [
      { key: 'info', label: '空间信息', icon: 'info-filled' },
      { key: 'members', label: '成员管理', icon: 'userfilled' },
      { key: 'projects', label: '项目列表', icon: 'folder' },
    ],
    project: [
      { key: 'ft', label: '功能测试', icon: 'monitor' },
      { key: 'bugs', label: '缺陷管理', icon: 'bug' },
      { key: 'api', label: '接口测试', icon: 'connection' },
    ],
  };

  const SIDE_ACTIVE_ALIAS = {
    'api-schedule-form.html': 'api-schedules.html',
    'ai-task-detail.html': 'ai-task-center.html',
  };

  function currentFile() {
    const path = decodeURIComponent(location.pathname);
    const name = path.slice(path.lastIndexOf('/') + 1);
    return SIDE_ACTIVE_ALIAS[name] || name;
  }

  function esc(s) {
    return String(s)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function logoHtml() {
    const inner =
      '<span class="topbar__logo-mark">' +
      icon('zap') +
      '</span>' +
      '<span class="topbar__logo-text">RoboTest</span>';
    if (shell === 'admin') return '<div class="topbar__logo">' + inner + '</div>';
    const homeKey = mode === 'project' ? 'project-home' : 'my-workspaces';
    return '<a class="topbar__logo" href="' + href(homeKey) + '" title="回到首页">' + inner + '</a>';
  }

  function contextHtml() {
    if (shell === 'admin') {
      return '<span class="shell-tag shell-tag--solid">系统管理</span>';
    }
    if (!workspace) {
      return (
        '<div class="ctx-switch" data-ctx-root>' +
        '<div class="ctx" data-ctx>' +
        '<button class="ctx__cta" type="button" aria-haspopup="menu" aria-expanded="false">' +
        icon('folder-open') +
        '<span>选择工作空间</span>' +
        icon('chevron-down') +
        '</button>' +
        '<div class="ctx__menu" role="menu">' +
        '<div class="ctx__search">' +
        icon('search') +
        '<input type="text" placeholder="搜索工作空间" /></div>' +
        '<div class="ctx__group">可进入的空间</div>' +
        '<a class="ctx__item" data-name="质量平台工作空间" href="' +
        href('my-workspaces') +
        '"><span class="item-icon">' +
        icon('building') +
        '</span><span class="item-name">质量平台工作空间</span></a>' +
        '<a class="ctx__item" data-name="支付中台测试空间" href="' +
        href('my-workspaces') +
        '"><span class="item-icon">' +
        icon('building') +
        '</span><span class="item-name">支付中台测试空间</span></a>' +
        '<div class="ctx__footer"><a class="ctx__footer-link" href="' +
        href('my-workspaces') +
        '">' +
        icon('folder-open') +
        '<span>查看全部空间</span></a></div>' +
        '</div></div></div>'
      );
    }

    const ws = esc(workspace);
    const wsMenu =
      '<div class="ctx" data-ctx>' +
      '<button class="ctx__trigger" type="button" aria-haspopup="menu" aria-expanded="false">' +
      '<span class="ctx__kind">空间</span><span class="ctx__label" data-ctx-label>' +
      ws +
      '</span><span class="ctx__chev">' +
      icon('chevron-down') +
      '</span>' +
      '</button>' +
      '<div class="ctx__menu" role="menu">' +
      '<div class="ctx__search">' +
      icon('search') +
      '<input type="text" placeholder="搜索工作空间" /></div>' +
      '<div class="ctx__group">最近访问</div>' +
      '<a class="ctx__item is-current" data-name="' +
      ws +
      '" href="' +
      href('info') +
      '"><span class="item-icon">' +
      icon('building') +
      '</span><span class="item-name">' +
      ws +
      '</span><span class="item-check">' +
      icon('check') +
      '</span></a>' +
      '<a class="ctx__item" data-name="支付中台测试空间" href="' +
      href('my-workspaces') +
      '"><span class="item-icon">' +
      icon('building') +
      '</span><span class="item-name">支付中台测试空间</span></a>' +
      '<a class="ctx__item" data-name="移动端研发空间" href="' +
      href('my-workspaces') +
      '"><span class="item-icon">' +
      icon('building') +
      '</span><span class="item-name">移动端研发空间</span></a>' +
      '<div class="ctx__footer"><a class="ctx__footer-link" href="' +
      href('my-workspaces') +
      '">' +
      icon('folder-open') +
      '<span>查看全部空间</span></a></div>' +
      '</div></div>';

    let projMenu = '';
    if (mode === 'project') {
      const projName = esc(project || '选择项目');
      projMenu =
        '<span class="ctx__sep">/</span>' +
        '<div class="ctx" data-ctx>' +
        '<button class="ctx__trigger" type="button" aria-haspopup="menu" aria-expanded="false">' +
        '<span class="ctx__kind">项目</span><span class="ctx__label" data-ctx-label>' +
        projName +
        '</span><span class="ctx__chev">' +
        icon('chevron-down') +
        '</span>' +
        '</button>' +
        '<div class="ctx__menu" role="menu">' +
        '<div class="ctx__search">' +
        icon('search') +
        '<input type="text" placeholder="搜索项目" /></div>' +
        '<div class="ctx__group">当前空间下的项目</div>' +
        '<a class="ctx__item is-current" data-name="' +
        projName +
        '" href="' +
        href('project-home') +
        '"><span class="item-icon">' +
        icon('folder') +
        '</span><span class="item-name">' +
        projName +
        '</span><span class="item-check">' +
        icon('check') +
        '</span></a>' +
        '<a class="ctx__item" data-name="API 网关" href="' +
        href('my-projects') +
        '"><span class="item-icon">' +
        icon('folder') +
        '</span><span class="item-name">API 网关</span></a>' +
        '<a class="ctx__item" data-name="计费中心" href="' +
        href('my-projects') +
        '"><span class="item-icon">' +
        icon('folder') +
        '</span><span class="item-name">计费中心</span></a>' +
        '<div class="ctx__footer"><a class="ctx__footer-link" href="' +
        href('my-projects') +
        '">' +
        icon('menu') +
        '<span>查看项目列表</span></a></div>' +
        '</div></div>';
    }
    return '<div class="ctx-switch" data-ctx-root>' + wsMenu + projMenu + '</div>';
  }

  function menuHtml() {
    if (shell === 'admin') return '<div class="topbar__spacer"></div>';
    const items = MENUS[mode];
    if (!items) return '<div class="topbar__spacer"></div>';
    let html = '<nav class="topbar__menu" aria-label="主导航">';
    items.forEach(function (it) {
      html +=
        '<a class="menu-item' +
        (active === it.key ? ' menu-item--active' : '') +
        '" href="' +
        href(it.key) +
        '">' +
        icon(it.icon) +
        '<span>' +
        it.label +
        '</span></a>';
    });
    return html + '</nav>';
  }

  function userHtml(name, initial) {
    return (
      '<div class="topbar__user-wrap" data-user>' +
      '<button class="topbar__user" type="button" aria-haspopup="menu" aria-expanded="false">' +
      '<span class="avatar avatar--brand">' +
      initial +
      '</span>' +
      '<span class="topbar__username">' +
      name +
      '</span>' +
      icon('chevron-down') +
      '</button>' +
      '<div class="user-menu" role="menu">' +
      '<a class="user-menu__item" href="javascript:void(0)">' +
      icon('user') +
      '<span>个人设置</span></a>' +
      '<a class="user-menu__item" href="javascript:void(0)">' +
      icon('lock') +
      '<span>修改密码</span></a>' +
      '<div class="user-menu__sep"></div>' +
      '<a class="user-menu__item user-menu__item--danger" href="javascript:void(0)">' +
      icon('ban') +
      '<span>退出登录</span></a>' +
      '</div>' +
      '</div>'
    );
  }

  function rightIconsHtml() {
    let html = '<div class="topbar__icons">';
    if (shell === 'admin') {
      html +=
        '<a class="icon-btn" href="' +
        href('my-workspaces') +
        '" title="进入工作台">' +
        icon('arrow-left') +
        '<span>进入工作台</span></a>';
      html += '<span class="shell-divider"></span>';
      html += userHtml('管理员', '管');
      return html + '</div>';
    }

    if (mode === 'project') {
      const aiTaskActive = href('ai-task-center').endsWith('/' + currentFile());
      html +=
        '<a class="icon-btn icon-btn--icon-only' +
        (aiTaskActive ? ' icon-btn--active' : '') +
        '" href="' +
        href('ai-task-center') +
        '" title="AI 任务" aria-label="AI 任务">' +
        icon('sparkle') +
        '</a>';
    }
    if (mode === 'workspace' || mode === 'project') {
      html +=
        '<a class="icon-btn icon-btn--icon-only" href="' +
        href('workspace-manage') +
        '" title="空间管理" aria-label="空间管理">' +
        icon('grid') +
        '</a>';
    }
    html +=
      '<a class="icon-btn icon-btn--icon-only" href="' +
      href('system-admin') +
      '" title="系统管理" aria-label="系统管理">' +
      icon('settings') +
      '</a>';
    html += '<span class="shell-divider"></span>';
    html += userHtml('张明', '张');
    return html + '</div>';
  }

  const topbar =
    '<header class="topbar">' +
    logoHtml() +
    '<div class="topbar__divider"></div>' +
    contextHtml() +
    menuHtml() +
    rightIconsHtml() +
    '</header>';

  const ADMIN_SIDE = [
    { items: [{ key: 'dashboard', label: '数据概览', icon: 'gauge' }] },
    {
      title: '组织与权限',
      items: [
        { key: 'users', label: '用户管理', icon: 'user' },
        { key: 'roles', label: '角色管理', icon: 'lock' },
        { key: 'workspaces', label: '空间管理', icon: 'building' },
      ],
    },
    {
      title: '资源管理',
      items: [
        { key: 'files', label: '文件管理', icon: 'folder-open' },
        { key: 'storage-config', label: '存储配置', icon: 'box' },
      ],
    },
    { title: 'AI 能力', items: [{ key: 'ai-config', label: 'AI 配置', icon: 'sparkle' }] },
  ];

  function sideHtml() {
    if (shell !== 'admin') return '';
    let html = '<aside class="side">';
    ADMIN_SIDE.forEach(function (section) {
      if (section.title) {
        html += '<div class="side__group-title">' + section.title + '</div>';
      }
      section.items.forEach(function (it) {
        html +=
          '<a class="menu-item side__item' +
          (active === it.key ? ' menu-item--active' : '') +
          '" href="' +
          href(it.key) +
          '">' +
          icon(it.icon) +
          '<span>' +
          it.label +
          '</span></a>';
      });
    });
    return html + '</aside>';
  }

  const SIDES = {
    ft: [
      { key: 'ft-requirements', label: '需求列表', icon: 'tickets' },
      { key: 'ft-cases', label: '测试用例', icon: 'document' },
      { key: 'ft-reviews', label: '测试评审', icon: 'check-circle' },
      { key: 'ft-plans', label: '测试计划', icon: 'calendar' },
      { key: 'ft-environments', label: '测试环境', icon: 'compass' },
      { key: 'ai-task-center', label: 'AI 任务中心', icon: 'sparkle' },
    ],
    api: [
      { key: 'api-debug', label: '快速调试', icon: 'terminal' },
      { key: 'api-interfaces', label: '接口管理', icon: 'link' },
      { key: 'api-mocks', label: 'Mock 服务', icon: 'cpu' },
      { key: 'api-scenes', label: '测试场景', icon: 'operation' },
      { key: 'api-reports', label: '测试报告', icon: 'data-chart' },
      { key: 'api-schedules', label: '定时任务', icon: 'timer' },
      { group: '项目设置' },
      { key: 'api-environments', label: '环境管理', icon: 'compass' },
      { key: 'api-gitlab', label: 'GitLab 集成', icon: 'connection' },
      { key: 'api-functions', label: '函数管理', icon: 'layers' },
      { key: 'api-components', label: '公共组件', icon: 'box' },
    ],
  };

  function sideItemHtml(it, current) {
    if (it.group) {
      return '<div class="side__group-title">' + it.group + '</div>';
    }
    const isCurrent = href(it.key).endsWith('/' + current);
    return (
      '<a class="menu-item side__item' +
      (isCurrent ? ' menu-item--active' : '') +
      '" href="' +
      href(it.key) +
      '">' +
      icon(it.icon) +
      '<span>' +
      it.label +
      '</span></a>'
    );
  }

  function renderSides() {
    document.querySelectorAll('.split__side[data-side]').forEach(function (el) {
      const def = SIDES[el.getAttribute('data-side')];
      if (!def) return;
      const current = currentFile();
      el.innerHTML = def
        .map(function (it) {
          return sideItemHtml(it, current);
        })
        .join('');
    });

    const labelKeys = {};
    Object.keys(SIDES).forEach(function (name) {
      SIDES[name].forEach(function (it) {
        if (it.key) labelKeys[it.label] = it.key;
      });
    });
    document.querySelectorAll('.split__side .menu-item').forEach(function (el) {
      if (el.tagName === 'A') return;
      const key = labelKeys[el.textContent.trim()];
      if (!key) return;
      const a = document.createElement('a');
      a.className = el.className;
      a.href = href(key);
      a.innerHTML = el.innerHTML;
      el.replaceWith(a);
    });
  }

  function bindTopbarInteractions() {
    function closeAll(except) {
      document.querySelectorAll('[data-ctx].is-open, [data-user].is-open').forEach(function (el) {
        if (el !== except) {
          el.classList.remove('is-open');
          const t = el.querySelector('.ctx__trigger, .ctx__cta, .topbar__user');
          if (t) t.setAttribute('aria-expanded', 'false');
        }
      });
    }

    document.querySelectorAll('[data-ctx]').forEach(function (ctx) {
      const trigger = ctx.querySelector('.ctx__trigger, .ctx__cta');
      if (!trigger) return;
      trigger.addEventListener('click', function (e) {
        e.stopPropagation();
        const willOpen = !ctx.classList.contains('is-open');
        closeAll(ctx);
        ctx.classList.toggle('is-open', willOpen);
        trigger.setAttribute('aria-expanded', String(willOpen));
      });

      const input = ctx.querySelector('.ctx__search input');
      if (input) {
        input.addEventListener('input', function () {
          const q = input.value.trim().toLowerCase();
          ctx.querySelectorAll('.ctx__item[data-name]').forEach(function (item) {
            const name = (item.getAttribute('data-name') || '').toLowerCase();
            item.style.display = !q || name.indexOf(q) !== -1 ? '' : 'none';
          });
        });
      }
    });

    document.querySelectorAll('[data-user]').forEach(function (wrap) {
      const trigger = wrap.querySelector('.topbar__user');
      if (!trigger) return;
      trigger.addEventListener('click', function (e) {
        e.stopPropagation();
        const willOpen = !wrap.classList.contains('is-open');
        closeAll(wrap);
        wrap.classList.toggle('is-open', willOpen);
        trigger.setAttribute('aria-expanded', String(willOpen));
      });
    });

    document.addEventListener('click', function () {
      closeAll(null);
    });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') closeAll(null);
    });
  }

  body.insertAdjacentHTML('afterbegin', topbar + sideHtml());
  renderSides();
  bindTopbarInteractions();
  window.RTIcons.hydrate(document);
})();
