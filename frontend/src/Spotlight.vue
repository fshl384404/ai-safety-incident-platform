<script setup>
import {computed,ref,onMounted,onBeforeUnmount,watch} from 'vue'
import {api,state,time} from './api'
import {orbit} from './orbit'

const props=defineProps({items:Array})
const art=ref(),canvas=ref(),index=ref(0),sources=ref([])
const media=matchMedia('(prefers-reduced-motion: reduce)')
const paused=ref(media.matches||sessionStorage.getItem('orbit')==='off')
const event=computed(()=>props.items[index.value])
let scene
function select(i){index.value=(i+props.items.length)%props.items.length}
function toggle(){
 paused.value=!paused.value
 sessionStorage.setItem('orbit',paused.value?'off':'on')
}
function preference(){paused.value=media.matches||sessionStorage.getItem('orbit')==='off'}
function key(e){
 if(state.auth||e.altKey||e.metaKey||e.ctrlKey||e.target.closest('select,input,textarea')||scrollY>art.value.clientHeight)return
 if(e.key==='ArrowLeft')select(index.value-1)
 if(e.key==='ArrowRight')select(index.value+1)
}
watch(event,async (item,old,cleanup)=>{
 let active=true
 // watch 失效时通过闭包标记过期，异步返回前检查 active，防止上一轮请求写入当前 sources。
 cleanup(()=>active=false)
 sources.value=[]
 // 列表接口已返回 sources，轮播切换直接复用，不再每条触发一次全量详情查询。
 if(item.sources){
  sources.value=(item.sources||[]).filter(s=>/^https?:\/\//i.test(s.url)).slice(0,5)
  return
 }
 try{
  const data=await api('events/'+item.id)
  if(active)sources.value=(data.document.sources||[]).filter(s=>/^https?:\/\//i.test(s.url)).slice(0,5)
 }catch{/* 详情请求只补全 sources，失败时保持空数组，不修改当前轮播项。 */}
},{immediate:true})
watch(sources,()=>scene?.position(),{flush:'post'})
watch(index,i=>scene?.change(i),{flush:'post'})
watch(()=>paused.value||state.auth,value=>scene?.pause(value))
onMounted(()=>{
 scene=orbit(art.value,canvas.value,0)
 scene.pause(paused.value||state.auth)
 media.addEventListener('change',preference)
 window.addEventListener('keydown',key)
})
onBeforeUnmount(()=>{
 scene?.dispose()
 media.removeEventListener('change',preference)
 window.removeEventListener('keydown',key)
})
</script>
<template>
<section class="spot" aria-label="焦点通报" :class="{still:paused}">
 <div class="art" ref="art" @pointermove="scene?.move($event)" @pointerleave="scene?.leave()">
  <canvas ref="canvas" aria-hidden="true"></canvas>
  <a v-for="(s,i) in sources" :key="s.url+i" :href="s.url" class="point" :title="s.title" target="_blank" rel="noreferrer"><span>{{s.name||s.url}}</span> ↗</a>
 </div>
 <div class="stage wrap">
  <div class="copy">
   <div class="kicker"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M5 5a10 10 0 0 0 0 14M19 5a10 10 0 0 1 0 14M8 8a6 6 0 0 0 0 8M16 8a6 6 0 0 1 0 8M12 11a1 1 0 1 0 .01 0"/></svg>焦点通报 <time>{{time(event.publishedAt).replaceAll('-','.')}}</time></div>
   <div aria-live="polite">
    <h1 :key="event.id" :class="{long:event.title.length>96}" :title="event.title"><a :href="'/events/'+event.id">{{event.title}}</a></h1>
   </div>
   <div class="row topics" :key="event.id"><span v-for="t in event.tags.slice(0,4)" :key="t.id" class="pill" :class="{blue:t.kind==='威胁类型'}">{{t.name}}</span></div>
   <div class="row controls">
    <a class="button primary" :href="'/events/'+event.id">阅读通报 <span>→</span></a>
    <div class="row" v-if="items.length>1">
     <button class="round" aria-label="上一条" @click="select(index-1)">‹</button>
     <div class="steps"><button v-for="(item,i) in items" :key="item.id" :aria-current="index===i" :aria-label="'焦点通报 '+(i+1)" @click="select(i)"></button></div>
     <button class="round" aria-label="下一条" @click="select(index+1)">›</button>
    </div>
   </div>
  </div>
  <button class="round pause" :aria-label="paused?'播放动效':'暂停动效'" :title="paused?'播放动效':'暂停动效'" @click="toggle">
   <svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor"><path :d="paused?'M6 4v16l14-8Z':'M7 5h3v14H7zm7 0h3v14h-3z'"/></svg>
  </button>
 </div>
</section>
</template>
