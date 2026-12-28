<script setup>
import {computed,useId} from 'vue'
const props=defineProps({kind:String,title:String})
const id=useId()
const animate=sessionStorage.getItem('orbit')!=='off'
// Curves share a baseline with different convergence points for each section.
const curves=computed(()=>Array.from({length:50},(_,i)=>{
 const t=i/49, r=t*Math.PI
 switch(props.kind){
  case 'reports':return `M-5 ${160*t} Q100 ${230-95*t} 240 ${54+35*Math.cos(r)} T530 ${170*t-45}`
  case 'posts':return `M-10 ${160-94*t} C145 ${210-230*t} 150 ${-190+315*t} 305 ${50+50*Math.sin(r)} S455 ${114-270*t} 540 ${60+98*t}`
  case 'topics':return `M-5 ${138+52*t} C136 ${175-165*t} 165 ${-10+130*t} 279 ${-18+170*t} S431 ${228-202*t} 535 ${10+106*t}`
  default:return `M-5 ${165-120*t} C140 ${163+26*t} 238 ${128-331*t} 308 ${100-95*t} S409 ${67+220*t} 545 ${-30+155*t}`
 }
}))
</script>
<template>
 <div class="section-cover" :class="[kind,{animate}]">
  <svg viewBox="0 0 520 160" preserveAspectRatio="none" aria-hidden="true">
   <defs><linearGradient :id="id" x1="0" y1="0" x2="100%" y2="10%">
    <stop stop-color="#7fcfff" stop-opacity="0"/><stop offset=".24" stop-color="#5694ff"/>
    <stop offset=".58" stop-color="#1826e1"/><stop offset=".83" stop-color="currentColor"/><stop offset="1" stop-color="#4dd4ff"/>
   </linearGradient></defs>
   <g fill="none" :stroke="'url(#'+id+')'" stroke-width="1.5">
    <path v-for="(d,i) in curves" :key="i" :d="d" pathLength="1" :style="{'--delay':i*6+'ms'}"/>
   </g>
  </svg>
  <h1>{{title}} <small><slot name="count"/></small></h1>
  <slot/>
 </div>
</template>
<style scoped>
.section-cover{position:relative;isolation:isolate;overflow:hidden;border-radius:21px;padding:25px 36px;margin:0 0 24px;min-height:156px;display:flex;flex-direction:column;align-items:start;justify-content:center;gap:13px;background:linear-gradient(105deg,#f6f9ff,#e9f1ff 62%,#d3e4ff);color:#284fff}
.posts{color:#8252ff}.reports{color:#2445c4}.topics{color:#307fff}.stats{color:#284fff}
svg{position:absolute;right:0;top:0;width:55%;height:100%;mask-image:linear-gradient(90deg,transparent,#000 18%);z-index:-1;transition:transform 1s var(--ease)}
.section-cover h1{margin:0;font-size:34px;letter-spacing:-1.3px;color:var(--ink);line-height:1.23}
h1 small{font-size:14px;margin-left:6px;font-weight:550;color:#6d7f9c;letter-spacing:0}
:slotted(p){margin:0;font-size:15px}
:slotted(.button){padding:8px 19px}
:slotted(.button.primary){padding:10px 18px;border:0;border-radius:28px;background:#3158e8;color:#fff;font-size:13.5px;font-weight:650;white-space:nowrap;box-shadow:0 10px 26px #3158e82e;transition:background .2s,transform .2s}
:slotted(.button.primary):hover{background:#2445c4;color:#fff;transform:translateY(-1px)}
@media(prefers-reduced-motion:no-preference){
 .animate path{animation:draw .95s var(--ease) var(--delay) backwards;stroke-dasharray:1 1}
 .animate:hover svg{transform:scale(1.09) rotate(-2deg)}
}
@keyframes draw{from{stroke-dashoffset:1}to{stroke-dashoffset:0}}
</style>
