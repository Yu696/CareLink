<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { User, Lock, View, Hide, Right, Iphone } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { api, checkPassword } from './api'
import { landing } from './shared/pages'
import { useSession } from './session'
import Brand from './Brand.vue'

const route = useRoute()
const router = useRouter()
const session = useSession()
const register = computed(() => route.path === '/register')
const saved = localStorage.getItem('carelink.username') || ''
const username = ref(saved)
const password = ref('')
const phone = ref('')
const remember = ref(!!saved)
const visible = ref(false)
const pending = ref(false)
const error = ref('')
watch(register, () => {
  password.value = phone.value = error.value = ''
  visible.value = false
})
async function submit() {
  if (pending.value) return
  error.value = ''
  pending.value = true
  try {
    if (register.value) {
      if (!/^[a-zA-Z0-9_.-]{3,64}$/.test(username.value)) throw new Error('账号需为 3～64 位字母、数字、点、下划线或短横线')
      checkPassword(password.value)
      if (phone.value && !/^[+]?[0-9]{6,19}$/.test(phone.value)) throw new Error('请输入有效的手机号码')
      await api.register(username.value, password.value, phone.value || undefined)
      ElMessage.success('注册成功，请登录后建立或绑定就诊档案')
      await router.replace('/login')
    } else {
      await session.login(username.value, password.value)
      if (remember.value) localStorage.setItem('carelink.username', username.value)
      else localStorage.removeItem('carelink.username')
      await router.replace(landing(session.user!.roles))
    }
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <main class="access">
    <section class="scene">
      <Brand />
      <div class="intro">
        <h1>智慧就医，<br>从这里开始<span>。</span></h1>
        <p>AI 导诊、预约挂号、病历与处方，一站掌握。</p>
      </div>
      <img class="hospital" src="/hospital.svg" alt="">
    </section>
    <section class="access-panel">
      <form class="auth-form" @submit.prevent="submit">
        <h2>{{ register ? '注册患者账号' : '欢迎登录' }}</h2>
        <p class="muted">{{ register ? '填写以下信息，创建个人就医账号' : '请使用你的 CareLink 账号登录' }}</p>
        <label for="username">账号</label>
        <div class="field">
          <User/><input id="username" v-model.trim="username" required autocomplete="username" maxlength="64"
            :placeholder="register ? '设置登录账号，至少 3 位' : '请输入账号'">
        </div>
        <label v-if="register" for="phone">手机号<span class="muted">（选填）</span></label>
        <div v-if="register" class="field">
          <Iphone/><input id="phone" v-model.trim="phone" type="tel" autocomplete="tel" maxlength="20" placeholder="请输入手机号">
        </div>
        <label for="password">密码</label>
        <div class="field">
          <Lock/><input id="password" v-model="password" :type="visible ? 'text' : 'password'" required maxlength="72"
            :autocomplete="register ? 'new-password' : 'current-password'" :placeholder="register ? '设置密码，至少 8 个字符' : '请输入密码'">
          <button type="button" class="eye" :aria-label="visible ? '隐藏密码' : '显示密码'" @click="visible = !visible">
            <Hide v-if="visible"/><View v-else/>
          </button>
        </div>
        <label v-if="!register" class="remember"><input v-model="remember" type="checkbox">记住账号</label>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <button class="primary" :disabled="pending">{{ pending ? '正在处理…' : register ? '注册账号' : '登录' }}<Right/></button>
        <p class="switch">{{ register ? '已有账号？' : '还没有账号？' }}
          <RouterLink :to="register ? '/login' : '/register'">{{ register ? '返回登录' : '注册患者账号' }}</RouterLink>
        </p>
      </form>
      <footer>CareLink <i></i> 智慧医疗服务平台</footer>
    </section>
  </main>
</template>
