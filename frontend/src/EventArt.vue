<script setup>
import {computed,useId} from 'vue'
const props=defineProps(['id','tags'])
const gradient=useId()
const palettes=[
 ['#e3edff','#3a70ff','#2816c6'],['#d5f9fb','#02bda2','#004cb6'],
 ['#efe6ff','#a275ff','#3720cc'],['#ffebe2','#ff8059','#bd2468'],
 ['#dff2ff','#2acbf7','#2426bf'],['#ffe6f1','#f870bf','#632bdc']
]
const id=computed(()=>Number(props.id))
const topic=computed(()=>props.tags?.find(t=>t.kind==='威胁类型')?.name||'')
const color=computed(()=>{
 const key=topic.value
 const palette=/隐私|安全/.test(key)?0:/可靠|环境/.test(key)?1:/欺诈|误导/.test(key)?2:/有害/.test(key)?3:/偏见|人机/.test(key)?5:4
 return palettes[palette]
})
// Stable within a category, including after sorting and pagination.
const shape=computed(()=>{
 const variants=/隐私|安全/.test(topic.value)?[4,2,0]:/可靠|环境/.test(topic.value)?[5,1,3]:[2,3,4,0,1,5]
 return variants[(id.value+1)%variants.length]
})
</script>
<template>
<svg class="event-art" viewBox="0 0 240 160" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
 <defs><linearGradient :id="gradient" x2="85%" y2="55%"><stop :stop-color="color[1]"/><stop offset="1" :stop-color="color[2]"/></linearGradient></defs>
 <rect width="240" height="160" :fill="color[0]"/>
 <g :stroke="'url(#'+gradient+')'" fill="none" stroke-width="1.7" :transform="'rotate('+(id%19-9)+' 120 80)'">
  <g v-if="shape===0" transform="rotate(-28 120 80)">
   <ellipse v-for="i in 34" :key="i" cx="120" :cy="i*2+45" :rx="76+16*Math.sin(i/9)" ry="35"/>
  </g>
  <g v-else-if="shape===1">
   <path v-for="i in 40" :key="i" :d="'M-20 '+(i*4)+' C82 '+(245-i*5)+' 161 '+(-95+i*4)+' 260 '+(i*3+10)"/>
  </g>
  <g v-else-if="shape===2">
   <rect v-for="i in 33" :key="i" x="56" y="16" width="128" height="128" rx="24" :transform="'translate(120 80) rotate('+i*3+') scale('+(1.17-i*.028)+') translate(-120 -80)'"/>
  </g>
  <g v-else-if="shape===3" transform="translate(120 80) scale(1.25 1)">
   <ellipse v-for="i in 40" :key="i" cx="0" cy="0" rx="87" ry="32" :transform="'rotate('+i*4.5+')'"/>
  </g>
  <g v-else-if="shape===4" transform="rotate(-25 120 80)">
   <rect v-for="i in 31" :key="i" :x="i*4-20" :y="i*1.9" width="160" height="92" rx="46"/>
  </g>
  <g v-else transform="translate(120 80) rotate(-24)">
   <ellipse v-for="i in 38" :key="i" :cx="i*4-78" cy="0" rx="32" :ry="48+20*Math.cos(i/6)" :transform="'skewX('+(i-20)+')'"/>
  </g>
 </g>
</svg>
</template>
