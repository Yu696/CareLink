<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, computed, nextTick } from 'vue'
import { request, tokenKey, expireSession } from './api'

import { useRouter } from 'vue-router'
import { useSession } from './session'
import { usePatient } from './shared/patient'
import PatientPicker from './shared/PatientPicker.vue'
import { canOpen } from './shared/pages'
import { ChatLineRound, CircleCheck, Plus } from '@element-plus/icons-vue'

const router = useRouter()
const account = useSession()
const people = usePatient()
const has = (path:string) => canOpen(path,account.user?.roles || [])
const patient = computed(() => people.patientId)
const payment = ref('')
type Session={sessionId:string,title:string,status:string,latestResultId?:string}
type Message={messageId:string,role:string,content:string,status:string}
type Symptom={symptomId:string,symptomName:string,presenceStatus:string,duration?:string,description?:string}
type Screening={
  riskRecordId:string,riskLevel:string,actionType:string,warningContent?:string,nextStep?:string,acknowledgedAt?:string
  riskReason?:string,riskEvidence?:string[],missingInformation?:string[],recommendedDepartment?:string,allowRoutineRegistration?:boolean
}
type State={items:Symptom[],inputVersion:number,confirmedVersion?:number,risk?:Screening}
type Choice={departmentId:string,departmentName?:string,doctorId?:string,doctorName?:string,doctorTitle?:string,recommendReason:string}
type Direction={name:string,matched:string[],source:string,demo:boolean}
type Recommendation={resultId:string,resultStatus:string,appointmentEnabled:boolean,symptomSummary?:string,directions?:Direction[],departments:Choice[],doctors:Choice[]}
type Offer={scheduleId:string,doctorName:string,workDate:string,shiftPeriodName:string,registrationFee:number,slots:{slotId:string,startTime:string,available:boolean,remainingCount:number}[]}
const availability=ref<Record<string,string>>({})
const choiceKey=(c:Choice)=>c.departmentId+'-'+c.doctorId
const lastDescription=computed(()=>messages.value.slice().reverse().find(m=>m.role==='USER')?.content)

const sessions=ref<Session[]>([]), session=ref('')
const state=ref<State>(), messages=ref<Message[]>([]), reply=ref(''), prompt=ref(''), thread=ref<HTMLElement>()
const busy=ref(false), error=ref(''), progress=ref(''), editId=ref(''), symptom=ref(''), duration=ref(''), presence=ref('PRESENT')
const result=ref<Recommendation>(), offers=ref<Offer[]>(), choice=ref<Choice>(), booking=ref('')
const reportOpen=ref(false)
const base='/triage', path=computed(()=>base+'/sessions/'+session.value)
const active=computed(()=>sessions.value.find(s=>s.sessionId===session.value))
const stopped=computed(()=>['CLOSED','ESCALATED','EXPIRED'].includes(active.value?.status||''))
const asking=computed(()=>state.value?.risk?.nextStep==='NEED_MORE_INFO')
const unavailable=computed(()=>state.value?.risk?.nextStep==='SERVICE_UNAVAILABLE')
const handoff=computed(()=>state.value?.risk?.actionType==='HANDOFF'&&!unavailable.value)
const canEdit=computed(()=>!asking.value&&!handoff.value&&!unavailable.value)
const abort=new AbortController()
function key(){
  return Array.from(crypto.getRandomValues(new Uint8Array(16)),b=>b.toString(16).padStart(2,'0')).join('')
}
const delay=()=>new Promise(resolve=>setTimeout(resolve,700))
const orderKeys=new Map<string,string>()
let pending:{id:string,content:string}|undefined
onBeforeUnmount(()=>abort.abort())

