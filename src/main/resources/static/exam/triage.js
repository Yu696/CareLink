const $ = id => document.getElementById(id);
const desk = location.pathname.endsWith('/desk.html');
const scope = desk ? '各科室' : '本科室';
const base = desk ? '/api/li/v1/exam-station/desk' : '/api/li/v1/exam-station/triage';
const names = {
  READY:'已签到 · 待分诊', UNSIGNED:'未签到', UNVERIFIED:'待核验签到', UNKNOWN:'签到核验失败',
  HOLD:'待撤销核实', WAITING:'候检', CALLING:'叫号中', SERVING:'检查中', EXECUTING:'检查中',
  DONE:'已完成', ASSIGNED:'已分配', REQUEST_CANCEL:'待撤销核实，未退款', MANUAL_REVIEW:'需人工核实'
};
const reasons = {
  ALL_EQUIPMENT_MAINTENANCE:'仪器全部维修', ALL_OFF_DUTY:'值守医生全部离岗',
  ALL_UNAVAILABLE:'全部不可用', DISABLED:'项目已停用', NO_EQUIPMENT:'未关联有效仪器'
};
const retries = new Map();
let pay = '', page = 1, patient = '', busy = false, pending;
const el = (tag, text, cls) => {
  const node = document.createElement(tag);
  if (text != null) node.textContent = text;
  if (cls) node.className = cls;
  return node;
};

async function api(path, body, key) {
  const headers = {Authorization:'Bearer ' + SiteAuth.token()};
  if (body) {
    headers['Content-Type'] = 'application/json';
    if (key) headers['Idempotency-Key'] = key;
  }
  const response = await fetch(base + path, {
    method:body ? 'POST' : 'GET', headers, body:JSON.stringify(body),
    redirect:'error', cache:'no-store', signal:AbortSignal.timeout(body ? 300000 : 60000)
  });
  if (desk && [401,403].includes(response.status)) {
    $('board').hidden = true;
    $('rows').replaceChildren();
    $('receipt').textContent = '';
    $('scope').textContent = '当前账号无分诊权限或已离岗';
    if (response.status === 401) SiteAuth.goLogin();
    throw Error('分诊会话失效或无权访问');
  }
  if (response.status === 401) {
    SiteAuth.goLogin();
    throw Error('登录已过期');
  }
  const result = await response.json();
  if (!response.ok || result.code !== 200) throw Error(result.message || '服务请求失败');
  return result.data;
}

function details(items) {
  const table = el('table');
  const head = table.createTHead().insertRow();
  for (const name of ['检查项目','分项 ID',...(desk && pending ? [] : ['签到时间']),'分配仪器','排号','完成状态']) head.append(el('th', name));
  if (desk && !pending) head.append(el('th','执行医生 / 结果'));
  const body = table.createTBody();
  for (const item of items) {
    const row = body.insertRow();
    const time = item.checkedInAt ? new Date(item.checkedInAt).toLocaleString('zh-CN') : '—';
    for (const text of [item.itemName,item.examRequestId,...(desk && pending ? [] : [time]),item.equipmentName || '—',item.queueNumber ?? '—']) {
      row.insertCell().textContent = text;
    }
    const cls = item.state === 'DONE' ? 'ok' : ['UNKNOWN','HOLD','UNSIGNED'].includes(item.state) ? 'warn' : '';
    const status = row.insertCell();
    status.append(el('span', names[item.state] || item.state, 'pill '+cls));
    if (desk && !pending) {
      const info = row.insertCell();
      info.append(el('small',item.doctor ? '医生 '+item.doctor : '—'),el('div',item.result || '待回报'));
      if (item.finishTime) info.append(el('small',localTime(item.finishTime)));
    }
    if (item.holdReason) status.append(el('small', reasons[item.holdReason] || item.holdReason));
  }
  return table;
}

