<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { User, Lock, SwitchButton, Collection } from '@element-plus/icons-vue'
import { api, checkPassword, type Role } from './api'
import { Avatar, ChatLineRound } from '@element-plus/icons-vue'
import UserAdmin from './UserAdmin.vue'
import TriageDesk from './TriageDesk.vue'
import './clinical.css'
import Brand from './Brand.vue'
import { useSession } from './session'

const session = useSession()
const user = computed(() => session.user)
const router = useRouter()
const route = useRoute()
const current = ref('')
const next = ref('')
const confirm = ref('')
const pending = ref(false)
const roles = ref<Role[]>([])
const error = ref('')
const labels: Record<string,string> = {
  ADMIN:'管理员', PATIENT:'患者', DOCTOR:'临床医生', EXAM_DOCTOR:'检查检验医生',
  NURSE:'护士', PHARMACIST:'药师', RESIDENT:'住院医师', ATTENDING:'主治医师', CHIEF:'主任医师',
  HEAD_NURSE:'护士长', QC_OFFICER:'质控人员',
}
watch(() => route.path, async path => {
  current.value = next.value = confirm.value = error.value = ''
  roles.value = []
  if (path === '/roles') {
    try { roles.value = await api.roles() }
    catch (e) { error.value = (e as Error).message }
  }
}, { immediate: true })

async function submit(action: 'logout' | 'password') {
  error.value = ''
  pending.value = true
  try {
    if (action === 'logout') await api.logout()
    else {
      checkPassword(next.value)
      if (next.value !== confirm.value) throw new Error('两次输入的新密码不一致')
      await api.password(current.value, next.value)
      ElMessage.success('密码修改成功，请重新登录')
    }
    session.clear()
    await router.replace('/login')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div v-if="user" class="workspace">
    <header>
      <Brand />
      <button class="exit" :disabled="pending" @click="submit('logout')"><SwitchButton/>退出登录</button>
    </header>
    <main class="desk">
      <nav>
        <RouterLink to="/"><User/>个人信息</RouterLink>
        <RouterLink to="/password"><Lock/>修改密码</RouterLink>
        <RouterLink v-if="user.roles.includes('ADMIN')" to="/roles"><Collection/>角色目录</RouterLink>
        <RouterLink v-if="user.roles.includes('ADMIN')" to="/users"><Avatar/>账号管理</RouterLink>
        <RouterLink v-if="user.roles.includes('PATIENT')" to="/triage"><ChatLineRound/>智能导诊</RouterLink>
      </nav>
      <article>
        <h2>{{ route.meta.title }}</h2>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <template v-if="route.path === '/'">
          <div class="profile">
            <strong>{{ (user.realName || user.username).slice(0,1).toUpperCase() }}</strong>
            <div>
              <h3>{{ user.realName || user.username }}</h3>
              <span v-for="role in user.roles" :key="role" class="badge">{{ labels[role] || role }}</span>
            </div>
          </div>
          <dl>
            <dt>登录账号</dt><dd>{{ user.username }}</dd>
            <dt>用户 ID</dt><dd>{{ user.userId }}</dd>
            <dt>手机号</dt><dd>{{ user.phone || '未填写' }}</dd>
            <dt>最近登录</dt><dd>{{ user.lastLoginTime ? new Date(user.lastLoginTime).toLocaleString('zh-CN') : '—' }}</dd>
          </dl>
        </template>
        <form v-else-if="route.path === '/password'" class="change" @submit.prevent="submit('password')">
          <label for="current">原密码</label>
          <input id="current" v-model="current" class="field" type="password" autocomplete="current-password" required>
          <label for="next">新密码</label>
          <input id="next" v-model="next" class="field" type="password" placeholder="至少 8 个字符" autocomplete="new-password" required>
          <label for="confirm">确认新密码</label>
          <input id="confirm" v-model="confirm" class="field" type="password" autocomplete="new-password" required>
          <button class="primary" :disabled="pending">保存并重新登录</button>
        </form>
        <UserAdmin v-else-if="route.path === '/users'" />
        <TriageDesk v-else-if="route.path === '/triage'" />
        <table v-else>
          <thead><tr><th>角色名称</th><th>角色代码</th><th>状态</th></tr></thead>
          <tbody><tr v-for="item in roles" :key="item.roleId">
            <td>{{ item.roleName }}</td><td>{{ item.roleCode }}</td><td>{{ item.status === 'ENABLED' ? '启用' : '停用' }}</td>
          </tr></tbody>
        </table>
      </article>
    </main>
  </div>
</template>
