<script setup>
import {ref,computed,watch,onMounted} from 'vue'
import {DialogRoot,DialogPortal,DialogOverlay,DialogContent,DialogTitle,DialogClose} from 'reka-ui'
import {api,go,msg,results,facets,time,kinds,debounced,contentHref,session} from './api'
import {confirmDialog,openAdminMod} from './ui'
import Pages from './Pages.vue'

const props=defineProps(['id'])
const tabs={events:'事件',reports:'报告',content:'内容',flags:'举报',users:'用户',tags:'标签',broadcast:'广播',audit:'审计'}
const initial=Object.hasOwn(tabs,props.id)?props.id:'events'
const initParams=new URLSearchParams(location.search)
const tab=ref(initial),page=ref(1),stats=ref({}),qInput=ref(initParams.get('q')||''),status=ref(initParams.get('status')||''),busy=ref(false),flashId=ref(0)
const q=debounced(qInput,280)

const icons={
 events:'<path d="M4 6h16M4 12h16M4 18h10"/>',
 reports:'<path d="M6 3h9l4 4v14H6z"/><path d="M14 3v5h5M9 13h7M9 17h5"/>',
 content:'<path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/>',
 flags:'<path d="M5 21V4c4-3 8 2 14-1v10c-6 3-10-2-14 1"/>',
 users:'<circle cx="9" cy="7" r="4"/><path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M22 21v-2a4 4 0 0 0-3-3.87"/>',
 tags:'<path d="M20.59 13.41l-7.17 7.17a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.83z"/><circle cx="7" cy="7" r="1.2"/>',
 broadcast:'<path d="M3 11l18-5v12L3 14v-3z"/><path d="M11.6 16.8a3 3 0 1 1-5.8-1.6"/>',
 audit:'<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>'
}
const iconPath=k=>icons[k]||icons.content
const filterTabs={
 events:[['','全部'],['PUBLISHED','已发布'],['DRAFT','草稿'],['ARCHIVED','已归档']],
 reports:[['','全部'],['待审核','待审核'],['已处理','已处理']],
 content:[['','全部'],['VISIBLE','公开'],['HIDDEN','隐藏']],
 flags:[['','待办'],['done','已办'],['all','全部']]
}
const hasFilter=computed(()=>Object.hasOwn(filterTabs,tab.value))
const filters=computed(()=>filterTabs[tab.value]||[])
const headCols=computed(()=>({
 events:['事件','状态','操作'],reports:['报告','状态','操作'],content:['内容','状态','操作'],
 flags:['举报与内容','状态','操作'],users:['用户','角色','状态','操作'],tags:['名称','分类','状态','操作'],audit:['审计记录','关联状态','操作']
}[tab.value]||[]))
const gridCols=computed(()=>({
 events:'minmax(0,1fr) 96px 184px',reports:'minmax(0,1fr) 92px 232px',content:'minmax(0,1fr) 92px 232px',
 flags:'minmax(0,1fr) 88px 232px',users:'minmax(0,1fr) 90px 86px 124px',tags:'minmax(0,1fr) 126px 86px 184px',
 audit:'minmax(0,1fr) 110px 128px'
}[tab.value]||'minmax(0,1fr)'))
const isLastColOps=computed(()=>true)

const {data,error,pending,load}=results(()=>{
 if(tab.value==='broadcast')return ''
 const base=tab.value==='events'?'admin/events?':'admin/manage/'+tab.value+'?'
 const params={page:page.value,q:q.value}
 if(tab.value!=='users'&&tab.value!=='tags')params.status=status.value
 return base+new URLSearchParams(params)
})
watch([tab,status,q],()=>{page.value=1},{flush:'sync'})
watch(tab,t=>{if(t==='broadcast')loadBroadcasts()})
onMounted(()=>{refresh();if(tab.value==='broadcast')loadBroadcasts()})
async function refresh(){try{stats.value=await api('admin/stats')}catch{/* 统计失败不影响列表 */}}
function changeTab(t){
 tab.value=t;status.value='';qInput.value='';page.value=1;flashId.value=0
 if(location.search)history.replaceState({},'','/admin/'+t)
 if(t==='broadcast')loadBroadcasts()
}
async function reloadAll(){await Promise.all([load(),refresh()])}

