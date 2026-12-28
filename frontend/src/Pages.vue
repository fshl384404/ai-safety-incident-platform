<script setup>
import {ref,computed,watch} from 'vue'
const props=defineProps(['data','error','pending'])
const emit=defineEmits(['page','retry'])
const target=ref(1)
watch(()=>props.data.page,value=>{target.value=value},{immediate:true})
const initialLoading=computed(()=>props.pending&&!props.data.items.length)
const refreshing=computed(()=>props.pending&&props.data.items.length>0)
watch(()=>props.data.pages,pages=>{if(pages>0&&props.data.page>pages)emit('page',pages)})
function jump(){
 const value=Number(target.value)
 if(!Number.isInteger(value))return
 const page=Math.max(1,Math.min(props.data.pages,value))
 target.value=page
 if(page!==props.data.page)emit('page',page)
}
</script>
<template>
<div v-if="error" class="empty" role="alert">{{error}} <button @click="$emit('retry')">重试</button></div>
<div v-else-if="initialLoading" class="sk-wrap" aria-busy="true" aria-label="内容加载中">
 <slot name="skeleton">
  <div class="sk-row" v-for="n in 5" :key="n"><i class="sk-thumb"></i><div class="sk-lines"><b></b><span></span><span class="w40"></span></div></div>
 </slot>
</div>
<div v-else-if="!data.items.length" class="empty"><slot name="empty">暂无内容</slot></div>
<div v-else class="pages-body" :class="{updating:refreshing}" :aria-busy="refreshing?'true':'false'">
 <div v-if="refreshing" class="pages-bar" aria-hidden="true"></div>
 <slot/>
 <div class="pager" v-if="data.pages>1"><button :disabled="data.page===1||pending" @click="$emit('page',data.page-1)">上一页</button>
<span>第</span><input v-model.number="target" type="number" min="1" :max="data.pages" :aria-label="'跳转页码，共 '+data.pages+' 页'" @keydown.enter.prevent="jump" @change="jump"><span>/ {{data.pages}} 页</span><button type="button" @click="jump" :disabled="pending">跳转</button>
<button :disabled="data.page===data.pages||pending" @click="$emit('page',data.page+1)">下一页</button></div>
</div>
</template>
<style scoped>
.pages-body{position:relative;transition:opacity .18s ease}
.pages-body.updating{opacity:.6}
.pages-bar{position:absolute;top:-4px;left:0;right:0;height:2px;border-radius:2px;background:#3158e833;overflow:hidden;z-index:2}
.pages-bar:after{content:'';position:absolute;top:0;bottom:0;width:36%;border-radius:2px;background:#3158e8;animation:slidebar 1s ease-in-out infinite}
@keyframes slidebar{from{left:-36%}to{left:100%}}
.sk-wrap{display:grid;gap:0}
.sk-row{display:flex;align-items:center;gap:18px;padding:22px 0;border-top:1px solid #edf1f7}
.sk-thumb{width:82px;height:58px;border-radius:10px;background:#eef3fb;flex:none}
.sk-lines{flex:1;display:grid;gap:9px}
.sk-lines b,.sk-lines span{display:block;height:12px;border-radius:6px;background:#eef3fb}
.sk-lines b{width:56%;height:15px}
.sk-lines span{width:78%}
.sk-lines .w40{width:32%;height:10px}
@media(prefers-reduced-motion:no-preference){.sk-thumb,.sk-lines b,.sk-lines span{animation:skpulse 1.4s ease-in-out infinite}}
@keyframes skpulse{50%{opacity:.45}}
@media(prefers-reduced-motion:reduce){.pages-bar:after{animation:none;left:32%;width:36%}.pages-body{transition:none}}
</style>
