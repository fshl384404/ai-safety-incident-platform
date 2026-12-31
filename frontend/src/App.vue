<script setup>
import {defineAsyncComponent,computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {DialogRoot,DialogPortal,DialogOverlay,DialogContent,DialogTitle,DialogClose} from 'reka-ui'
import {state,api,facets,path,go,session,msg} from './api'
import Home from './Home.vue'
import Detail from './Detail.vue'
import Community from './Community.vue'
import Reports from './Reports.vue'
import Me from './Me.vue'
import Admin from './Admin.vue'
import Editor from './Editor.vue'
import Avatar from './Avatar.vue'
import PromptHost from './PromptHost.vue'
import ModerateModal from './ModerateModal.vue'
const Stats=defineAsyncComponent(()=>import('./Stats.vue'))
const area=computed(()=>path.value.split('/')[0])
const id=computed(()=>path.value.split('/')[1])
const register=ref(false),auth=ref({}),ready=ref(false),error=ref(''),busy=ref(false),authError=ref(''),showAuthPwd=ref(false)
const legacy={topics:'me/subscriptions',notices:'me/notices',profile:'me/settings'}
watch(()=>area.value,a=>{if(legacy[a]){history.replaceState({},'','/'+legacy[a]);path.value=legacy[a]}},{immediate:true})
watch(()=>state.auth,open=>{auth.value={};authError.value='';register.value=false;showAuthPwd.value=false;if(!open){state.authHint='';state.afterLogin=null}})
async function init(){
 try{error.value='';await Promise.all([session(),facets()]);ready.value=true}
 catch(e){error.value=e.message}
}
async function login(){
 busy.value=true;authError.value=''
 try{
  await api('auth/'+(register.value?'register':'login'),auth.value)
  await session()
  // auth 的监听器会清空 afterLogin，先取出回调并清除引用，避免下一次登录重复执行。
  const next=state.afterLogin
  state.afterLogin=null;state.authHint='';state.auth=false
  msg('欢迎，'+state.user.nickname)
  if(typeof next==='function'){
   try{await next()}catch(err){msg(err?.message||'登录后操作未完成，请重试')}
  }
 }catch(e){authError.value=e.message}
 finally{busy.value=false}
}
let timer
// 定时器与 visibilitychange 共用此入口，隐藏标签页不轮询，恢复可见时主动同步一次。
function syncWhenVisible(){if(state.user && !document.hidden)session().catch(()=>{})}
onMounted(()=>{
 init()
 timer=setInterval(syncWhenVisible,60000)
 document.addEventListener('visibilitychange',syncWhenVisible)
})
onUnmounted(()=>{clearInterval(timer);document.removeEventListener('visibilitychange',syncWhenVisible)})
const baseTitle=computed(()=>{
 if(area.value==='events'&&id.value)return '事件详情 - AI 安全事件通报平台'
 return ({home:'事件通报',reports:'报告',posts:'社区',stats:'统计',me:'个人中心',admin:'管理后台'}[area.value]||'页面')+' - AI 安全事件通报平台'
})
watch([area,id,baseTitle],()=>{document.title=baseTitle.value},{immediate:true})
</script>
<template>
<header><div class="wrap bar">
 <a class="brand" href="/home"><img src="/mark.svg" width="43" height="40" alt="">AI 安全事件通报</a>
 <nav aria-label="主导航">
  <a v-for="(name,key) in {home:'事件',reports:'报告',posts:'社区',stats:'统计'}" :key="key" :class="{active:area===key||key==='home'&&area==='events'}" :href="'/'+key">{{name}}</a>
  <a v-if="state.user?.role==='ADMIN'" href="/admin" :class="{active:area==='admin'}">管理后台</a>
 </nav>
 <div class="row user">
  <a v-if="state.user" class="me-entry" href="/me" :class="{active:area==='me'}" :title="'个人中心 · '+state.user.nickname">
   <Avatar :nickname="state.user.nickname" :avatar="state.user.avatar" :id="state.user.id" size="mini"/>
   <span class="nickname">{{state.user.nickname}}</span>
   <b v-if="state.user.unread" :aria-label="state.user.unread+' 条未读通知'">{{state.user.unread}}</b>
  </a>
  <button class="login" v-else @click="state.auth=true">登录 / 注册</button>
 </div>
</div></header>
<main class="wrap" :class="{'reading-site':area==='home'||area==='events'}">
<div v-if="error" class="empty">{{error}} <button @click="init">重新连接</button></div>
<template v-else-if="ready">
<Home v-if="area==='home'"/>
<Detail v-else-if="area==='events'" :key="'event-'+id" :id="id" :section="path.split('/')[2]" :version="path.split('/')[3]"/>
<Reports v-else-if="area==='reports'" :id="id"/>
<Community v-else-if="area==='posts'" :key="path" kind="POST" :id="id"/>
<Stats v-else-if="area==='stats'" :key="area"/>
<Editor :section="path.split('/')[2]" v-else-if="area==='admin' && state.user?.role==='ADMIN' && (id==='new' || /^\d+$/.test(id||''))" :key="path" :id="id"/>
<Admin v-else-if="area==='admin' && state.user?.role==='ADMIN'" :key="path" :id="id"/>
<Me v-else-if="area==='me'" :path="path"/>
<div v-else class="empty route-empty">
 <template v-if="area==='admin' && state.user && state.user.role!=='ADMIN'"><h2>需要管理员权限</h2><p>当前账号没有访问管理后台的权限。</p></template>
 <template v-else-if="!state.user && area==='admin'"><h2>请先登录管理员账号</h2><p>管理后台仅对管理员开放。</p><button class="primary" @click="state.auth=true">登录 / 注册</button></template>
 <template v-else><h2>页面不存在或链接已失效</h2><p>请从事件首页继续浏览。</p></template>
 <a href="/home">返回事件首页 →</a>
</div>
</template>
</main>
<footer class="wrap row apart"><span>AI 安全事件通报平台</span><span>部分事件改编自 <a href="https://incidentdatabase.ai/" target="_blank" rel="noreferrer">AI Incident Database</a> · <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noreferrer">CC BY-SA 4.0</a></span></footer>
<DialogRoot v-model:open="state.auth"><DialogPortal><DialogOverlay class="shade"/><DialogContent class="dialog" :aria-describedby="undefined">
<DialogTitle>{{register?'创建账号':'登录'}}</DialogTitle><DialogClose class="close" aria-label="关闭">×</DialogClose>
<p v-if="state.authHint" class="auth-hint">{{state.authHint}}</p>
<form @submit.prevent="login"><label>{{register?'用户名':'用户名或邮箱'}}<input required v-model="auth.username" autocomplete="username" :placeholder="register?'3–40 位字母、数字、下划线':''"></label>
<label v-if="register">邮箱<input type="email" required v-model="auth.email"></label>
<label>密码<span class="pwd-field"><input :type="showAuthPwd?'text':'password'" required minlength="8" v-model="auth.password" :autocomplete="register?'new-password':'current-password'" placeholder="至少 8 位"><button type="button" class="pwd-toggle" :aria-label="showAuthPwd?'隐藏密码':'显示密码'" :title="showAuthPwd?'隐藏密码':'显示密码'" :aria-pressed="showAuthPwd" @click="showAuthPwd=!showAuthPwd"><svg v-if="!showAuthPwd" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/></svg><svg v-else width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m3 3 18 18"/><path d="M10.6 10.6a3 3 0 0 0 4.2 4.2"/><path d="M9.9 5.2A10.6 10.6 0 0 1 12 5c6.4 0 10 7 10 7a17.6 17.6 0 0 1-3.2 4.2M6.4 6.4A17.4 17.4 0 0 0 2 12s3.6 7 10 7c1.8 0 3.5-.4 4.9-1.1"/></svg></button></span></label>
<div v-if="authError" class="error">{{authError}}</div><button class="primary" :disabled="busy">{{register?'注册并登录':'登录'}}</button>
<button type="button" class="link" @click="register=!register;authError='';showAuthPwd=false">{{register?'已有账号，去登录':'创建账号'}}</button></form>
</DialogContent></DialogPortal></DialogRoot>
<div class="toast" v-if="state.toast" role="status">{{state.toast}}</div>
<PromptHost/>
<ModerateModal/>
</template>
<style scoped>
.route-empty{flex-direction:column;gap:8px;padding:64px 20px}
.route-empty h2{font-size:24px;color:#172540;margin:0}
.route-empty p{color:#60708a;margin:0 0 8px}
</style>
