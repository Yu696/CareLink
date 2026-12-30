<script setup lang="ts">
import FilePreview from "./shared/FilePreview.vue"
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api, request, checkPassword, type Account, type Role } from './api'

const rows=ref<Account[]>([]), roles=ref<Role[]>([])
const page=ref(1), total=ref(0), query=ref(''), role=ref(''), status=ref('')
const busy=ref(false), error=ref(''), selected=ref<Account>()
const mode=ref<'list'|'edit'|'create'|'roles'|'password'>('list')
const name=ref(''), username=ref(''), phone=ref(''), password=ref(''), chosen=ref<string[]>([])
const file=ref<File>()
const format=(codes:string[])=>roles.value.filter(r=>codes.includes(r.roleCode)).map(r=>r.roleName).join(' · ')
async function run(task:()=>Promise<void>){
  busy.value=true
  error.value=''
  try { await task() } catch (e) { error.value=(e as Error).message } finally { busy.value=false }
}
async function load(){
  const params=new URLSearchParams({page:String(page.value),size:'8'})
  if(query.value) params.set('keyword',query.value)
  if(status.value) params.set('status',status.value)
  if(role.value) params.set('roleCode',role.value)
  const result=await request<{items:Account[],total:number}>('GET','/users?'+params)
  rows.value=result.items
  total.value=result.total
}
function search(n:number){page.value=n; void run(load)}
function open(next:typeof mode.value, row?:Account){
  selected.value=row
  mode.value=next
  username.value=row?.username||''
  name.value=row?.realName||''
  phone.value=password.value=error.value=''
  chosen.value=roles.value.filter(r=>row?.roles.includes(r.roleCode)).map(r=>r.roleId)
  file.value=undefined
}
function toggle(row:Account){
  const enabled=row.status==='ENABLED'
  if(!confirm('确定'+(enabled?'停用':'启用')+'账号 '+row.username+'？'))return
  void run(async()=>{
    await request('PATCH','/users/'+row.userId+'/status',{status:enabled?'DISABLED':'ENABLED'})
    await load()
  })
}
async function save(){
  await run(async()=>{
    const row=selected.value, url='/users/'+row?.userId
    if(mode.value==='create'||mode.value==='password')checkPassword(password.value)
    if(mode.value==='roles'||mode.value==='create'){
      if(!chosen.value.length) throw new Error('请至少选择一个角色')
    }
    if(mode.value==='password') await request('PUT',url+'/password',{newPassword:password.value})
    else if(mode.value==='roles')await request('PUT',url+'/roles',{roleIds:chosen.value})
    else {
      let avatarFileId=row?.avatar?.split('/').at(-2)
      if(file.value){
        const data=new FormData()
        data.set('file',file.value)
        data.set('bizType','AVATAR')
        if(row)data.set('bizId',row.userId)
        avatarFileId=(await request<{fileId:string}>('POST','/files',data)).fileId
      }
      const body={realName:name.value.trim(),phone:phone.value||undefined,avatarFileId}
      if(row) await request('PUT',url,body)
      else await request('POST','/users',{...body,username:username.value,password:password.value,roleIds:chosen.value})
    }
    open('list')
    ElMessage.success('已保存')
    await load()
  })
}
onMounted(()=>run(async()=>{roles.value=await api.roles();await load()}))
</script>

<template>
  <div class="cl-card clinical">
    <h2>账号管理</h2>
    <p v-if="error" role="alert" class="error">{{error}}</p>
    <template v-if="mode==='list'">
      <form class="tools" @submit.prevent="search(1)">
        <input v-model.trim="query" class="grow" placeholder="搜索账号或姓名" aria-label="账号或姓名">
        <select v-model="role" aria-label="角色筛选" @change="search(1)"><option value="">全部角色</option>
          <option v-for="r in roles" :key="r.roleId" :value="r.roleCode">{{r.roleName}}</option></select>
        <select v-model="status" aria-label="状态筛选" @change="search(1)"><option value="">全部状态</option>
          <option value="ENABLED">启用</option><option value="DISABLED">停用</option></select>
        <button :disabled="busy">查询</button>
        <button type="button" class="accent" :disabled="busy" @click="open('create')">新增账号</button>
      </form>
      <p v-if="busy" role="status">正在加载账号…</p>
      <p v-else-if="!rows.length&&!error">没有匹配的账号</p>
      <div v-for="row in rows" :key="row.userId" class="item">
        <FilePreview :name="row.realName||row.username" :avatar="row.avatar" />
        <div class="grow"><strong>{{row.realName||row.username}}</strong> <small>{{row.username}}</small>
          <p>{{format(row.roles)}} · {{row.status==='ENABLED'?'启用':'停用'}}</p></div>
        <div class="tools"><button @click="open('edit',row)">资料</button>
          <button @click="open('roles',row)">角色</button>
          <button @click="open('password',row)">重置密码</button>
          <button :disabled="busy" @click="toggle(row)">{{row.status==='ENABLED'?'停用':'启用'}}</button></div>
      </div>
      <div v-if="!busy" class="tools"><small class="grow">共 {{total}} 个账号 · 第 {{page}} 页</small>
        <button :disabled="page<=1||busy" @click="search(page-1)">上一页</button>
        <button :disabled="page*8>=total||busy" @click="search(page+1)">下一页</button></div>
    </template>
    <form v-else class="stack" @submit.prevent="save">
      <h3>{{ {edit:'编辑资料',create:'新增账号',roles:'分配角色',password:'重置密码'}[mode] }} {{selected?.username}}</h3>
      <label v-if="mode==='create'">登录账号<input v-model.trim="username" required pattern="[a-zA-Z0-9_.\-]{3,64}"></label>
      <template v-if="mode==='edit'||mode==='create'">
        <label>姓名<input v-model.trim="name" maxlength="100" required></label>
        <label>手机号<input v-model.trim="phone" type="tel" :placeholder="selected?.phone||'选填'"></label>
        <FilePreview :name="name||username" :avatar="selected?.avatar" :file="file" />
        <label>头像<input type="file" accept="image/jpeg,image/png" @change="file=($event.target as HTMLInputElement).files?.[0]"></label>
      </template>
      <label v-if="mode==='password'||mode==='create'">新密码<input v-model="password" autocomplete="new-password" type="password" minlength="8" required></label>
      <template v-if="mode==='roles'||mode==='create'">
        <div class="gridchecks"><label v-for="r in roles" :key="r.roleId"><input v-model="chosen" type="checkbox" :disabled="r.status!=='ENABLED'" :value="r.roleId"> {{r.roleName}}</label></div>
        <small>移除医生角色会关闭所有科室的门诊开关。重新授权后需单独开启。</small>
      </template>
      <div class="tools"><button class="accent" :disabled="busy">保存</button><button type="button" :disabled="busy" @click="open('list')">取消</button></div>
    </form>
  </div>
</template>