async function run(fn:()=>Promise<void>){
  if(busy.value)return
  busy.value=true
  error.value=''
  try {await fn()} catch(e){error.value=(e as Error).message} finally {busy.value=false;progress.value=''}
}
function clearResult(){payment.value='';result.value=undefined;offers.value=undefined;choice.value=undefined;booking.value='';availability.value={};reportOpen.value=false}
function closeReport(){reportOpen.value=false}
function clearSession(){
  session.value='';messages.value=[];state.value=undefined;prompt.value=reply.value='';pending=undefined
  clearResult();edit()
}
async function list(){
  sessions.value=(await request<{items:Session[]}>('GET',base+'/sessions?size=100&patientId='+patient.value)).items
}
async function changePatient(){people.source=undefined;orderKeys.clear();clearSession();sessions.value=[];if(patient.value)await list()}
async function scroll(){
  await nextTick()
  if(thread.value)thread.value.scrollTop=thread.value.scrollHeight
}
async function refresh(){
  const data=await request<{items:Message[]}>('GET',path.value+'/messages?size=100')
  messages.value=data.items
  state.value=await request<State>('GET',path.value+'/symptoms')
  if(state.value.risk?.actionType!=='CONTINUE')clearResult()
  await list()
  await scroll()
}
async function select(id:string){
  clearSession();session.value=id
  if(!id)return
  await refresh()
  if(active.value?.latestResultId) await poll(active.value.latestResultId)
}
async function start(){
  const row=await request<Session>('POST',base+'/sessions',{patientId:patient.value,title:'导诊记录 · '+new Date().toLocaleString('zh-CN')},key())
  await select(row.sessionId)
}
async function close(){
  if(!confirm('结束本次导诊后，该会话的推荐将不能用于挂号。确定结束？'))return
  await request('POST',path.value+'/close');clearResult();await refresh()
}
async function receive(url:string){
  if(!/^\/api\/v1\/triage\/messages\/\d+\/stream$/.test(url))throw new Error('回复地址无效')
  const token=sessionStorage.getItem(tokenKey)
  const resp=await fetch(url,{headers:{Authorization:'Bearer '+token},signal:abort.signal})
  if(resp.status===401)expireSession(token)
  if(!resp.ok||!resp.body) throw new Error('暂时无法接收回复，请刷新会话')
  const reader=resp.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer='',done=false
  while(!done){
    const block=await reader.read()
    if(block.done)break
    buffer=(buffer+block.value).replace(/\r\n/g,'\n')
    const frames=buffer.split('\n\n')
    buffer=frames.pop()||''
    for(const frame of frames){
      const event=frame.match(/^event:\s*(.*)$/m)?.[1]
      const line=frame.match(/^data:\s*(.*)$/m)?.[1]
      if(!line)continue
      const data=JSON.parse(line)
      if(event==='delta'){reply.value+=data.text;await scroll()}
      if(event==='error')throw new Error('智能服务暂不可用，请稍后重试或联系人工导诊。')
      if(event==='done')done=true
    }
  }
  if(!done) throw new Error('连接中断，请刷新会话查看已保存的内容')
}
async function send(){
  const content=prompt.value.trim()
  if(!content)return
  if(!session.value){try {await start()} finally {prompt.value=content}}
  if(!pending||pending.content!==content)pending={id:key(),content}
  const row=await request<{streamUrl:string}>('POST',path.value+'/messages',{content,clientMessageId:pending.id})
  pending=undefined
  prompt.value=''
  messages.value.push({messageId:key(),role:'USER',content,status:'COMPLETED'})
  clearResult();edit();progress.value='正在整理症状并检查风险…'
  try {await receive(row.streamUrl)}
  catch(e){prompt.value=content;throw e}
  finally {reply.value='';if(!abort.signal.aborted)await refresh()}
}
function edit(row?:Symptom){
  editId.value=row?.symptomId||'';symptom.value=row?.symptomName||''
  duration.value=row?.duration||'';presence.value=row?.presenceStatus||'PRESENT'
}
async function modify(removeId?:string){
  const inputVersion=state.value?.inputVersion
  if(removeId)await request('DELETE',base+'/symptoms/'+removeId+'?inputVersion='+inputVersion)
  else await request(editId.value?'PATCH':'POST',editId.value?base+'/symptoms/'+editId.value:path.value+'/symptoms',
        {inputVersion,symptomName:symptom.value.trim(),duration:duration.value,presenceStatus:presence.value})
  edit();clearResult();await refresh()
  if(!state.value?.items.length)return
  progress.value='正在重新筛查风险…'
  for(let i=0;!state.value?.risk&&i<120&&!abort.signal.aborted;i++){
    await delay()
    state.value=await request<State>('GET',path.value+'/symptoms')
  }
  await list()
}
async function acknowledge(){
  await request('POST',base+'/risks/'+state.value?.risk?.riskRecordId+'/acknowledge')
  await refresh()
}
async function recommend(){
  if(!state.value)return
  const inputVersion=state.value.inputVersion
  if(state.value.confirmedVersion!==inputVersion)await request('POST',path.value+'/symptoms/confirm',
    {inputVersion,symptomIds:state.value.items.map(s=>s.symptomId)})
  clearResult()
  const created=await request<{resultId:string}>('POST',path.value+'/results',{inputVersion},key())
  await poll(created.resultId, true)
}
async function poll(id:string, autoOpen=false){
  progress.value='正在匹配症状资料和院内门诊…'
  for(let i=0;i<130&&!abort.signal.aborted;i++){
    result.value=await request<Recommendation>('GET',base+'/results/'+id)
    if(result.value.resultStatus!=='GENERATING')break
    await delay()
  }
  if(result.value?.appointmentEnabled){
    if(autoOpen)reportOpen.value=true
    await loadAvailability()
  }
}
async function loadAvailability(){
  progress.value='正在核对实时号源…'
  await Promise.all((result.value?.doctors||[]).map(async c=>{
    const params=new URLSearchParams({departmentId:c.departmentId,doctorId:c.doctorId!,availableOnly:'true',size:'1'})
    try {
      const first=(await request<{items:Offer[]}>('GET','/registration/schedules?'+params)).items[0]
      const left=first?.slots.filter(s=>s.available).reduce((n,s)=>n+s.remainingCount,0)
      availability.value[choiceKey(c)]=first&&left?
        first.workDate+' '+first.shiftPeriodName+' · 余 '+left+' 号 · ¥'+Number(first.registrationFee).toFixed(2):'暂无可约时段'
    } catch {availability.value[choiceKey(c)]='号源查询失败，请刷新重试'}
  }))
}
async function slots(c:Choice){
  if(!result.value?.appointmentEnabled || state.value?.risk?.actionType!=='CONTINUE' || stopped.value)return
  if(has('/registration')){
    people.source={patientId:patient.value,departmentId:c.departmentId,doctorId:c.doctorId,
      sourceType:'AI_TRIAGE',sourceId:result.value.resultId,
      selectionMode:c.doctorId?'DOCTOR':'DEPARTMENT',recommendedDoctorId:c.doctorId}
    await router.push('/registration')
    return
  }
  choice.value=c;offers.value=undefined
  const params=new URLSearchParams({departmentId:c.departmentId,availableOnly:'true'})
  if(c.doctorId)params.set('doctorId',c.doctorId)
  offers.value=(await request<{items:Offer[]}>('GET','/registration/schedules?'+params)).items
}
async function book(offer:Offer,slot:string){
  if(!result.value?.appointmentEnabled || state.value?.risk?.actionType!=='CONTINUE'||stopped.value||booking.value)return
  if(!confirm('确认预约 '+offer.doctorName+'，挂号费 ¥'+offer.registrationFee+'？'))return
  const recommendedDoctorId=choice.value?.doctorId
  const body={patientId:patient.value,scheduleId:offer.scheduleId,slotId:slot,sourceType:'AI_TRIAGE',
    sourceId:result.value?.resultId,selectionMode:recommendedDoctorId?'DOCTOR':'DEPARTMENT',recommendedDoctorId}
  const fingerprint=JSON.stringify(body)
  if(!orderKeys.has(fingerprint))orderKeys.set(fingerprint,key())
  const placed=await request<{payOrderNo:string,registrationId:string}>('POST','/registration/orders',body,orderKeys.get(fingerprint))
  booking.value=placed.payOrderNo
  await nextTick()
  document.getElementById('booking-result')?.scrollIntoView({block:'center'})
  if(has('/pay/:payOrderNo')&&!abort.signal.aborted){
    payment.value='/pay/'+placed.payOrderNo+'?registrationId='+placed.registrationId
    await router.push(payment.value)
  }
}
async function initialize(){
  await people.refresh()
  await changePatient()
}
onMounted(()=>run(initialize))
</script>

