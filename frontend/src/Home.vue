<script setup>
import {reactive,ref,computed,watch,toRef,onMounted,onBeforeUnmount,nextTick} from 'vue'
import {state,results,date,kinds,time,api,session,search,debounced} from './api'
import Spotlight from './Spotlight.vue'
import EventArt from './EventArt.vue'
import Pages from './Pages.vue'
const defaults={keyword:'',year:'',threatTagId:'',tagId:'',from:'',to:'',sort:'published'}
const filterKeys=Object.keys(defaults)
function parseUrlFilters(s){
 const q=new URLSearchParams(s),out={...defaults}
 for(const k of filterKeys)if(q.has(k))out[k]=q.get(k)
 const pg=Number(q.get('page')||1)
 return {filters:out,page:Number.isInteger(pg)&&pg>0?pg:1}
}
function buildQuery(obj,pg,tl=false){
 const p=new URLSearchParams()
 for(const k of filterKeys){const v=obj[k];if(v!==undefined&&v!==''&&!(k==='sort'&&v==='published'))p.set(k,v)}
 if(tl)p.set('view','timeline')
 if(pg>1)p.set('page',String(pg))
 return p.toString()
}
// URL 查询串与 sessionStorage 二选一，防止本地缓存的条件混入显式传入的查询。
const initialQuery=location.search?parseUrlFilters(location.search):null
const savedCatalog=(()=>{try{return JSON.parse(sessionStorage.getItem('catalog')||'{}')}catch{return {}}})()
const f=reactive(initialQuery?initialQuery.filters:{...defaults,...savedCatalog})
const page=ref(initialQuery?initialQuery.page:1),advanced=ref(false)
const isTl=ref(new URLSearchParams(location.search).get('view')==='timeline')
const prevListSort=ref('published'),tlOpenId=ref(null)
if(isTl.value&&!['occurred','occurredAsc'].includes(f.sort))f.sort='occurred'
// 时间线只接受 occurred 和 occurredAsc。切换视图前暂存其他排序值，避免用时间线排序覆盖列表偏好。
function setView(tl){
 if(isTl.value===tl)return
 if(tl){
  if(!['occurred','occurredAsc'].includes(f.sort)){prevListSort.value=f.sort;f.sort='occurred'}
  isTl.value=true
 }else{
  isTl.value=false
  f.sort=prevListSort.value
 }
 tlOpenId.value=null
 page.value=1
 syncUrl()
}
const assistantData=ref(null),assistantQuery=ref(''),assistantError=ref(''),assistantBusy=ref(false),assistantStreaming=ref(false)
let assistantCtl=null
const threats=computed(()=>state.facets.items.filter(t=>t.kind==='威胁类型'))
const activeFilters=computed(()=>[
 f.keyword&&{key:'keyword',label:`搜索：${f.keyword}`},
 f.year&&{key:'year',label:`发生年份：${f.year}`},
 f.threatTagId&&{key:'threatTagId',label:state.facets.items.find(t=>t.id===Number(f.threatTagId))?.name||'威胁类型'},
 f.tagId&&{key:'tagId',label:state.facets.items.find(t=>t.id===Number(f.tagId))?.name||'标签'},
 f.from&&{key:'from',label:`发布自 ${f.from}`},f.to&&{key:'to',label:`发布至 ${f.to}`}
].filter(Boolean))
function syncUrl(){
 const qs=buildQuery(f,page.value,isTl.value),url='/home'+(qs?'?'+qs:'')
 if(location.pathname+location.search!==url)history.replaceState({},'',url)
 if(search.value!==location.search)search.value=location.search
}
const keywordQuery=debounced(toRef(f,'keyword'),280)
watch(f,()=>{
 sessionStorage.setItem('catalog',JSON.stringify(f))
 if(f.keyword!==assistantQuery.value)assistantData.value=null
 syncUrl()
})
// 仅非关键词筛选立即重置页码；关键词在防抖停顿后再重置并请求，避免边打字边连发请求。
watch(()=>[f.year,f.threatTagId,f.tagId,f.from,f.to,f.sort],()=>{page.value=1})
watch(keywordQuery,()=>{page.value=1})
watch(page,syncUrl)
watch(()=>state.userEpoch,()=>{Object.assign(f,defaults);if(isTl.value)f.sort='occurred';page.value=1;assistantData.value=null;sessionStorage.removeItem('catalog')})
watch(search,s=>{
 const norm=s.replace(/^\?/,'')
 // 筛选操作也会写入地址栏。跳过页面自己刚写入的值，避免来回触发两个监听器。
 if(norm===buildQuery(f,page.value,isTl.value))return
 const parsed=parseUrlFilters(s)
 isTl.value=new URLSearchParams(s).get('view')==='timeline'
 Object.assign(f,parsed.filters)
 if(isTl.value&&!['occurred','occurredAsc'].includes(f.sort))f.sort='occurred'
 page.value=parsed.page
})

