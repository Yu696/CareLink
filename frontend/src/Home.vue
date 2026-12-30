<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Bell, Calendar, ChatLineRound, Tickets, User, Wallet } from '@element-plus/icons-vue'
import { useSession } from './session'
import { request } from './api'
import { canOpen } from './shared/pages'
import { usePatient } from './shared/patient'
import PatientPicker from './shared/PatientPicker.vue'

interface Order {
  registrationId:string; departmentName:string; doctorName:string; startTime:string
  patientId:string; status:string; payOrderNo?:string
}
interface Notice { notificationId:string; title:string; content:string; isRead:boolean }
const patient = usePatient()
const session = useSession()
const has = (path:string) => canOpen(path,session.user?.roles || [])
const current = computed(() => patient.patients.find(p=>p.patientId===patient.patientId))
const orders = ref<Order[]>([])
const notes = ref<Notice[]>([])
const unread = ref(0)
const loading = ref(true)
const orderError = ref('')
const noticeError = ref('')
const labels:Record<string,string> = { PENDING_PAYMENT:'待缴费',RESERVED:'已挂号',CHECKED_IN:'已签到',VISITED:'已完诊',CANCELLED:'已取消',SUSPENDED_CANCELLED:'已停诊',NO_SHOW:'爽约' }
let version = 0
async function loadOrders() {
  const id = patient.patientId
  const attempt = ++version
  orders.value = []
  orderError.value = ''
  if (!id) return
  loading.value = true
  try {
    const data = await request<{items:Order[]}>('GET','/registration/orders?size=3&patientId='+id)
    if (attempt === version) orders.value = data.items.filter(o=>o.patientId===id)
  } catch(e) { if (attempt === version) orderError.value = (e as Error).message }
  finally { if (attempt === version) loading.value = false }
}
async function loadPatient() {
  loading.value = true
  orderError.value = ''
  try { await patient.refresh(); await loadOrders() }
  catch(e) { orderError.value = (e as Error).message }
  finally { loading.value = false }
}
async function loadNotices() {
  noticeError.value = ''
  try {
    const [list, count] = await Promise.all([
      request<{items:Notice[]}>('GET','/notifications?size=3'),
      request<{unreadCount:number}>('GET','/notifications/unread-count')
    ])
    notes.value = list.items
    unread.value = count.unreadCount
  } catch(e) { noticeError.value = (e as Error).message }
}
onMounted(() => { void loadPatient(); void loadNotices() })
</script>
<template>
  <div class="home">
    <section class="hero">
      <div class="caption">门诊服务中心　 /　 患者端</div>
      <h1>你好，{{current?.patientName || session.user?.realName || session.user?.username}}</h1>
      <p>今天需要什么帮助？从描述症状开始。</p>
      <div class="cl-actions">
        <RouterLink to="/triage" class="cl-button"><ChatLineRound/>AI 智能导诊</RouterLink>
        <RouterLink v-if="has('/registration')" to="/registration" class="cl-button secondary" @click="patient.source=undefined"><Calendar/>直接预约挂号</RouterLink>
        <RouterLink v-if="has('/payments')" to="/payments" class="cl-button secondary"><Wallet/>查看缴费单</RouterLink>
      </div>
      <img src="/hospital.svg" alt="">
    </section>
    <section class="cl-card chooser">
      <User/><b>当前就诊人</b>
      <PatientPicker v-if="patient.patients.length" :disabled="loading" @change="loadOrders"/>
      <span v-else-if="loading">正在查询就诊人…</span>
      <span v-else-if="!orderError">暂无有效档案，请先建立或绑定就诊人。</span>
      <RouterLink v-if="has('/patients')" to="/patients">管理就诊人</RouterLink>
      <RouterLink v-else to="/">个人信息</RouterLink>
    </section>
    <div class="home-columns">
      <section class="cl-card">
        <div class="cl-actions"><Tickets/><h2>近期预约</h2><RouterLink v-if="has('/orders')" to="/orders">查看全部</RouterLink></div>
        <p v-if="orderError" class="error">{{orderError}} <button @click="loadPatient">重新加载</button></p>
        <p v-else-if="!orders.length" class="blank">{{loading?'正在查询…':'暂无预约记录'}}</p>
        <div v-for="o in orders" :key="o.registrationId" class="home-line">
          <div><b>{{o.departmentName}} · {{o.doctorName}}</b><p>{{new Date(o.startTime).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'})}}</p></div>
          <span class="badge">{{labels[o.status] || o.status}}</span>
          <RouterLink v-if="o.status==='PENDING_PAYMENT' && o.payOrderNo && has('/pay/:payOrderNo')" :to="{path:'/pay/'+o.payOrderNo,query:{registrationId:o.registrationId}}">去缴费</RouterLink>
          <RouterLink v-else-if="has('/orders/:registrationId')" :to="'/orders/'+o.registrationId">{{ ['CHECKED_IN','VISITED'].includes(o.status) ? '处方与药房签到' : '详情' }}</RouterLink>
        </div>
      </section>
      <section class="cl-card">
        <div class="cl-actions"><Bell/><h2>账号消息</h2><span v-if="unread" class="badge">{{unread}} 未读</span><RouterLink v-if="has('/messages')" to="/messages">全部消息</RouterLink></div>
        <p v-if="noticeError" class="error">{{noticeError}} <button @click="loadNotices">重新加载</button></p>
        <p v-else-if="!notes.length" class="blank">暂无消息</p>
        <div v-for="n in notes" :key="n.notificationId" class="home-line"><div><b>{{n.isRead?'':'● '}}{{n.title}}</b><p>{{n.content}}</p></div></div>
      </section>
    </div>
  </div>
</template>
