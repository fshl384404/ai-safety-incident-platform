<script setup>
import {ref,watch} from 'vue'
const props=defineProps(['data','error','pending'])
const emit=defineEmits(['page','retry'])
const target=ref(1)
watch(()=>props.data.page,value=>{target.value=value},{immediate:true})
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
<div v-else-if="pending" class="empty">加载中…</div>
<div v-else-if="!data.items.length" class="empty"><slot name="empty">暂无内容</slot></div>
<template v-else>
<slot/>
<div class="pager" v-if="data.pages>1"><button :disabled="data.page===1" @click="$emit('page',data.page-1)">上一页</button>
<span>第</span><input v-model.number="target" type="number" min="1" :max="data.pages" :aria-label="'跳转页码，共 '+data.pages+' 页'" @keydown.enter.prevent="jump" @change="jump"><span>/ {{data.pages}} 页</span><button type="button" @click="jump">跳转</button>
<button :disabled="data.page===data.pages" @click="$emit('page',data.page+1)">下一页</button></div>
</template>
</template>
