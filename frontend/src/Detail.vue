<script setup>
import {ref,computed,onMounted} from 'vue'
import {api,state,time,date,follow,msg,requireLogin} from './api'
import EventArt from './EventArt.vue'
import Community from './Community.vue'
const props=defineProps(['id','section','version'])
const base='events/'+props.id
const item=ref(),history=ref([]),error=ref(''),selectedVersion=ref(null),current=ref({}),previous=ref({}),historyExpanded=ref(false),favorited=ref(false)
const d=computed(()=>Object.keys(current.value).length?current.value:item.value?.document),reading=computed(()=>{const r=item.value?.reading;return r&&d.value?.sources?.some(s=>s.url===r.url)?r:null})
const fields={title:'标题',summary:'摘要',description:'事件经过',occurredOn:'发生日期',precision:'时间精度',discoveredOn:'发现日期',organization:'涉及主体',affected:'影响对象',impact:'影响范围',response:'处置措施',tags:'标签',sources:'公开来源',timeline:'时间线'}
function jump(id){
 if(id==='history')historyExpanded.value=true
 document.getElementById(id)?.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth',block:'start'})
}
function lines(doc,k){const v=doc?.[k];if(!v)return [];return Array.isArray(v)?v.map(x=>k==='tags'?x.kind+' · '+x.name:[x.date,x.precision,x.name,x.title,x.body,x.url].filter(Boolean).join(' · ')):String(v).split('\n')}
const changes=computed(()=>selectedVersion.value>1?Object.keys(fields).map(k=>({label:fields[k],before:lines(previous.value,k),after:lines(current.value,k)})).filter(x=>JSON.stringify(x.before)!==JSON.stringify(x.after)):[])
async function loadVersion(number){
 selectedVersion.value=number
 current.value=number===item.value.revision?item.value.document:await api(base+'/revisions/'+number)
 previous.value=number>1?await api(base+'/revisions/'+(number-1)):{}
}
async function init(){
 try{item.value=await api(base);history.value=await api(base+'/revisions');await loadVersion(Number(props.version)||item.value.revision);favorited.value=!!item.value.favorited;if(state.user)api('me/history',{eventId:Number(props.id)}).catch(()=>{})}
 catch(e){error.value=e.message}
}
async function toggleFavorite(){
 if(!requireLogin('登录后即可收藏事件',toggleFavorite))return
 try{const r=await api('me/favorites/'+props.id,{saved:!favorited.value},'PUT');favorited.value=r.saved;msg(favorited.value?'已收藏，可在个人中心查看':'已取消收藏')}catch(e){msg(e.message)}
}
async function restore(){
 const reason=prompt('将第 '+selectedVersion.value+' 版恢复为新版本，请填写公开说明')
 if(!reason)return
 try{const row=await api('admin/'+base);await api('admin/'+base+'/revisions/'+selectedVersion.value+'/restore',{changeNote:reason,rowVersion:row.rowVersion});await init();msg('已恢复为新版本')}catch(e){msg(e.message)}
}
onMounted(init)
</script>
<template>
<section class="bulletin"><a v-if="error" class="wrap" href="#/home">← 事件</a><div v-if="error" class="empty">{{error}}</div><div v-else-if="!d" class="empty">加载事件中…</div>
<template v-if="d"><div class="cover"><div class="wrap">
<div class="row apart"><a href="#/home">← 事件</a><a href="#/reports/new">＋ 提交报告</a></div>
<div v-if="selectedVersion&&selectedVersion<item.revision" class="entry old-version"><span>历史版本 v{{selectedVersion}}</span><a :href="'#/events/'+id">返回最新版本 →</a></div>
<div class="detail-heading"><div><small>事件发生于 {{date(d.occurredOn,d.precision)}} · 平台通报于 {{time(item.publishedAt)}}</small><h1>{{d.titleZh||d.title}}</h1>
<a v-if="state.user?.role==='ADMIN'" :href="'#/admin/'+id">编辑事件</a><button type="button" class="fav" :class="{on:favorited}" :aria-pressed="favorited" @click="toggleFavorite">{{favorited?'★ 已收藏':'☆ 收藏'}}</button></div>
<EventArt :id="id" :tags="d.tags"/>
</div></div></div>
<div class="reading-body-wrap">
<nav class="detail-nav" aria-label="事件内容导航"><button type="button" @click="jump('overview')">概览</button><button v-if="d.timeline?.length" type="button" @click="jump('timeline')">时间线</button><button type="button" @click="jump('sources')">来源</button><button type="button" @click="jump('history')">修改历史</button><button type="button" @click="jump('discussion')">讨论与报告</button></nav>
<div id="overview" class="detail-overview"><div class="row entry"><a v-if="state.user?.role==='ADMIN' && selectedVersion===item.revision" :href="'#/admin/'+id+'/tags'">编辑标签</a><button v-for="t in d.tags" :key="t.id" class="pill blue" @click="follow(t)">{{t.name}} {{state.user?.tags.includes(t.id)?'✓':'＋'}}</button></div><p class="lead">{{d.summaryZh||d.summary}}</p></div>
<details class="entry original" v-if="d.titleZh||d.summaryZh"><summary>English original</summary><h3>{{d.title}}</h3><p class="prose reading-body">{{d.summary}}</p></details>
<div id="history" class="history entry"><button class="history-toggle" :aria-expanded="historyExpanded" @click="historyExpanded=!historyExpanded">{{historyExpanded?'收起':'修改历史'}} <span>（{{history.length}}）</span><b>{{historyExpanded?'−':'＋'}}</b></button>
<div v-if="historyExpanded" class="revision-list"><a v-for="r in history" :key="r.number" :href="'#/events/'+id+'/revision/'+r.number" :class="{chosen:Number(props.version||item.revision)===r.number}"><b>v{{r.number}}</b><span>{{time(r.createdAt)}}</span><span>{{r.note}}</span><span v-if="r.restoredFrom">恢复自 v{{r.restoredFrom}}</span></a></div>
<div v-if="selectedVersion" class="revision-actions"><span>正在查看 v{{selectedVersion}} 页面</span><button v-if="state.user?.role==='ADMIN'&&selectedVersion<item.revision" @click="restore">恢复此版本</button></div></div>
<details v-if="changes.length" class="entry change-details"><summary>本版本变动 · {{changes.length}} 个字段</summary><div v-for="x in changes" :key="x.label" class="change-group"><b>{{x.label}}</b><div class="change-columns"><div><small>修改前</small><p v-for="(v,i) in x.before" :key="i" class="change-before">{{v}}</p></div><div><small>v{{selectedVersion}}</small><p v-for="(v,i) in x.after" :key="i" class="change-after">{{v}}</p></div></div></div></details>
<template v-for="key in ['description','organization','affected','impact','response']" :key="key"><div v-if="d[key]" class="entry"><h3>{{fields[key]}}</h3><p class="prose">{{d[key]}}</p></div></template>
<details v-if="reading" class="entry original"><summary>{{reading.kind==='excerpt'?'来源报道节选':'来源报道原文'}} · {{reading.source}}</summary><p class="reading-meta"><b v-if="reading.title">{{reading.title}}　</b><a :href="reading.url" target="_blank" rel="noreferrer">查看来源 ↗</a></p><p class="prose reading-body">{{reading.body}}</p></details>
<div id="timeline" class="entry" v-if="d.timeline?.length"><h3>时间线</h3><div class="node" v-for="(n,i) in d.timeline" :key="i"><small>{{date(n.date,n.precision)}}</small>　<b>{{n.title}}</b><a v-if="n.url" :href="n.url" target="_blank" rel="noreferrer"> ↗</a><p>{{n.body}}</p></div></div>
<div id="sources" class="entry"><h3>公开来源 <small>来源日期独立记录</small></h3><a class="source" v-for="s in d.sources" :key="s.url" :href="s.url" target="_blank" rel="noreferrer">{{s.name}} ↗ <small>{{s.date}}</small><p>{{s.title}}</p></a><a v-if="item.seedId" :href="'https://incidentdatabase.ai/cite/'+item.seedId+'/'" target="_blank" rel="noreferrer">AI Incident Database #{{item.seedId}} ↗</a></div>
<div id="discussion" class="detail-discussion"><div v-if="item.reports?.length" class="entry linked-list"><h3>相关报告 <small>{{item.reports.length}} 条</small></h3><a v-for="r in item.reports" :key="r.id" :href="'#/reports/'+r.id"><small>{{r.state}} · {{time(r.createdAt)}}</small><br>{{r.title}} ↗<p class="clamp">{{r.excerpt}}</p></a></div>
<div v-if="item.posts?.length" class="entry linked-list"><h3>社区讨论 <small>最近 {{item.posts.length}} 条</small></h3><a v-for="p in item.posts" :key="p.id" :href="'#/posts/'+p.id">{{p.title}} ↗</a></div>
<div v-if="item.related?.length" class="entry related-events"><h3>相关事件</h3><div class="related-grid"><a v-for="r in item.related" :key="r.id" :href="'#/events/'+r.id" class="related-card"><small>{{r.matchedTags}}</small><b>{{r.title}}</b><span>{{date(r.occurredOn)}}</span></a></div></div>
<Community kind="COMMENT" :parent="Number(id)"/></div></div></template></section>
</template>

<style scoped>
.fav{display:inline-flex;align-items:center;gap:5px;margin-left:10px;padding:5px 13px;border:1px solid #d7dfed;border-radius:20px;background:#fff;font-size:13px;color:#40536f;font-weight:600;transition:border-color .2s,color .2s,background .2s,transform .2s}
.fav:hover{border-color:#9eb3fa;color:#3158e8;background:#f7f9ff}
.fav.on{border-color:#3158e8;background:#3158e8;color:#fff}
.fav.on:hover{background:#2445c4;color:#fff}
@media(prefers-reduced-motion:no-preference){.fav.on{animation:pop .28s var(--ease)}@keyframes pop{50%{transform:scale(1.08)}}}
</style>
