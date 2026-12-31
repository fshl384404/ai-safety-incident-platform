<script setup>
import {ref,computed,watch,onMounted,onBeforeUnmount} from 'vue'
import {api,state,time,date,follow,msg,requireLogin,go} from './api'
import {promptDialog,confirmDialog} from './ui'
import EventArt from './EventArt.vue'
import Community from './Community.vue'
const props=defineProps(['id','section','version'])
const base='events/'+props.id
const item=ref(),history=ref([]),error=ref(''),selectedVersion=ref(null),current=ref({}),previous=ref({}),historyExpanded=ref(false),favorited=ref(false),versionLoading=ref(false),restoring=ref(false),deletingEvent=ref(false)
const snapCache=new Map()
let versionSeq=0
const d=computed(()=>Object.keys(current.value).length?current.value:item.value?.document)
const fields={title:'标题',summary:'摘要',occurredOn:'发生日期',precision:'时间精度',discoveredOn:'发现日期',tags:'标签',sources:'公开来源',timeline:'时间线'}

const navItems=computed(()=>[
 {id:'overview',label:'概览'},
 ...(d.value?.timeline?.length?[{id:'timeline',label:'时间线'}]:[]),
 {id:'sources',label:'来源'},
 {id:'discussion',label:'讨论'},
 {id:'history',label:'历史'}
])
const activeNav=ref('overview')
let scrollRaf=0
// 用 scrollRaf 合并同一帧的滚动事件，避免在每个事件中重复读取章节的布局信息。
function onScrollSpy(){
 if(scrollRaf)return
 scrollRaf=requestAnimationFrame(()=>{
  scrollRaf=0
  const line=window.scrollY+190
  let cur=navItems.value[0]?.id||'overview'
  for(const n of navItems.value){
   const el=document.getElementById(n.id)
   if(el&&el.getBoundingClientRect().top+window.scrollY<=line)cur=n.id
  }
  activeNav.value=cur
 })
}
function jump(id){
 if(id==='history')historyExpanded.value=true
 activeNav.value=id
 const el=document.getElementById(id)
 if(!el)return
 const top=el.getBoundingClientRect().top+window.scrollY-120
 window.scrollTo({top,behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'})
}

// 将不同结构的字段归一为字符串数组，再比较相邻快照。数组顺序也参与差异判断。
function lines(doc,k){const v=doc?.[k];if(!v)return [];return Array.isArray(v)?v.map(x=>k==='tags'?x.kind+' · '+x.name:[x.date,x.precision,x.name,x.title,x.body,x.url].filter(Boolean).join(' · ')):String(v).split('\n')}
const changes=computed(()=>selectedVersion.value>1?Object.keys(fields).map(k=>({label:fields[k],before:lines(previous.value,k),after:lines(current.value,k)})).filter(x=>JSON.stringify(x.before)!==JSON.stringify(x.after)):[])
// 当前版本复用详情响应。snapCache 只用版本号作键，依赖 App.vue 以事件 id 为 key 重建组件。
async function snapshotOf(number){
 if(number===item.value.revision)return item.value.document
 if(snapCache.has(number))return snapCache.get(number)
 const doc=await api(base+'/revisions/'+number)
 snapCache.set(number,doc)
 return doc
}
async function loadVersion(number){
 // 每次切换都并发读取当前和上一版。成功、异常和 finally 都要校验序号，防止旧请求改写新状态。
 const seq=++versionSeq
 selectedVersion.value=number
 versionLoading.value=true
 try{
  const [cur,prev]=await Promise.all([snapshotOf(number),number>1?snapshotOf(number-1):Promise.resolve({})])
  if(seq!==versionSeq)return
  current.value=cur;previous.value=prev
 }catch(e){if(seq===versionSeq)msg(e.message)}
 finally{if(seq===versionSeq)versionLoading.value=false}
}
async function init(){
 try{
  const [detail,revs]=await Promise.all([api(base),api(base+'/revisions')])
  item.value=detail;history.value=revs;favorited.value=!!item.value.favorited
  document.title=(detail.document.titleZh||detail.document.title||'事件详情')+' - AI 安全事件通报平台'
  await loadVersion(Number(props.version)||item.value.revision)
  if(state.user)api('me/history',{eventId:Number(props.id)}).catch(()=>{})
 }
 catch(e){error.value=e.message}
}
watch(()=>props.version,v=>{
 if(!item.value)return
 const number=Number(v)||item.value.revision
 if(number!==selectedVersion.value)loadVersion(number)
})
async function toggleFavorite(){
 if(!requireLogin('登录后即可收藏事件',toggleFavorite))return
 try{const r=await api('me/favorites/'+props.id,{saved:!favorited.value},'PUT');favorited.value=r.saved;msg(favorited.value?'已收藏':'已取消收藏')}catch(e){msg(e.message)}
}
function subscribed(t){return !!state.user&&(state.user.tags||[]).includes(t.id)}
function openTag(t){
 const key=t.kind==='威胁类型'?'threatTagId':'tagId'
 go('home?'+new URLSearchParams({[key]:String(t.id)}).toString())
}
async function toggleFollow(t){await follow(t)}
// 路径中的 selectedVersion 是恢复来源。请求体中的 rowVersion 必须从当前记录读取，不能用历史版本号替代。
async function restore(){
 const reason=await promptDialog({title:'恢复此版本',label:'说明',multiline:true,maxLength:450})
 if(!reason)return
 try{const row=await api('admin/'+base);await api('admin/'+base+'/revisions/'+selectedVersion.value+'/restore',{changeNote:reason,rowVersion:row.rowVersion});await init();msg('已恢复')}catch(e){msg(e.message)}
}
async function removeEvent(){
 if(deletingEvent.value)return
 const ok=await confirmDialog({title:'删除事件',message:'删除后不可恢复。',confirmText:'删除',danger:true})
 if(!ok)return
 deletingEvent.value=true
 try{
  await api('admin/events/'+props.id,{reason:'管理员删除'},'DELETE')
  msg('已删除')
  go('home')
 }catch(e){msg(e.message)}finally{deletingEvent.value=false}
}
onMounted(()=>{init();window.addEventListener('scroll',onScrollSpy,{passive:true})})
onBeforeUnmount(()=>{window.removeEventListener('scroll',onScrollSpy);cancelAnimationFrame(scrollRaf)})
</script>
<template>
<section class="bulletin"><a v-if="error" class="wrap" href="/home">← 事件</a><div v-if="error" class="empty">{{error}}</div><div v-else-if="!d" class="wrap detail-sk" aria-busy="true" aria-label="事件加载中"><i class="sk-kicker"></i><b class="sk-h1"></b><b class="sk-h1 w60"></b><div class="sk-p"></div><div class="sk-p w75"></div></div>
<template v-if="d"><div class="cover"><div class="wrap">
<div class="row apart"><a href="/home">← 事件</a><a :href="'/reports/new?eventId='+id">＋ 提交报告</a></div>
<div v-if="selectedVersion&&selectedVersion<item.revision" class="entry old-version"><span>历史版本 v{{selectedVersion}}</span><a :href="'/events/'+id">返回最新版本 →</a></div>
<div class="detail-heading"><div><small>事件发生于 {{date(d.occurredOn,d.precision)}} · 平台通报于 {{time(item.publishedAt)}}</small><h1>{{d.titleZh||d.title}}</h1>
<div class="detail-acts">
 <button type="button" class="act-btn fav" :class="{on:favorited}" :aria-pressed="favorited" @click="toggleFavorite">{{favorited?'★ 已收藏':'☆ 收藏'}}</button>
 <a v-if="state.user?.role==='ADMIN'" class="act-btn" :href="'/admin/'+id">编辑</a>
 <button v-if="state.user?.role==='ADMIN'" type="button" class="act-btn danger" :disabled="deletingEvent" @click="removeEvent">删除</button>
</div></div>
<EventArt :id="id" :tags="d.tags"/>
</div></div></div>
<div class="reading-body-wrap">
<nav class="detail-nav" aria-label="事件内容导航"><button v-for="n in navItems" :key="n.id" type="button" :class="{on:activeNav===n.id}" :aria-current="activeNav===n.id?'location':undefined" @click="jump(n.id)">{{n.label}}</button></nav>

<div id="overview" class="detail-overview">
 <div class="row entry tag-list"><a v-if="state.user?.role==='ADMIN' && selectedVersion===item.revision" class="tag-manage" :href="'/admin/'+id+'/tags'">标签</a><span v-for="t in d.tags" :key="t.id" class="tag-chip"><button type="button" class="tag-open" title="查看该标签下的同类事件" @click="openTag(t)">{{t.name}}</button><button type="button" class="tag-sub" :class="{on:subscribed(t)}" :aria-pressed="subscribed(t)" :title="subscribed(t)?'取消订阅此标签通知':'订阅此标签通知'" @click="toggleFollow(t)">{{subscribed(t)?'✓':'＋'}}</button></span></div>
 <p class="lead">{{d.summaryZh||d.summary}}</p>
 <details class="original-inline" v-if="d.titleZh||d.summaryZh"><summary>English original</summary><h3>{{d.title}}</h3><p class="prose reading-body">{{d.summary}}</p></details>
</div>

<div id="timeline" class="entry" v-if="d.timeline?.length"><h3>时间线</h3><div class="node" v-for="(n,i) in d.timeline" :key="i"><small>{{date(n.date,n.precision)}}</small>　<b>{{n.title}}</b><a v-if="n.url" :href="n.url" target="_blank" rel="noreferrer"> ↗</a><p>{{n.body}}</p></div></div>

<div id="sources" class="entry"><h3>公开来源</h3><a class="source" v-for="s in d.sources" :key="s.url" :href="s.url" target="_blank" rel="noreferrer">{{s.name}} ↗ <small>{{s.date}}</small><p>{{s.title}}</p></a><a v-if="item.seedId" :href="'https://incidentdatabase.ai/cite/'+item.seedId+'/'" target="_blank" rel="noreferrer">AI Incident Database #{{item.seedId}} ↗</a></div>

<div id="discussion" class="detail-discussion">
 <div v-if="item.reports?.length" class="entry linked-list"><h3>相关报告 <small>{{item.reports.length}} 条</small></h3><a v-for="r in item.reports" :key="r.id" :href="'/reports/'+r.id"><small>{{r.state}} · {{time(r.createdAt)}}</small><br>{{r.title}} ↗<p class="clamp">{{r.excerpt}}</p></a></div>
 <div v-if="item.posts?.length" class="entry linked-list"><h3>社区讨论 <small>最近 {{item.posts.length}} 条</small></h3><a v-for="p in item.posts" :key="p.id" :href="'/posts/'+p.id">{{p.title}} ↗</a></div>
 <Community kind="COMMENT" :parent="Number(id)"/>
</div>

<div id="history" class="history entry">
 <button class="history-toggle" :aria-expanded="historyExpanded" @click="historyExpanded=!historyExpanded">{{historyExpanded?'收起':'修改历史'}} <span>（{{history.length}}）</span><b>{{historyExpanded?'−':'＋'}}</b></button>
 <div v-if="historyExpanded" class="revision-list"><a v-for="r in history" :key="r.number" :href="'/events/'+id+'/revision/'+r.number" :class="{chosen:Number(props.version||item.revision)===r.number}"><b>v{{r.number}}</b><span>{{time(r.createdAt)}}</span><span>{{r.note}}</span><span v-if="r.restoredFrom">恢复自 v{{r.restoredFrom}}</span></a></div>
 <div v-if="selectedVersion" class="revision-actions"><span>{{versionLoading?'正在切换版本…':'正在查看 v'+selectedVersion+' 页面'}}</span><button v-if="state.user?.role==='ADMIN'&&selectedVersion<item.revision" :disabled="restoring" @click="restore">{{restoring?'恢复中…':'恢复此版本'}}</button></div>
 <details v-if="changes.length" class="entry change-details"><summary>本版本变动 · {{changes.length}} 个字段</summary><div v-for="x in changes" :key="x.label" class="change-group"><b>{{x.label}}</b><div class="change-columns"><div><small>修改前</small><p v-for="(v,i) in x.before" :key="i" class="change-before">{{v}}</p></div><div><small>v{{selectedVersion}}</small><p v-for="(v,i) in x.after" :key="i" class="change-after">{{v}}</p></div></div></div></details>
</div>

<div v-if="item.related?.length" class="entry related-events"><h3>相关事件</h3><div class="related-grid"><a v-for="r in item.related" :key="r.id" :href="'/events/'+r.id" class="related-card"><small>{{r.matchedTags}}</small><b>{{r.title}}</b><span>{{date(r.occurredOn)}}</span></a></div></div>
</div></template></section>
</template>

<style scoped>
.detail-acts{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:18px}
.act-btn{display:inline-flex;align-items:center;justify-content:center;padding:6px 15px;min-height:33px;border:1px solid #d5deed;border-radius:20px;background:#fff;font-size:13px;color:#344563;font-weight:600;line-height:1.2;text-decoration:none;transition:border-color .18s,color .18s,background .18s}
.act-btn:hover{border-color:#9eb3fa;color:#3158e8;background:#f7f9ff}
.act-btn.fav{margin-left:0;gap:5px}
.act-btn.fav.on{border-color:#3158e8;background:#3158e8;color:#fff}
.act-btn.fav.on:hover{background:#2445c4;color:#fff}
.act-btn.danger{color:#c53030;border-color:#eccccc}
.act-btn.danger:hover{background:#fff5f5;border-color:#e39c9c;color:#b42222}
@media(prefers-reduced-motion:no-preference){.act-btn.fav.on{animation:pop .28s var(--ease)}@keyframes pop{50%{transform:scale(1.06)}}}
.tag-list{gap:8px}
.tag-chip{display:inline-flex;align-items:center;border:1px solid #e6ecf5;border-radius:16px;background:#f4f7fb;overflow:hidden;transition:border-color .15s}
.tag-chip:hover{border-color:#c9d6ee}
.tag-chip button{border:0;background:transparent;color:#46597a;font-size:12.5px;padding:4px 3px 4px 11px;min-height:0;border-radius:0}
.tag-chip button:hover{color:#3158e8;background:transparent}
.tag-chip .tag-sub{padding:4px 10px 4px 6px;color:#a3b0c4;font-size:12px}
.tag-chip .tag-sub.on{color:#3158e8;background:#e8efff;font-weight:650}
.tag-chip .tag-sub:not(.on):hover{color:#3158e8}
.original-inline{margin-top:14px;font-size:14px;color:#52658a}
.original-inline summary{cursor:pointer;padding:6px 0;font-weight:600;color:#40536f}
.original-inline h3{font-size:15px;margin:10px 0 6px;color:#334560}
.tag-manage{display:inline-flex;align-items:center;justify-content:center;padding:3px 11px;border:1px solid #d5deed;border-radius:16px;background:#fff;color:#344563;font-size:12.5px;font-weight:600;line-height:1.35;text-decoration:none;transition:border-color .15s,color .15s,background .15s}
.tag-manage:hover{border-color:#9eb3fa;color:#3158e8;background:#f7f9ff}
.detail-nav button.on{color:var(--blue);font-weight:650;background:#eaf0ff}
.detail-sk{margin:60px auto;display:grid;gap:14px;max-width:880px}
.detail-sk i,.detail-sk b,.detail-sk .sk-p{display:block;border-radius:8px;background:#eef3fb}
.sk-kicker{width:200px;height:13px}
.detail-sk b.sk-h1{height:34px;width:88%}
.detail-sk b.sk-h1.w60{width:64%}
.detail-sk .sk-p{height:15px;width:95%;margin-top:14px}
.detail-sk .sk-p.w75{width:70%}
@media(prefers-reduced-motion:no-preference){.detail-sk i,.detail-sk b,.detail-sk .sk-p{animation:skpulse 1.4s ease-in-out infinite}@keyframes skpulse{50%{opacity:.45}}}
</style>
