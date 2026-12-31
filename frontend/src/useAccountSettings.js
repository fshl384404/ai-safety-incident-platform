import { ref, watch } from 'vue'
import { state, api, session, logout as logoutSession, go, msg } from './api'
import { promptDialog } from './ui'

/** 表单使用独立副本，编辑时不改变全局用户资料。 */
export function useAccountSettings() {
  const nickname = ref(state.user?.nickname || '')
  const avatar = ref(state.user?.avatar || '')
  const password = ref({})
  const profileBusy = ref(false)
  const passwordBusy = ref(false)

  watch(() => state.user?.nickname, value => { nickname.value = value || '' })
  watch(() => state.user?.avatar, value => { avatar.value = value || '' })
  watch(() => state.user?.id, () => { password.value = {} })

  async function saveProfile() {
    if (profileBusy.value) return
    profileBusy.value = true
    try {
      await api('me', { nickname: nickname.value, avatar: avatar.value || null }, 'PATCH')
      await session()
      msg('个人资料已保存')
    } catch (error) {
      msg(error.message)
    } finally {
      profileBusy.value = false
    }
  }

  async function savePassword() {
    if (passwordBusy.value) return
    passwordBusy.value = true
    try {
      const { old, password: next } = password.value
      await api('me', { old, password: next }, 'PATCH')
      password.value = {}
      await session()
      go('home')
      state.auth = true
      msg('密码已更新，请重新登录')
    } catch (error) {
      msg(error.message)
    } finally {
      passwordBusy.value = false
    }
  }

  async function deactivate() {
    const user = state.user
    if (!user) return
    const typed = await promptDialog({
      title: '注销账户', message: '注销后不可恢复，请输入当前用户名确认。', label: '用户名',
      rawCompare: true, maxLength: 60, danger: true, confirmText: '确认注销',
      validate: value => value === user.username ? '' : '用户名不匹配'
    })
    // await 期间 session() 可能替换 state.user。提交 DELETE 前核对账号 id，避免沿用其他会话的确认结果。
    if (typed !== user.username || state.user?.id !== user.id) return
    try {
      await api('me', {}, 'DELETE')
      await session()
      go('home')
      msg('账户已注销')
    } catch (error) {
      msg(error.message)
    }
  }

  async function logout() {
    try {
      await logoutSession()
      go('home')
      msg('已退出登录')
    } catch (error) {
      msg(error.message)
    }
  }

  return { nickname, avatar, password, profileBusy, passwordBusy, saveProfile, savePassword, deactivate, logout }
}
