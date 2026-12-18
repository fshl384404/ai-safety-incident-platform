<script setup>
import PageBanner from './PageBanner.vue'
import {ref,computed,onMounted,watch} from 'vue'
import {state,api,results,follow,go,session,msg,time,kinds,facets} from './api'
import Pages from './Pages.vue'
const props=defineProps(['area'])
const page=ref(1), nickname=ref(state.user?.nickname||''),password=ref({}),search=ref('')
const {data,error,pending,load}=results(()=>props.area==='notices'?'notices?page='+page.value:'tags')
const category=ref('')
const subscribed=ref(false)
const shown=computed(()=>state.facets.items.filter(t=>
 (!category.value||t.kind===category.value)&&
 (!subscribed.value||state.user?.tags.includes(t.id))&&
 t.name.toLowerCase().includes(search.value.trim().toLowerCase())
))
watch(()=>state.user?.id,()=>subscribed.value=false)
watch(()=>state.user?.nickname,v=>nickname.value=v||'')
onMounted(()=>{if(props.area==='topics')facets()})
async function read(id,target){try{await api('notices/'+id,{});await session();if(target)go('events/'+target);else await load()}catch(e){msg(e.message)}}
async function save(form){try{await api('me',form,'PATCH');await session();if(form.password){go('home');state.auth=true;msg('密码已更新，请重新登录')}else msg('昵称已修改')}catch(e){msg(e.message)}}
async function logout(){try{await api('auth/logout',{});await session();go('home');msg('已退出登录')}catch(e){msg(e.message)}}
</script>
<template><section class="narrow topics-page" v-if="area==='topics'">
<PageBanner kind="topics" title="标签订阅"><p>新通报命中任一订阅标签时，将收到一条站内通知。</p></PageBanner>
<div class="row feed-tools">
 <input type="search" aria-label="搜索标签" placeholder="搜索标签" v-model="search">
 <select v-model="category" aria-label="标签分类"><option value="">全部分类</option><option v-for="k in kinds()" :key="k">{{k}}</option></select>
 <button v-if="state.user" :aria-pressed="subscribed" :class="{chosen:subscribed}" @click="subscribed=!subscribed">只看已订阅 · {{state.user.tags.length}}</button>
</div>
<div v-if="!shown.length" class="empty">{{subscribed&&!state.user?.tags.length?'尚未订阅任何标签':'没有匹配的标签'}} <button class="link" @click="category='';search='';subscribed=false">查看全部</button></div>
<div v-for="kind in kinds()" :key="kind" v-show="shown.some(t=>t.kind===kind)" class="entry"><h3>{{kind}}</h3><div class="row wrap-tags"><button v-for="t in shown.filter(t=>t.kind===kind)" :key="t.id" class="pill" :aria-pressed="!!state.user?.tags.includes(t.id)" :class="{blue:state.user?.tags.includes(t.id)}" :disabled="!t.active&&!state.user?.tags.includes(t.id)" @click="follow(t)">{{t.name}} {{state.user?.tags.includes(t.id)?'✓':'＋'}}</button></div></div></section>
<section class="narrow empty" v-else-if="!state.user"><button @click="state.auth=true">请登录后查看</button></section>
<section class="narrow inbox" v-else-if="area==='notices'"><div class="row apart"><h2>站内通知 <small>{{state.user.unread}} 条未读</small></h2><button :disabled="!state.user.unread" @click="read(0)">全部标为已读</button></div>
<Pages v-bind="{data,error,pending}" @page="page=$event" @retry="load"><template #empty>还没有通知。<a href="#/topics">订阅标签</a></template><article v-for="n in data.items" :key="n.id" class="entry" :class="{unseen:!n.seen}"><small>{{n.seen?'已读':'● 未读'}} · {{time(n.createdAt)}}</small><h3><button class="link" @click="read(n.id,n.eventId)">{{n.title}}</button></h3><p>命中标签 · {{n.matched}}</p><button v-if="!n.seen" @click="read(n.id)">标为已读</button></article></Pages></section>
<section class="narrow profile" v-else>
<div class="row identity"><span class="avatar" aria-hidden="true">{{Array.from(state.user.nickname)[0]}}</span><div><h2>个人账号</h2><small>{{state.user.username}} · {{state.user.email}}</small></div><button @click="logout">退出登录</button></div>
<div class="grid"><form @submit.prevent="save({nickname})"><h3>个人资料</h3><label>昵称<input v-model="nickname" required maxlength="60"></label><button class="primary">保存昵称</button></form><form class="entry" @submit.prevent="save(password)"><h3>账号安全</h3><label>当前密码<input v-model="password.old" type="password" required autocomplete="current-password"></label><label>新密码<input v-model="password.password" type="password" required minlength="8" autocomplete="new-password"></label><button class="primary">修改密码</button></form></div></section></template>

