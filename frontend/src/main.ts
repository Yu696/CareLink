import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory, RouterView } from 'vue-router'
import { ElMessage } from 'element-plus'
import 'element-plus/es/components/message/style/css'
import { useSession } from './session'
import { tokenKey } from './api'
import './style.css'

const app = createApp(RouterView)
app.use(createPinia())
const session = useSession()
const auth = () => import('./Auth.vue')
const account = () => import('./Account.vue')
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: auth, meta: { guest: true, title: '登录' } },
    { path: '/register', component: auth, meta: { guest: true, title: '注册患者账号' } },
    { path: '/', component: account, meta: { title: '个人信息' } },
    { path: '/password', component: account, meta: { title: '修改密码' } },
    { path: '/users', component: account, meta: { admin: true, title: '账号管理' } },
    { path: '/triage', component: account, meta: { patient: true, title: '智能导诊' } },
    { path: '/roles', component: account, meta: { admin: true, title: '角色目录' } },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
router.beforeEach(async to => {
  if (!session.user && sessionStorage.getItem(tokenKey)) {
    try { await session.refresh() } catch { session.clear() }
  }
  if (to.meta.guest) return session.user ? '/' : true
  if (!session.user) return '/login'
  if (to.meta.patient && !session.user.roles.includes('PATIENT')) return '/'
  if (to.meta.admin && !session.user.roles.includes('ADMIN')) return '/'
})
router.afterEach(to => { document.title = to.meta.title + ' · CareLink' })
window.addEventListener('carelink:expired', () => {
  session.clear()
  ElMessage.warning('登录已失效，请重新登录')
  void router.replace('/login')
})
app.use(router).mount('#app')
