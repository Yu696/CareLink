<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PaginationBar from '../components/PaginationBar.vue'
import { registrationApi } from '../api'
import { formatDateTime } from '../labels'
import type { Notice } from '../types'
import '../registration.css'

const router = useRouter()
const rows = ref<Notice[]>([])
const unread = ref(0)
const tab = ref<'all' | 'unread' | 'read'>('all')
const page = ref(1)
const size = 10
const total = ref(0)
const loading = ref(false)
const busy = ref(false)
const error = ref('')

const isReadParam = computed(() => tab.value === 'all' ? undefined : tab.value === 'unread' ? 'false' : 'true')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [result, count] = await Promise.all([
      registrationApi.listNotifications({ isRead: isReadParam.value, page: page.value, size }),
      registrationApi.unreadCount(),
    ])
    rows.value = result.items
    total.value = result.total
    unread.value = count.unreadCount
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

function switchTab(next: 'all' | 'unread' | 'read') {
  tab.value = next
  page.value = 1
  void load()
}

function search(nextPage = 1) {
  page.value = nextPage
  void load()
}

function target(notice: Notice): string | null {
  if (notice.bizType === 'REGISTRATION' && notice.bizId) return '/orders/' + notice.bizId
  if (notice.bizType === 'WAITLIST') return '/waitlist'
  if (notice.bizType === 'PAYMENT' && notice.payOrderNo) return '/pay/' + notice.payOrderNo
  return null
}

async function open(notice: Notice) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!notice.isRead) await registrationApi.markRead(notice.notificationId)
    const link = target(notice)
    if (link) await router.push(link)
    else await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

async function readAll() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await registrationApi.readAll()
    ElMessage.success(`已将 ${result.updatedCount} 条未读消息标为已读`)
    await load()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>消息中心</h2>
      <div class="reg-tools">
      <div class="reg-tools">
        <span class="reg-hint">未读 {{ unread }} 条</span>
        <button class="reg-btn" :disabled="busy || unread === 0" @click="readAll">全部标为已读</button>
        <button class="reg-btn" :disabled="loading || busy" @click="load">刷新</button>
      </div>
      </div>
    </div>

    <div class="reg-nav-tabs" role="tablist" aria-label="消息筛选">
      <button type="button" :class="{ active: tab === 'all' }" @click="switchTab('all')">全部</button>
      <button type="button" :class="{ active: tab === 'unread' }" @click="switchTab('unread')">未读（{{ unread }}）</button>
      <button type="button" :class="{ active: tab === 'read' }" @click="switchTab('read')">已读</button>
    </div>
    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="reg-hint">正在加载消息…</p>
    <div v-else-if="!rows.length" class="reg-empty">暂无消息</div>
    <div v-else class="reg-cards">
      <div v-for="notice in rows" :key="notice.notificationId" class="reg-card" :style="notice.isRead ? '' : 'border-color:#9ed8cf'">
        <div class="reg-item" style="border:0;padding:0">
          <div>
            <h3>
              {{ notice.title }}
              <span v-if="!notice.isRead" class="reg-tag warn">未读</span>
              <span class="reg-tag">{{ notice.bizType }}</span>
            </h3>
            <p>{{ notice.content }}</p>
            <div class="reg-list-meta">
              <span>{{ formatDateTime(notice.createTime) }}</span>
              <span v-if="notice.payOrderNo">缴费单 {{ notice.payOrderNo }}</span>
              <span v-if="notice.readTime">已读时间 {{ formatDateTime(notice.readTime) }}</span>
            </div>
          </div>
          <div class="reg-tools">
            <button class="reg-btn" :disabled="busy" @click="open(notice)">
              {{ target(notice) ? '查看' : (notice.isRead ? '已读' : '标为已读') }}
            </button>
          </div>
        </div>
      </div>
    </div>
    <PaginationBar v-if="total > size" :page="page" :size="size" :total="total" :busy="loading || busy"
                   @change="search" />
  </div>
</template>
