<script setup>
import {ref,computed,watch,onMounted} from 'vue'
import {state,api,results,time,go,msg,requireLogin,debounced} from './api'
import {promptDialog,confirmDialog,openAdminMod} from './ui'
import Pages from './Pages.vue'
import PageBanner from './PageBanner.vue'
import Avatar from './Avatar.vue'
const props=defineProps(['id'])
const page=ref(1),filter=ref(''),keyword=ref('')
const keywordQuery=debounced(keyword,280)
const counts=ref({all:0,pending:0,done:0})
const item=ref(null),detailError=ref('')
const form=ref({title:'',body:'',url:''}),saving=ref(false)
// 提交报告：可选关联多条已有事件，支持从事件详情页带 eventId 参数自动带入。
const selectedEvents=ref([]),evSearch=ref(''),evOptions=ref([])
let evTimer=0,evSeq=0
watch(evSearch,v=>{
 const kw=v.trim(),seq=++evSeq
 clearTimeout(evTimer);evOptions.value=[]
 if(!kw)return
 evTimer=setTimeout(async()=>{
  try{const r=await api('events?'+new URLSearchParams({keyword:kw,page:1,size:6}));if(seq===evSeq)evOptions.value=r.items.filter(e=>!selectedEvents.value.some(s=>s.id===e.id))}
  catch{/* 候选搜索失败不影响正文填写 */}
 },250)
})
function addEvent(e){if(!selectedEvents.value.some(s=>s.id===e.id))selectedEvents.value.push({id:e.id,title:e.title});evSearch.value='';evOptions.value=[]}
function removeEvent(id){selectedEvents.value=selectedEvents.value.filter(e=>e.id!==id)}
// 组件跨子路由复用。仅在离开 new 路由时重置预填标记，防止重复追加 URL 中的事件。
let prefillDone=false
watch(()=>props.id,async v=>{
 if(v!=='new'){prefillDone=false;return}
 if(prefillDone)return
 prefillDone=true
 selectedEvents.value=[];evSearch.value=''
 const eid=new URLSearchParams(location.search).get('eventId')
 if(eid && /^\d+$/.test(eid)){
  try{const ev=await api('events/'+eid);selectedEvents.value.push({id:ev.id,title:ev.document?.titleZh||ev.document?.title||('#'+ev.id)})}catch{/* 事件不存在时忽略预填 */}
 }
},{immediate:true})
watch(()=>state.userEpoch,()=>{keyword.value='';filter.value='';page.value=1})
const {data,error,pending,load}=results(()=>'feed?'+new URLSearchParams({kind:'REPORT',page:page.value,state:filter.value,keyword:keywordQuery.value.trim(),size:10}))
watch(filter,()=>{page.value=1})
watch(keywordQuery,()=>{page.value=1})
function turn(n){page.value=n;window.scrollTo({top:0,behavior:'smooth'})}
function host(u){try{return new URL(u).host.replace(/^www\./,'')}catch{return ''}}
async function loadCounts(){
 try{
  // 这里只消费分页结果的 total。size=1 限制返回的明细行数，三个查询均不带列表关键词。
  const [a,b,c]=await Promise.all([
   api('feed?kind=REPORT&size=1'),
   api('feed?kind=REPORT&size=1&state='+encodeURIComponent('待审核')),
   api('feed?kind=REPORT&size=1&state='+encodeURIComponent('已处理'))
  ])
  counts.value={all:a.total,pending:b.total,done:c.total}
 }catch{/* 数量只是辅助信息，失败时保留 0 */}
}
async function loadDetail(){
 if(!props.id||props.id==='new')return
 detailError.value='';item.value=null
 try{item.value=await api('feed/'+props.id)}catch(e){detailError.value=e.message}
}
watch(()=>props.id,loadDetail,{immediate:true})
onMounted(loadCounts)
async function openHandle(){
 if(!item.value)return
 openAdminMod(item.value,'REPORT',async action=>{
  if(action==='hide'||action==='remove'){go('reports');return}
  await Promise.all([loadDetail(),loadCounts()])
 })
}
async function hideReportQuick(){
 try{await api('admin/manage/content/'+props.id,{visibility:'HIDDEN'});msg('已隐藏');go('reports')}catch(e){msg(e.message)}
}
async function removeReportQuick(){
 if(!await confirmDialog({title:'确认删除',message:'删除后不可恢复。',confirmText:'删除',danger:true}))return
 try{await api('admin/manage/content/'+props.id,{visibility:'DELETED'});msg('已删除');go('reports')}catch(e){msg(e.message)}
}
async function flag(){
 if(!requireLogin('登录后即可举报这份报告',flag))return
 const reason=await promptDialog({title:'举报',label:'理由',multiline:true,maxLength:500})
 if(!reason)return
 try{await api('contributions/'+props.id+'/flag',{reason});msg('已提交举报')}catch(e){msg(e.message)}
}
async function submit(){
 if(saving.value)return
 if(!requireLogin('登录后即可提交报告',submit))return
 saving.value=true
 try{const r=await api('contributions',{kind:'REPORT',title:form.value.title,body:form.value.body,url:form.value.url,eventIds:selectedEvents.value.map(e=>e.id)});msg('报告已提交');go('reports/'+r.id)}
 catch(e){msg(e.message)}finally{saving.value=false}
}
</script>

