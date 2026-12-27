<script setup>
import {ref,onMounted,watch} from 'vue'
import {api,go,msg,results,facets,time} from './api'
import Pages from './Pages.vue'
const props=defineProps(['id'])
const initial=['events','reports','content','tags','users','flags','audit'].includes(props.id)?props.id:'events'
const tab=ref(initial),page=ref(1),stats=ref({}),q=ref(''),status=ref(''),edit=ref(null),reason=ref(''),choices=ref([]),matches=ref([]),search=ref('')
const tabs={events:'事件',reports:'报告',content:'帖子和评论',tags:'标签',users:'用户',flags:'举报',audit:'审计'}
const primaryTabs=['events','reports','content'],secondaryTabs=['tags','users','flags','audit']
const statCards=[['users','注册用户','users'],['pending','待审报告','reports'],['flags','待处理举报','flags'],['drafts','事件草稿','events']]
const statuses={PUBLISHED:'已发布',DRAFT:'草稿',ARCHIVED:'已归档',MERGED:'已合并'}
const states={VISIBLE:'公开',HIDDEN:'隐藏',DELETED:'已删除'}
const {data,error,pending,load}=results(()=> (tab.value==='events'?'admin/events?':'admin/manage/'+tab.value+'?')+new URLSearchParams({page:page.value,status:status.value,q:q.value}))
watch([tab,status,q],()=>{page.value=1;edit.value=null},{flush:'sync'})
async function refresh(){stats.value=await api('admin/stats')}
onMounted(refresh)
async function update(area,id,body){
 await api('admin/manage/'+area+'/'+id,body)
 edit.value=null;msg('已保存');await Promise.all([load(),refresh(),facets()])
}
async function moderate(area,id,body){
 const why=prompt('填写处理说明')
 if(why)await update(area,id,{...body,reason:why})
}
async function resolve(row){
 edit.value=row;reason.value=row.answer||'';search.value=''
 choices.value=(await api('feed/'+row.id)).events.map(e=>e.id)
 await find()
}
async function find(){matches.value=(await api('events?size=100&keyword='+encodeURIComponent(search.value))).items}
async function submit(){
 if(tab.value==='tags')return update('tags',edit.value.id,edit.value)
 await api('admin/reports/'+edit.value.id,{reason:reason.value,events:choices.value})
 edit.value=null;msg('报告已处理');await Promise.all([load(),refresh()])
}
</script>
<template>
<section class="admin-view"><div class="row apart"><h1>管理后台</h1><a href="#/home">返回首页 ↗</a></div>
<div class="stats"><button v-for="[key,name,target] in statCards" :key="key" class="admin-stat" @click="tab=target;page=1;status=key==='drafts'?'DRAFT':'';q=''" :class="{chosen:tab===target&&(key!=='drafts'||status==='DRAFT')}"><b>{{stats[key]??0}}</b><small>{{name}}</small><span aria-hidden="true">↗</span></button></div>
<div class="admin-tabs"><div class="admin-tab-group"><small>内容工作区</small><button v-for="key in primaryTabs" :key="key" :class="{chosen:tab===key}" @click="tab=key;q='';status=''">{{tabs[key]}}</button></div><div class="admin-tab-group"><small>平台管理</small><button v-for="key in secondaryTabs" :key="key" :class="{chosen:tab===key}" @click="tab=key;q='';status=''">{{tabs[key]}}</button></div></div>
<div class="row admin-tools">
<template v-if="tab==='events'"><button class="primary" @click="go('admin/new')">新建事件 ＋</button><select v-model="status"><option value="">全部状态</option><option v-for="(name,key) in statuses" :value="key" :key="key">{{name}}</option></select></template>
<button v-if="tab==='tags'" @click="edit={id:0,active:true}">新建标签</button>
<input v-if="['users','events'].includes(tab)" type="search" v-model="q" :placeholder="tab==='users'?'用户名或昵称':'搜索事件'">
</div>
<form class="panel" v-if="edit" @submit.prevent="submit">
<template v-if="tab==='tags'"><label>标签名称<input required v-model="edit.name" maxlength="80"></label><label>分类<input v-model="edit.kind" required maxlength="35"></label></template>
<template v-else><h3>{{edit.title}}</h3><p>{{edit.body}}</p><a v-if="edit.url" :href="edit.url" target="_blank" rel="noreferrer">查看来源 ↗</a>
<label>公开处理说明<textarea required maxlength="500" v-model="reason"></textarea></label>
<label>关联事件（可多选或留空）<input type="search" placeholder="查找已发布事件" v-model="search" @input="find"></label>
<div class="choices"><label v-for="e in matches" :key="e.id" class="check"><input type="checkbox" v-model="choices" :value="e.id">#{{e.id}} {{e.title}}</label></div></template>
<div class="row"><button class="primary">确认保存</button><button type="button" @click="edit=null">取消</button></div></form>
<Pages v-bind="{data,error,pending}" @retry="load" @page="page=$event">
<article v-for="r in data.items" :key="r.id" class="admin-row" :class="{record:tab==='events'}">
<template v-if="tab==='events'"><small>#{{r.id}} · {{statuses[r.status]}} · v{{r.revision}}</small><h3><a :href="'#/admin/'+r.id">{{r.title}}</a></h3><a v-if="r.status==='PUBLISHED'" :href="'#/events/'+r.id">查看公开页 ↗</a></template>
<template v-else-if="['reports','content'].includes(tab)"><small>#{{r.id}} · {{r.kind==='REPORT'?r.state:r.kind==='POST'?'帖子':'评论'}} · {{states[r.visibility]}} · {{r.nickname}} · {{time(r.createdAt)}}</small>
<h3>{{r.title}}</h3><p class="prose">{{r.body}}</p><p v-if="r.answer">{{r.answer}}</p>
<template v-if="r.visibility!=='DELETED'"><button v-if="tab==='reports'&&r.visibility==='VISIBLE'" @click="resolve(r);$el.scrollIntoView()">处理报告</button><button @click="moderate('content',r.id,{visibility:r.visibility==='VISIBLE'?'HIDDEN':'VISIBLE'})">{{r.visibility==='VISIBLE'?'隐藏':'恢复'}}</button><button @click="moderate('content',r.id,{visibility:'DELETED'})">删除</button></template></template>
<template v-else-if="tab==='tags'"><b>{{r.name}}</b> · {{r.kind}} · {{r.active?'启用':'停用'}}<button @click="edit={...r};$el.scrollIntoView()">修改</button><button @click="update('tags',r.id,{...r,active:!r.active})">{{r.active?'停用':'启用'}}</button><button @click="moderate('tags',r.id,{delete:true})">删除</button></template>
<template v-else-if="tab==='users'"><b>{{r.nickname}}</b> · {{r.username}} · {{r.enabled?'启用':'停用'}}<button v-if="r.role==='USER'" @click="moderate('users',r.id,{enabled:!r.enabled})">{{r.enabled?'停用':'启用'}}</button></template>
<template v-else-if="tab==='flags'"><b>举报 #{{r.id}} · 内容 #{{r.target}}</b><p>{{r.reason}}</p><p>{{r.body}}</p><p v-if="r.result">处理结果 · {{r.result}}</p><template v-else><button v-if="r.visibility==='VISIBLE'" @click="moderate('content',r.target,{visibility:'HIDDEN'})">隐藏内容</button><button @click="moderate('flags',r.id,{})">完成处理</button></template></template>
<template v-else><small>#{{r.id}} · {{time(r.created_at)}}</small><p>{{r.username}} · {{r.action}} #{{r.target}} · {{r.note}}</p></template>
</article></Pages></section></template>
