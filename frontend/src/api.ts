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
http.interceptors.response.use(response => response, error => {
  if (error.response?.status === 401 && error.config?.headers?.Authorization) {
    sessionStorage.removeItem(tokenKey)
    window.dispatchEvent(new Event('carelink:expired'))
  }
  const message = error.response?.data?.message
  return Promise.reject(new Error(message || '暂时无法连接服务，请检查网络或稍后重试'))
})

// Business modules share the same /api/v1 base URL, session handling and error mapping.
export async function request<T>(method: string, url: string, data?: unknown, key?: string) {
  if (!url.startsWith('/') || url.startsWith('//') || url.includes('\\')) {
    throw new Error('请使用组内 API 相对路径')
  }
  const { data: result } = await http.request<Result<T>>({ method, url, data, headers: key ? { 'Idempotency-Key': key } : undefined })
  if (result.code !== 200) throw new Error(result.message)
  return result.data
}
export const api = {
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