<template>
<!-- 列表：紧凑台账 -->
<section v-if="!id" class="report-page">
 <PageBanner title="报告" kind="reports"><template #count>{{counts.all}} 份</template><a class="button primary" href="/reports/new">＋ 提交报告</a></PageBanner>
 <div class="rtools">
  <div class="seg" role="tablist" aria-label="报告状态">
   <button type="button" :class="{on:filter===''}" @click="filter=''">全部 <b>{{counts.all}}</b></button>
   <button type="button" :class="{on:filter==='待审核'}" @click="filter='待审核'">待审核 <b>{{counts.pending}}</b></button>
   <button type="button" :class="{on:filter==='已处理'}" @click="filter='已处理'">已处理 <b>{{counts.done}}</b></button>
  </div>
  <input class="rsearch" type="search" v-model.trim="keyword" aria-label="搜索报告" placeholder="搜索报告标题、正文或关联事件">
 </div>
 <Pages v-bind="{data,error,pending}" @page="turn" @retry="load">
  <template #empty>{{keyword?'没有找到包含“'+keyword+'”的报告。':'暂无报告，欢迎提交第一份。'}}</template>
  <div class="ledger" role="list">
   <div class="lhead" aria-hidden="true"><span>编号</span><span>报告</span><span>来源</span><span>提交人</span><span>时间</span><span>状态</span><span></span></div>
   <div class="lrow" role="listitem" v-for="(r,i) in data.items" :key="r.id" :style="{'--i':i}">
    <span class="lid">#{{String(r.id).padStart(3,'0')}}</span>
    <div class="lmain">
     <h2><a :href="'/reports/'+r.id">{{r.title}}</a></h2>
     <p class="sub" :class="{reply:r.state==='已处理'&&r.answer}"><b v-if="r.state==='已处理'&&r.answer">管理员回复 · </b>{{(r.state==='已处理'&&r.answer)?r.answer:r.body}}</p>
    </div>
    <span class="lsrc"><a v-if="r.url" :href="r.url" target="_blank" rel="noreferrer">{{host(r.url)}} ↗</a><span v-else class="none">—</span></span>
    <span class="lwho"><Avatar :nickname="r.nickname" :avatar="r.avatar" :id="r.author" size="xs"/><span>{{r.nickname}}</span></span>
    <span class="ltime">{{time(r.createdAt)}}</span>
    <span><span class="stamp" :class="r.state==='已处理'?'done':'pending'">{{r.state}}</span></span>
    <a class="go" :href="'/reports/'+r.id" :aria-label="'查看报告：'+r.title">→</a>
   </div>
  </div>
 </Pages>
</section>

