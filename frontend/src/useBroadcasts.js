import { ref, watch } from 'vue'
import { api, msg } from './api'
import { confirmDialog } from './ui'

/** 切换后台栏目时保留未发送的草稿，首次直达和站内切换共用一个加载入口。 */
export function useBroadcasts(tab) {
  const bcast = ref({ title: '', body: '' })
  const bcastList = ref([])
  const bcastBusy = ref(false)
  let requestId = 0

  async function loadBroadcasts() {
    const id = ++requestId
    try {
      const items = await api('admin/broadcasts')
      if (id === requestId) bcastList.value = items
    } catch (error) {
      if (id === requestId && tab.value === 'broadcast') msg(error.message)
    }
  }

  watch(tab, current => {
    if (current === 'broadcast') loadBroadcasts()
  }, { immediate: true })

  async function sendBroadcast() {
    if (bcastBusy.value || !bcast.value.title.trim() || !bcast.value.body.trim()) return
    if (!await confirmDialog({ title: '发送广播', message: '发送给全部启用用户？', confirmText: '发送' })) return
    bcastBusy.value = true
    try {
      await api('admin/broadcast', bcast.value)
      bcast.value = { title: '', body: '' }
      msg('已发送')
      await loadBroadcasts()
    } catch (error) {
      msg(error.message)
    } finally {
      bcastBusy.value = false
    }
  }

  return { bcast, bcastList, bcastBusy, sendBroadcast }
}
