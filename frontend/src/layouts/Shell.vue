<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Avatar, ChatLineRound, Collection, House, Lock, Menu, Switch, SwitchButton, User } from '@element-plus/icons-vue'
import Brand from '../Brand.vue'
import FilePreview from '../shared/FilePreview.vue'
import { api } from '../api'
import { useSession } from '../session'
import { pages, allowed, type Area, type Page } from '../shared/pages'

const session = useSession()
const router = useRouter()
const route = useRoute()
const user = computed(() => session.user)
const icons: Record<string,typeof User> = { '/': User, '/home': House, '/triage': ChatLineRound, '/password': Lock, '/users': Avatar, '/roles': Collection }
const menu = computed(() => pages.filter(p => p.menu && allowed(p,user.value?.roles || [])))
const first = (area: Area) => menu.value.find(p => p.area === area)
const area = ref<Area>('account')
watch(() => route.meta.page, value => {
  const current = (value as Page)?.area
  if (current && current !== 'account') area.value = current
  else if (!first(area.value) || area.value === 'account') area.value = first('patient') ? 'patient' : first('staff') ? 'staff' : 'account'
}, { immediate: true })
const other = computed(() => first(area.value === 'staff' ? 'patient' : 'staff'))
const links = computed(() => menu.value.filter(p => {
  if (p.area === area.value) return true
  if (p.area !== 'account') return false
  return area.value !== 'patient' || p.path === '/'
}))
const leaving = ref(false)
async function logout() {
  leaving.value = true
  try { await api.logout() }
  catch { ElMessage.warning('本机已退出，服务端退出状态未确认') }
  finally { session.clear(); await router.replace('/login'); leaving.value = false }
}
</script>
<template>
  <div v-if="user" class="cl-shell" :class="{ 'cl-staff': area==='staff' }">
    <div class="cl-top">
      <Brand/>
      <div v-if="area==='staff'" class="cl-crumb">医护管理端　 / <b>{{route.meta.title}}</b></div>
      <div class="cl-actions">
        <RouterLink v-if="other" :to="other.path" class="cl-link"><Switch/>{{ other.area==='patient'?'患者端':'医护管理端' }}</RouterLink>
        <RouterLink to="/" class="cl-id" aria-label="查看个人信息">
          <FilePreview :avatar="user.avatar" :name="user.realName||user.username"/>
          <span>{{user.realName || user.username}}</span>
        </RouterLink>
        <button class="exit" :disabled="leaving" @click="logout"><SwitchButton/>退出登录</button>
      </div>
    </div>
    <div class="cl-nav" role="navigation" aria-label="业务导航">
      <Brand v-if="area==='staff'" />
      <small v-if="area==='staff'">医护管理端</small>
      <RouterLink v-for="p in links" :key="p.path" :to="p.path">
        <component :is="icons[p.path] || Menu"/>{{ p.path==='/' && area==='patient'?'我的':p.title }}
      </RouterLink>
    </div>
    <main class="cl-main">
      <RouterView :key="route.path"/>
    </main>
  </div>
</template>