<!-- 提交报告 -->
<section v-else-if="id==='new'" class="narrow report-form">
 <a class="back" href="/reports">← 返回报告列表</a>
 <h1>提交报告</h1>
 <form @submit.prevent="submit">
  <label>标题<input v-model="form.title" required maxlength="250" placeholder="一句话说明这份报告指向什么"></label>
  <div class="rep-events">
   <label>关联事件<input type="search" v-model="evSearch" placeholder="输入事件标题关键词搜索并点选"></label>
   <div v-if="selectedEvents.length" class="rep-ev-chips">
    <span v-for="e in selectedEvents" :key="e.id" class="rep-ev-chip">#{{e.id}} {{e.title}}<button type="button" aria-label="移除关联事件" @click="removeEvent(e.id)">×</button></span>
   </div>
   <div v-if="evOptions.length" class="rep-ev-options">
    <button type="button" v-for="e in evOptions" :key="e.id" @click="addEvent(e)">#{{e.id}} {{e.title}}</button>
   </div>
  </div>
  <label>正文<textarea v-model="form.body" required maxlength="10000" rows="8" ></textarea></label>
  <label>来源链接<input type="url" v-model="form.url" placeholder="https://"></label>
  <div class="row"><button class="primary" :disabled="saving">{{saving?'提交中…':'提交报告'}}</button></div>
 </form>
</section>

<!-- 报告详情 -->
<section v-else class="narrow report-detail">
 <a class="back" href="/reports">← 返回报告列表</a>
 <p v-if="detailError" class="empty">{{detailError}}</p>
 <div v-else-if="!item" class="letter sk-letter" aria-busy="true" aria-label="报告加载中"><div class="sk-bar"></div><i></i><b></b><b></b><p></p><p></p><p></p></div>
 <article v-else class="letter">
  <div class="band" :class="item.state==='已处理'?'done':'pending'"></div>
  <div class="pad">
   <div class="letter-top"><span class="no">No. {{String(item.id).padStart(3,'0')}}</span><span class="stamp" :class="item.state==='已处理'?'done':'pending'"><i></i>{{item.state}}</span></div>
   <h1>{{item.title}}</h1>
   <div class="who">
    <Avatar :nickname="item.nickname" :avatar="item.avatar" :id="item.author" size="xs"/>
    <b>{{item.nickname}}</b><span>·</span><span>{{time(item.createdAt)}}</span><span>·</span><span>公开报告</span>
   </div>
   <h2 class="body-label">报告正文</h2>
   <p class="prose body">{{item.body}}</p>
   <a v-if="item.url" class="src" :href="item.url" target="_blank" rel="noreferrer">来源 · {{host(item.url)}} ↗</a>
   <div v-if="item.answer" class="reply">
    <span class="reply-label"><b>✓</b>管理员回复 · {{item.events?.length?'已核实并关联事件':'已核实'}}</span>
    <p>{{item.answer}}</p>
   </div>
   <div v-else class="waiting"><i></i>管理员尚未回复 · 等待核实</div>
   <div v-if="item.events?.length" class="evs"><a v-for="e in item.events" :key="e.id" :href="'/events/'+e.id"><span>关联事件 · {{e.title}}</span><small>查看事件 →</small></a></div>
   <div class="actions">
    <template v-if="state.user?.role==='ADMIN'">
     <button type="button" class="rbtn admin-act" @click="openHandle">处理</button>
     <button type="button" class="rbtn" @click="hideReportQuick">隐藏</button>
     <button type="button" class="rbtn danger" @click="removeReportQuick">删除</button>
    </template>
    <button v-else type="button" class="rbtn" @click="flag">举报</button>
   </div>
  </div>
 </article>
</section>
</template>

