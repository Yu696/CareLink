'use strict';
const el = id => document.getElementById(id);
const dialog = el('drawer');
let token = '', rows = [], current = null, busy = false;

async function api(path = '', method = 'GET', body) {
  const headers = {Authorization: 'Bearer ' + token};
  if (method !== 'GET') {
    headers['Idempotency-Key'] = Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-');
  }
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch('/api/li/v1/admin/medical-equipments' + path, {
    method, headers, body: JSON.stringify(body), cache: 'no-store', redirect: 'error'
  });
  const result = await res.json();
  if (!res.ok || result.code !== 200) throw Error(result.message || '操作失败，请刷新状态');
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
      const hint = err instanceof TypeError || err instanceof SyntaxError ? '连接异常，请先刷新核对保存结果。' : err.message;
      el('message').textContent = hint;
      el('error').textContent = hint;
      if (el('workspace').hidden) token = '';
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
    status.append(node('span',state(m),m.assignable ? 'badge good' : 'badge'));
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
    el('toggle').className = current.enabled ? 'warn' : '';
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
el('access').onsubmit = job(async () => {
  token = el('token').value.trim();
  el('token').value = '';
  await reload();
  el('token').parentElement.hidden = el('access').querySelector('button').hidden = true;
  el('workspace').hidden = el('add').disabled = el('exit').hidden = false;
});
el('exit').onclick = () => location.reload();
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
