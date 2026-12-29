const $ = id => document.getElementById(id);
const station = 'exam-station/';
const pageSize = 10;
const labels = {
  IDLE: '空闲', MAINTENANCE: '维修中', BUSY: '忙碌', WAITING: '候检', CALLING: '已叫号',
  SERVING: '执行中', DONE: '已完成', ASSIGNED: '已分诊', REASSIGNED: '已改派',
  MANUAL_REVIEW: '需人工核实，禁止整单自动退款', REQUEST_CANCEL: '待核实撤销，尚未退款',
  RETRY: '重派未确认，请按原键重试', ALL_OFF_DUTY: '全部离岗',
  ALL_EQUIPMENT_MAINTENANCE: '全部维修', ALL_UNAVAILABLE: '全部不可用',
  NO_EQUIPMENT: '无关联仪器', DISABLED: '项目已停用'
};
const label = value => labels[value] || value || '';
const time = value => value ? new Date(value).toLocaleString('zh-CN', {hour12:false}) : '—';
let token = '', doctorId, machine, page = 1, view = 'WAITING', busy = false;
let reportId, fileId;
const pendingKeys = new Map();

function node(tag, text, className) {
  const el = document.createElement(tag);
  el.textContent = text;
  if (className) el.className = className;
  return el;
}

function button(text, action, disabled = false) {
    const el = node('button', text);
    el.className = 'h-btn h-btn--outline h-btn--small';
    el.disabled = disabled;
    el.onclick = job(action);
    return el;
}

function job(action) {
  return async event => {
    event.preventDefault();
    if (busy) return;
    busy = true;
    $('error').textContent = $('modalError').textContent = '';
    $('status').textContent = '正在同步…';
    const area = $('modal').open ? $('modal') : $('desk');
    area.inert = true;
    try {
      await action();
    } catch (error) {
      $($('modal').open ? 'modalError' : 'error').textContent = error.message;
    } finally {
      area.inert = false;
      busy = false;
      $('status').textContent = $('desk').hidden ? '尚未连接' : '上次刷新 ' + (lastSync || '—');
    }
  };
}

async function api(path, body, key) {
  const headers = {Authorization: 'Bearer ' + token};
  if (key) headers['Idempotency-Key'] = key;
  if (body && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(body);
  }
  let response, result;
  try {
    response = await fetch('/api/li/v1/' + path, {
      headers, body, method: key ? 'POST' : 'GET',
      redirect:'error', cache:'no-store', signal: AbortSignal.timeout(105000)
    });
    result = await response.json();
    } catch {
      throw Error(key ? '操作结果未知，请核实后重试同一操作，勿重复办理。' : '读取失败，请检查服务连接并刷新。');
    }
  if (response.status === 401) {
    if (window.SiteAuth && typeof window.SiteAuth.goLogin === 'function') window.SiteAuth.goLogin();
    else window.location.replace('http://101.132.170.185/login');
    throw Error('登录已失效，请重新登录。');
  }
  if (!response.ok || result.code !== 200) {
    throw Error((result.message || '操作失败') + (result.traceId ? ' · 追踪号 ' + result.traceId : ''));
  }
  return result.data;
}

// 同一请求失败时保留原键，成功后复叫等下一次操作使用新键。
async function write(path, body, signature = JSON.stringify(body)) {
  const id = path + ':' + signature;
  if (!pendingKeys.has(id)) pendingKeys.set(id, crypto.getRandomValues(new Uint32Array(4)).join('-'));
  const data = await api(path, body, pendingKeys.get(id));
  if (!data?.tasks?.some(task => task.status === 'RETRY')) pendingKeys.delete(id);
  return data;
}

function notify(message) {
  $('notice').hidden = false;
  $('notice').replaceChildren(message);
}

function outcome(task) {
  return ['分项 ' + task.examRequestId, label(task.status), task.equipmentId && '仪器 ' + task.equipmentId,
    label(task.reason)].filter(Boolean).join(' · ');
}

function details(title, text) {
  const el = node('div', title);
  el.append(node('small', text));
  return el;
}

function entry(task) {
  const row = node('div', '', 'li-entry');
  if ('started' in task) {
    row.append(details('总单 ' + task.examOrderId + ' · 分项 ' + task.examRequestId,
      label(task.reason) + ' · ' + (task.started ? labels.MANUAL_REVIEW : labels.REQUEST_CANCEL)));
    return row;
  }
  const title = '#' + task.queueNumber + '　' + task.itemName + ' · ' + label(task.queueState);
  row.append(details(title, '分项 ' + task.examRequestId + ' · 挂号 ' + task.registrationId +
    ' · 仪器 ' + task.equipmentId + ' · 签到 ' + time(task.checkInTime) +
    (task.callTime ? ' · 叫号 ' + time(task.callTime) : '')));
  const act = (path, name) => button(name, async () => {
    if (path !== 'recall' && !confirm(name + '？\n' + title + '\n分项 ' + task.examRequestId)) return;
    await write(station + task.examRequestId + '/' + path, {});
    notify('分项 ' + task.examRequestId + ' · ' + name + '成功');
    await refresh();
  });
  if (task.queueState === 'CALLING' && ready()) {
    row.append(act('recall','复叫'), act('skip','过号'), act('start','开始检查'));
  }
  if (task.queueState === 'SERVING' && task.examState === 'EXECUTING') {
    row.append(button('录入结果', () => {
      if (reportId !== task.examRequestId) resetReport();
      reportId = task.examRequestId;
      $('subject').textContent = title + ' · 分项 ' + reportId + ' · 挂号 ' + task.registrationId;
      openForm('report','提交检查检验结果');
    }));
  }
  return row;
}