const {data,pending,error,load}=results(()=> 'events?'+new URLSearchParams({...f,keyword:keywordQuery.value,page:page.value,size:isTl.value?20:10}))
const tlDays=computed(()=>{
 const groups=[],byDate=new Map()
 for(const e of (data.value.items||[])){
  const d=e.occurredOn||''
  if(!byDate.has(d)){const g={date:d,items:[]};byDate.set(d,g);groups.push(g)}
  byDate.get(d).items.push(e)
 }
 return groups
})
// null 表示默认展开首条，-1 表示用户主动收起全部，正数表示指定的事件编号。
const activeTlId=computed(()=>tlOpenId.value!==null?tlOpenId.value:(data.value.items[0]?.id??-1))
function toggleTlItem(id){tlOpenId.value=activeTlId.value===id?-1:id}
function onTlTitleClick(ev,id){if(activeTlId.value!==id){ev.preventDefault();tlOpenId.value=id}}
function tlMiniTags(e){
 const threat=(e.tags||[]).filter(t=>t.kind==='威胁类型').slice(0,1)
 const other=(e.tags||[]).filter(t=>t.kind!=='威胁类型').slice(0,1)
 return [...threat,...other]
}
const expandedTags=ref(new Set())
function shownTags(e){return expandedTags.value.has(e.id)?e.tags:(e.tags||[]).slice(0,4)}
function toggleTags(id){
 const next=new Set(expandedTags.value)
 if(next.has(id))next.delete(id);else next.add(id)
 expandedTags.value=next
}
async function postStream(url,body,signal){
 const call=()=>fetch('/api/'+url,{method:'POST',headers:{'Content-Type':'application/json','X-CSRF-TOKEN':state.csrf},body:JSON.stringify(body),signal})
 let res=await call()
 if(res.status===403){await session();res=await call()}
 if(res.status===404||res.status===405){return {fallback:true}}
 if(!res.ok){
  let message='AI 搜索暂不可用，请稍后重试'
  try{const err=await res.json();if(err?.message)message=err.message}catch{/* 非 JSON 错误响应沿用默认 message。 */}
  throw Error(message)
 }
 return {res}
}
// meta 提供候选事件，delta 追加摘要片段，done 用最终摘要或降级提示替换临时文本。
function consumeSseBlock(block){
 let name='message',raw=''
 for(const line of block.split(/\r?\n/)){
  if(line.startsWith('event:'))name=line.slice(6).trim()
  else if(line.startsWith('data:'))raw+=(raw?'\n':'')+line.slice(5).replace(/^ /,'')
 }
 if(!raw)return
 const payload=JSON.parse(raw)
 if(name==='meta'){
  assistantData.value={...payload,summary:'',aiAvailable:false,summaryGenerated:false}
 }else if(name==='delta'&&assistantData.value){
  assistantStreaming.value=true
  assistantData.value={...assistantData.value,summary:(assistantData.value.summary||'')+payload.text}
 }else if(name==='done'){
  assistantStreaming.value=false
  assistantData.value={...(assistantData.value||{events:[],keywords:[]}),summary:payload.summary||'',aiAvailable:!!payload.aiAvailable,summaryGenerated:!!payload.summaryGenerated}
 }
}
async function runAssistant(){
 const query=f.keyword.trim()
 if(!query){assistantError.value='先描述你想找的事件';assistantData.value=null;return}
 if(assistantBusy.value)return
 assistantCtl?.abort()
 const ctl=new AbortController();assistantCtl=ctl
 assistantQuery.value=query;assistantBusy.value=true;assistantStreaming.value=false;assistantError.value='';assistantData.value={events:[],keywords:[],summary:''}
 try{
  const {res,fallback}=await postStream('search-assistant/stream',{query},ctl.signal)
  if(fallback){
   assistantData.value=await api('search-assistant',{query})
   return
  }
  if(!res.ok||!res.body)throw Error('AI 搜索服务暂不可用')
  const reader=res.body.getReader(),decoder=new TextDecoder('utf-8')
  let buffer=''
  while(true){
   const {value,done}=await reader.read()
   if(done)break
   // 网络分块可能截断中文字符或一条事件。解码器保留不完整的字节，缓冲区按空行拆出完整事件。
   buffer+=decoder.decode(value,{stream:true})
   let m
   while((m=buffer.match(/\r?\n\r?\n/))){
    const block=buffer.slice(0,m.index)
    buffer=buffer.slice(m.index+m[0].length)
    if(block.trim())consumeSseBlock(block)
   }
  }
  buffer+=decoder.decode()
  if(buffer.trim())consumeSseBlock(buffer)
 }catch(e){
  if(e.name==='AbortError')return
  if(assistantData.value?.events?.length)assistantError.value=e.message
  else{assistantError.value=e.message;assistantData.value=null}
 }finally{
  // abort 后旧任务仍会进入 finally，必须比较控制器引用才能清除当前任务的 busy 标记。
  if(assistantCtl===ctl){assistantBusy.value=false;assistantStreaming.value=false}
 }
}
function plainSummary(s){
 return String(s||'').replace(/\r\n?/g,'\n').replace(/```[a-zA-Z0-9]*/g,'')
  .replace(/^[ \t]{0,3}#{1,6}[ \t]+/gm,'').replace(/^[ \t]{0,3}>[ \t]?/gm,'')
  .replace(/^[ \t]{0,3}([-+*]|\d+[.)])[ \t]+/gm,'')
  .replace(/\[([^\]]+)\]\([^)]*\)/g,'$1').replace(/\*\*|__|`|~~/g,'')
  .replace(/(?<!\w)[*_](?!\w)/g,'').replace(/[ \t]{2,}/g,' ').replace(/\n{3,}/g,'\n\n').trim()
}
function reset(){Object.assign(f,defaults);if(isTl.value)f.sort='occurred';page.value=1}
function turn(n){page.value=n;document.querySelector('#catalog').scrollIntoView()}
function highlight(value){
 const text=String(value||''),query=f.keyword.trim()
 if(!query)return [{text,match:false}]
 // 搜索词按普通文本高亮，避免把产品名中的点号、加号当作正则语法。
 const literal=query.replace(/[.*+?^${}()|[\]\\]/g,'\\$&')
 const matches=text.matchAll(new RegExp(literal,'ig')),out=[]
 let cursor=0
 for(const match of matches){if(match.index>cursor)out.push({text:text.slice(cursor,match.index),match:false});out.push({text:match[0],match:true});cursor=match.index+match[0].length}
 if(cursor<text.length)out.push({text:text.slice(cursor),match:false})
 return out
}
// 仅当 browsing 为真时复用列表响应。带筛选条件进入首页时单独请求通报，避免两组数据相互覆盖。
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
 if(!browsing.value){
  try{
   const latest=await api('events?sort=published&page=1&size=10')
   if(alive&&!featured.value.length){
    chooseCover(latest)
    await nextTick()
    if(alive&&!browsing.value)document.querySelector('#catalog')?.scrollIntoView()
   }
  }catch{/* 补取 featured 的请求独立于列表查询，失败时保留列表的 data 和 error。 */}
 }
})
onBeforeUnmount(()=>{alive=false;assistantCtl?.abort()})
</script>
<template>
<Spotlight v-if="featured.length" :key="featured.map(e=>e.id).join(',')" :items="featured"/>
<section id="catalog" class="wrap">
 <div class="filters catalog-head">
  <h2>{{assistantData?'AI 搜索结果':isTl?'时间线':activeFilters.length?'筛选结果':f.sort==='published'?'最新事件':'事件'}} <small v-if="!assistantData" aria-live="polite">{{data.total}} 条</small></h2>
  <input type="search" class="search" v-model.trim="f.keyword" aria-label="搜索事件" placeholder="搜索事件，或描述你记得的事件特征" @keydown.enter.prevent="runAssistant">
  <button class="assistant-search" type="button" :disabled="assistantBusy" @click="runAssistant">{{assistantBusy?'正在查找…':'AI 搜索助手'}}</button>
  <div class="view-seg" role="tablist" aria-label="浏览方式">
   <button type="button" role="tab" :aria-selected="!isTl" :class="{on:!isTl}" @click="setView(false)">列表</button>
   <button type="button" role="tab" :aria-selected="isTl" :class="{on:isTl}" @click="setView(true)">时间线</button>
  </div>
  <button class="refine" :aria-expanded="advanced" aria-controls="options" @click="advanced=!advanced">
   <svg width="17" height="17" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2" fill="none" aria-hidden="true"><path d="M2 7h5m4 0h11M2 17h11m4 0h5"/><circle cx="9" cy="7" r="2"/><circle cx="15" cy="17" r="2"/></svg>筛选与排序
  </button>
  <a class="submit-report" href="/reports/new">＋ 提交报告</a>
 </div>
 <section v-if="assistantError" class="assistant-error" role="status">{{assistantError}}</section>
 <section v-if="assistantData" class="assistant-results" aria-live="polite">
  <header class="assistant-heading"><div><span class="eyebrow">AI 搜索助手 · 流式生成</span><h3>关于“{{assistantQuery}}”</h3></div><button class="link" @click="assistantCtl?.abort();assistantBusy=false;assistantStreaming=false;assistantData=null">收起</button></header>
  <p v-if="assistantData.keywords?.length" class="assistant-keywords">本地检索词：{{assistantData.keywords.join('、')}} <span v-if="assistantBusy&&!assistantStreaming">· 已召回 {{assistantData.events.length}} 条候选，正在生成 AI 总结…</span></p>
  <p class="assistant-summary" :class="{streaming:assistantStreaming}"><template v-if="assistantData.summary">{{plainSummary(assistantData.summary)}}</template><span v-else class="muted">正在分析候选事件…</span></p>
  <p v-if="!assistantBusy&&(!assistantData.aiAvailable||!assistantData.summaryGenerated)" class="assistant-note">{{assistantData.aiAvailable?'AI 摘要暂不可用，以下为数据库检索结果。':'以下为数据库关键词检索结果。'}}</p>
  <div v-if="!assistantData.events.length" class="assistant-empty">没有找到匹配事件，可以换一个产品名称、年份或事件特征。</div>
  <article v-for="event in assistantData.events" :key="event.id" class="assistant-event">
   <div class="assistant-event-main">
    <div class="row assistant-event-meta"><time>{{event.occurredOn||'发生时间未注明'}}</time><span>{{event.matchReason}}</span></div>
    <h4><a :href="`/events/${event.id}`">{{event.title}}</a></h4>
    <p>{{event.summary}}</p>
    <div class="row assistant-tags"><span v-for="tag in event.tags" :key="tag" class="pill">{{tag}}</span></div>
   </div>
   <div v-if="event.related?.length" class="assistant-related">
    <small>相关内容</small>
    <a v-for="item in event.related" :key="item.id" :href="`/${item.kind==='POST'?'posts':'reports'}/${item.id}`">
     {{item.kind==='POST'?'社区讨论':'用户报告'}} · {{item.title}}
    </a>
   </div>
  </article>
 </section>
 <div v-show="advanced" id="options" class="panel">
  <div class="filters">
   <select v-if="!isTl" v-model="f.sort" aria-label="排序"><option value="published">最新发布</option><option value="occurred">最近发生</option><option value="updated">最近更新</option><option value="relevance">相关度</option></select>
   <select v-else v-model="f.sort" aria-label="排序"><option value="occurred">从新到旧</option><option value="occurredAsc">从早到晚</option></select>
   <select v-model="f.year" aria-label="发生年份"><option value="">发生年份</option><option v-for="y in state.facets.years" :key="y">{{y}}</option></select>