<template>
  <div class="clinical cl-triage">
    <div class="cl-actions"><h2>智能导诊</h2>
      <PatientPicker v-if="people.patients.length" :disabled="busy" @change="run(changePatient)"/>
      <button v-if="patient" :disabled="busy" @click="run(start)"><Plus/>新建导诊</button>
    </div>
    <p class="notice">仅供实训演示，请使用虚构症状，勿输入姓名、联系方式或证件号。内容将交由 DeepSeek 处理。紧急情况请直接寻求现场帮助。</p>
    <p v-if="error" role="alert" class="error">{{error}} <button v-if="!patient" @click="run(initialize)">重新加载</button></p>
    <p v-if="!busy&&!people.patients.length&&!error" class="cl-card">当前账号暂无已授权就诊人，请先完成就诊人绑定。
      <RouterLink v-if="has('/patients')" to="/patients">管理就诊人</RouterLink>
      <RouterLink v-else to="/home">返回首页</RouterLink></p>
    <template v-if="patient">
      <div v-if="state?.risk?.warningContent" class="notice screening" :class="{emergency:state.risk.riskLevel==='EMERGENCY'}" role="alert">
        <strong v-if="state.risk.riskLevel==='URGENT'">优先现场评估 · 急诊分诊</strong>
        <strong v-else-if="state.risk.riskLevel==='EMERGENCY'">紧急求助</strong>
        <p>{{state.risk.warningContent}}</p>
        <p v-if="state.risk.recommendedDepartment">建议就诊方向 · {{state.risk.recommendedDepartment}}</p>
        <div v-if="state.risk.riskReason&&!unavailable" class="screening-detail">
          <strong>为什么这样分流</strong>
          <p>{{state.risk.riskReason}}</p>
          <template v-if="state.risk.riskEvidence?.length">
            <b>筛查引用的自述</b>
            <blockquote v-for="quote in state.risk.riskEvidence" :key="quote">{{quote}}</blockquote>
          </template>
          <p v-if="state.risk.missingInformation?.length">现场可补充 · {{state.risk.missingInformation.join('、')}}</p>
          <small v-if="state.risk.actionType==='STOP_ROUTINE'">无需在此回复或等待补充信息，请优先寻求现场帮助。</small>
        </div>
        <button v-if="!state.risk.acknowledgedAt" :disabled="busy" @click="run(acknowledge)">已阅读提示</button>
      </div>
      <div class="triage-columns">
      <aside class="cl-card history">
        <h3>历史导诊</h3>
        <button v-for="s in sessions" :disabled="busy" :class="{selected:s.sessionId===session}" :key="s.sessionId" @click="run(()=>select(s.sessionId))">{{s.title}}</button>
        <small v-if="!sessions.length">暂无历史记录</small>
      </aside>
      <section class="cl-card stack">
        <div class="tools"><ChatLineRound/><h3 class="grow">CareLink 导诊助手</h3>
          <button v-if="session" :disabled="busy" @click="run(()=>select(session))">刷新</button>
        </div>
        <div v-if="!messages.length" class="bubble">你好，请描述主要不适、出现时间和持续时长。发送后请核对提取的症状。</div>
      <div v-if="messages.length" ref="thread" class="stack thread" aria-live="polite">
        <div v-for="m in messages" :key="m.messageId" class="bubble" :class="{mine:m.role==='USER'}">
          {{m.content||(m.status==='FAILED'?'本次回复失败，未完成风险筛查。':m.status==='STOPPED'?'已停止':'正在生成…')}}
        </div>
        <div v-if="reply" class="bubble">{{reply}}</div>
      </div>
      <small v-if="busy" role="status">{{progress||'正在处理…'}}</small>
      <form v-if="!stopped&&!handoff" class="stack" @submit.prevent="run(send)">
        <p v-if="asking" role="status">请回答上方问题，补充后将重新筛查风险。</p>
        <textarea v-model="prompt" aria-label="症状描述" rows="3" required maxlength="2000" :disabled="busy" :placeholder="asking?'请补充上述信息':'请描述主要不适、出现时间和持续时长'"></textarea>
        <div class="tools"><small class="grow">{{prompt.length}} / 2000</small>
          <button v-if="session" type="button" :disabled="busy" @click="run(close)">结束导诊</button>
          <button class="accent" :disabled="busy||!prompt.trim()">{{asking?'提交补充信息':unavailable?'重新发送':'发送描述'}}</button>
        </div>
      </form>
      <button v-else-if="handoff&&!stopped" :disabled="busy" @click="run(close)">结束导诊</button>
      <p v-else-if="active?.status!=='ESCALATED'">本次导诊已结束。</p>
      </section>
      <section class="cl-card stack">
        <div class="tools"><CircleCheck/><h3>核对症状</h3></div>
        <small v-if="!state">发送描述后，症状会出现在这里。</small>
        <template v-else-if="active?.status==='ESCALATED'">
          <strong>就医时可向医护人员说明</strong>
          <p class="description">{{lastDescription}}</p>
          <small>以上为最近一次自述。请向现场医护人员补充完整经过。</small>
        </template>
        <small v-else-if="stopped">本次导诊已结束。</small>
        <template v-else>
        <div v-for="s in state.items" :key="s.symptomId" class="tools">
          <span class="grow">{{s.symptomName}} · {{s.presenceStatus==='PRESENT'?'有':s.presenceStatus==='DENIED'?'无':'不确定'}} {{s.duration}}</span>
          <button :disabled="busy||!canEdit" @click="edit(s)">修改</button><button :disabled="busy||!canEdit" @click="run(()=>modify(s.symptomId))">删除</button>
        </div>
        <form v-if="canEdit" class="tools" @submit.prevent="run(()=>modify())">
          <input v-model.trim="symptom" placeholder="症状名称" required maxlength="100" class="grow">
          <input v-model.trim="duration" placeholder="持续时长" maxlength="100" class="grow">
          <select v-model="presence" aria-label="是否存在"><option value="PRESENT">有</option><option value="DENIED">无</option><option value="UNKNOWN">不确定</option></select>
          <button :disabled="busy||!symptom">{{editId?'保存修改':'补充'}}</button>
          <button v-if="editId" type="button" @click="edit()">取消</button>
        </form>
        <small v-if="asking">补充信息后才能确认症状。</small>
        <small v-else-if="handoff||unavailable">暂不能获取挂号推荐。</small>
        <button v-else-if="state.items.length&&result?.appointmentEnabled&&!symptom&&!editId" class="accent" :disabled="busy" @click="reportOpen=true">查看导诊报告</button>
        <button v-else-if="state.items.length" class="accent" :disabled="busy||state.risk?.actionType!=='CONTINUE'||!!symptom" @click="run(recommend)">确认全部症状并获取推荐</button>
        </template>
      <Teleport to="body">
      <Transition name="triage-modal">
      <div v-if="reportOpen&&result?.appointmentEnabled&&!stopped&&state?.risk?.actionType==='CONTINUE'" class="triage-modal-mask" @mousedown.self="closeReport">
        <section class="triage-modal-panel" role="dialog" aria-modal="true" aria-label="智能导诊报告">
          <header class="triage-modal-head">
            <h3 class="grow">智能导诊报告</h3><span class="badge">常规门诊</span>
            <button type="button" class="triage-modal-close" aria-label="关闭弹窗" @click="closeReport">×</button>
          </header>
          <div class="triage-modal-body">
        <div class="report-summary">
          <span class="report-summary-label">已确认的不适</span>
          <p>{{result.symptomSummary}}</p>
        </div>
        <section class="report-block theme-blue">
          <div class="report-block-head">
            <h4>可能相关的疾病方向</h4>
            <small>仅供实训讨论，症状重合不能确诊，也不能排除其他疾病。</small>
          </div>
          <div class="directions">
            <div v-for="d in result.directions" :key="d.name" class="reference">
              <div class="reference-head"><b>{{d.name}}</b>
                <a v-if="d.source.startsWith('https://www.nhs.uk/')" :href="d.source" target="_blank" rel="noreferrer">NHS 资料 ↗</a>
              </div>
              <p>匹配症状 · {{d.matched.join('、')}}</p>
              <small v-if="d.demo" class="demo-tag">演示条目，未经临床审核</small>
            </div>
            <p v-if="!result.directions?.length" class="empty">现有资料不足以提示具体疾病方向，建议就诊时进一步评估。</p>
          </div>
        </section>
        <section class="report-block theme-violet">
          <div class="report-block-head">
            <h4>院内门诊推荐</h4>
            <button :disabled="busy" @click="run(loadAvailability)">刷新号源</button>
          </div>
          <section v-for="dept in result.departments" :key="dept.departmentId" class="clinic">
            <div class="clinic-head">
              <div class="clinic-title"><b>{{dept.departmentName}}</b><small>{{dept.recommendReason}}</small></div>
              <button :disabled="busy||!!booking" @click="run(()=>slots(dept))">科室全部号源</button>
            </div>
            <div v-for="c in result.doctors.filter(d=>d.departmentId===dept.departmentId)" :key="choiceKey(c)" class="roster">
              <div class="roster-top">
                <div class="roster-name"><strong>{{c.doctorName}}</strong><span>{{c.doctorTitle}}</span></div>
                <button class="accent" :disabled="busy||!!booking" @click="run(()=>slots(c))">查看号源</button>
              </div>
              <p class="roster-reason">{{c.recommendReason}}</p>
              <div class="roster-slot"><small>{{availability[choiceKey(c)]||'查询号源中…'}}</small></div>
            </div>
          </section>
          <small class="footnote">展示最近一个可约班次，余号及费用以提交预约时为准。</small>
        </section>
        <p v-if="booking" class="panel" id="booking-result" role="status">已提交预约，请完成缴费。缴费单号 {{booking}} <RouterLink v-if="payment" :to="payment">去缴费</RouterLink></p>
        <template v-else-if="offers">
          <p v-if="!offers.length">暂无可约时段</p>
          <div v-for="o in offers" :key="o.scheduleId" class="tools" role="group" :aria-label="o.doctorName+'的可预约时段'">
            <strong>{{o.doctorName}} · ¥{{o.registrationFee}}</strong>
            <button v-for="s in o.slots.filter(x=>x.available)" :key="s.slotId" :disabled="busy" @click="run(()=>book(o,s.slotId))">
              {{new Date(s.startTime).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'})}}
            </button>
          </div>
        </template>
          </div>
        </section>
      </div>
      </Transition>
      </Teleport>
      <p v-if="!reportOpen&&result&&!busy&&!stopped&&!symptom&&!editId" class="notice">{{result.resultStatus==='GENERATING'?'仍在生成，请稍后刷新。':'当前没有可用推荐，请重新核对症状或联系人工导诊。'}}</p>
      </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.screening{overflow-wrap:anywhere;display:grid;gap:8px;justify-items:start}
.clinical .screening.emergency{background:#fff1ef;color:#862f26;border-left:4px solid #b23628}
.screening-detail{border-top:1px solid #9e766740;padding-top:10px;width:100%;display:grid;gap:5px}
.screening-detail blockquote{margin:0;border-left:3px solid currentColor;padding:3px 10px;white-space:pre-wrap}
.screening-detail small{color:inherit}
.badge{background:#dcf5ed;color:#075d50;border-radius:16px;padding:3px 10px;font-size:12px}
.report-summary{background:#e7f6f1;border:1px solid #bfe6da;border-left:4px solid #22a98b;border-radius:12px;padding:14px 16px}
.report-summary-label{display:block;font-size:12px;color:#1a8a72;margin-bottom:5px;font-weight:600}
.report-summary p{margin:0;font-size:15px;font-weight:600;color:#075d50;line-height:1.5}
.report-block{display:grid;gap:14px}
.report-block-head{display:flex;align-items:center;justify-content:space-between;gap:12px}
.report-block-head h4{margin:0;font-size:15px;display:flex;align-items:center;gap:8px}
.report-block-head h4::before{content:'';width:9px;height:9px;border-radius:3px;background:currentColor;flex:none}
.report-block.theme-blue h4{color:#2c6ea0}
.report-block.theme-violet h4{color:#5b4bb0}
.report-block-head small{color:#7b8f8c}
.directions{display:grid;gap:12px}
.reference{border:1px solid #cfe3f5;border-left:4px solid #6fb0e0;border-radius:12px;padding:12px 14px;background:#f2f8fd}
.reference-head{display:flex;align-items:center;justify-content:space-between;gap:8px}
.reference-head b{color:#2c6ea0}
.reference a{color:#2c6ea0}
.reference p{margin:6px 0 0;color:#456560}
.demo-tag{color:#b07d2a}
.empty{color:#7b8f8c;font-size:13px;margin:0}
.clinic{border:2px solid #d6d1f2;border-radius:14px;padding:16px;display:grid;gap:14px;background:#fbfaff}
.clinic-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px}
.clinic-title{display:grid;gap:4px;min-width:0}
.clinic-title b{font-size:15px;color:#4f46a5}
.clinic-title small{color:#6b8480}
.roster{border-top:1px solid #e4e1f6;padding-top:14px;display:grid;gap:8px}
.roster-top{display:flex;align-items:center;justify-content:space-between;gap:12px}
.roster-name{display:flex;align-items:baseline;gap:8px;flex-wrap:wrap;min-width:0}
.roster-name strong{color:#1f3b38}
.roster-name span{color:#6b8480;font-size:13px}
.roster-reason{margin:0;color:#456560}
.roster-slot{display:flex;justify-content:flex-end}
.roster-slot small{color:#6b8480}
.footnote{color:#8a9e9a;font-size:12px}
.description{white-space:pre-wrap;overflow-wrap:anywhere}
.triage-modal-mask{position:fixed;inset:0;z-index:2200;background:rgba(8,39,47,.42);display:grid;place-items:center;padding:16px}
.triage-modal-panel{background:#fff;width:min(680px,100%);max-height:88dvh;border-radius:14px;box-shadow:0 24px 75px rgba(9,47,52,.25);display:flex;flex-direction:column;overflow:hidden}
.triage-modal-head{display:flex;align-items:center;gap:12px;padding:18px 22px 12px;border-bottom:1px solid #d8e8e5}
.triage-modal-head h3{margin:0}
.triage-modal-close{border:0;background:transparent;font-size:26px;line-height:1;color:#456560;cursor:pointer;width:34px;height:34px;border-radius:8px;display:grid;place-items:center;margin-left:auto;flex:none}
.triage-modal-close:hover{background:#eff5f4;color:#075d50}
.triage-modal-body{padding:16px 22px 24px;overflow-y:auto;display:grid;gap:18px;min-height:0}
.triage-modal-enter-active,.triage-modal-leave-active{transition:opacity .16s ease}
.triage-modal-enter-active .triage-modal-panel,.triage-modal-leave-active .triage-modal-panel{transition:transform .16s ease}
.triage-modal-enter-from,.triage-modal-leave-to{opacity:0}
.triage-modal-enter-from .triage-modal-panel,.triage-modal-leave-to .triage-modal-panel{transform:scale(.97)}
@media (max-width:560px){.triage-modal-head,.triage-modal-body{padding-inline:18px}}
@media (prefers-reduced-motion:reduce){.triage-modal-enter-active,.triage-modal-leave-active,.triage-modal-enter-active .triage-modal-panel,.triage-modal-leave-active .triage-modal-panel{transition:none}}
</style>
