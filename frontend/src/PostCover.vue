<script setup>
import {computed,useId} from 'vue'
const props=defineProps({id:[Number,String]})
const gid='pc'+useId().replace(/[^a-zA-Z0-9]/g,'')
// 与事件页同源的视觉语言：一族参数连续变化的密集轮廓叠出立体曲面，
// 靠线密度与双色渐变塑造体积与受光面；6 组形体与事件页完全不同。
const PALETTES=[
 ['#e6eeff','#2f5eff','#1414b8'],
 ['#dff8fb','#00b8d9','#0057b8'],
 ['#eaf2ff','#5a6cff','#2b1cb8'],
 ['#e3fbf3','#00c2a8','#005c6e'],
 ['#fff0e8','#ff6b4a','#b81d78']
]
const num=computed(()=>Math.abs(Number(props.id||0)))
const color=computed(()=>PALETTES[num.value%PALETTES.length])
const shape=computed(()=>num.value%6)
const pose=computed(()=>`rotate(${num.value%17-8} 200 104) scale(1.06)`)
const lines=computed(()=>{
 const s=shape.value,a=[]
 const P=(x,y)=>[x.toFixed(1),y.toFixed(1)]
 if(s===0){ // 环面 torus：36 个沿椭圆轨道分布的截面圆，叠出环形立体
  for(let i=0;i<36;i++){
   const t=i/36*Math.PI*2
   const [cx,cy]=P(200+94*Math.cos(t),104+40*Math.sin(t))
   a.push(`<ellipse cx="${cx}" cy="${cy}" rx="42" ry="34"/>`)
  }
 }else if(s===1){ // 双曲马鞍面：两族交叉曲线，控制点按坐标乘积偏移
  for(let i=0;i<24;i++){
   const y=i*9.4-10,k=(y-104)/104
   a.push(`<path d="M-30 ${y.toFixed(1)} Q200 ${(y+72*k).toFixed(1)} 430 ${(y-34*k).toFixed(1)}"/>`)
  }
  for(let i=0;i<20;i++){
   const x=i*22-20,k=(x-200)/200
   a.push(`<path d="M${x} -28 Q${(x+54*k).toFixed(1)} 104 ${(x-26*k).toFixed(1)} 236"/>`)
  }
 }else if(s===2){ // 斜置圆锥漏斗：截面由上到下线性放大并偏移
  for(let i=0;i<40;i++){
   const t=i/39,r=12+124*t,cx=236-72*t,cy=14+176*t
   a.push(`<ellipse cx="${cx.toFixed(1)}" cy="${cy.toFixed(1)}" rx="${r.toFixed(1)}" ry="${(r*.32).toFixed(1)}" transform="rotate(-16 ${cx.toFixed(1)} ${cy.toFixed(1)})"/>`)
  }
 }else if(s===3){ // 扭转柱体：一排竖曲线按相位互相缠绕
  for(let i=0;i<42;i++){
   const x=-14+i*10.4,p=i/41*Math.PI*1.7
   const [c1,c2,e]=[x+42*Math.sin(p),x-42*Math.sin(p),x+24*Math.sin(p+1.1)]
   a.push(`<path d="M${x.toFixed(1)} -24 C${c1.toFixed(1)} 56 ${c2.toFixed(1)} 152 ${e.toFixed(1)} 232"/>`)
  }
 }else if(s===4){ // 球体经纬网格：纬线弧 + 经线椭圆
  for(let i=0;i<22;i++){
   const y=104-86+i*8.2,v=(y-104)/86,r=Math.sqrt(Math.max(0,1-v*v))*92
   a.push(`<path d="M${(200-r).toFixed(1)} ${y.toFixed(1)} Q200 ${(y+13).toFixed(1)} ${(200+r).toFixed(1)} ${y.toFixed(1)}"/>`)
  }
  for(let i=0;i<14;i++){
   const ang=i/14*Math.PI,rx=Math.abs(Math.cos(ang))*92
   a.push(`<ellipse cx="200" cy="104" rx="${rx.toFixed(1)}" ry="86"/>`)
  }
 }else{ // 折纸多面体：折线沿脊线展开，形成带棱面的折叠体
  for(let i=0;i<44;i++){
   const d=(i-21.5)*4.6
   a.push(`<path d="M-30 ${(104+d*.75).toFixed(1)} L112 ${(104-d*1.15).toFixed(1)} L204 ${(104+d*.3).toFixed(1)} L296 ${(104-d*.95).toFixed(1)} L430 ${(104+d*.75).toFixed(1)}"/>`)
  }
 }
 return a.join('')
})
</script>
<template>
<svg class="post-cover" viewBox="0 0 400 208" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
 <defs><linearGradient :id="gid" x1="8%" y1="94%" x2="92%" y2="6%"><stop :stop-color="color[1]"/><stop offset="1" :stop-color="color[2]"/></linearGradient></defs>
 <rect width="400" height="208" :fill="color[0]"/>
 <g :stroke="'url(#'+gid+')'" fill="none" stroke-width="1.5" :transform="pose" v-html="lines"/>
</svg>
</template>
<style scoped>
.post-cover{display:block;width:100%;height:100%;transition:transform .7s var(--ease)}
</style>
