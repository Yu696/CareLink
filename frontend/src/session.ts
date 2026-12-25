import { defineStore } from 'pinia'
import { usePatient } from './shared/patient'
import { ref } from 'vue'
import { api, tokenKey, type Account } from './api'

export const useSession = defineStore('session', () => {
  const user = ref<Account | null>(null)
  function clear() {
    usePatient().clear()
    user.value = null
    sessionStorage.removeItem(tokenKey)
  }
  async function refresh() {
    user.value = await api.me()
  }
  async function login(username: string, password: string) {
    const { token } = await api.login(username, password)
    sessionStorage.setItem(tokenKey, token)
    try { await refresh() } catch (error) { clear(); throw error }
  }
  return { user, clear, refresh, login }
})