const localTime = time => new Date(time).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false});
const submissions = {NOT_SUBMITTED:'未提交',SUBMITTING:'提交中',SUBMITTED:'已提交',FAILED:'生成失败'};
function submitButton(order, actions) {
  const submitted = order.submission === 'SUBMITTED';
  const button = el('button',order.canSubmit ? (order.submission === 'FAILED' ? '重新提交' : '提交结果') :
    submissions[order.submission], 'h-btn h-btn--primary h-btn--small');
  button.disabled = !order.canSubmit;
  if (submitted) button.classList.add('sent');
  if (order.completed === order.items.length && !order.canSubmit && order.submission === 'NOT_SUBMITTED')
    actions.append(el('small','等待结果回写确认'));
  button.onclick = () => work(async () => {
    if (!confirm('确认提交患者 '+order.patientId+' 的缴费单 '+order.payOrderNo+' 全部结果，并生成 AI 辅助诊断建议？')) return;
    const receipt = $('receipt');
    receipt.hidden=false;
    receipt.textContent='正在提交，请勿重复操作…';
    try {
      const status=await api('/'+order.ticket+'/submit?version='+order.version,{});
      receipt.className=status==='SUBMITTED'?'':'warn';
      receipt.textContent=status==='SUBMITTED'?'结果已提交，辅助诊断建议已保存，供门诊医生参考。':'生成失败，检查结果已保留，请核实后重试。';
    } catch (err) { receipt.className='warn'; receipt.textContent=err.message; }
    await load();
  });
  actions.append(button);
}
function render(order) {
  const {patientId,registrationId,examOrderId,items,completed} = order;
  const row = $('rows').insertRow();
  const who = row.insertCell();
  if (desk) who.append(el('b','#'+String(order.number).padStart(3,'0'),'ticket'),el('small',localTime(order.signed)));
  who.append(el('strong','患者 '+patientId),el('small','挂号 '+registrationId));
  const bill = row.insertCell();
  if (desk) bill.append(el('strong',order.payOrderNo),el('small','总单 '+examOrderId),el('small',items.map(i=>i.itemName).join('、')));
  else bill.textContent = examOrderId;
  const bar = el('progress');
  bar.max = items.length;
  bar.value = completed;
  row.insertCell().append(el('b',completed+' / '+items.length+' 已完成'),bar);
  const ready = items.filter(item => item.state === 'READY');
  const held = items.some(item => item.state === 'HOLD');
  const state = row.insertCell();
  const counts = new Map();
  for (const item of items) counts.set(item.state,(counts.get(item.state)||0)+1);
  for (const [key,count] of counts) state.append(el('small',(names[key]||key)+' × '+count));
  if (desk && order.status === 'TRIAGING') state.append(el('b','正在分诊'));
  if (desk && order.status === 'PARTIAL') state.append(el('b','部分分诊，请核实'));
  const actions = el('div',null,'actions');
  row.insertCell().append(actions);
  const extra = $('rows').insertRow();
  extra.className = 'details';
  extra.hidden = true;
  const cell = extra.insertCell();
  cell.colSpan = 5;
  cell.append(details(items));
  const toggle = el('button','查看项目','h-btn h-btn--outline h-btn--small');
  toggle.setAttribute('aria-expanded','false');
  toggle.onclick = () => {
    extra.hidden = !extra.hidden;
    toggle.textContent = extra.hidden ? '查看项目' : '收起';
    toggle.setAttribute('aria-expanded', String(!extra.hidden));
  };
  actions.append(toggle);
  if (!pending) {
    if (desk) submitButton(order,actions);
    return;
  }
  const run = el('button','一键 AI 分诊 ('+ready.length+')','h-btn h-btn--primary h-btn--small');
  run.disabled = held || !ready.length || order.status === "TRIAGING";
  run.onclick = () => work(async () => {
    const message = '患者 '+patientId+' · 挂号 '+registrationId+' · 总单 '+examOrderId+
      '\n仅分诊'+scope+'已签到的 '+ready.length+' 项，其他项目保持原状。\n'+
      ready.map(i => i.itemName+'（'+i.examRequestId+'）').join('\n');
    if (!confirm(message)) return;
    const body = {patientId,registrationId,examOrderId,requestIds:ready.map(i=>i.examRequestId)};
    if (!retries.has(examOrderId)) retries.set(examOrderId, crypto.getRandomValues(new Uint32Array(4)).join('-'));
    const receipt = $('receipt');
    receipt.hidden = false;
    receipt.className = '';
    receipt.textContent = '总单 '+examOrderId+' 正在逐项分诊，请勿重复提交…';
    try {
      const results = desk ? await api('/'+order.ticket+'/assign?version='+order.version,{}) :
        await api('/dispatch',body,retries.get(examOrderId));
      const failed = results.some(r=>r.status !== 'ASSIGNED');
      if (!failed) retries.delete(examOrderId);
      receipt.className = failed ? 'warn' : '';
      receipt.textContent = '总单 '+examOrderId+' · 分诊回执\n'+results.map(r=>{
        const text = r.status === 'ASSIGNED' ? '已分配仪器 '+r.equipmentId :
          names[r.status] || (r.status === 'FAILED' ? '失败，可核实后重试' : '跳过');
        return '分项 '+r.examRequestId+' · '+text+(r.message ? ' · '+(reasons[r.message] || r.message) : '');
      }).join('\n');
    } catch (error) {
      receipt.className = 'warn';
      receipt.textContent = '分诊结果未确认，请刷新核实后重试。'+error.message;
    }
    await load();
  });
  actions.append(run);
}

