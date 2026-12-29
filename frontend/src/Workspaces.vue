<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Right } from '@element-plus/icons-vue'
import { api } from './api'
import { useSession } from './session'
import { localLanding } from './shared/pages'
import Brand from './Brand.vue'

const session = useSession()
const router = useRouter()
const names: Record<string, string> = {
  outpatient: '门诊工作台', inpatient: '住院工作台', exam: '检查检验工作台',
  pharmacy: '药房工作台', patient: '患者端', admin: '管理端',
}
const targets = ref<string[]>([])
const error = ref('')
const pending = ref(false)

async function enter(target: string) {
  if (pending.value || !targets.value.includes(target)) return
  pending.value = true
  error.value = ''
  try {
    if (target === 'admin' || target === 'patient') {
      await router.replace(target === 'admin' ? '/admin/scheduling' : '/home')
      return
    }
    const ticket = await api.workspaceCode(target)
    const url = new URL(ticket.callback)
    if (ticket.target !== target || !['http:', 'https:'].includes(url.protocol) ||
        url.username || url.password || url.search || url.hash || !/^[A-Za-z0-9_-]{43}$/.test(ticket.code)) {
      throw new Error('工作台跳转信息无效，请联系管理员')
    }
    url.searchParams.set('code', ticket.code)
    url.searchParams.set('target', ticket.target)
    // Only the destination backend receives a scoped token. Do not auto-login on return.
    window.location.replace(url.href)
    session.clear()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}

async function load() {
  if (pending.value || !session.user) return
  pending.value = true
  error.value = ''
  try {
    const roles = session.user.roles
    const available = await api.workspaceTargets()
    if (!available.length) {
      await router.replace(localLanding(roles))
      return
    }
    if (roles.includes('PATIENT')) available.push('patient')
    if (roles.includes('ADMIN')) available.push('admin')
    targets.value = available
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
  if (targets.value.length === 1) await enter(targets.value[0])
}

async function logout() {
  pending.value = true
  try { await api.logout() }
  catch { /* Expired sessions can also return to login. */ }
  finally { session.clear(); await router.replace('/login') }
}

onMounted(load)
</script>

<template>
  <main class="workspace">
    <section aria-live="polite">
      <Brand />
      <h2>{{ targets.length > 1 ? '选择工作台' : '进入工作台' }}</h2>
      <p class="muted">{{ session.user?.realName || session.user?.username }} · {{ pending ? '正在验证岗位…' : '请按本次工作选择入口' }}</p>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <button v-if="error && !targets.length" class="primary" :disabled="pending" @click="load">重新加载</button>
      <button v-for="target in targets" :key="target" class="destination" :disabled="pending" @click="enter(target)">
        {{ names[target] }} <Right aria-hidden="true"/>
      </button>
      <button class="back" :disabled="pending" @click="logout">退出并切换账号</button>
    </section>
  </main>
</template>

<style scoped>
.workspace { min-height:100dvh; display:grid; place-items:center; padding:24px; background:#f1f8f7 }
section { width:min(100%,440px); background:white; padding:clamp(22px,5vw,42px); border-radius:18px; box-shadow:0 10px 50px #14574f10 }
h2 { margin:32px 0 6px; font-size:26px }
.muted { margin-bottom:24px }
.destination { display:flex; align-items:center; justify-content:space-between; width:100%; margin-top:12px; padding:16px 18px;
  border:1px solid #cbe3df; border-radius:10px; font-weight:600; color:var(--brand) }
.destination:hover { background:#eef9f7; border-color:var(--brand) }
.destination svg { width:18px }
.back { margin-top:26px; color:var(--gray); font-size:14px }
</style>