async function act(fn,tip){
 if(busy.value)return
 busy.value=true
 try{await fn();if(tip)msg(tip);session().catch(()=>{});await reloadAll()}catch(e){msg(e.message)}finally{busy.value=false}
}
const hideContent=id=>act(()=>api('admin/manage/content/'+id,{visibility:'HIDDEN'}),'已隐藏')
const showContent=id=>act(()=>api('admin/manage/content/'+id,{visibility:'VISIBLE'}),'已恢复')
async function removeContent(id){
 if(!await confirmDialog({title:'确认删除',message:'删除后不可恢复。',confirmText:'删除',danger:true}))return
 act(()=>api('admin/manage/content/'+id,{visibility:'DELETED'}),'已删除')
}
const dismissFlag=row=>act(()=>api('admin/manage/flags/'+row.id,{action:'dismiss'}),'已驳回')
const hideFlag=row=>act(()=>api('admin/manage/flags/'+row.id,{action:'hide'}),'已隐藏')
async function deleteFlagContent(row){
 if(!await confirmDialog({title:'确认删除',message:'删除后不可恢复。',confirmText:'删除',danger:true}))return
 act(()=>api('admin/manage/flags/'+row.id,{action:'delete'}),'已删除')
}
async function toggleUser(row){
 if(!row.enabled){act(()=>api('admin/manage/users/'+row.id,{enabled:true}),'已启用');return}
 if(!await confirmDialog({title:'停用账号',message:row.nickname,confirmText:'停用'}))return
 act(()=>api('admin/manage/users/'+row.id,{enabled:false}),'已停用')
}
async function deleteUser(row){
 if(!await confirmDialog({title:'删除用户',message:row.nickname+'（含其发布的内容）',confirmText:'删除',danger:true}))return
 act(()=>api('admin/manage/users/'+row.id,{delete:true}),'已删除')
}
async function transitionEvent(row,action){
 if(!await confirmDialog({title:action==='archive'?'归档事件':'恢复事件',message:row.title,confirmText:action==='archive'?'归档':'恢复'}))return
 act(async()=>{
  const fresh=await api('admin/events/'+row.id)
  await api('admin/events/'+row.id+'/'+action,{rowVersion:fresh.rowVersion})
 },action==='archive'?'已归档':'已恢复')
}
function publishDraft(row){
 act(async()=>{
  const fresh=await api('admin/events/'+row.id)
  await api('admin/events/'+row.id+'/publish',{rowVersion:fresh.rowVersion})
 },'已发布')
}
async function deleteEvent(row){
 if(!await confirmDialog({title:'删除事件',message:'删除后不可恢复。',confirmText:'删除',danger:true}))return
 act(()=>api('admin/events/'+row.id,{reason:'管理员删除'},'DELETE'),'已删除')
}
const toggleTag=row=>act(()=>api('admin/manage/tags/'+row.id,{name:row.name,kind:row.kind,active:!row.active}),row.active?'已停用':'已启用')
async function deleteTag(row){
 if(!await confirmDialog({title:'删除标签',message:row.name,confirmText:'删除',danger:true}))return
 act(()=>api('admin/manage/tags/'+row.id,{delete:true}),'已删除')
}

// 标签弹窗
const tagDlg=ref(false),tagForm=ref({id:0,name:'',kind:'威胁类型',active:true})
const tagKinds=['威胁类型','供应商','模型','行业','技术','地区','影响对象',...kinds()].filter((k,i,a)=>a.indexOf(k)===i)
function editTag(row){tagForm.value=row?{id:row.id,name:row.name,kind:row.kind,active:row.active}:{id:0,name:'',kind:'威胁类型',active:true};tagDlg.value=true}
async function saveTag(){
 if(busy.value)return
 busy.value=true
 try{await api('admin/manage/tags/'+tagForm.value.id,{name:tagForm.value.name,kind:tagForm.value.kind,active:tagForm.value.active});tagDlg.value=false;msg('已保存');await reloadAll();facets()}catch(e){msg(e.message)}finally{busy.value=false}
}

