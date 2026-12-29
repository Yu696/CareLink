'use strict';
const el = id => document.getElementById(id);
const dialog = el('drawer');
let token = '', rows = [], current = null, busy = false;
const pendingKeys = new Map();

function requestSignature(method, path, body) {
  return method + '|' + path + '|' + JSON.stringify(body === undefined ? null : body);
}

/**
 * 与管理接口通信：使用当前 ADMIN 工作站会话的 Bearer 令牌。
 * 不确定结果（网络异常、5xx）时保留原 Idempotency-Key，同路径同载荷再次提交会复用该键；
 * 明确的 4xx 拒绝才丢弃该键。
 */
async function api(path = '', method = 'GET', body) {
  const headers = {Authorization: 'Bearer ' + token, Accept: 'application/json'};
  let signature = null, idemKey = null;
  if (method !== 'GET') {
    signature = requestSignature(method, path, body);
    if (!pendingKeys.has(signature)) {
      pendingKeys.set(signature, Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-'));
    }
    idemKey = pendingKeys.get(signature);
    headers['Idempotency-Key'] = idemKey;
  }
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let res, result = null;
  try {
    res = await fetch('/api/li/v1/admin/medical-equipments' + path, {
      method, headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      cache: 'no-store', redirect: 'error'
    });
  } catch (error) {
    throw new Error('无法连接服务，操作结果未知；请先核对仪器列表后再重试同一操作');
  }
  try { result = await res.json(); } catch (ignore) {}
  if (res.status === 401) {
    if (window.SiteAuth && typeof window.SiteAuth.goLogin === 'function') window.SiteAuth.goLogin();
    else window.location.replace('http://101.132.170.185/login');
    throw new Error('登录已失效，请重新登录');
  }
  if (!res.ok || !result || result.code !== 200) {
    let message = result && result.message ? result.message : ('操作失败（HTTP ' + res.status + '）');
    if (result && result.traceId) message += ' · 追踪号 ' + result.traceId;
    const error = new Error(message);
    error.httpStatus = res.status;
    if (idemKey && ((res.status >= 400 && res.status < 500)
        || (res.status < 500 && result && result.code !== 200))) {
      pendingKeys.delete(signature);
    }
    throw error;
  }
  if (idemKey) pendingKeys.delete(signature);
  return result.data;
}

function job(work) {
  return async event => {
    event.preventDefault();
    if (busy) return;
    busy = true;
    el('error').textContent = '';
    el('message').textContent = '正在同步…';
    try {
      await work(event);
      el('message').textContent = '已连接 · ' + rows.length + ' 台仪器';
    } catch (err) {
      el('message').textContent = err.message;
      el('error').textContent = err.message;
    } finally { busy = false; }
  };
}

function state(m) {
  if (!m.enabled) return '已停用';
  if (m.equipState === 'MAINTENANCE') return '维修中';
  if (!m.assignable) return '未在岗';
  return m.equipState === 'BUSY' ? '忙碌' : '空闲';
}

function node(tag, text, style = '') {
  const n = document.createElement(tag);
  n.textContent = text;
  n.className = style;
  return n;
}

function render() {
  const q = el('search').value.trim().toLowerCase(), filter = el('filter').value;
  const visible = rows.filter(m => [m.equipName,m.equipCode,m.equipType,m.departmentId].some(
    v => v.toLowerCase().includes(q)) && (!filter || (filter === '可分配' ? m.assignable : state(m) === filter)));
  el('rows').replaceChildren();
  for (const m of visible) {
    const tr = document.createElement('tr');
    const first = node('td',m.equipName);
    first.append(node('small',m.equipCode));
    const status = node('td','');
    const tone = m.assignable ? 'success' : m.equipState === 'MAINTENANCE' ? 'warning' : 'info';
    status.append(node('span',state(m),'status-tag status-tag--' + tone));
    const actions = node('td',''), edit = node('button','管理','plain');
    edit.onclick = job(async () => show(await api('/'+m.equipmentId)));
    actions.append(edit);
    tr.append(first,node('td',m.departmentId+' · '+m.equipType),node('td',m.location || '—'),
      node('td',m.dutyDoctorId || '未绑定'),status,node('td',m.waitingCount),actions);
    el('rows').append(tr);
  }
  el('total').textContent = visible.length ? '显示 '+visible.length+' 台，当前可分配 '+visible.filter(m=>m.assignable).length+' 台' : '没有符合条件的仪器';
}

function show(data) {
  current = data?.equipment;
  el('heading').textContent = current ? '管理仪器 · '+current.equipCode : '新增仪器';
  el('extra').hidden = !current;
  el('hint').hidden = !!current;
  const form = el('profile');
  for (const input of form.querySelectorAll('input')) input.value = current?.[input.name] ?? '';
  form.elements.departmentId.readOnly = !!current;
  if (current) {
    el('doctorId').value = current.dutyDoctorId || '';
    el('unbind').disabled = !current.dutyDoctorId;
    el('project').value = '';
    el('projects').replaceChildren();
    for (const id of data.medicalTechnologyIds) {
      const remove = node('button','项目 '+id+' · 解除','plain');
      remove.onclick = job(async () => {
        if (confirm('解除项目 '+id+' 与本仪器的关联？')) await save('/projects/'+id,{enabled:false});
      });
      el('projects').append(remove);
    }
    el('toggle').textContent = current.enabled ? '停用仪器' : '启用仪器';
    el('toggle').className = current.enabled ? 'h-btn h-btn--danger h-btn--small' : 'h-btn h-btn--primary h-btn--small';
    el('status').textContent = state(current)+' · 未完成 '+current.waitingCount+' 人';
  }
  if (!dialog.open) dialog.showModal();
}

async function reload() { rows = await api(); render(); }
async function save(path, body, method = 'PUT') {
  const data = await api((current ? '/'+current.equipmentId : '')+path,method,body);
  show(data);
  await reload();
}
el('reload').onclick = job(reload);
el('search').oninput = el('filter').onchange = render;
el('add').onclick = () => { if (!busy) { el('error').textContent=''; show(null); } };
el('close').onclick = () => { if (!busy) dialog.close(); };
dialog.oncancel = e => { if (busy) e.preventDefault(); };
el('profile').onsubmit = job(() => save('',Object.fromEntries(new FormData(el('profile'))),current?'PUT':'POST'));
el('doctor').onsubmit = job(() => save('/doctor/'+el('doctorId').value));
el('unbind').onclick = job(async () => { if (confirm('解除当前值守医生？')) await save('/doctor',undefined,'DELETE'); });
el('link').onsubmit = job(() => save('/projects/'+el('project').value,{enabled:true}));
el('toggle').onclick = job(async () => {
  if (!current.enabled || confirm('停用后将停止接收新患者，确认停用？')) await save('/enabled',{enabled:!current.enabled});
});
el('retryBoot').onclick = () => window.location.reload();

(async function autoConnect() {
  try {
    const account = await SiteAuth.session();
    if (!account) {
      SiteAuth.goLogin();
      return;
    }
    if (!SiteAuth.hasRole(account, 'ADMIN')) {
      window.location.replace('/exam/index.html');
      return;
    }
    SiteAuth.applyHeader(account);
    SiteAuth.bindLogout();
    token = SiteAuth.token();
    el('retryBoot').hidden = true;
    el('workspace').hidden = el('add').disabled = false;
    el('exit').hidden = false;
    try {
      await reload();
      el('message').textContent = '已连接 · ' + rows.length + ' 台仪器';
    } catch (error) {
      el('message').textContent = error.message;
      el('error').textContent = error.message;
    }
  } catch (error) {
    el('message').textContent = error.message;
    el('error').textContent = error.message;
    el('retryBoot').hidden = false;
  }
})();
