<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, computed, nextTick } from 'vue'
import { request, tokenKey } from './api'

type Patient={patientId:string,patientName:string}
type Session={sessionId:string,title:string,status:string,latestResultId?:string}
type Message={messageId:string,role:string,content:string,status:string}
type Symptom={symptomId:string,symptomName:string,presenceStatus:string,duration?:string,description?:string}
type State={items:Symptom[],inputVersion:number,confirmedVersion?:number,risk?:{riskRecordId:string,actionType:string,warningContent:string,acknowledgedAt?:string}}
type Choice={departmentId:string,departmentName:string,doctorId?:string,doctorName?:string,recommendReason:string}
type Recommendation={resultId:string,resultStatus:string,appointmentEnabled:boolean,triageSummary?:string,departments:Choice[],doctors:Choice[]}
type Offer={scheduleId:string,doctorName:string,registrationFee:number,slots:{slotId:string,startTime:string,available:boolean}[]}

const patients=ref<Patient[]>([]), patient=ref(''), sessions=ref<Session[]>([]), session=ref('')
const state=ref<State>(), messages=ref<Message[]>([]), reply=ref(''), prompt=ref(''), thread=ref<HTMLElement>()
const busy=ref(false), error=ref(''), progress=ref(''), editId=ref(''), symptom=ref(''), duration=ref(''), presence=ref('PRESENT')
const result=ref<Recommendation>(), offers=ref<Offer[]>(), choice=ref<Choice>(), booking=ref('')
const base='/triage', path=computed(()=>base+'/sessions/'+session.value)
const active=computed(()=>sessions.value.find(s=>s.sessionId===session.value))
const stopped=computed(()=>['CLOSED','ESCALATED','EXPIRED'].includes(active.value?.status||''))
const abort=new AbortController()
const key=()=>crypto.randomUUID()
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
function clearResult(){result.value=undefined;offers.value=undefined;choice.value=undefined;booking.value=''}
function clearSession(){
  session.value='';messages.value=[];state.value=undefined;prompt.value=reply.value='';pending=undefined
  clearResult();edit()
}
async function list(){
  sessions.value=(await request<{items:Session[]}>('GET',base+'/sessions?size=100&patientId='+patient.value)).items
}
async function changePatient(){clearSession();sessions.value=[];if(patient.value)await list()}
async function scroll(){
  await nextTick()
  if(thread.value)thread.value.scrollTop=thread.value.scrollHeight
}
async function refresh(){
  const data=await request<{items:Message[]}>('GET',path.value+'/messages?size=100')
  messages.value=data.items
  state.value=await request<State>('GET',path.value+'/symptoms')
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
  const resp=await fetch(url,{headers:{Authorization:'Bearer '+sessionStorage.getItem(tokenKey)},signal:abort.signal})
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
      if(event==='error')throw new Error('智能服务暂不可用，请联系人工导诊。')
      if(event==='done')done=true
    }
  }
  if(!done) throw new Error('连接中断，请刷新会话查看已保存的内容')
}
async function send(){
  const content=prompt.value.trim()
  if(!content)return
  if(!session.value){await start();prompt.value=content}
  if(!pending||pending.content!==content)pending={id:key(),content}
  const row=await request<{streamUrl:string}>('POST',path.value+'/messages',{content,clientMessageId:pending.id})
  pending=undefined
  prompt.value=''
  messages.value.push({messageId:key(),role:'USER',content,status:'COMPLETED'})
  clearResult();progress.value='正在整理症状并检查风险…'
  try {await receive(row.streamUrl)} finally {reply.value='';await refresh()}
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
  await poll(created.resultId)
}
async function poll(id:string){
  progress.value='正在核对院内科室与医生…'
  for(let i=0;i<130&&!abort.signal.aborted;i++){
    result.value=await request<Recommendation>('GET',base+'/results/'+id)
    if(result.value.resultStatus!=='GENERATING')break
    await delay()
  }
}
async function slots(c:Choice){
  choice.value=c;offers.value=undefined
  const params=new URLSearchParams({departmentId:c.departmentId,availableOnly:'true'})
  if(c.doctorId)params.set('doctorId',c.doctorId)
  offers.value=(await request<{items:Offer[]}>('GET','/registration/schedules?'+params)).items
}
async function book(offer:Offer,slot:string){
  if(!confirm('确认预约 '+offer.doctorName+'，挂号费 ¥'+offer.registrationFee+'？'))return
  const recommendedDoctorId=choice.value?.doctorId
  const body={patientId:patient.value,scheduleId:offer.scheduleId,slotId:slot,sourceType:'AI_TRIAGE',
    sourceId:result.value?.resultId,selectionMode:recommendedDoctorId?'DOCTOR':'DEPARTMENT',recommendedDoctorId}
  const fingerprint=JSON.stringify(body)
  if(!orderKeys.has(fingerprint))orderKeys.set(fingerprint,key())
  const placed=await request<{payOrderNo:string}>('POST','/registration/orders',body,orderKeys.get(fingerprint))
  booking.value=placed.payOrderNo
}
onMounted(()=>run(async()=>{
  patients.value=await request<Patient[]>('GET','/patients?status=ACTIVE')
  patient.value=patients.value[0]?.patientId||''
  await changePatient()
}))
</script>

