<script setup>
import PageBanner from './PageBanner.vue'
import {ref,watch,onUnmounted} from 'vue'
import {state,results,time,go,signed,api,msg} from './api'
import Pages from './Pages.vue'
const props=defineProps(['kind','id','parent'])
const comment=props.kind==='COMMENT',report=props.kind==='REPORT',route=report?'reports':'posts'
const keywordKey=`community-${props.kind.toLowerCase()}-keyword`
const page=ref(1),sort=ref(''),filter=ref(''),keyword=ref(sessionStorage.getItem(keywordKey)||''),form=ref({}),record=ref(null),editing=ref(null),saving=ref(false),problem=ref(''),eventSearch=ref(''),eventOptions=ref([]),selectedEvent=ref(null)
const {data,pending,error,load}=results(()=>props.id && props.id!=='new'?'feed/'+props.id:'feed?'+new URLSearchParams({kind:props.kind,page:page.value,parent:props.parent||0,state:filter.value,sort:sort.value,keyword:keyword.value.trim()}))
watch(keyword,value=>sessionStorage.setItem(keywordKey,value))
async function send(){
 if(!signed()||saving.value)return
 saving.value=true
 try{
 const d=editing.value||form.value
 const payload={title:d.title,body:d.body,labels:d.labels,url:d.url}
 if(props.kind==='POST' && (!d.id||selectedEvent.value?.id!==d.event?.id)) payload.eventId=selectedEvent.value?.id??null
 const r=d.id?await api('contributions/'+d.id,payload,'PATCH'):await api('contributions',{...payload,kind:props.kind,parent:props.parent})
 form.value={};editing.value=null
 if(comment||d.id){page.value=1;await load()}else go(route+'/'+r.id)
 msg(d.id?'修改已保存':report?'线索已提交':'已发布')
 }catch(e){msg(e.message)}finally{saving.value=false}
}
let searchTimer,sequence=0
watch(eventSearch,value=>{
 const current=++sequence,keyword=value.trim()
 clearTimeout(searchTimer)
 eventOptions.value=[]
 problem.value=''
 if(!keyword)return
 problem.value='正在搜索…'
 searchTimer=setTimeout(async()=>{
  try{
   const result=await api('events?'+new URLSearchParams({keyword,page:1,size:6}))
   if(current!==sequence)return
   eventOptions.value=result.items
   problem.value=result.items.length?'':'未找到公开事件'
  }catch(e){if(current===sequence)problem.value=e.message}
 },220)
})
onUnmounted(()=>{sequence++;clearTimeout(searchTimer)})
function chooseEvent(event){selectedEvent.value=event;eventSearch.value='';eventOptions.value=[]}
function highlight(value){
 const text=String(value||''),q=keyword.value.trim()
 if(!q)return [{text,match:false}]
 const re=new RegExp(q.replace(/[.*+?^${}()|[\]\\]/g,'\\$&'),'ig'),out=[];let cursor=0
 for(const m of text.matchAll(re)){if(m.index>cursor)out.push({text:text.slice(cursor,m.index),match:false});out.push({text:m[0],match:true});cursor=m.index+m[0].length}
 if(cursor<text.length)out.push({text:text.slice(cursor),match:false})
 return out
}
async function remove(c){
 if(!confirm('确定删除此内容？'))return
 await api('contributions/'+c.id,{delete:true},'PATCH')
 if(comment)await load();else go(route)
}
async function flag(c){
 if(!signed())return
 const reason=prompt('请填写举报理由')
 if(reason){await api('contributions/'+c.id+'/flag',{reason});msg('已提交举报')}
}
</script>
<template>
<section :class="comment?'entry comments':id?'narrow story':'narrow feed-list'">
<a v-if="id" :href="'#/'+route">← {{report?'线索列表':'社区'}}</a>
<template v-if="id && id!=='new'">
<p v-if="error">{{error}}</p>
<article v-else-if="data.id" class="entry story-item">
<div class="story-head">
<div class="row author"><span class="avatar" aria-hidden="true" :style="{'--tone':(data.author%6)*17+195}">{{Array.from(data.nickname||'用户').slice(-2).join('')}}</span><b>{{data.nickname}}</b><small>{{time(data.createdAt)}} {{data.kind==='REPORT'?data.state:''}}</small></div></div>
<h2>{{data.title}}</h2><p class="prose">{{data.body}}</p>
<a v-if="data.event" class="linked-event" :href="'#/events/'+data.event.id">关联事件 · {{data.event.title}} ↗</a>
<small>{{data.labels}}</small> <a v-if="data.url" :href="data.url" target="_blank" rel="noreferrer">查看来源 ↗</a>
<div class="panel" v-if="data.answer||data.events?.length"><template v-if="data.answer"><h3>处理说明</h3><p>{{data.answer}}</p></template><h3 v-if="data.events?.length">关联事件</h3><p v-for="e in data.events" :key="e.id"><a :href="'#/events/'+e.id">{{e.title}}</a></p></div>
<div class="row actions"><template v-if="data.author===state.user?.id&&data.kind==='POST'"><button @click="editing={...data};chooseEvent(data.event)">编辑</button><button @click="remove(data)">删除</button></template><button @click="flag(data)">举报</button></div>
<Community v-if="data.kind==='POST'" kind="COMMENT" :parent="-data.id"/></article>
</template>
<template v-else-if="id==='new'"><h1>{{report?'提交线索':'发起讨论'}}</h1>
<p v-if="report">线索将公开展示，供编辑核实。请勿包含个人隐私。</p><p v-else>帖子可以关联一条已有事件，帮助读者从讨论回到通报记录。</p></template>
<template v-else>
<h2 v-if="comment">评论 <small>{{data.total}} 条</small></h2>
<template v-else>
 <PageBanner :kind="route" :title="report?'公开线索':'社区讨论'">
  <template #count>{{data.total}} 条</template>
  <a class="primary button" :href="'#/'+route+'/new'">＋ {{report?'提交线索':'发起讨论'}}</a>
 </PageBanner>
 <div class="row feed-tools">
 <label class="community-search"><span class="sr-only">搜索{{report?'线索':'帖子'}}</span><input v-model.trim="keyword" type="search" @input="page=1" :placeholder="'搜索'+(report?'线索标题、正文或关联事件':'帖子标题、正文或关联事件')"></label>
