import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory, RouterView } from 'vue-router'
import { ElMessage } from 'element-plus'
import 'element-plus/es/components/message/style/css'
import { useSession } from './session'
import { tokenKey } from './api'
import { pages, allowed, landing } from './shared/pages'
import Shell from './layouts/Shell.vue'
import './style.css'
import './clinical.css'
import './layouts/shell.css'

const app = createApp(RouterView)
app.use(createPinia())
const session = useSession()
const auth = () => import('./Auth.vue')

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: auth, meta: { guest: true, title: '登录' } },
    { path: '/register', component: auth, meta: { guest: true, title: '注册患者账号' } },
    { path: '/workspaces', component: () => import('./Workspaces.vue'), meta: { title: '工作台' } },
    { path: '/', component: Shell, children: pages.map(page => ({
      path: page.path, component: page.component, meta: { title: page.title, page }
    })) },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
  scrollBehavior: () => ({ top: 0 }),
})
router.beforeEach(async to => {
  if (!session.user && sessionStorage.getItem(tokenKey)) {
    try { await session.refresh() } catch { session.clear() }
  }
  if (to.meta.guest) return session.user ? landing(session.user.roles) : true
  if (!session.user) return '/login'
  if (to.path === '/workspaces') return true
  const page = pages.find(p => p === to.meta.page)
  if (!page || !allowed(page, session.user.roles)) return '/'
})
router.afterEach(to => { document.title = to.meta.title + ' · CareLink' })
window.addEventListener('carelink:expired', () => {
  session.clear()
  ElMessage.warning('登录已失效，请重新登录')
  void router.replace('/login')
})
app.use(router).mount('#app')
