<script setup>
import {computed} from 'vue'
import {AVATARS,AVATAR_MAP} from './avatars'
const props=defineProps({nickname:String,avatar:String,id:[Number,String],size:{type:String,default:'md'}})
const preset=computed(()=>AVATAR_MAP[props.avatar]||AVATARS[Math.abs(Number(props.id||0))%AVATARS.length])
const initial=computed(()=>Array.from(props.nickname||'用户')[0]||'用')
</script>
<template>
<span class="av" :class="'av-'+size" :style="{background:preset.bg}" aria-hidden="true">
 <svg viewBox="0 0 40 40" v-html="preset.motif"/>
 <b>{{initial}}</b>
</span>
</template>
<style scoped>
.av{position:relative;display:inline-flex;align-items:center;justify-content:center;border-radius:50%;color:#fff;flex:none;overflow:hidden;box-shadow:0 2px 8px #17254018}
.av svg{position:absolute;inset:0;width:100%;height:100%;opacity:.34}
.av b{position:relative;font-weight:700;line-height:1;text-shadow:0 1px 3px #00000030}
.av-xs{width:20px;height:20px;font-size:10px}
.av-sm{width:22px;height:22px;font-size:10px}
.av-mini{width:26px;height:26px;font-size:11px}
.av-md{width:29px;height:29px;font-size:12px}
.av-lg{width:33px;height:33px;font-size:13px}
.av-xl{width:52px;height:52px;font-size:18px}
.av-pick{width:44px;height:44px;font-size:15px}
</style>