<select v-model="f.threatTagId" aria-label="威胁类型"><option value="">威胁类型</option><option v-for="t in threats" :key="t.id" :value="t.id">{{t.name}}</option></select>
<select v-model="f.tagId" aria-label="其他标签"><option value="">其他标签</option><optgroup v-for="k in kinds().filter(k=>k!=='威胁类型')" :key="k" :label="k"><option v-for="t in state.facets.items.filter(t=>t.kind===k)" :key="t.id" :value="t.id">{{t.name}}</option></optgroup></select>

   <button class="link" @click="reset">重置</button>
  </div>
  <div v-if="!isTl" class="row range"><label>发布起日<input type="date" v-model="f.from"></label><label>发布止日<input type="date" v-model="f.to"></label></div>

  <div class="row"><small>热门标签</small><button class="pill" v-for="t in state.facets.items.filter(t=>t.kind!=='威胁类型'&&t.total).slice(0,9)" :key="t.id" @click="f.tagId=t.id">{{t.name}}</button></div>
 </div>
<div v-if="activeFilters.length&&!assistantData" class="active-filters"><small>当前筛选</small><button v-for="filter in activeFilters" :key="filter.key" type="button" @click="f[filter.key]=''">{{filter.label}} ×</button><button type="button" class="clear-filters" @click="reset">清除全部</button></div>
<Pages v-if="!assistantData" v-bind="{data,error,pending}" @retry="load" @page="turn">
<template #empty>没有符合条件的事件 <button @click="reset">清除筛选</button></template>
<div v-if="isTl" class="tl-board">
 <div class="tl-day" v-for="g in tlDays" :key="g.date||'none'">
  <div class="tl-tick"><b>{{g.date?g.date.slice(8,10):'—'}}</b><small>{{g.date?g.date.slice(0,7).replace('-','.'):'未注明'}}</small></div>
  <div class="tl-pin"><i></i></div>
  <div class="tl-evs">
   <div class="tl-ev" :class="{open:activeTlId===e.id}" v-for="e in g.items" :key="e.id">
    <div class="tl-ev-head" @click="toggleTlItem(e.id)">
     <a class="tl-ev-title" :class="{ready:activeTlId===e.id}" :href="'/events/'+e.id" :title="activeTlId===e.id?'进入事件详情页':undefined" @click.stop="onTlTitleClick($event,e.id)"><template v-for="(part,i) in highlight(e.title)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template><span v-if="activeTlId===e.id" class="tl-open-hint" aria-hidden="true">↗</span></a>
     <span class="tl-ev-meta"><span v-for="t in tlMiniTags(e)" :key="t.id" class="tl-pill" :class="{blue:t.kind==='威胁类型'}">{{t.name}}</span><span class="src">{{e.sourceCount}} 来源</span><button type="button" class="tl-toggle" :aria-expanded="activeTlId===e.id" :aria-label="activeTlId===e.id?'收起预览':'展开预览'" :title="activeTlId===e.id?'收起预览':'展开预览'" @click.stop="toggleTlItem(e.id)"><svg class="tl-chev" width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="m3.5 6 4.5 4.5L12.5 6"/></svg></button></span>
    </div>
    <div class="tl-ev-body" v-show="activeTlId===e.id">
     <p>{{e.summary}}</p>
     <div class="tl-ev-foot"><span v-for="t in shownTags(e)" :key="t.id" class="pill" :class="{blue:t.kind==='威胁类型'}">{{t.name}}</span><a class="go" :href="'/events/'+e.id">阅读通报 →</a></div>
    </div>
   </div>
  </div>
 </div>
