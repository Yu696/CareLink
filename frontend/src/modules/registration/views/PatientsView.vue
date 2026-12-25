<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import RelationCard from '../components/RelationCard.vue'
import PatientFormDialog from '../components/PatientFormDialog.vue'
import { registrationApi } from '../api'
import { label, relationTypeLabels } from '../labels'
import { useSession } from '../../../session'
import { usePatient } from '../../../shared/patient'
import type { PatientView, RelationView } from '../types'
import '../registration.css'

const session = useSession()
const patientStore = usePatient()
const admin = computed(() => !!session.user?.roles.includes('ADMIN'))
const relations = ref<RelationView[]>([])
const incoming = ref<RelationView[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')

const formOpen = ref(false)
const formMode = ref<'create' | 'edit'>('create')
const editing = ref<PatientView | null>(null)

const bindOpen = ref(false)
const bindForm = reactive({ patientNo: '', relationType: 'SELF' })
const bindError = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [mine, incomingRows] = await Promise.all([
      registrationApi.listRelations('MINE'),
      registrationApi.listRelations('INCOMING', 'PENDING').catch(() => [] as RelationView[]),
    ])
    relations.value = mine
    incoming.value = incomingRows
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

async function onSaved(patientId?: string) {
  await load()
  try {
    await patientStore.refresh()
    if (patientId) patientStore.select(patientId)
  } catch {
    // 共享就诊人选择器刷新失败不阻断页面展示
  }
}
onMounted(load)

async function run(task: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await task()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

function openCreate() {
  editing.value = null
  formMode.value = 'create'
  formOpen.value = true
}

async function openEdit(row: RelationView) {
  if (!row.patientId) return
  await run(async () => {
    editing.value = await registrationApi.getPatient(row.patientId!)
    formMode.value = 'edit'
    formOpen.value = true
  })
}

function setDefault(row: RelationView) {
  if (!row.patientId) return
  void run(async () => {
    await registrationApi.setDefaultPatient(row.patientId!)
    ElMessage.success('已设为默认就诊人')
    await load()
    await patientStore.refresh().catch(() => undefined)
  })
}

function revoke(row: RelationView) {
  if (!row.patientId) return
  const verb = row.status === 'PENDING' ? '撤回申请' : '解除与'
  if (!confirm(`${verb} ${row.patientName || ''} 的就诊人关系？解除后保留档案和历史订单。`)) return
  void run(async () => {
    await registrationApi.revokeRelation(row.patientId!)
    ElMessage.success('关系已解除')
    await load()
    await patientStore.refresh().catch(() => undefined)
  })
}

function confirmIncoming(row: RelationView, approved: boolean) {
  if (!confirm(approved ? `批准 ${row.applicantName || ''} 的关系申请？` : `拒绝 ${row.applicantName || ''} 的关系申请？`)) return
  void run(async () => {
    await registrationApi.confirmRelation(row.relationId, approved)
    ElMessage.success(approved ? '已批准' : '已拒绝')
    await load()
  })
}

function openBind() {
  bindForm.patientNo = ''
  bindForm.relationType = 'SELF'
  bindError.value = ''
  bindOpen.value = true
}

async function submitBind() {
  if (busy.value) return
  bindError.value = ''
  if (!bindForm.patientNo.trim()) { bindError.value = '请填写就诊号'; return }
  busy.value = true
  try {
    await registrationApi.bindPatient(bindForm.patientNo.trim(), bindForm.relationType)
    ElMessage.success('绑定申请已提交，等待核验')
    bindOpen.value = false
    await load()
    await patientStore.refresh().catch(() => undefined)
  } catch (e) {
    bindError.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="reg-page">
    <div class="reg-page-head">
      <h2>就诊人管理</h2>
      <div class="reg-tools">
      <div class="reg-tools">
        <button class="reg-btn primary" @click="openCreate">新增本人 / 代办建档</button>
        <button class="reg-btn outline" @click="openBind">绑定已有档案</button>
        <button class="reg-btn" :disabled="loading || busy" @click="load">刷新</button>
      </div>
      </div>
    </div>

    <p v-if="error" class="reg-error" role="alert">{{ error }}</p>

    <section v-if="incoming.length" class="reg-card">
      <h2>待我核验的申请（{{ incoming.length }}）</h2>
      <p class="reg-hint">仅已核验本人或管理员可审批；申请人不能自行审批本人关系。</p>
      <div class="reg-cards" style="margin-top:12px">
        <div v-for="row in incoming" :key="row.relationId" class="reg-item">
          <div>
            <strong>{{ row.applicantName || '申请人' }}</strong>
            <span class="reg-tag warn">待核验</span>
            <p>
              申请关系：{{ label(relationTypeLabels, row.relationType) }} · 就诊人：{{ row.patientName || '—' }}
              <template v-if="row.createTime"> · {{ new Date(row.createTime).toLocaleString('zh-CN') }}</template>
            </p>
          </div>
          <div class="reg-tools">
            <button class="reg-btn primary" :disabled="busy" @click="confirmIncoming(row, true)">批准</button>
            <button class="reg-btn danger" :disabled="busy" @click="confirmIncoming(row, false)">拒绝</button>
          </div>
        </div>
      </div>
    </section>

    <section class="reg-card">
      <h2>我的就诊人</h2>
      <p class="reg-hint">本人新建档案可直接生效；代办建档和绑定已有档案需核验后生效。待核验与代办关系不可用于下单。</p>
      <p v-if="loading" class="reg-hint">正在加载…</p>
      <div v-else-if="!relations.length" class="reg-empty">
        还没有就诊人档案，点击右上角“新增本人 / 代办建档”开始。
      </div>
      <div v-else class="reg-cards" style="margin-top:12px">
        <RelationCard v-for="row in relations" :key="row.relationId" :relation="row" :busy="busy"
                      @edit="openEdit" @default="setDefault" @revoke="revoke" />
      </div>
    </section>

    <div v-if="bindOpen" class="reg-modal-mask" @click.self="bindOpen = false">
      <form class="reg-modal" role="dialog" aria-modal="true" @submit.prevent="submitBind">
        <h2>绑定已有档案</h2>
        <p class="reg-hint">填写院内就诊号并选择关系，提交后进入待核验状态。</p>
        <p v-if="bindError" class="reg-error" role="alert">{{ bindError }}</p>
        <label class="reg-field">就诊号
          <input v-model="bindForm.patientNo" class="reg-input" required maxlength="32" placeholder="例如 DEMO-P001">
        </label>
        <label class="reg-field" style="margin-top:12px">与本人关系
          <select v-model="bindForm.relationType" class="reg-select">
            <option v-for="(text, key) in relationTypeLabels" :key="key" :value="key">{{ text }}</option>
          </select>
        </label>
        <div class="reg-modal-actions">
          <button type="button" class="reg-btn outline" :disabled="busy" @click="bindOpen = false">取消</button>
          <button class="reg-btn primary" :disabled="busy">{{ busy ? '正在提交…' : '提交申请' }}</button>
        </div>
      </form>
    </div>

    <PatientFormDialog :open="formOpen" :mode="formMode" :patient="editing" :admin="admin"
                       @close="formOpen = false" @saved="onSaved" />
  </div>
</template>
