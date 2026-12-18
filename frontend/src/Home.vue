<script setup>
import {reactive,ref,computed,watch,onMounted} from 'vue'
import {state,results,date,kinds,facets} from './api'
import Pages from './Pages.vue'
const defaults={keyword:'',year:'',threatTagId:'',tagId:'',from:'',to:'',sort:'published'}
const f=reactive({...defaults,...JSON.parse(sessionStorage.getItem('catalog')||'{}')})
const page=ref(1),advanced=ref(!!(f.from||f.to))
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
onMounted(facets)
</script>
<template>
<section class="hero"><div>
<h1>AI 安全事件<span>通报平台</span></h1>
<div class="row"><a href="#/topics" class="primary button">订阅标签 <span>＋</span></a><a href="#/reports/new" class="button">提交线索 <span>↗</span></a></div>
</div>
<svg class="network" preserveAspectRatio="xMidYMid slice" viewBox="0 0 540 190" aria-hidden="true">
<defs><pattern id="dots" width="14" height="14" patternUnits="userSpaceOnUse"><circle cx="3" cy="3" r=".9" fill="#afbfeb"/></pattern><linearGradient id="fade"><stop stop-color="#f5f8ff"/><stop offset="1" stop-color="#dbe5ff"/></linearGradient></defs>
<rect width="540" height="190" fill="url(#fade)"/><rect width="540" height="190" fill="url(#dots)"/>
<g fill="none" stroke="#8fa8fc" stroke-width="1.2">
<path v-for="i in 13" :key="i" :d="'M-10 '+(i*16-15)+' C130 '+(i*15-45)+' 157 '+(170-i*11)+' 267 95 S415 '+(i*18-26)+' 554 '+(i*16-14)"/>
<circle cx="267" cy="95" v-for="n in [30,59,86,117]" :key="n" :r="n" stroke-dasharray="3 4"/></g>
<g fill="none" stroke="#3158e8" stroke-width="2.5"><path d="M0 112C130 68 175 140 267 95S399 23 540 44"/><path d="M71 46H176L267 95 380 152H516" stroke-width="1.4"/></g>
<g fill="#3158e8" stroke="#f4f7ff" stroke-width="3"><circle v-for="p in [[71,46],[176,46],[380,152],[480,38],[120,99],[421,152]]" :key="p[0]" :cx="p[0]" :cy="p[1]" r="6"/><circle cx="267" cy="95" r="18"/><circle cx="267" cy="95" r="5" fill="white"/></g></svg>
</section>
<div class="layout" id="catalog"><section>
<div class="catalog-head row apart"><div><small class="eyebrow">公开事件数据库</small><h2>最新通报 <small aria-live="polite">{{data.total}} 条</small></h2></div>
<select v-model="f.sort" aria-label="排序"><option value="published">最新发布</option><option value="occurred">最近发生</option><option value="updated">最近更新</option><option value="relevance">相关度</option></select></div>
<div class="filters"><input type="search" class="search" v-model.trim="f.keyword" aria-label="搜索事件" placeholder="搜索事件、产品或组织">
<select v-model="f.year" aria-label="发生年份"><option value="">发生年份</option><option v-for="y in state.facets.years" :key="y">{{y}}</option></select>
<select v-model="f.threatTagId" aria-label="威胁类型"><option value="">威胁类型</option><option v-for="t in threats" :key="t.id" :value="t.id">{{t.name}}</option></select>
<select v-model="f.tagId" aria-label="其他标签"><option value="">其他标签</option><optgroup v-for="k in kinds().filter(k=>k!=='威胁类型')" :key="k" :label="k"><option v-for="t in state.facets.items.filter(t=>t.kind===k)" :key="t.id" :value="t.id">{{t.name}}</option></optgroup></select>
<button @click="advanced=!advanced" :class="{chosen:f.from||f.to}">发布日期 {{advanced?'−':'＋'}}</button><button class="link" @click="reset">重置</button></div>
<div v-if="advanced" class="row range"><label>发布起日<input type="date" v-model="f.from"></label><label>发布止日<input type="date" v-model="f.to"></label></div>
<div v-if="activeFilters.length" class="active-filters"><small>当前筛选</small><button v-for="filter in activeFilters" :key="filter.key" type="button" @click="f[filter.key]=''">{{filter.label}} ×</button><button type="button" class="clear-filters" @click="reset">清除全部</button></div>
<Pages v-bind="{data,error,pending}" @retry="load" @page="turn">
<template #empty>没有符合条件的事件 <button @click="reset">清除筛选</button></template>
<article class="event-row" v-for="e in data.items" :key="e.id">
<time><b>{{e.publishedAt.slice(5,10).replace('-','.')}}</b>{{e.publishedAt.slice(0,4)}} 发布</time>
<div><h3><a :href="'#/events/'+e.id"><template v-for="(part,i) in highlight(e.title)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></a></h3><p><template v-for="(part,i) in highlight(e.summary)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></p>
<div class="row meta"><button class="pill" v-for="t in e.tags" :key="t.id" :class="{blue:t.kind==='威胁类型'}" @click="f[t.kind==='威胁类型'?'threatTagId':'tagId']=t.id">{{t.name}}</button>
<small>{{date(e.occurredOn,e.datePrecision)}} 发生 · {{e.sourceCount}} 个来源</small></div></div></article>
</Pages>
</section><aside><div class="panel"><h3>威胁类型分布</h3><small>全部 {{state.facets.total}} 条通报</small>
<button class="stat" v-for="t in threats.filter(t=>t.total)" :key="t.id" @click="f.threatTagId=f.threatTagId===t.id?'':t.id" :class="{blue:f.threatTagId===t.id}"><span>{{t.name}}</span><b>{{t.total}}</b><i :style="{width:(100*t.total/threats[0]?.total)+'%'}"></i></button></div>
<div class="panel"><h3>热门标签</h3><div class="row"><button class="pill" v-for="t in state.facets.items.filter(t=>t.kind!=='威胁类型'&&t.total).slice(0,9)" :key="t.id" @click="f.tagId=t.id">{{t.name}}</button></div></div></aside></div>
</template>