<style scoped>
.report-page{padding-top:6px}
.rtools{display:flex;align-items:center;justify-content:space-between;gap:20px;padding-bottom:14px}
.seg{display:inline-flex;gap:2px;padding:3px;border-radius:10px;background:#eef2f8}
.seg button{padding:6px 13px;border:0;border-radius:7px;background:transparent;font-size:13px;color:#5b6c86;font-weight:500;gap:5px}
.seg button b{font-size:11.5px;color:#8a99b1;font-weight:600;font-variant-numeric:tabular-nums}
.seg button:hover{color:#172540;background:transparent}
.seg button.on{background:#fff;color:#172540;font-weight:650;box-shadow:0 1px 3px #1725401a}
.seg button.on b{color:#3158e8}
.rsearch{width:320px}
.ledger{border:1px solid #e1e8f2;border-radius:12px;background:#fff;overflow:hidden}
.lhead,.lrow{display:grid;grid-template-columns:64px minmax(0,1fr) 128px 124px 104px 78px 24px;gap:14px;align-items:center}
.lhead{padding:9px 18px;background:#f6f8fc;border-bottom:1px solid #e6ecf4;font-size:11.5px;letter-spacing:.06em;color:#8a99b1;font-weight:650}
.lrow{position:relative;padding:11px 18px;border-top:1px solid #edf1f7;min-height:62px;transition:background .2s,box-shadow .2s}
.lrow:first-of-type{border-top:0}
.lrow:hover{background:#f7f9fe;box-shadow:inset 3px 0 0 #3158e8}
.lrow:hover .go{color:#2445c4;transform:translateX(2px)}
.lid{font-size:12.5px;font-weight:650;color:#93a1b6;font-variant-numeric:tabular-nums;letter-spacing:.02em}
.lmain{min-width:0}
.lmain h2{font-size:15px;line-height:1.45;font-weight:650;letter-spacing:-.01em;margin:0 0 2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.lmain h2 a{color:#172540}
.lmain h2 a:hover{color:#3158e8}
.lmain .sub{font-size:12.5px;line-height:1.6;color:#8a99b1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.lmain .sub.reply{color:#4a63ad}
.lmain .sub b{font-weight:650;color:#3158e8}
.lsrc{font-size:12.5px;color:#5b6c86;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.lsrc a{display:inline-flex;align-items:center;gap:3px;color:#3158e8;font-weight:550}
.lsrc a:hover{text-decoration:underline}
.lsrc .none{color:#c3cde0}
.lwho{display:flex;align-items:center;gap:7px;font-size:12.5px;color:#5b6c86;min-width:0}
.lwho span{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.ltime{font-size:12.5px;color:#7b8aa3;font-variant-numeric:tabular-nums;white-space:nowrap}
.stamp{display:inline-flex;align-items:center;justify-content:center;padding:2px 8px;border-radius:4px;font-size:11.5px;font-weight:650;letter-spacing:.03em;white-space:nowrap}
.stamp.pending{color:#5b6c86;background:#f1f5fb;border:1px solid #d8e2f0}
.stamp.done{color:#2445c4;background:#eaf0ff;border:1px solid #c8d8ff}
.go{display:inline-flex;align-items:center;justify-content:center;font-size:14px;font-weight:650;color:#3158e8;transition:transform .2s,color .2s}

.back{display:inline-flex;align-items:center;gap:7px;padding:8px 16px;border:1px solid #cfddfa;border-radius:999px;background:#eef3ff;color:#2445c4;font-size:13.5px;font-weight:650;margin-bottom:18px;box-shadow:0 2px 8px #3158e814;transition:background .2s,transform .2s}
.back:hover{background:#dfe9ff;color:#1d3aa8;transform:translateX(-2px)}
.report-form h1{font-size:32px;letter-spacing:-.03em;margin:0 0 8px}
.report-form .hint{font-size:13.5px;color:#5b6c86;margin:0}
.letter{background:#fff;border:1px solid #e1e8f2;border-radius:16px;box-shadow:0 4px 20px #17254008;overflow:hidden}
.band{height:5px;background:linear-gradient(90deg,#2445c4,#4f7bff)}
.band.pending{background:linear-gradient(90deg,#93a9d4,#c5d6f2)}
.pad{padding:28px 36px 24px}
.letter-top{display:flex;align-items:center;gap:12px;margin-bottom:14px}
.no{font-size:12.5px;font-weight:700;letter-spacing:.06em;color:#93a1b6;font-variant-numeric:tabular-nums}
.stamp{gap:6px}
.stamp i{width:6px;height:6px;border-radius:50%;background:currentColor}
.letter h1{font-size:28px;line-height:1.32;letter-spacing:-.02em;font-weight:700;margin:0 0 16px}
.who{display:flex;align-items:center;gap:9px;flex-wrap:wrap;font-size:13px;color:#60708a;padding-bottom:18px;border-bottom:1px solid #edf1f7}
.who b{color:#172540}
.body-label{font-size:12.5px;letter-spacing:.08em;color:#93a1b6;font-weight:650;margin:22px 0 0}
.letter .body{font-size:15.5px;line-height:1.9;color:#344564;margin:10px 0 0}
.letter .src{display:inline-flex;align-items:center;gap:8px;margin-top:14px;padding:8px 14px;border:1px solid #dfe5ef;border-radius:9px;font-size:13.5px;background:#fafcff;color:#3158e8;font-weight:600}
.letter .src:hover{background:#eef3ff}
.reply{margin-top:26px;padding:22px 24px;border-radius:13px;background:linear-gradient(135deg,#eef3ff,#f7faff);border:1px solid #d2e0ff}
.reply-label{display:inline-flex;align-items:center;gap:7px;font-size:12.5px;font-weight:700;color:#2445c4;margin-bottom:9px}
.reply-label b{width:18px;height:18px;border-radius:50%;background:#3158e8;color:#fff;display:inline-grid;place-items:center;font-size:11px}
.reply p{margin:0;font-size:14.5px;line-height:1.8;color:#273f6e}
.waiting{display:flex;align-items:center;gap:8px;margin-top:18px;padding:10px 14px;border-radius:10px;border:1px dashed #d6deeb;font-size:13px;color:#8a99b1}
.waiting i{width:6px;height:6px;border-radius:50%;background:#93a9d4}
.evs{display:grid;gap:8px;margin-top:14px}
.evs a{display:flex;align-items:center;gap:10px;padding:11px 14px;border:1px solid #dce7fb;border-radius:10px;background:#f5f8ff;color:#2445c4;font-size:13.5px;font-weight:600}
.evs a span{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.evs a small{margin-left:auto;font-size:12px;color:#7b8aa3;font-weight:500;white-space:nowrap}
.evs a:hover{background:#eaf0ff}
@media(max-width:640px){.pad{padding:20px 20px 18px}}
.actions{display:flex;align-items:center;gap:10px;margin-top:20px;padding-top:16px;border-top:1px solid #edf1f7}
.rbtn{display:inline-flex;align-items:center;padding:7px 14px;border:1px solid #d7dfed;border-radius:20px;background:#fff;color:#40536f;font-size:13px;font-weight:550}
.rbtn:hover{border-color:#9eb3fa;color:#3158e8;background:#f7f9ff}
.rbtn.admin{border-color:#3158e8;background:#3158e8;color:#fff}
.rbtn.admin:hover{background:#2445c4;color:#fff}
@media(prefers-reduced-motion:no-preference){
 .rtools{animation:rise .42s var(--ease) backwards}
 .lrow{animation:rowIn .42s var(--ease) backwards;animation-delay:calc(var(--i,0)*32ms)}
 .letter{animation:rise .45s var(--ease) backwards}
 @keyframes rowIn{from{opacity:0;transform:translateY(8px)}}
 @keyframes rise{from{opacity:0;transform:translateY(10px)}}
}
.sk-letter{position:relative;overflow:hidden}
.sk-letter i,.sk-letter b,.sk-letter p{display:block;border-radius:7px;background:#eef3fb;margin:12px 32px}
.sk-letter i{width:90px;height:14px;margin-top:28px}
.sk-letter b{width:75%;height:26px}
.sk-letter b:nth-of-type(2){width:40%;height:16px}
.sk-letter p{height:14px;width:85%}
.sk-letter p:last-child{width:60%}
.sk-bar{height:5px;background:#e6eeff}
@media(prefers-reduced-motion:no-preference){.sk-letter i,.sk-letter b,.sk-letter p{animation:skpulse 1.4s ease-in-out infinite}@keyframes skpulse{50%{opacity:.45}}}
.rep-events{display:grid;gap:8px}
.rep-ev-chips{display:flex;flex-wrap:wrap;gap:7px}
.rep-ev-chip{display:inline-flex;align-items:center;gap:6px;padding:5px 10px;border-radius:8px;background:#eef3ff;color:#2445c4;font-size:12.5px;font-weight:600;max-width:100%}
.rep-ev-chip button{border:0;background:transparent;color:#6d84b8;padding:0 2px;font-size:15px;line-height:1;min-height:0}
.rep-ev-options{display:grid;gap:4px;border:1px solid #e1e8f4;border-radius:10px;padding:6px;background:#fff;max-height:220px;overflow:auto}
.rep-ev-options button{justify-content:flex-start;text-align:left;border:0;background:transparent;font-size:13px;padding:7px 10px;border-radius:6px;font-weight:500;color:#273a5c}
.rep-ev-options button:hover{background:#f1f5ff}
.admin-act{border-color:#3158e8;color:#3158e8;font-weight:650}
.rbtn.danger{color:#c53030}
.rbtn.danger:hover{border-color:#efb3b3;color:#b42222;background:#fff5f5}
</style>