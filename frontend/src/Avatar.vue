<script setup>
import {computed} from 'vue'
import {AVATAR_MAP} from './avatars'
const props=defineProps({nickname:String,avatar:String,id:[Number,String],size:{type:String,default:'md'}})
const chosen=computed(()=>AVATAR_MAP[props.avatar]||null)
const tone=computed(()=>chosen.value?chosen.value.tone:(Math.abs(Number(props.id||0))%6)*17+195)
const bg=computed(()=>`hsl(${tone.value} 88% 94%)`)
const fg=computed(()=>`hsl(${tone.value} 65% 38%)`)
const initial=computed(()=>Array.from(props.nickname||'用户').slice(-2).join(''))
</script>
<template>
<span class="av" :class="'av-'+size" :style="{background:bg,color:fg}" aria-hidden="true"><b>{{initial}}</b></span>
</template>
<style scoped>
.av{display:inline-grid;place-content:center;flex:none;border-radius:50%;font-weight:700;line-height:1}
.av-xs{width:20px;height:20px;font-size:9px}
.av-sm{width:22px;height:22px;font-size:10px}
.av-mini{width:26px;height:26px;font-size:11px}
.av-md{width:29px;height:29px;font-size:12px}
.av-lg{width:33px;height:33px;font-size:13px}
.av-xl{width:52px;height:52px;font-size:20px}
.av-pick{width:44px;height:44px;font-size:16px}
</style>