// 广播
const bcast=ref({title:'',body:''}),bcastList=ref([]),bcastBusy=ref(false)
async function loadBroadcasts(){try{bcastList.value=await api('admin/broadcasts')}catch{/* 忽略 */}}
async function sendBroadcast(){
 if(bcastBusy.value||!bcast.value.title.trim()||!bcast.value.body.trim())return
 if(!await confirmDialog({title:'发送广播',message:'发送给全部启用用户？',confirmText:'发送'}))return
 bcastBusy.value=true
 try{
  await api('admin/broadcast',bcast.value)
  bcast.value={title:'',body:''};msg('已发送');await loadBroadcasts()
 }catch(e){msg(e.message)}finally{bcastBusy.value=false}
}

// 原文精确位置
function itemHref(r){return contentHref(r.kind,r.id,r.postId,r.eventId)}
function flagHref(r){return contentHref(r.kind,r.target,r.postId,r.eventId)}
function openContent(row){openAdminMod(row,row.kind,reloadAll)}
function openFlagTarget(r){
 openAdminMod({id:r.target,kind:r.kind,title:r.title,body:r.body,url:r.url,visibility:r.visibility,postId:r.postId,eventId:r.eventId,cauthor:r.cauthor},r.kind,reloadAll)
}

// 审计：原地恢复隐藏内容 + 跳转到对应后台对象
const auditTypeName={events:'事件',reports:'报告',content:'内容',flags:'举报',users:'用户',tags:'标签',broadcast:'广播'}
const canRestoreAudit=r=>r.area==='content'&&r.refState==='HIDDEN'
function jumpAudit(r){
 if(r.refExists===false){msg('该对象已被删除');return}
 const area=r.area||'content'
 const ref=Number(r.refId||r.target||0)
 if(area==='broadcast'){changeTab('broadcast');return}
 flashId.value=ref
 tab.value=area
 status.value=area==='flags'?'all':''
 page.value=1
 qInput.value=ref>0?String(ref):''
 q.value=qInput.value
 history.replaceState({},'','/admin/'+area+(ref>0?'?q='+ref:''))
}
const evStatusMap={PUBLISHED:['已发布','b-green'],DRAFT:['草稿','b-amber'],ARCHIVED:['已归档','b-gray'],MERGED:['已合并','b-gray']}
function auditState(r){
 if(r.area==='content')return r.refState==='HIDDEN'?['当前隐藏','b-amber']:r.refState==='VISIBLE'?['当前公开','b-green']:['已删除','b-gray']
 if(r.area==='events'){const v=evStatusMap[r.refState];return v?[v[0],v[1]]:['已删除','b-gray']}
 return [auditTypeName[r.area]||'对象','b-blue']
}
function evBadge(s){const v=evStatusMap[s];return v?{text:v[0],cls:v[1]}:{text:s,cls:'b-gray'}}
function kindShort(k){return k==='REPORT'?'报告':k==='POST'?'帖子':'评论'}
</script>

