<script setup>
import {reactive,ref,computed,watch,onMounted,onBeforeUnmount,nextTick} from 'vue'
import {state,results,date,kinds,facets,time,api} from './api'
import Spotlight from './Spotlight.vue'
import EventArt from './EventArt.vue'
import Pages from './Pages.vue'
const defaults={keyword:'',year:'',threatTagId:'',tagId:'',from:'',to:'',sort:'published'}
const f=reactive({...defaults,...JSON.parse(sessionStorage.getItem('catalog')||'{}')})
const page=ref(1),advanced=ref(false)
const threats=computed(()=>state.facets.items.filter(t=>t.kind==='威胁类型'))
const activeFilters=computed(()=>[
 f.keyword&&{key:'keyword',label:`搜索：${f.keyword}`},
 f.year&&{key:'year',label:`发生年份：${f.year}`},
 f.threatTagId&&{key:'threatTagId',label:state.facets.items.find(t=>t.id===Number(f.threatTagId))?.name||'威胁类型'},
 f.tagId&&{key:'tagId',label:state.facets.items.find(t=>t.id===Number(f.tagId))?.name||'标签'},
 f.from&&{key:'from',label:`发布自 ${f.from}`},f.to&&{key:'to',label:`发布至 ${f.to}`}
].filter(Boolean))
watch(f,()=>{page.value=1;sessionStorage.setItem('catalog',JSON.stringify(f))},{flush:'sync'})
const {data,pending,error,load}=results(()=> 'events?'+new URLSearchParams({...f,page:page.value,size:10}))
function reset(){Object.assign(f,defaults);page.value=1}
function turn(n){page.value=n;document.querySelector('#catalog').scrollIntoView()}
function highlight(value){
 const text=String(value||''),query=f.keyword.trim()
 if(!query)return [{text,match:false}]
 const literal=query.replace(/[.*+?^${}()|[\]\\]/g,'\\$&')
 const matches=text.matchAll(new RegExp(literal,'ig')),out=[]
 let cursor=0
 for(const match of matches){if(match.index>cursor)out.push({text:text.slice(cursor,match.index),match:false});out.push({text:match[0],match:true});cursor=match.index+match[0].length}
 if(cursor<text.length)out.push({text:text.slice(cursor),match:false})
 return out
}
// Keep the cover independent of filtered pages. Reuse the first unfiltered response.
const featured=ref([])
const browsing=computed(()=>!activeFilters.value.length&&f.sort==='published'&&page.value===1)
function chooseCover(value){
 const seen=new Set(),unique=[],rest=[]
 for(const event of value.items){
  const type=event.tags.find(t=>t.kind==='威胁类型')?.id
  if(seen.has(type))rest.push(event)
  else unique.push(event)
  seen.add(type)
 }
 featured.value=[...unique,...rest].slice(0,4)
}
let alive=true
watch(data,value=>{
 if(browsing.value)chooseCover(value)
})
onMounted(async()=>{
 facets()
 if(!browsing.value){
  try{
   const latest=await api('events?sort=published&page=1&size=10')
   if(alive&&!featured.value.length){
    chooseCover(latest)
    await nextTick()
    if(alive&&!browsing.value)document.querySelector('#catalog')?.scrollIntoView()
   }
  }catch{/* Filtered results remain available without the cover. */}
 }
})
onBeforeUnmount(()=>alive=false)
</script>
<template>
<Spotlight v-if="featured.length" :key="featured.map(e=>e.id).join(',')" :items="featured"/>
<section id="catalog" class="wrap">
 <div class="filters catalog-head">
  <h2>{{activeFilters.length?'筛选结果':f.sort==='published'?'最新通报':'事件通报'}} <small aria-live="polite">{{data.total}} 条</small></h2>
  <div class="row shortcuts">
   <button :aria-pressed="!f.threatTagId" @click="f.threatTagId=''">全部</button>
   <button v-for="t in threats.slice(0,3)" :key="t.id" :aria-pressed="f.threatTagId===t.id" @click="f.threatTagId=t.id">{{t.name}}</button>
  </div>
  <input type="search" class="search" v-model.trim="f.keyword" aria-label="搜索事件" placeholder="搜索事件、产品或组织">
  <button class="refine" :aria-expanded="advanced" aria-controls="options" @click="advanced=!advanced">
   <svg width="17" height="17" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2" fill="none" aria-hidden="true"><path d="M2 7h5m4 0h11M2 17h11m4 0h5"/><circle cx="9" cy="7" r="2"/><circle cx="15" cy="17" r="2"/></svg>筛选与排序
  </button>
  <a class="submit-report" href="#/reports/new">＋ 提交线索</a>
 </div>
 <div v-show="advanced" id="options" class="panel">
  <div class="filters">
   <select v-model="f.sort" aria-label="排序"><option value="published">最新发布</option><option value="occurred">最近发生</option><option value="updated">最近更新</option><option value="relevance">相关度</option></select>
   <select v-model="f.year" aria-label="发生年份"><option value="">发生年份</option><option v-for="y in state.facets.years" :key="y">{{y}}</option></select>