async function load() {
  pending = location.hash !== '#progress';
  $('rows').replaceChildren();
  $('stamp').textContent = '正在读取…';
  $('prev').disabled = $('next').disabled = true;
  $('page').textContent = '第 '+page+' 页';
  $('hint').textContent = pending ? '按总单展示'+scope+'待处理分项，按分项核验签到回执，仅分配已确认的项目。核验失败请刷新。' :
    '按挂号和总单分别统计'+scope+'有效项目。展开查看每项状态，签到核验请切换至分诊台。';
  $(pending ? 'progressTab':'triageTab').removeAttribute('aria-current');
  $(pending ? 'triageTab':'progressTab').setAttribute('aria-current','page');
  const query = new URLSearchParams({page, pending});
  if (patient) query.set('patientId',patient);
  if (desk) {
    $('submission').hidden = pending;
    if (!pending && $('submission').value) query.set('submission',$('submission').value);
    if (pay) query.set('payOrderNo',pay);
    $('title').textContent = pending ? '统一分诊台' : '检查进度与结果提交';
    const report = await api('/sync',{});
    $('hint').textContent = (pending ? '全部项目签到后按签到时间排序，每张缴费单一个分诊号。' :
      '每项检查完成且回写成功后，可提交本单结果并生成 AI 辅助诊断建议。') +
      (report.errors ? ' 有 '+report.errors+' 单签到核验失败，稍后自动重试。' : '') +
      (report.more ? ' 正在分批同步其余缴费单。' : '');
  }
  const data = await api('?'+query);
  if (desk) for (const key of ['today','waiting','assigned','submitted']) $(key).textContent=data.counts[key];
  for (const order of data.orders) render(order);
  if (!data.orders.length) {
    const cell = $('rows').insertRow().insertCell();
    cell.colSpan = 5;
    cell.textContent = '暂无符合条件的检查单';
  }
  $('prev').disabled = page <= 1;
  $('next').disabled = !data.hasNext;
  $('stamp').textContent = '更新于 '+new Date().toLocaleTimeString('zh-CN');
}

async function work(task) {
  if (busy) return;
  busy = $('board').inert = true;
  $('error').textContent = '';
  try { await task(); }
  catch (err) {
    $('error').textContent = err.message+' · 请刷新重试';
    $('stamp').textContent = '未更新';
  } finally {
    busy = $('board').inert = false;
    if (pending !== undefined && pending !== (location.hash !== '#progress')) switchTab();
  }
}
function switchTab() {
  work(() => { page = 1; $('receipt').hidden = true; return load(); });
}
$('search').onsubmit = event => {
  event.preventDefault();
  patient = $('patient').value;
  if (desk) pay = $('pay').value.trim();
  switchTab();
};
$('reset').onclick = () => { patient = $('patient').value = ''; if (desk) { pay = $('pay').value = ''; $('submission').value=''; } switchTab(); };
$('prev').onclick = () => work(() => { page--; return load(); });
$('next').onclick = () => work(() => { page++; return load(); });
$('refresh').onclick = () => work(load);

work(async () => {
  if (!desk) await import('/li/assets/shell.js');
  await import('/li/assets/site-auth.js');
  const account = await SiteAuth.session();
  if (!account) return SiteAuth.goLogin();
  if (!SiteAuth.hasRole(account,'EXAM_DOCTOR')) throw Error('请使用有检查岗位权限的账号');
  if (!desk) SiteAuth.applyHeader(account);
  else $('doctor').textContent = account.displayName || account.username;
  SiteAuth.bindLogout();
  $('scope').textContent = (desk ? '全科室 · 每 30 秒自动更新' : '本科室') + ' · 仅展示已缴费、未撤销的检查项目';
  $('board').hidden = false;
  window.addEventListener('hashchange',switchTab);
  window.addEventListener('pageshow', event => { if (event.persisted) location.reload(); });
  if (desk) setInterval(() => {
    if (!document.hidden && !$('board').hidden && !document.querySelector('.details:not([hidden])')) work(load);
  },30000);
  await load();
});