</div>
<template v-else>
<article class="event-row" v-for="e in data.items" :key="e.id">

<a :href="'/events/'+e.id" class="thumb" tabindex="-1" aria-hidden="true"><EventArt :id="e.id" :tags="e.tags"/></a>
<div><h3><a :href="'/events/'+e.id"><template v-for="(part,i) in highlight(e.title)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></a></h3><p><template v-for="(part,i) in highlight(e.summary)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></p>
<div class="row meta"><button class="pill" v-for="t in shownTags(e)" :key="t.id" :class="{blue:t.kind==='威胁类型'}" :title="t.kind+'：'+t.name" @click="f[t.kind==='威胁类型'?'threatTagId':'tagId']=t.id">{{t.name}}</button><button v-if="(e.tags||[]).length>4" type="button" class="pill more-tags" :aria-expanded="expandedTags.has(e.id)" @click="toggleTags(e.id)">{{expandedTags.has(e.id)?'收起':'+'+(e.tags.length-4)}}</button>

</div></div>
<div class="event-dates">
 <time :datetime="e.publishedAt">{{time(e.publishedAt).replaceAll('-','.')}} 发布</time>
 <small>{{date(e.occurredOn,e.datePrecision)}} 发生</small>
 <small>{{e.sourceCount}} 个来源 · v{{e.revision}}</small>
