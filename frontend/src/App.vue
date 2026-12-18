<script setup>
import {defineAsyncComponent,computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {DialogRoot,DialogPortal,DialogOverlay,DialogContent,DialogTitle,DialogClose} from 'reka-ui'
import {state,api,facets,path,go,session,msg} from './api'
import Home from './Home.vue'
import Detail from './Detail.vue'
import Community from './Community.vue'
import Account from './Account.vue'
import Admin from './Admin.vue'
import Editor from './Editor.vue'
const Stats=defineAsyncComponent(()=>import('./Stats.vue'))
const area=computed(()=>path.value.split('/')[0])
const id=computed(()=>path.value.split('/')[1])
const register=ref(false),auth=ref({}),ready=ref(false),error=ref(''),busy=ref(false),authError=ref('')
watch(()=>state.auth,()=>{auth.value={};authError.value='';register.value=false})
async function init(){
 try{error.value='';await Promise.all([session(),facets()]);ready.value=true}
 catch(e){error.value=e.message}
}
async function login(){
 busy.value=true;authError.value=''
 try{
  await api('auth/'+(register.value?'register':'login'),auth.value)
  await session();state.auth=false;msg('欢迎，'+state.user.nickname)
 }catch(e){authError.value=e.message}
 finally{busy.value=false}
}
let timer
onMounted(()=>{init();timer=setInterval(()=>{if(state.user && !document.hidden)session().catch(()=>{})},20000)})
onUnmounted(()=>clearInterval(timer))
</script>
<template>
<header><div class="wrap bar">
 <a class="brand" href="#/home"><img src="/mark.svg" width="43" height="40" alt="">AI 安全事件通报</a>
 <nav aria-label="主导航">
  <a v-for="(name,key) in {home:'事件通报',reports:'线索',posts:'社区',stats:'数据统计'}" :key="key" :class="{active:area===key||key==='home'&&area==='events'}" :href="'#/'+key">{{name}}</a>
  <a v-if="state.user?.role==='ADMIN'" href="#/admin" :class="{active:area==='admin'}">管理后台</a>
 </nav>
 <div class="row user">
  <a href="#/topics" :class="{active:area==='topics'}"><svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M4 17h16l-2-4V9a6 6 0 0 0-12 0v4ZM10 20q2 2 4 0"/></svg>标签订阅</a>
  <template v-if="state.user">
   <a href="#/notices" :class="{active:area==='notices'}">通知 <b v-if="state.user.unread">{{state.user.unread}}</b></a>
   <a class="nickname" href="#/profile" :title="state.user.nickname">{{state.user.nickname}}</a>
  </template>
  <button class="login" v-else @click="state.auth=true">登录 / 注册</button>
 </div>
</div></header>
<main class="wrap" :class="{'reading-site':area==='home'||area==='events'}">
<div v-if="error" class="empty">{{error}} <button @click="init">重新连接</button></div>
<template v-else-if="ready">
<Home v-if="area==='home'"/>
<Detail v-else-if="area==='events'" :key="path" :id="id" :section="path.split('/')[2]" :version="path.split('/')[3]"/>
<Community v-else-if="['posts','reports'].includes(area)" :key="path" :kind="area==='posts'?'POST':'REPORT'" :id="id"/>
<Stats v-else-if="area==='stats'" :key="area"/>
<Editor :section="path.split('/')[2]" v-else-if="area==='admin' && state.user?.role==='ADMIN' && id" :key="path" :id="id"/>
<Admin v-else-if="area==='admin' && state.user?.role==='ADMIN'" :key="path" :id="id"/>
<Account v-else-if="['topics','profile','notices'].includes(area)" :key="area" :area="area"/>
<div v-else class="empty"><button v-if="!state.user" @click="state.auth=true">请登录后访问</button><a v-else href="#/home">返回首页</a></div>
</template>
</main>
<footer class="wrap row apart"><span>AI 安全事件通报平台</span><span>部分事件改编自 <a href="https://incidentdatabase.ai/" target="_blank" rel="noreferrer">AI Incident Database</a> · <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noreferrer">CC BY-SA 4.0</a></span></footer>
<DialogRoot v-model:open="state.auth"><DialogPortal><DialogOverlay class="shade"/><DialogContent class="dialog" :aria-describedby="undefined">
<DialogTitle>{{register?'创建账号':'登录'}}</DialogTitle><DialogClose class="close" aria-label="关闭">×</DialogClose>
<form @submit.prevent="login"><label>{{register?'用户名':'用户名或邮箱'}}<input required v-model="auth.username" autocomplete="username" :placeholder="register?'3–40 位字母、数字、下划线':''"></label>
<label v-if="register">邮箱<input type="email" required v-model="auth.email"></label>
<label>密码<input type="password" required minlength="8" v-model="auth.password" :autocomplete="register?'new-password':'current-password'" placeholder="至少 8 位"></label>
<div v-if="authError" class="error">{{authError}}</div><button class="primary" :disabled="busy">{{register?'注册并登录':'登录'}}</button>
<button type="button" class="link" @click="register=!register;authError=''">{{register?'已有账号，去登录':'创建账号'}}</button></form>
</DialogContent></DialogPortal></DialogRoot>
<div class="toast" v-if="state.toast" role="status">{{state.toast}}</div>
</template>