<select v-model="f.threatTagId" aria-label="威胁类型"><option value="">威胁类型</option><option v-for="t in threats" :key="t.id" :value="t.id">{{t.name}}</option></select>
<select v-model="f.tagId" aria-label="其他标签"><option value="">其他标签</option><optgroup v-for="k in kinds().filter(k=>k!=='威胁类型')" :key="k" :label="k"><option v-for="t in state.facets.items.filter(t=>t.kind===k)" :key="t.id" :value="t.id">{{t.name}}</option></optgroup></select>

   <button class="link" @click="reset">重置</button>
  </div>
  <div class="row range"><label>发布起日<input type="date" v-model="f.from"></label><label>发布止日<input type="date" v-model="f.to"></label></div>

  <div class="row"><small>热门标签</small><button class="pill" v-for="t in state.facets.items.filter(t=>t.kind!=='威胁类型'&&t.total).slice(0,9)" :key="t.id" @click="f.tagId=t.id">{{t.name}}</button></div>
  <details class="distribution"><summary>威胁类型分布 · 全部 {{state.facets.total}} 条通报</summary>
   <div><button class="stat" v-for="t in threats.filter(t=>t.total)" :key="t.id" @click="f.threatTagId=f.threatTagId===t.id?'':t.id" :class="{blue:f.threatTagId===t.id}"><span>{{t.name}}</span><b>{{t.total}}</b><i :style="{width:(100*t.total/threats[0]?.total)+'%'}"></i></button></div>
  </details>
 </div>
<div v-if="activeFilters.length" class="active-filters"><small>当前筛选</small><button v-for="filter in activeFilters" :key="filter.key" type="button" @click="f[filter.key]=''">{{filter.label}} ×</button><button type="button" class="clear-filters" @click="reset">清除全部</button></div>
<Pages v-bind="{data,error,pending}" @retry="load" @page="turn">
<template #empty>没有符合条件的事件 <button @click="reset">清除筛选</button></template>
<article class="event-row" v-for="e in data.items" :key="e.id">

<a :href="'#/events/'+e.id" class="thumb" tabindex="-1" aria-hidden="true"><EventArt :id="e.id" :tags="e.tags"/></a>
<div><h3><a :href="'#/events/'+e.id"><template v-for="(part,i) in highlight(e.title)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></a></h3><p><template v-for="(part,i) in highlight(e.summary)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></p>
<div class="row meta"><button class="pill" v-for="t in e.tags" :key="t.id" :class="{blue:t.kind==='威胁类型'}" @click="f[t.kind==='威胁类型'?'threatTagId':'tagId']=t.id">{{t.name}}</button>

</div></div>
<div class="event-dates">
 <time :datetime="e.publishedAt">{{time(e.publishedAt).replaceAll('-','.')}} 发布</time>
 <small>{{date(e.occurredOn,e.datePrecision)}} 发生</small>
 <small>{{e.sourceCount}} 个来源 · v{{e.revision}}</small>
</div>
<a :href="'#/events/'+e.id" class="round" aria-label="阅读通报">↗</a>
</article>
</Pages>
</section>
</template>