<template>
  <div class="clinical">
    <p class="notice">仅供实训演示，请使用虚构症状，勿输入姓名、联系方式或证件号。内容将交由 DeepSeek 处理。紧急情况请直接寻求现场帮助。</p>
    <p v-if="error" role="alert" class="error">{{error}}</p>
    <p v-if="!busy&&!patients.length&&!error">当前账号暂无已授权就诊人，请先完成就诊人绑定。</p>
    <template v-if="patient">
      <div class="tools">
        <select v-model="patient" aria-label="就诊人" :disabled="busy" @change="run(changePatient)">
          <option v-for="p in patients" :key="p.patientId" :value="p.patientId">{{p.patientName}}</option>
        </select>
        <select class="grow" :value="session" aria-label="历史导诊" :disabled="busy" @change="run(()=>select(($event.target as HTMLSelectElement).value))">
          <option value="">选择历史记录</option><option v-for="s in sessions" :value="s.sessionId" :key="s.sessionId">{{s.title}}</option>
        </select>
        <button :disabled="busy" @click="run(start)">新建导诊</button>
        <button v-if="session" :disabled="busy" @click="run(()=>select(session))">刷新</button>
      </div>
      <div v-if="messages.length" ref="thread" class="stack thread" aria-live="polite">
        <div v-for="m in messages" :key="m.messageId" class="bubble" :class="{mine:m.role==='USER'}">
          {{m.content||(m.status==='FAILED'?'生成失败，请联系人工导诊':m.status==='STOPPED'?'已停止':'正在生成…')}}
        </div>
        <div v-if="reply" class="bubble">{{reply}}</div>
      </div>
      <small v-if="busy" role="status">{{progress||'正在处理…'}}</small>
      <div v-if="state?.risk?.warningContent" class="notice">
        <p>{{state.risk.warningContent}}</p>
        <button v-if="!state.risk.acknowledgedAt" :disabled="busy" @click="run(acknowledge)">已阅读提示</button>
      </div>
      <form v-if="!stopped" class="stack" @submit.prevent="run(send)">
        <textarea v-model="prompt" aria-label="症状描述" rows="3" required maxlength="2000" :disabled="busy" placeholder="请描述主要不适、出现时间和持续时长"></textarea>
        <div class="tools"><small class="grow">{{prompt.length}} / 2000</small>
          <button v-if="session" type="button" :disabled="busy" @click="run(close)">结束导诊</button>
          <button class="accent" :disabled="busy||!prompt.trim()">发送描述</button>
        </div>
      </form>
      <p v-else>本次导诊已结束。</p>
      <section v-if="state&&!stopped" class="stack panel">
        <h3>核对症状</h3>
        <div v-for="s in state.items" :key="s.symptomId" class="tools">
          <span class="grow">{{s.symptomName}} · {{s.presenceStatus==='PRESENT'?'有':s.presenceStatus==='DENIED'?'无':'不确定'}} {{s.duration}}</span>
          <button :disabled="busy" @click="edit(s)">修改</button><button :disabled="busy" @click="run(()=>modify(s.symptomId))">删除</button>
        </div>
        <form class="tools" @submit.prevent="run(()=>modify())">
          <input v-model.trim="symptom" placeholder="症状名称" required maxlength="100" class="grow">
          <input v-model.trim="duration" placeholder="持续时长" maxlength="100" class="grow">
          <select v-model="presence" aria-label="是否存在"><option value="PRESENT">有</option><option value="DENIED">无</option><option value="UNKNOWN">不确定</option></select>
          <button :disabled="busy||!symptom">{{editId?'保存修改':'补充'}}</button>
          <button v-if="editId" type="button" @click="edit()">取消</button>
        </form>
        <button v-if="state.items.length" class="accent" :disabled="busy||state.risk?.actionType!=='CONTINUE'||!!symptom" @click="run(recommend)">确认全部症状并获取推荐</button>
      </section>
      <template v-if="result?.appointmentEnabled&&!stopped">
        <h3>就诊建议</h3><p v-if="result.triageSummary">{{result.triageSummary}}</p>
        <div v-for="c in [...result.departments,...result.doctors]" :key="c.departmentId+'-'+c.doctorId" class="item">
          <div class="grow"><strong>{{c.doctorName||c.departmentName}}</strong><p>{{c.recommendReason}}</p></div>
          <button :disabled="busy||!!booking" @click="run(()=>slots(c))">查看号源</button>
        </div>
        <p v-if="booking" class="panel">已提交预约，请完成缴费。缴费单号 {{booking}}</p>
        <template v-else-if="offers">
          <p v-if="!offers.length">暂无可约时段</p>
          <div v-for="o in offers" :key="o.scheduleId" class="tools">
            <strong>{{o.doctorName}} · ¥{{o.registrationFee}}</strong>
            <button v-for="s in o.slots.filter(x=>x.available)" :key="s.slotId" :disabled="busy" @click="run(()=>book(o,s.slotId))">
              {{new Date(s.startTime).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'})}}
            </button>
          </div>
        </template>
      </template>
      <p v-else-if="result&&!busy&&!stopped" class="notice">{{result.resultStatus==='GENERATING'?'仍在生成，请稍后刷新。':'当前没有可用推荐，请重新核对症状或联系人工导诊。'}}</p>
    </template>
  </div>
</template>