<select aria-label="线索状态" v-if="report" v-model="filter" @change="page=1"><option value="">全部状态</option><option>待审核</option><option>已处理</option></select>
<select aria-label="帖子排序" v-else v-model="sort" @change="page=1"><option value="">最新发布</option><option value="hot">评论最多</option></select>
 </div>
</template>
</template>
<form v-if="comment||id==='new'||editing" @submit.prevent="send">
<label v-if="!comment">标题<input v-model="(editing||form).title" required maxlength="250"></label>
<div v-if="props.kind==='POST'" class="event-picker"><label>关联事件（可选）<input v-model="eventSearch" type="search" placeholder="输入事件标题或关键词"></label><small role="status" v-if="problem">{{problem}}</small><div v-if="selectedEvent" class="selected-event"><span>{{selectedEvent.title}}</span><button type="button" class="link" @click="selectedEvent=null">移除</button></div><div v-if="eventOptions.length" class="choices event-options"><button type="button" v-for="e in eventOptions" :key="e.id" @click="chooseEvent(e)">{{e.title}}</button></div></div>
<label>{{comment?editing?'编辑评论':'发表评论':'正文'}}<textarea v-model="(editing||form).body" required :maxlength="comment?3000:10000" :rows="comment?3:8"></textarea></label>
<label v-if="report">来源链接<input type="url" v-model="form.url" placeholder="https://"></label>
<label v-if="!comment">标签<input v-model="(editing||form).labels" placeholder="多个标签用空格分隔"></label>
<div class="row"><button class="primary" :disabled="saving">{{editing?'保存修改':comment?'发表评论':report?'提交线索':'发布帖子'}}</button><button v-if="editing" type="button" @click="editing=null">取消</button></div>
</form>
<Pages v-if="!id" v-bind="{data,error,pending}" @page="page=$event" @retry="load">
<template #empty>{{keyword?`没有找到包含“${keyword}”的${report?'线索':'帖子'}。`:comment?'暂无评论':report?'暂无相关线索':'暂无帖子'}}</template>
<article class="entry feed-item" v-for="c in data.items" :key="c.id"><div class="row author">
 <span class="avatar" aria-hidden="true" :style="{'--tone':(c.author%6)*17+195}">{{Array.from(c.nickname||'用户').slice(-2).join('')}}</span>
 <b>{{c.nickname}}</b><small>{{time(c.createdAt)}}</small>
 <span v-if="!comment" class="indicator" :class="{pending:report&&c.state==='待审核'}">{{report?c.state:c.comments+' 条评论'}}</span>
</div>
<h3 v-if="!comment"><a :href="'#/'+route+'/'+c.id"><template v-for="(part,i) in highlight(c.title)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></a></h3><p :class="comment?'prose':'clamp'"><template v-for="(part,i) in highlight(c.body)" :key="i"><mark v-if="part.match">{{part.text}}</mark><template v-else>{{part.text}}</template></template></p><a v-if="c.kind==='POST'&&c.eventId" class="linked-event" :href="'#/events/'+c.eventId">关联事件 ↗</a><small>{{c.labels}}</small>
<div class="row actions" v-if="comment"><template v-if="state.user?.id===c.author"><button @click="editing={...c};$el.querySelector('textarea').focus()">编辑</button><button @click="remove(c)">删除</button></template><button @click="flag(c)">举报</button></div>
</article></Pages></section>
</template>