<template>
<section class="admin-view">
 <div class="aw-kpis">
  <button type="button" class="aw-kpi" :class="{on:tab==='users'}" @click="changeTab('users')">
   <span class="k-ico c-blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" v-html="iconPath('users')"></svg></span>
   <span class="k-text"><small>注册用户</small><b>{{stats.users??0}}</b></span>
  </button>
  <button type="button" class="aw-kpi" :class="{on:tab==='reports'&&status==='待审核'}" @click="changeTab('reports');status='待审核'">
   <span class="k-ico c-amber"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" v-html="iconPath('reports')"></svg></span>
   <span class="k-text"><small>待审报告</small><b>{{stats.pending??0}}</b></span>
  </button>
  <button type="button" class="aw-kpi" :class="{on:tab==='flags'&&status===''}" @click="changeTab('flags')">
   <span class="k-ico c-coral"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" v-html="iconPath('flags')"></svg></span>
   <span class="k-text"><small>待办举报</small><b>{{stats.flags??0}}</b></span>
  </button>
  <button type="button" class="aw-kpi" :class="{on:tab==='events'&&status==='DRAFT'}" @click="changeTab('events');status='DRAFT'">
   <span class="k-ico c-slate"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" v-html="iconPath('events')"></svg></span>
   <span class="k-text"><small>事件草稿</small><b>{{stats.drafts??0}}</b></span>
  </button>
 </div>

 <div class="aw-shell">
  <aside class="aw-side">
   <nav aria-label="后台导航">
    <button v-for="(label,key) in tabs" :key="key" type="button" :class="{on:tab===key}" @click="changeTab(key)">
     <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" v-html="iconPath(key)"/>
     <span>{{label}}</span>
     <i v-if="key==='reports'&&stats.pending" class="n-pill">{{stats.pending}}</i>
     <i v-else-if="key==='flags'&&stats.flags" class="n-pill red">{{stats.flags}}</i>
    </button>
   </nav>
  </aside>

  <main class="aw-main">
   <!-- 广播 -->
   <div v-if="tab==='broadcast'">
    <div class="aw-mhead"><h2>广播</h2></div>
    <div class="aw-bgrid">
     <form class="aw-bform" @submit.prevent="sendBroadcast">
      <label>标题<input v-model="bcast.title" required maxlength="200" placeholder="通知标题"></label>
      <label>内容<textarea v-model="bcast.body" required rows="5" maxlength="5000" placeholder="通知正文"></textarea></label>
      <div class="aw-bfoot"><button type="submit" class="btn btn-solid" :disabled="bcastBusy">{{bcastBusy?'…':'发送'}}</button></div>
     </form>
     <div class="aw-blist">
      <div v-if="!bcastList.length" class="aw-empty">暂无广播记录</div>
      <article v-for="b in bcastList" :key="b.id" class="aw-bitem">
       <div class="row apart"><b>{{b.title}}</b><small>{{b.recipients}} 人</small></div>
       <p>{{b.body}}</p>
       <small class="t">{{time(b.createdAt)}}</small>
      </article>
     </div>
    </div>
   </div>

   <template v-else>
    <div class="aw-mhead">
     <div class="m-title"><h2>{{tabs[tab]}}</h2><span v-if="tab!=='audit'" class="total">{{data.total??0}}</span></div>
     <div class="m-tools">
      <div class="s-wrap">
       <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg>
       <input v-model="qInput" type="search" class="aw-search" placeholder="搜索" aria-label="搜索列表" @input="flashId=0">
      </div>
      <button v-if="tab==='events'||tab==='tags'" type="button" class="btn btn-solid" @click="tab==='events'?go('/admin/new'):editTag(null)">新建</button>
     </div>
    </div>

    <div v-if="hasFilter" class="aw-fbar" role="tablist">
     <button v-for="[val,label] in filters" :key="val" type="button" :class="{on:status===val}" @click="status=val">{{label}}</button>
    </div>

    <Pages v-bind="{data,error,pending}" @retry="load" @page="page=$event">
     <template #empty>暂无记录</template>
     <div class="aw-table">
      <div class="aw-thead" :style="{gridTemplateColumns:gridCols}"><span v-for="(h,i) in headCols" :key="h" :class="{last:i===headCols.length-1}">{{h}}</span></div>

      <div v-for="r in data.items" :key="r.id" class="aw-tr" :class="{flash:flashId&&flashId===r.id}" :style="{gridTemplateColumns:gridCols}">
       <!-- 事件 -->
       <template v-if="tab==='events'">
        <div class="c-info">
         <small class="m">#{{r.id}} · v{{r.revision}}</small>
         <a class="ttl" :href="'/admin/'+r.id">{{r.title}}</a>
         <p class="sub">{{r.summary}}</p>
        </div>
        <div class="c-st"><span class="badge" :class="evBadge(r.status).cls"><i></i>{{evBadge(r.status).text}}</span></div>
        <div class="c-ops">
         <a class="btn" :href="'/admin/'+r.id">编辑</a>
         <button v-if="r.status==='DRAFT'" type="button" class="btn" :disabled="busy" @click="publishDraft(r)">发布</button>
         <button v-if="r.status==='PUBLISHED'" type="button" class="btn" :disabled="busy" @click="transitionEvent(r,'archive')">归档</button>
         <button v-if="r.status==='ARCHIVED'" type="button" class="btn" :disabled="busy" @click="transitionEvent(r,'reopen')">恢复</button>
         <button type="button" class="btn btn-del" :disabled="busy" @click="deleteEvent(r)">删除</button>
        </div>
       </template>

       <!-- 报告 / 内容 -->
       <template v-else-if="tab==='reports'||tab==='content'">
        <div class="c-info clickable" @click="openContent(r)">
         <small class="m">#{{r.id}} · {{kindShort(r.kind)}} · {{r.nickname}} · {{time(r.createdAt)}}</small>
         <p class="ttl-txt">{{r.title||r.body}}</p>
         <p v-if="r.title" class="sub">{{r.body}}</p>
        </div>
        <div class="c-st">
         <span v-if="tab==='reports'" class="badge" :class="r.state==='已处理'?'b-green':'b-amber'"><i></i>{{r.state||'待审核'}}</span>
         <span v-else class="badge" :class="r.visibility==='HIDDEN'?'b-amber':'b-green'"><i></i>{{r.visibility==='HIDDEN'?'已隐藏':'公开'}}</span>
        </div>
        <div class="c-ops">
         <button type="button" class="btn primary-soft" @click="openContent(r)">处理</button>
         <a class="btn" :href="itemHref(r)">原文</a>
         <button v-if="r.visibility!=='HIDDEN'" type="button" class="btn" :disabled="busy" @click="hideContent(r.id)">隐藏</button>
         <button v-else type="button" class="btn" :disabled="busy" @click="showContent(r.id)">恢复</button>
         <button type="button" class="btn btn-del" :disabled="busy" @click="removeContent(r.id)">删除</button>
        </div>
       </template>

       <!-- 举报 -->
       <template v-else-if="tab==='flags'">
        <div class="c-info clickable" @click="openFlagTarget(r)">
         <small class="m">举报 #{{r.id}} · {{r.reporter}} · {{time(r.createdAt)}}<template v-if="!r.result&&r.pendingCount>1"> · 共 {{r.pendingCount}} 条</template></small>
         <p class="ttl-txt">{{r.reason}}</p>
         <p class="sub">{{kindShort(r.kind)}}：{{r.title?r.title+' — ':''}}{{r.body}}</p>
        </div>
        <div class="c-st"><span class="badge" :class="r.result?'b-gray':'b-red'"><i></i>{{r.result?'已办':'待办'}}</span></div>
        <div class="c-ops" v-if="!r.result">
         <a class="btn" :href="flagHref(r)">原文</a>
         <button type="button" class="btn" :disabled="busy" @click="hideFlag(r)">隐藏</button>
         <button type="button" class="btn" :disabled="busy" @click="dismissFlag(r)">驳回</button>
         <button type="button" class="btn btn-del" :disabled="busy" @click="deleteFlagContent(r)">删除</button>
        </div>
        <div class="c-ops" v-else><a class="btn" :href="flagHref(r)">原文</a><button type="button" class="btn" @click="openFlagTarget(r)">处理</button></div>
       </template>

       <!-- 用户 -->
       <template v-else-if="tab==='users'">
        <div class="c-user">
         <span class="avatar">{{(r.nickname||r.username||'?').slice(0,1)}}</span>
         <div><b>{{r.nickname}}</b><small>@{{r.username}} · #{{r.id}}</small></div>
        </div>
        <div class="c-st"><span class="badge" :class="r.role==='ADMIN'?'b-blue':'b-gray'">{{r.role==='ADMIN'?'管理员':'用户'}}</span></div>
        <div class="c-st"><span class="badge" :class="r.enabled?'b-green':'b-red'"><i></i>{{r.enabled?'启用':'停用'}}</span></div>
        <div class="c-ops" v-if="r.role!=='ADMIN'">
         <button type="button" class="btn" :disabled="busy" @click="toggleUser(r)">{{r.enabled?'停用':'启用'}}</button>
         <button type="button" class="btn btn-del" :disabled="busy" @click="deleteUser(r)">删除</button>
        </div><div v-else></div>
       </template>

       <!-- 标签 -->
       <template v-else-if="tab==='tags'">
        <div class="c-info"><b class="tag-name">{{r.name}}</b><small class="m">#{{r.id}}</small></div>
        <div class="c-st"><span class="kind-chip">{{r.kind}}</span></div>
        <div class="c-st"><span class="badge" :class="r.active?'b-green':'b-gray'"><i></i>{{r.active?'启用':'停用'}}</span></div>
        <div class="c-ops">
         <button type="button" class="btn primary-soft" @click="editTag(r)">编辑</button>
         <button type="button" class="btn" :disabled="busy" @click="toggleTag(r)">{{r.active?'停用':'启用'}}</button>
         <button type="button" class="btn btn-del" :disabled="busy" @click="deleteTag(r)">删除</button>
        </div>
       </template>

       <!-- 审计 -->
       <template v-else>
        <div class="c-info clickable" @click="jumpAudit(r)">
         <small class="m">{{r.username}} · {{time(r.created_at)}}</small>
         <div class="a-line"><span class="a-act">{{r.action}}</span><span v-if="r.refId" class="a-ref">#{{r.refId}}</span></div>
         <p v-if="r.note" class="sub">{{r.note}}</p>
        </div>
        <div class="c-st"><span class="badge" :class="auditState(r)[1]">{{auditState(r)[0]}}</span></div>
        <div class="c-ops">
         <button v-if="canRestoreAudit(r)" type="button" class="btn primary-soft" :disabled="busy" @click="showContent(r.refId)">恢复</button>
         <button v-if="r.refExists!==false" type="button" class="btn" @click="jumpAudit(r)">定位</button>
         <span v-else class="gone-tip">对象已删</span>
        </div>
       </template>
      </div>
     </div>
    </Pages>
   </template>
  </main>
 </div>

 <!-- 标签弹窗 -->
 <DialogRoot v-model:open="tagDlg">
  <DialogPortal><DialogOverlay class="t-shade"/><DialogContent class="t-card" :aria-describedby="undefined">
   <DialogTitle class="t-title">{{tagForm.id?'编辑标签':'新建标签'}}</DialogTitle>
   <DialogClose class="t-close" aria-label="关闭">×</DialogClose>
   <form class="t-form" @submit.prevent="saveTag">
    <label>名称<input v-model="tagForm.name" required maxlength="80"></label>
    <label>分类<select v-model="tagForm.kind"><option v-for="k in tagKinds" :key="k" :value="k">{{k}}</option></select></label>
    <div class="t-foot"><button type="button" class="btn" @click="tagDlg=false">取消</button><button type="submit" class="btn btn-solid" :disabled="busy">保存</button></div>
   </form>
  </DialogContent></DialogPortal>
 </DialogRoot>