function ready() {
  return machine?.onDuty && machine.state === 'IDLE';
}

function list(id, rows, empty) {
  $(id).replaceChildren(...(rows.length ? rows.map(entry) : [node('div', empty, 'li-empty')]));
}

async function change(body, name, retry = false) {
  if (!retry && !confirm('仪器 ' + body.equipmentId + ' 确认' + name + '？\n报修或离岗会触发改派，无可用仪器时进入撤销核实。')) return;
  const key = 'retry-' + body.equipmentId + '-' + body.event;
  const batch = await write(station + 'equipment/state', body);
  $(key)?.remove();
  const lines = ['仪器 ' + body.equipmentId + ' · ' + name + '已处理'];
  if (batch.manualIntervention) lines.push('已有执行中检查，请人工处理。');
  notify(lines.concat(batch.tasks.map(outcome)).join('\n'));
  if (batch.tasks.some(t => t.status === 'RETRY')) {
    const retryButton = button('仪器 ' + body.equipmentId + ' · ' + name + '后重派原键重试',
      () => change(body, name, true));
    retryButton.id = key;
    $('retries').append(retryButton);
  }
  await refresh();
}

function renderMachines(machines, current) {
  $('machines').replaceChildren(...machines.map(m => {
    const el = button('', () => refresh(m.equipmentId, view, 1));
    el.classList.add('li-machine-card');
    el.append(details(m.name + ' · ' + m.equipmentId, (m.location || '位置未设置') +
      ' · ' + label(m.state) + (m.onDuty ? ' · 在岗' : ' · 离岗') + ' · 候检 ' + m.waitingCount));
    el.setAttribute('aria-pressed', m === machine);
    return el;
  }));
  if (!machine) $('machines').append(node('p','暂无绑定的值班仪器','li-empty'));
  $('selected').textContent = machine?.name || '未绑定仪器';
  $('call').disabled = !ready() || current.length > 0 || !machine.waitingCount;
  $('call').title = !machine ? '暂无绑定的值班仪器'
    : !machine.onDuty ? '当前仪器未在岗，请先返岗'
    : machine.state === 'MAINTENANCE' ? '仪器维修中，不能叫号'
    : machine.state === 'BUSY' ? '仪器正在执行检查，请先完成当前检查'
    : current.length > 0 ? '当前还有叫号中或执行中的检查'
    : !machine.waitingCount ? '当前仪器没有候检患者'
    : '';
  $('events').replaceChildren();
  if (!machine) return;
  const equipmentId = machine.equipmentId;
  const eventButton = (event, name) => button(name, () => change({equipmentId,event},name));
  $('events').append(machine.state === 'MAINTENANCE' ? eventButton('RESTORE','维修完成') : eventButton('REPAIR','报修'),
    machine.onDuty ? eventButton('LEAVE','离岗') : eventButton('RETURN','返岗'));
}

let lastSync;
async function refresh(id = machine?.equipmentId, nextView = view, nextPage = page) {
  const machines = await api(station + 'equipment');
  const selected = machines.find(m => m.equipmentId === id) || machines[0];
  const filter = selected ? '&equipmentId=' + encodeURIComponent(selected.equipmentId) : '';
  const tasks = station + 'tasks?view=';
  const [current, rows] = await Promise.all([
    selected ? api(tasks + 'CURRENT' + filter) : [],
    nextView === 'PENDING' ? api(station + 'pending-cancellations') :
      api(tasks + nextView + filter + '&page=' + nextPage + '&size=' + pageSize)
  ]);
  machine = selected;
  view = nextView;
  page = nextPage;
  renderMachines(machines, current);
  list('current', current, '暂无叫号或执行中的检查');
  list('tasks', rows, {WAITING:'暂无候检任务', HISTORY:'暂无执行记录', PENDING:'暂无待核实撤销的分项'}[view]);
  document.querySelectorAll('[data-view]').forEach(el => el.setAttribute('aria-pressed', el.dataset.view === view));
  $('pages').hidden = view === 'PENDING';
  $('prev').disabled = page === 1;
  $('next').disabled = rows.length < pageSize;
  $('page').textContent = '第 ' + page + ' 页';
  lastSync = new Date().toLocaleTimeString('zh-CN', {hour12:false});
  $('retryBoot').hidden = true;
}