</div>
<a :href="'/events/'+e.id" class="round" aria-label="阅读通报">↗</a>
</article>
</template>
</Pages>
</section>
</template>
<style scoped>
.assistant-keywords{margin:12px 0 0;font-size:12px;color:#6b7c98}
.assistant-summary .muted{color:#8593aa}
.assistant-summary.streaming::after{content:'▍';display:inline-block;margin-left:3px;color:#4268ef;animation:cursorBlink 1s steps(1) infinite}
@keyframes cursorBlink{50%{opacity:0}}
.more-tags{background:#f7f9fc;color:#6a7d99;border:1px dashed #cfd9e8}
.more-tags:hover{background:#eef3ff;color:#2445c4}
.view-seg{display:inline-flex;align-items:center;border:1px solid #d7dfed;background:#fff;border-radius:24px;padding:3px;gap:2px;flex-shrink:0}
.view-seg button{border:0;background:transparent;border-radius:20px;padding:5px 14px;font-size:13px;color:var(--muted);line-height:1.5}
.view-seg button:hover:not(.on){background:#f3f6fd}
.view-seg button.on{background:var(--blue,#284fff);color:#fff;font-weight:600}
.tl-board{border-top:1px solid var(--line);padding-top:14px}
.tl-day{display:grid;grid-template-columns:84px 28px minmax(0,1fr);align-items:start;position:relative}
.tl-day::before{content:'';position:absolute;left:97px;top:20px;bottom:0;width:2px;background:var(--line)}
.tl-day:last-child::before{bottom:auto;height:26px}
.tl-tick{padding-top:11px;line-height:1.15}
.tl-tick b{display:block;color:var(--blue,#284fff);font:600 22px/1.1 "Segoe UI",sans-serif;letter-spacing:-.4px;font-variant-numeric:tabular-nums}
.tl-tick small{display:block;margin-top:4px;font-size:11.5px;color:var(--muted);font-variant-numeric:tabular-nums}
.tl-pin{position:relative;display:flex;justify-content:center;padding-top:15px}
.tl-pin i{width:10px;height:10px;border-radius:50%;background:var(--blue,#284fff);box-shadow:0 0 0 4px #e9efff;z-index:1}
.tl-evs{padding:2px 0 12px 8px;border-bottom:1px solid #10193214}
.tl-day:last-child .tl-evs{border-bottom:0;padding-bottom:4px}
.tl-ev{border-radius:10px;margin-bottom:2px;transition:background .15s}
.tl-ev.open{background:var(--ice,#f5f8ff)}
.tl-ev-head{display:flex;align-items:center;gap:12px;width:100%;padding:9px 12px;border-radius:10px;cursor:pointer}
.tl-ev-head:hover{background:var(--ice,#f5f8ff)}
.tl-ev.open .tl-ev-head:hover{background:transparent}
.tl-ev-title{flex:1;min-width:0;font-size:15px;font-weight:600;color:var(--ink);line-height:1.45;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.tl-ev-title:hover{color:var(--blue,#284fff)}
.tl-ev.open .tl-ev-title{color:var(--blue,#284fff)}
.tl-ev.open .tl-ev-title:hover{text-decoration:underline}
.tl-open-hint{display:inline-block;margin-left:7px;font-size:13px;font-weight:600;color:var(--blue,#284fff)}
.tl-toggle{display:inline-flex;align-items:center;justify-content:center;width:24px;height:24px;padding:0;border:0;border-radius:5px;background:transparent;color:var(--muted);cursor:pointer;flex:none}
.tl-toggle:hover{background:#e8eefb;color:var(--blue,#284fff)}
.tl-ev-meta{display:flex;align-items:center;gap:8px;flex-shrink:0}
.tl-ev-meta .src{font-size:12px;color:var(--muted);white-space:nowrap}
.tl-chev{color:var(--muted);transition:transform .2s}
.tl-ev.open .tl-chev{transform:rotate(180deg)}
.tl-ev-body{padding:0 12px 12px}
.tl-ev-body p{margin:0 0 10px;font-size:13.5px;line-height:1.65;color:#3d4d69;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.tl-ev-foot{display:flex;align-items:center;gap:6px;flex-wrap:wrap}
.tl-ev-foot .go{margin-left:auto;font-size:13px;font-weight:600;color:var(--blue,#284fff)}
.tl-pill{font-size:11.5px;color:#53647e;background:#edf1f7;padding:2px 8px;border-radius:5px;line-height:1.6;white-space:nowrap}
.tl-pill.blue{background:#e9efff;color:#254bcf}
@media(max-width:760px){
 .tl-day{grid-template-columns:56px 20px minmax(0,1fr)}
 .tl-day::before{left:65px}
 .tl-tick b{font-size:18px}
 .tl-tick small{font-size:10px}
 .tl-ev-meta .tl-pill{display:none}
 .tl-ev-title{white-space:normal}
}
</style>