</section>
</template>

<style scoped>
.admin-view{max-width:1220px;margin:0 auto;padding-top:4px}
.aw-kpis{display:grid;grid-template-columns:repeat(4,1fr);gap:14px;margin-bottom:20px}
.aw-kpi{display:flex;align-items:center;gap:14px;padding:16px 18px;border-radius:15px;border:1px solid #e6ecf5;background:#fff;text-align:left;justify-content:flex-start;transition:box-shadow .18s,border-color .18s,transform .18s}
.aw-kpi:hover{background:#fff;border-color:#c4d2f2;box-shadow:0 8px 24px #172b5c0d}
.aw-kpi.on{border-color:#8fb0ff;background:#fbfcff;box-shadow:0 0 0 3px #3158e812}
.k-ico{width:44px;height:44px;border-radius:12px;display:inline-flex;align-items:center;justify-content:center;flex:none}
.k-ico svg{width:21px;height:21px}
.c-blue{background:#eef3ff;color:#3158e8}.c-amber{background:#fff5e0;color:#b97a12}.c-coral{background:#fdeeed;color:#cc4a3d}.c-slate{background:#eef2f8;color:#4d5f7d}
.k-text{display:grid;gap:5px}
.k-text small{font-size:12.5px;color:#6f7f97;font-weight:500}
.k-text b{font-size:24px;font-weight:700;color:#172540;line-height:1;font-variant-numeric:tabular-nums}

.aw-shell{display:grid;grid-template-columns:176px minmax(0,1fr);gap:20px;align-items:start}
.aw-side{position:sticky;top:88px;background:#fff;border:1px solid #e6ecf5;border-radius:15px;padding:8px}
.aw-side nav{display:grid;gap:2px}
.aw-side button{display:flex;justify-content:flex-start;align-items:center;gap:10px;width:100%;padding:10px 12px;border:0;border-radius:10px;background:transparent;color:#4c5d76;font-size:13.5px;font-weight:550;text-align:left;min-height:40px;transition:background .15s,color .15s}
.aw-side button svg{width:17px;height:17px;flex:none;opacity:.85}
.aw-side button:hover{background:#f4f7fc;color:#172540}
.aw-side button.on{background:#edf3ff;color:#2445c4;font-weight:650}
.aw-side button.on svg{opacity:1}
.n-pill{margin-left:auto;flex:none;font-style:normal;font-size:11px;font-weight:650;padding:1px 7px;border-radius:10px;background:#fff3d6;color:#9c6b12}
.n-pill.red{background:#fdeaea;color:#c13a3a}

.aw-main{background:#fff;border:1px solid #e6ecf5;border-radius:16px;padding:22px 24px 26px;min-height:580px}
.aw-mhead{display:flex;align-items:center;justify-content:space-between;gap:14px;margin-bottom:16px;flex-wrap:wrap}
.m-title{display:flex;align-items:center;gap:10px}
.m-title h2{margin:0;font-size:20px;font-weight:700;color:#172540;letter-spacing:-.01em}
.total{font-size:12px;font-weight:600;color:#5c6f8f;background:#f1f5fb;padding:2px 9px;border-radius:12px;font-variant-numeric:tabular-nums}
.m-tools{display:flex;align-items:center;gap:10px}
.s-wrap{position:relative;display:flex;align-items:center}
.s-wrap svg{position:absolute;left:11px;width:15px;height:15px;color:#8b9ab2;pointer-events:none}
.aw-search{width:210px;padding:7px 12px 7px 33px;border-radius:10px;font-size:13px;border:1px solid #e3eaf4;background:#f8faff;color:#172540}
.aw-search:focus{background:#fff;border-color:#9eb6f5;box-shadow:0 0 0 3px #3158e812;outline:none}

.aw-fbar{display:inline-flex;align-items:center;gap:2px;background:#f3f6fb;padding:3px;border-radius:10px;margin-bottom:14px}
.aw-fbar button{border:0;background:transparent;padding:5px 14px;font-size:12.5px;font-weight:550;color:#66768f;border-radius:8px;min-height:30px}
.aw-fbar button:hover{color:#172540;background:transparent}
.aw-fbar button.on{background:#fff;color:#2445c4;font-weight:650;box-shadow:0 1px 4px #12245014}

.aw-table{border-top:1px solid #e8eef7}
.aw-thead{display:grid;align-items:center;gap:14px;padding:11px 12px;background:#f8faff;border-bottom:1px solid #edf1f8;font-size:12px;font-weight:600;color:#73839d}
.aw-thead .last{text-align:right}
.aw-tr{display:grid;align-items:center;gap:14px;padding:14px 12px;border-bottom:1px solid #eff3f9;border-radius:0;transition:background .14s}
.aw-tr:hover{background:#f8faff}
.aw-tr.flash{background:#edf4ff;box-shadow:inset 3px 0 0 #3158e8}
.c-info{min-width:0;display:grid;gap:4px}
.c-info.clickable{cursor:pointer}
.m{font-size:11.5px;color:#8a99b1;line-height:1.35}
.ttl{font-size:14px;font-weight:600;color:#172540;line-height:1.4;text-decoration:none}
.ttl:hover{color:#3158e8}
.ttl-txt{margin:0;font-size:13.5px;font-weight:600;color:#1d2b45;line-height:1.45;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.c-info.clickable:hover .ttl-txt{color:#3158e8}
.sub{margin:0;font-size:12px;color:#7b8aa3;line-height:1.45;display:-webkit-box;-webkit-line-clamp:1;-webkit-box-orient:vertical;overflow:hidden}
.a-line{display:flex;align-items:center;gap:8px;min-width:0}
.a-act{font-size:13px;font-weight:600;color:#1d2b45}
.a-ref{font-size:11.5px;font-weight:600;color:#4d6bc7;background:#eef3ff;padding:1px 6px;border-radius:5px}

.c-st{display:flex;align-items:center}
.badge{display:inline-flex;align-items:center;gap:6px;padding:3px 10px;border-radius:20px;font-size:11.5px;font-weight:600;white-space:nowrap;line-height:1.45}
.badge i{width:6px;height:6px;border-radius:50%;background:currentColor;display:inline-block}
.b-green{background:#eaf8f0;color:#1b7a44}.b-amber{background:#fff5e0;color:#a86c0b}.b-gray{background:#f0f4f9;color:#687891}.b-red{background:#fdecec;color:#c13737}.b-blue{background:#edf3ff;color:#2b4fc0}
.kind-chip{display:inline-block;font-size:11.5px;font-weight:600;color:#4059a8;background:#f0f4ff;padding:3px 9px;border-radius:6px;white-space:nowrap}

.c-ops{display:flex;align-items:center;justify-content:flex-end;gap:5px;flex-wrap:nowrap}
.btn{display:inline-flex;align-items:center;justify-content:center;padding:4px 10px;min-height:29px;border-radius:8px;font-size:12.5px;font-weight:550;border:1px solid #e1e7f1;background:#fff;color:#42536e;line-height:1.35;text-decoration:none;white-space:nowrap;transition:background .14s,border-color .14s,color .14s}
.btn:hover:not(:disabled){background:#f4f7fe;border-color:#b7c7ec;color:#2445c4}
.btn.primary-soft{background:#eef3ff;border-color:#d8e4ff;color:#2445c4}
.btn.primary-soft:hover:not(:disabled){background:#e2ecff;border-color:#b8cdf9;color:#1d3aa8}
.btn.btn-del{color:#c53030;border-color:transparent;background:transparent;padding-inline:8px}
.btn.btn-del:hover:not(:disabled){background:#fff0f0;border-color:#f6d2d2;color:#b42222}
.btn.btn-solid{background:#3158e8;border-color:#3158e8;color:#fff;padding:7px 17px;font-size:13px;border-radius:10px;min-height:34px}
.btn.btn-solid:hover:not(:disabled){background:#2445c4;border-color:#2445c4;color:#fff}
.gone-tip{font-size:12px;color:#9aa7bc;padding:0 6px;white-space:nowrap}

.c-user{display:flex;align-items:center;gap:11px;min-width:0}
.avatar{width:34px;height:34px;border-radius:50%;background:linear-gradient(135deg,#e8efff,#d4e0ff);color:#3158e8;font-weight:700;font-size:13px;display:inline-flex;align-items:center;justify-content:center;flex:none}
.c-user b{display:block;font-size:13.5px;color:#172540}
.c-user small{font-size:11.5px;color:#8a99b1}
.tag-name{font-size:13.5px;color:#172540;margin-right:8px}

.aw-bgrid{display:grid;grid-template-columns:1fr 1.15fr;gap:22px;align-items:start}
.aw-bform{display:grid;gap:13px;margin:0;padding:18px;background:#f8faff;border:1px solid #edf1f8;border-radius:13px}
.aw-bform label,.t-form label{display:grid;gap:7px;font-size:13px;font-weight:600;color:#334560}
.aw-bfoot{display:flex;justify-content:flex-end}
.aw-blist{display:grid}
.aw-bitem{padding:12px 2px;border-top:1px solid #edf1f7}
.aw-bitem:first-child{border-top:0;padding-top:0}
.aw-bitem b{font-size:13.5px;color:#172540}
.aw-bitem small{font-size:12px;color:#7b8aa3}
.aw-bitem p{margin:5px 0 4px;font-size:13px;color:#4c5d76;line-height:1.6;white-space:pre-line}
.aw-bitem .t{color:#97a5ba;font-size:11.5px}
.aw-empty{color:#8a99b1;font-size:13px;padding:20px 0;text-align:center}

.t-shade{position:fixed;inset:0;z-index:20;background:#14254b59;backdrop-filter:blur(3px)}
.t-card{position:fixed;z-index:21;left:50%;top:50%;transform:translate(-50%,-50%);width:min(92vw,390px);background:#fff;border-radius:16px;padding:22px 24px 18px;box-shadow:0 24px 70px #10265b30}
.t-title{font-size:18px;font-weight:700;margin:0;color:#172540}
.t-close{position:absolute;right:10px;top:10px;width:30px;height:30px;border:0;background:transparent;font-size:20px;color:#7b8aa3;padding:0}
.t-form{display:grid;gap:14px;margin:18px 0 0}
.t-foot{display:flex;justify-content:flex-end;gap:8px;padding-top:4px}

@media(max-width:1020px){
 .aw-shell{grid-template-columns:1fr}
 .aw-side{position:static}
 .aw-side nav{display:flex;overflow-x:auto;gap:4px}
 .aw-side button{width:auto;white-space:nowrap}
 .aw-bgrid{grid-template-columns:1fr}
 .aw-table{overflow-x:auto}
 .aw-thead,.aw-tr{min-width:680px}
}
@media(max-width:760px){
 .aw-kpis{grid-template-columns:1fr 1fr;gap:10px}
 .aw-main{padding:16px 14px}
 .aw-search{width:150px}
}
</style>
