<script setup>
import {ref,watch,onMounted} from 'vue'
import {state,api,results,time,go,msg,requireLogin} from './api'
import Pages from './Pages.vue'
import PageBanner from './PageBanner.vue'
import Avatar from './Avatar.vue'
const props=defineProps(['id'])
const page=ref(1),filter=ref(''),keyword=ref('')
const counts=ref({all:0,pending:0,done:0})
const item=ref(null),detailError=ref('')
const form=ref({title:'',body:'',url:''}),saving=ref(false)
const {data,error,pending,load}=results(()=>'feed?'+new URLSearchParams({kind:'REPORT',page:page.value,state:filter.value,keyword:keyword.value.trim(),size:10}))
watch([filter,keyword],()=>{page.value=1})
function turn(n){page.value=n;window.scrollTo({top:0,behavior:'smooth'})}
function host(u){try{return new URL(u).host.replace(/^www\./,'')}catch{return ''}}
async function loadCounts(){
 try{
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
async function flag(){
 if(!requireLogin('登录后即可举报这份报告',flag))return
 const reason=prompt('请填写举报理由')
 if(!reason)return
 try{await api('contributions/'+props.id+'/flag',{reason});msg('已提交举报')}catch(e){msg(e.message)}
}
async function submit(){
 if(saving.value)return
 if(!requireLogin('登录后即可提交报告',submit))return
 saving.value=true
 try{const r=await api('contributions',{kind:'REPORT',...form.value});msg('报告已提交');go('reports/'+r.id)}
 catch(e){msg(e.message)}finally{saving.value=false}
}
</script>

<template>
<!-- 列表：紧凑台账 -->
<section v-if="!id" class="report-page">
 <PageBanner title="报告" kind="reports"><template #count>{{counts.all}} 份</template><a class="button primary" href="#/reports/new">＋ 提交报告</a></PageBanner>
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
     <h2><a :href="'#/reports/'+r.id">{{r.title}}</a></h2>
     <p class="sub" :class="{reply:r.state==='已处理'&&r.answer}"><b v-if="r.state==='已处理'&&r.answer">编辑回复 · </b>{{(r.state==='已处理'&&r.answer)?r.answer:r.body}}</p>
    </div>
    <span class="lsrc"><a v-if="r.url" :href="r.url" target="_blank" rel="noreferrer">{{host(r.url)}} ↗</a><span v-else class="none">—</span></span>
    <span class="lwho"><Avatar :nickname="r.nickname" :avatar="r.avatar" :id="r.author" size="xs"/><span>{{r.nickname}}</span></span>
    <span class="ltime">{{time(r.createdAt)}}</span>
    <span><span class="stamp" :class="r.state==='已处理'?'done':'pending'">{{r.state}}</span></span>
    <a class="go" :href="'#/reports/'+r.id" :aria-label="'查看报告：'+r.title">→</a>
   </div>
  </div>
 </Pages>
</section>

<!-- 提交报告 -->
<section v-else-if="id==='new'" class="narrow report-form">
 <a class="back" href="#/reports">← 返回报告列表</a>
 <h1>提交报告</h1>
 <p class="hint">报告将公开展示，由编辑核实后回复处理说明并关联到正式事件。请勿包含个人隐私。</p>
 <form @submit.prevent="submit">
  <label>标题<input v-model="form.title" required maxlength="250" placeholder="一句话说明这份报告指向什么"></label>
  <label>正文<textarea v-model="form.body" required maxlength="10000" rows="8" placeholder="描述你看到的情况、来源链接，以及需要编辑核实的地方"></textarea></label>
  <label>来源链接（可选）<input type="url" v-model="form.url" placeholder="https://"></label>
  <div class="row"><button class="primary" :disabled="saving">{{saving?'提交中…':'提交报告'}}</button></div>
 </form>
</section>

<!-- 报告详情 -->
<section v-else class="narrow report-detail">
 <a class="back" href="#/reports">← 返回报告列表</a>
 <p v-if="detailError" class="empty">{{detailError}}</p>
 <div v-else-if="!item" class="empty">加载中…</div>
 <article v-else class="letter">
  <div class="band" :class="item.state==='已处理'?'done':'pending'"></div>
  <div class="pad">
   <div class="letter-top"><span class="no">No. {{String(item.id).padStart(3,'0')}}</span><span class="stamp" :class="item.state==='已处理'?'done':'pending'"><i></i>{{item.state}}</span></div>
   <h1>{{item.title}}</h1>
   <div class="who">
    <Avatar :nickname="item.nickname" :avatar="item.avatar" :id="item.author" size="xs"/>
    <b>{{item.nickname}}</b><span>·</span><span>{{time(item.createdAt)}}</span><span>·</span><span>公开报告</span>
   </div>
   <div class="progress">
    <span class="node" :class="{wait:item.state!=='已处理'}"><i>✓</i>读者提交</span><span class="line"></span>
    <span class="node" :class="item.state==='已处理'?'':'wait'"><i>{{item.state==='已处理'?'✓':'·'}}</i>编辑核实</span><span class="line"></span>
    <span class="node" :class="item.state==='已处理'?'':'wait'"><i>{{item.state==='已处理'?'✓':'·'}}</i>{{item.events?.length?'回复并关联事件':'编辑回复'}}</span>
   </div>
   <h2 class="body-label">报告正文</h2>
   <p class="prose body">{{item.body}}</p>
   <a v-if="item.url" class="src" :href="item.url" target="_blank" rel="noreferrer">来源 · {{host(item.url)}} ↗</a>
   <div v-if="item.answer" class="reply">
    <span class="reply-label"><b>✓</b>编辑回复 · {{item.events?.length?'已核实并关联事件':'已核实'}}</span>
    <p>{{item.answer}}</p>
   </div>
   <div v-else class="waiting"><i></i>编辑尚未回复 · 等待核实</div>
   <div v-if="item.events?.length" class="evs"><a v-for="e in item.events" :key="e.id" :href="'#/events/'+e.id"><span>关联事件 · {{e.title}}</span><small>#/events/{{e.id}} →</small></a></div>
   <div class="actions">
    <button type="button" class="rbtn" @click="flag">举报这份报告</button>
    <a v-if="state.user?.role==='ADMIN'" class="rbtn admin" href="#/admin/reports">处理报告 →</a>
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
.stamp.pending{color:#a05a09;background:#fff4e2;border:1px solid #f2cf96}
.stamp.done{color:#0e7a52;background:#e9f8f1;border:1px solid #a9dfc7}
.go{display:inline-flex;align-items:center;justify-content:center;font-size:14px;font-weight:650;color:#3158e8;transition:transform .2s,color .2s}

.back{display:inline-flex;align-items:center;gap:7px;padding:8px 16px;border:1px solid #cfddfa;border-radius:999px;background:#eef3ff;color:#2445c4;font-size:13.5px;font-weight:650;margin-bottom:18px;box-shadow:0 2px 8px #3158e814;transition:background .2s,transform .2s}
.back:hover{background:#dfe9ff;color:#1d3aa8;transform:translateX(-2px)}
.report-form h1{font-size:32px;letter-spacing:-.03em;margin:0 0 8px}
.report-form .hint{font-size:13.5px;color:#5b6c86;margin:0}
.letter{background:#fff;border:1px solid #e1e8f2;border-radius:16px;box-shadow:0 4px 20px #17254008;overflow:hidden}
.band{height:5px;background:linear-gradient(90deg,#098681,#43c39c)}
.band.pending{background:linear-gradient(90deg,#d98a24,#f0bc70)}
.pad{padding:28px 36px 24px}
.letter-top{display:flex;align-items:center;gap:12px;margin-bottom:14px}
.no{font-size:12.5px;font-weight:700;letter-spacing:.06em;color:#93a1b6;font-variant-numeric:tabular-nums}
.stamp{gap:6px}
.stamp i{width:6px;height:6px;border-radius:50%;background:currentColor}
.letter h1{font-size:28px;line-height:1.32;letter-spacing:-.02em;font-weight:700;margin:0 0 16px}
.who{display:flex;align-items:center;gap:9px;flex-wrap:wrap;font-size:13px;color:#60708a;padding-bottom:18px;border-bottom:1px solid #edf1f7}
.who b{color:#172540}
.progress{display:flex;align-items:center;gap:12px;flex-wrap:wrap;padding:14px 0;border-bottom:1px solid #edf1f7;font-size:12.5px;color:#8a99b1}
.progress .node{display:inline-flex;align-items:center;gap:6px;color:#087a53;font-weight:650}
.progress .node i{width:17px;height:17px;border-radius:50%;background:#0e9a68;color:#fff;display:inline-grid;place-items:center;font-size:10px;font-style:normal}
.progress .node.wait{color:#8a99b1}
.progress .node.wait i{background:#eef2f8;color:#93a1b6}
.progress .line{width:24px;height:1px;background:#cfe2d9}
.body-label{font-size:12.5px;letter-spacing:.08em;color:#93a1b6;font-weight:650;margin:22px 0 0}
.letter .body{font-size:15.5px;line-height:1.9;color:#344564;margin:10px 0 0}
.letter .src{display:inline-flex;align-items:center;gap:8px;margin-top:14px;padding:8px 14px;border:1px solid #dfe5ef;border-radius:9px;font-size:13.5px;background:#fafcff;color:#3158e8;font-weight:600}
.letter .src:hover{background:#eef3ff}
.reply{margin-top:26px;padding:22px 24px;border-radius:13px;background:linear-gradient(135deg,#eef8f4,#f6fcfa);border:1px solid #cdeadd}
.reply-label{display:inline-flex;align-items:center;gap:7px;font-size:12.5px;font-weight:700;color:#087a53;margin-bottom:9px}
.reply-label b{width:18px;height:18px;border-radius:50%;background:#0e9a68;color:#fff;display:inline-grid;place-items:center;font-size:11px}
.reply p{margin:0;font-size:14.5px;line-height:1.8;color:#274d41}
.waiting{display:flex;align-items:center;gap:8px;margin-top:18px;padding:10px 14px;border-radius:10px;border:1px dashed #d6deeb;font-size:13px;color:#8a99b1}
.waiting i{width:6px;height:6px;border-radius:50%;background:#e8a33d}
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
</style>
