<script setup>
import {ref,onMounted,computed,nextTick} from 'vue'
import {api,go,msg,state,facets,kinds} from './api'
const props=defineProps(['id','section']); const row=ref(),d=computed(()=>row.value?.document),note=ref(''),tags=ref([]),saving=ref(false),preview=ref(false)
const url='admin/events/'
async function load(){await facets();if(props.id==='new')row.value={status:'DRAFT',rowVersion:0,document:{precision:'日',tags:[],sources:[],timeline:[]}};else{const x=await api(url+props.id);row.value=x;tags.value=x.document.tags.map(t=>t.id)}}
const tagQuery=ref(''),tagInput=ref()
const filteredTags=computed(()=>state.facets.items.filter(t=>t.name.toLowerCase().includes(tagQuery.value.toLowerCase())))
onMounted(async()=>{
 try{
  await load()
  if(props.section==='tags'){
   await nextTick()
   tagInput.value?.focus({preventScroll:true})
   document.getElementById('tags')?.scrollIntoView({block:'start'})
  }
 }catch(e){msg(e.message)}
})
async function save(publish){if(saving.value)return;saving.value=true;try{const body={document:{...d.value,tags:tags.value},rowVersion:row.value.rowVersion,changeNote:note.value};let r=row.value.id?await api(url+row.value.id,body,'PATCH'):await api('admin/events',body);Object.assign(row.value,r);if(publish)r=await api(url+r.id+'/publish',{rowVersion:r.rowVersion});if(publish||row.value.status==='PUBLISHED')go('events/'+r.id);else if(props.id==='new')go('admin/'+r.id);msg(publish?'通报已发布':row.value.status==='PUBLISHED'?'修订已发布':'草稿已保存')}catch(e){msg(e.message)}finally{saving.value=false}}
async function transition(action){const target=action==='merge'?prompt('目标事件编号'):null;if(action==='merge'&&!target)return;const reason=prompt('填写操作原因');if(!reason)return;try{await api(url+row.value.id+'/'+action,{reason,target,rowVersion:row.value.rowVersion});go('admin')}catch(e){msg(e.message)}}
</script>
<template>
<section class="narrow editor"><a href="#/admin">← 管理后台</a><template v-if="d"><h2>{{row.id?'编辑事件 #'+row.id:'新建事件'}} · {{row.status==='DRAFT'?'草稿':row.status==='PUBLISHED'?'已发布':row.status}}</h2>
<div class="row"><a v-if="row.status==='PUBLISHED'" :href="'#/events/'+row.id">查看公开记录与修订历史 ↗</a><button v-if="row.status==='PUBLISHED'" @click="transition('archive')">归档</button><button v-if="row.status==='PUBLISHED'" @click="transition('merge')">合并重复事件</button><button v-if="row.status==='ARCHIVED'" @click="transition('reopen')">恢复归档</button></div>
<form @submit.prevent="save(false)"><fieldset :disabled="!['DRAFT','PUBLISHED'].includes(row.status)||saving"><label>英文标题<input v-model="d.title" required maxlength="300"></label><label>中文标题<input v-model="d.titleZh" maxlength="300"></label><label>英文摘要<textarea v-model="d.summary" rows="4" maxlength="5000"></textarea></label><label>中文摘要<textarea v-model="d.summaryZh" rows="4" maxlength="5000"></textarea></label><div class="row"><label>发生日期<input v-model="d.occurredOn" type="date"></label><label>精度<select v-model="d.precision"><option v-for="n in ['日','月','年','估计']" :key="n">{{n}}</option></select></label><label>发现日期<input v-model="d.discoveredOn" type="date"></label></div>
<label v-for="(name,key) in {description:'事件经过',organization:'涉及组织与产品',affected:'影响对象',impact:'影响范围',response:'处置措施'}" :key="key">{{name}}<textarea v-model="d[key]"></textarea></label><h3 id="tags">事件标签 <small>已选 {{tags.length}} / 32</small></h3>
<input ref="tagInput" type="search" v-model.trim="tagQuery" aria-label="搜索标签" placeholder="搜索标签">
<div class="row"><button type="button" class="pill blue" v-for="t in state.facets.items.filter(t=>tags.includes(t.id))" :key="t.id" @click="tags=tags.filter(id=>id!==t.id)">{{t.name}} ×</button></div>
<p v-if="!filteredTags.length">未找到标签</p>
<div class="choices tag-choices"><div v-for="kind in kinds().filter(k=>filteredTags.some(t=>t.kind===k))" :key="kind" class="row"><b>{{kind}}</b><label class="check" v-for="t in filteredTags.filter(t=>t.kind===kind)" :key="t.id"><input type="checkbox" :value="t.id" v-model="tags" :disabled="!t.active&&!tags.includes(t.id)">{{t.name}}</label></div>
</div>
<div class="editor-section" v-for="key in ['sources','timeline']" :key="key"><div class="row apart"><h3>{{key==='sources'?'公开来源':'时间线'}}</h3><button type="button" @click="d[key].push(key==='sources'?{}:{precision:'日'})">添加</button></div><div class="panel grid" v-for="(n,i) in d[key]" :key="i"><label v-if="key==='sources'">来源名称<input v-model="n.name" required></label><label>日期<input type="date" v-model="n.date" :required="key==='timeline'"></label><label v-if="key==='timeline'">精度<select v-model="n.precision"><option v-for="p in ['日','月','年','估计']">{{p}}</option></select></label><label>标题<input v-model="n.title" :required="key==='timeline'"></label><label>链接<input type="url" v-model="n.url" :required="key==='sources'"></label><label v-if="key==='timeline'">说明<textarea v-model="n.body"></textarea></label><button type="button" @click="d[key].splice(i,1)">移除</button></div></div>
<label v-if="row.status==='PUBLISHED'">公开修订说明<input v-model="note" required maxlength="500"></label><div class="row editor-save"><button :class="{primary:row.status==='PUBLISHED'}">{{row.status==='DRAFT'?'保存草稿':'发布修订'}}</button><button class="primary" type="button" v-if="row.status==='DRAFT'" @click="preview=true">预览并发布</button></div><div class="panel preview" v-if="preview"><h2>{{d.title}}</h2><p>{{d.summary}}</p><p>{{d.description}}</p><button class="primary" type="button" @click="save(true)">确认发布</button> <button type="button" @click="preview=false">收起预览</button></div>
</fieldset></form></template></section>
</template>
