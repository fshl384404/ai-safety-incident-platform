<script setup>
import {ref,watch,nextTick} from 'vue'
import {DialogRoot,DialogPortal,DialogOverlay,DialogContent,DialogTitle,DialogClose} from 'reka-ui'
import {promptState,submitPrompt,cancelPrompt} from './ui'
const inputRef=ref(null)
watch(()=>promptState.open,open=>{
 if(open)nextTick(()=>{inputRef.value?.focus();inputRef.value?.select?.()})
})
</script>

<template>
<DialogRoot :open="promptState.open" @update:open="v=>{if(!v)cancelPrompt()}">
 <DialogPortal>
  <DialogOverlay class="p-shade"/>
  <DialogContent class="p-card" :aria-describedby="undefined" @escape-key-down="cancelPrompt" @pointer-down-outside="cancelPrompt">
   <DialogTitle class="p-title">{{promptState.opts.title}}</DialogTitle>
   <DialogClose class="p-close" aria-label="关闭">×</DialogClose>
   <p v-if="promptState.opts.message" class="p-msg">{{promptState.opts.message}}</p>
   <form class="p-form" @submit.prevent="submitPrompt">
    <template v-if="promptState.opts.mode==='prompt'">
     <label class="p-label">{{promptState.opts.label}}
      <textarea v-if="promptState.opts.multiline" ref="inputRef" v-model="promptState.value" rows="4" :maxlength="promptState.opts.maxLength||500" :placeholder="promptState.opts.placeholder"></textarea>
      <input v-else ref="inputRef" v-model="promptState.value" type="text" :maxlength="promptState.opts.maxLength||500" :placeholder="promptState.opts.placeholder" autocomplete="off">
     </label>
    </template>
    <p v-if="promptState.error" class="p-error" role="alert">{{promptState.error}}</p>
    <div class="p-actions">
     <button type="button" class="p-cancel" @click="cancelPrompt">{{promptState.opts.cancelText}}</button>
     <button type="submit" class="p-ok" :class="{danger:promptState.opts.danger}">{{promptState.opts.confirmText}}</button>
    </div>
   </form>
  </DialogContent>
 </DialogPortal>
</DialogRoot>
</template>

<style scoped>
.p-shade{position:fixed;inset:0;background:#12255359;z-index:20;backdrop-filter:blur(3px)}
.p-card{position:fixed;z-index:21;left:50%;top:50%;transform:translate(-50%,-50%);background:#fff;width:min(92vw,450px);padding:24px 28px 22px;border-radius:20px;box-shadow:0 26px 80px #10265b33;max-height:88dvh;overflow:auto}
.p-title{font-size:18px;font-weight:700;color:#172540;margin:0;padding-right:36px;line-height:1.4}
.p-close{position:absolute;right:12px;top:10px;width:34px;height:34px;border:0;background:transparent;font-size:22px;color:#7b8aa3;border-radius:50%;padding:0}
.p-close:hover{background:#f0f4ff;color:#172540}
.p-msg{margin:12px 0 0;font-size:14px;line-height:1.7;color:#52617c;white-space:pre-wrap}
.p-form{display:grid;gap:14px;margin:16px 0 0}
.p-label{display:grid;gap:7px;font-size:13.5px;font-weight:600;color:#334560}
.p-label input,.p-label textarea{border:1px solid #d5deed;border-radius:10px;padding:10px 13px;font-size:14px;font-weight:400}
.p-label textarea{resize:vertical;line-height:1.6}
.p-error{margin:0;color:#b43226;font-size:13px}
.p-actions{display:flex;justify-content:flex-end;gap:10px;margin-top:4px}
.p-actions button{padding:9px 18px;border-radius:22px;font-size:14px;font-weight:600;border:1px solid #d7dfed;background:#fff;color:#40536f}
.p-actions .p-cancel:hover{border-color:#b9c8e5;background:#f7faff}
.p-actions .p-ok{background:#3158e8;border-color:#3158e8;color:#fff}
.p-actions .p-ok:hover{background:#2445c4;border-color:#2445c4;color:#fff}
.p-actions .p-ok.danger{background:#b43226;border-color:#b43226}
.p-actions .p-ok.danger:hover{background:#93261c;border-color:#93261c}
</style>
