import axios from 'axios'

export interface Account {
  userId: string
  username: string
  realName: string | null
  phone: string | null
  status: string
  roles: string[]
  avatar?: string | null
  lastLoginTime: string | null
}
export interface Role {
  roleId: string
  roleCode: string
  roleName: string
  description?: string
  status: string
}
type Result<T> = { code: number; message: string; data: T; traceId: string; timestamp: string }
export const tokenKey = 'carelink.session'
export const http = axios.create({ baseURL: '/api/v1', timeout: 12000 })
http.interceptors.request.use(config => {
  const token = sessionStorage.getItem(tokenKey)
  if (token && !['/auth/login','/auth/register'].includes(config.url || '')) {
    config.headers.Authorization = 'Bearer ' + token
  }
  return config
})
export class ApiError extends Error {
  constructor(message: string, readonly code?: number, readonly traceId?: string, readonly status?: number) {
    super(message)
  }
}
export function expireSession(token: string | null) {
  if (!token || token !== sessionStorage.getItem(tokenKey)) return
  sessionStorage.removeItem(tokenKey)
  window.dispatchEvent(new Event('carelink:expired'))
}
http.interceptors.response.use(response => response, error => {
  const status = error.response?.status
  if (status === 401) expireSession(error.config?.headers?.Authorization?.slice(7))
  const result = error.response?.data
  const fallback = error.code === 'ECONNABORTED' ? '请求超时，请刷新确认处理结果' : '暂时无法连接服务，请检查网络或稍后重试'
  return Promise.reject(new ApiError(result?.message || fallback, result?.code, result?.traceId, status))
})

export async function downloadFile(id: string) {
  if (!/^\d+$/.test(id)) throw new Error('无效的文件编号')
  return (await http.get<Blob>('/files/' + id + '/download', { responseType: 'blob' })).data
}

// Business modules share the same /api/v1 base URL, session handling and error mapping.
export async function request<T>(method: string, url: string, data?: unknown, key?: string, options: { timeout?: number, signal?: AbortSignal } = {}) {
  if (!url.startsWith('/') || url.startsWith('//') || url.includes('\\')) {
    throw new Error('请使用组内 API 相对路径')
  }
  const ai = url.startsWith('/triage/') || /^\/scheduling\/rules\/\d+\/parse$/.test(url)
  const { data: result } = await http.request<Result<T>>({
    method, url, data, signal: options.signal,
    timeout: options.timeout ?? (ai ? 75000 : 12000),
    headers: key ? { 'Idempotency-Key': key } : undefined
  })
  if (![200,202].includes(result.code)) throw new ApiError(result.message, result.code, result.traceId)
  return result.data
}
export const api = {
  workspaceTargets: () => request<string[]>('GET', '/auth/sso/targets'),
  workspaceCode: (target: string) =>
    request<{code: string; target: string; callback: string; expiresIn: number}>('POST', '/auth/sso/code', { target }),
  login: (username: string, password: string) =>
    request<{ token: string }>('POST', '/auth/login', { username, password }),
  register: (username: string, password: string, phone?: string) =>
    request<{ userId: string }>('POST', '/auth/register', { username, password, phone }),
  me: () => request<Account>('GET','/auth/me'),
  roles: () => request<Role[]>('GET','/roles'),
  logout: () => request<null>('POST','/auth/logout'),
  password: (oldPassword: string, newPassword: string) =>
    request<null>('PUT','/auth/password', { oldPassword, newPassword }),
}
export function checkPassword(password: string) {
  if (password.length < 8 || new TextEncoder().encode(password).length > 72 || !password.trim())
    throw new Error('密码至少 8 个字符，最多 72 字节')
}