$('refresh').onclick = job(() => refresh());
$('prev').onclick = job(() => refresh(undefined, view, page - 1));
$('next').onclick = job(() => refresh(undefined, view, page + 1));
document.querySelectorAll('[data-view]').forEach(el => {
  el.onclick = job(() => refresh(undefined, el.dataset.view, 1));
});
$('call').onclick = job(async () => {
  const ticket = await write('exam-queue/call', {equipmentId:machine.equipmentId, doctorId});
  notify('已叫号 · #' + ticket.queueNumber + ' · 分项 ' + ticket.examRequestId);
  await refresh();
});

function openForm(id, title) {
  $('heading').textContent = title;
  $('arrival').hidden = id !== 'arrival';
  $('report').hidden = id !== 'report';
  $('modalError').textContent = '';
  $('modal').showModal();
}
$('close').onclick = () => $('modal').close();
document.querySelectorAll('[data-modal-close]').forEach(el => { el.onclick = () => { if (!busy) $('modal').close(); }; });
$('modal').oncancel = event => { if (busy) event.preventDefault(); };
$('receive').onclick = () => openForm('arrival', '接收检查分项');
$('mode').onchange = () => {
  $('regLabel').hidden = $('reg').disabled = $('mode').value === 'assign';
};
$('arrival').onsubmit = job(async () => {
  const mode = $('mode').value;
  const body = {examRequestId:$('request').value};
  if (mode !== 'assign') body.registrationId = $('reg').value;
  const path = mode === 'arrival' ? station + mode : 'exam-queue/' + mode;
  const data = await write(path, body);
  $('modal').close();
  $('arrival').reset();
  $('mode').onchange();
  notify(mode === 'arrival' ? outcome(data) : mode === 'enqueue' ?
    '分项 ' + data.examRequestId + ' 已入队 · #' + data.queueNumber :
    '分项 ' + data.examRequestId + ' 已分配至仪器 ' + data.equipmentId + ' · ' + data.assignReason);
  await refresh(data.equipmentId, 'WAITING', 1);
});

function resetReport() {
  $('report').reset();
  fileId = reportId = undefined;
  $('fileStatus').textContent = '提交时先上传附件，再保存结果。提交后不可覆盖。';
}
$('file').onchange = () => {
  fileId = undefined;
  $('fileStatus').textContent = '附件待上传';
};
$('report').onsubmit = job(async () => {
  const examResult = $('result').value.trim();
  const file = $('file').files[0];
  if (!examResult || new TextEncoder().encode(examResult).length > 65535) throw Error('请填写结果，最多 65535 字节。');
  if (!file?.size) throw Error('请上传非空报告文件。');
  if (!confirm('确认提交分项 ' + reportId + ' 的结果？提交后不可覆盖。')) return;
  if (!fileId) {
    const form = new FormData();
    form.append('file', file);
    const uploaded = await write(station + reportId + '/report', form, JSON.stringify([file.name,file.size,file.lastModified]));
    fileId = uploaded.resultFileId;
    $('fileStatus').textContent = '已上传文件 ' + fileId + '，可重试提交结果。';
  }
  const saved = await write('exam-results', {
    examRequestId:reportId, examResult, resultFileId:fileId, executorDoctorId:doctorId
  });
  notify('分项 ' + reportId + ' · ' + label(saved.examState) + ' · 报告文件 ' + fileId);
  resetReport();
  $('modal').close();
  await refresh(undefined, 'HISTORY', 1);
});

$('retryBoot').onclick = () => window.location.reload();
(async function autoConnect() {
  try {
    const account = await SiteAuth.session();
    if (!account) {
      SiteAuth.goLogin();
      return;
    }
    if (!SiteAuth.hasRole(account, 'EXAM_DOCTOR')) {
      window.location.replace(SiteAuth.hasRole(account, 'ADMIN')
        ? SiteAuth.equipmentPath : SiteAuth.loginUrl());
      return;
    }
    SiteAuth.applyHeader(account);
    SiteAuth.bindLogout();
    token = SiteAuth.token();
    doctorId = String(account.doctorId);
    $('desk').hidden = false;
    $('refresh').disabled = false;
    $('identity').textContent = account.displayName + ' · 医生 ' + doctorId;
    $('status').textContent = '正在读取…';
    try {
      await refresh();
      $('error').textContent = '';
      $('retryBoot').hidden = true;
      $('status').textContent = '上次刷新 ' + (lastSync || '—');
    } catch (error) {
      $('error').textContent = error.message;
      $('retryBoot').hidden = false;
      $('status').textContent = '读取失败';
    }
  } catch (error) {
    $('error').textContent = error.message;
    $('retryBoot').hidden = false;
  }
})();
