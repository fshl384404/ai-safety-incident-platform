<script setup>
defineProps(['data','error','pending'])
defineEmits(['page','retry'])
</script>
<template>
<div v-if="error" class="empty" role="alert">{{error}} <button @click="$emit('retry')">重试</button></div>
<div v-else-if="pending" class="empty">加载中…</div>
<div v-else-if="!data.items.length" class="empty"><slot name="empty">暂无内容</slot></div>
<template v-else>
<slot/>
<div class="pager" v-if="data.pages>1"><button :disabled="data.page===1" @click="$emit('page',data.page-1)">上一页</button>
<span>{{data.page}} / {{data.pages}}</span><button :disabled="data.page===data.pages" @click="$emit('page',data.page+1)">下一页</button></div>
</template>
</template>
