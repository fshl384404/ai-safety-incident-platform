<script setup>
import {ref,computed,watch,nextTick,onMounted,onBeforeUnmount} from 'vue'
import {state,api,results,time,go,msg,requireLogin,debounced,hash,contentHref,session} from './api'
import {promptDialog,confirmDialog} from './ui'
import Pages from './Pages.vue'
import PostCover from './PostCover.vue'
import PageBanner from './PageBanner.vue'
import Avatar from './Avatar.vue'

const props=defineProps(['kind','id','parent'])
const comment=props.kind==='COMMENT'
const page=ref(1),sort=ref('latest'),keyword=ref('')
const keywordKey='community-post-keyword'
if(!comment)keyword.value=sessionStorage.getItem(keywordKey)||''
const keywordQuery=debounced(keyword,280)
watch(keyword,v=>{if(!comment)sessionStorage.setItem(keywordKey,v)})
watch(keywordQuery,()=>{page.value=1})
watch(()=>state.userEpoch,()=>{keyword.value='';sessionStorage.removeItem(keywordKey);sort.value='latest';page.value=1})
watch(sort,()=>{page.value=1})
const mine=computed(()=>sort.value==='mine')
const hashComment=()=>{const m=location.hash.match(/^#comment-(\d+)$/);return m?Number(m[1]):0}
const focusId=ref(comment?hashComment():0),focusLoaded=ref(false),highlightId=ref(0)
let focusFlashTimer=0
const {data,error,pending,load}=results(()=>{
 if(props.id && props.id!=='new') return 'feed/'+props.id
 if(comment){
  // focus 只在锚点首次定位时发送。后端据此重算页码，持续携带会覆盖后续的 page 参数。
  const params=new URLSearchParams({kind:'COMMENT',parent:props.parent||0,page:String(focusId.value&&!focusLoaded.value?1:page.value),size:'15'})
  if(focusId.value&&!focusLoaded.value)params.set('focus',String(focusId.value))
  return 'feed?'+params
 }
 return 'feed?'+new URLSearchParams({kind:'POST',page:page.value,sort:sort.value==='hot'?'hot':'',keyword:keywordQuery.value.trim(),size:15,...(mine.value?{mine:'true'}:{})})
})
watch(data,async val=>{
 if(!comment||!focusId.value||focusLoaded.value)return
  if((val.items||[]).some(c=>c.id===focusId.value)){
   // 响应里的 page 可能与请求不同。先回填分页状态，再等 nextTick 后查找目标 DOM 节点。
   const targetPage=Number(val.page)||1
   focusLoaded.value=true
   if(page.value!==targetPage)page.value=targetPage
   await nextTick()
   scrollToComment(focusId.value)
 }
},{immediate:true})
watch(hash,()=>{
 if(!comment)return
 const cid=hashComment()
 if(!cid)return
 focusId.value=cid;focusLoaded.value=false;page.value=1
})
function scrollToComment(id){
 const el=document.getElementById('comment-'+id)
 if(!el)return
 const top=Math.max(0,el.getBoundingClientRect().top+window.scrollY-115)
 window.scrollTo({top,behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'})
 highlightId.value=id
 clearTimeout(focusFlashTimer)
 focusFlashTimer=setTimeout(()=>{if(highlightId.value===id)highlightId.value=0},3600)
}
function turnComments(n){focusId.value=0;focusLoaded.value=true;page.value=n}
function commentHrefOf(c){return contentHref('COMMENT',c.id,c.postId,props.parent>0?props.parent:c.eventId)}
const hotPost=ref(null)
const totalPosts=computed(()=>Number(data.value.total)||0)
const browsing=computed(()=>!keywordQuery.value.trim() && sort.value==='latest' && page.value===1)
const showHot=computed(()=>!comment && !props.id && browsing.value && !!hotPost.value)
const tiles=computed(()=>{
 const items=data.value.items||[]
 return showHot.value?items.filter(p=>p.id!==hotPost.value.id):items
})
function turn(n){page.value=n;window.scrollTo({top:0,behavior:'smooth'})}
function setSort(value){
 if(value==='mine' && !state.user){requireLogin('登录后查看我参与的讨论',()=>{sort.value='mine'});return}
 sort.value=value
}

// ---------- 瀑布流布局：渲染后测量块高，写入 grid-row span ----------
const grid=ref(null)
let raf=0
function layout(){
 const el=grid.value;if(!el)return
 const cs=getComputedStyle(el)
 const row=parseFloat(cs.gridAutoRows)||8,gap=parseFloat(cs.rowGap)||16
 const tiles=Array.from(el.querySelectorAll('.tile'))
 // 两遍批处理：先统一重置并读取高度，再统一写入，避免读写交错触发强制同步重排。
 tiles.forEach(t=>{t.style.gridRowEnd='auto'})
 const heights=tiles.map(t=>t.getBoundingClientRect().height)
 tiles.forEach((t,i)=>{t.style.gridRowEnd='span '+Math.max(1,Math.ceil((heights[i]+gap)/(row+gap)))})
}
function scheduleLayout(){cancelAnimationFrame(raf);raf=requestAnimationFrame(layout)}
watch(data,()=>nextTick(scheduleLayout))
watch([showHot,hotPost],()=>nextTick(scheduleLayout))

// ---------- 表单与互动 ----------
const form=ref({}),editing=ref(null),saving=ref(false)
const eventSearch=ref(''),eventOptions=ref([]),selectedEvent=ref(null),problem=ref('')
let searchTimer,sequence=0
watch(eventSearch,value=>{
 const current=++sequence,keyword=value.trim()
 clearTimeout(searchTimer)
 eventOptions.value=[];problem.value=''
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
onBeforeUnmount(()=>{sequence++;clearTimeout(searchTimer)})
function chooseEvent(event){selectedEvent.value=event;eventSearch.value='';eventOptions.value=[]}
function startEdit(item){
 editing.value={...item}
 chooseEvent(item.event||null)
 nextTick(()=>document.querySelector('.edit-form')?.scrollIntoView({behavior:'smooth',block:'center'}))
}
async function send(){
 if(saving.value)return
 if(!requireLogin(comment?'登录后即可发表评论':editing.value?'登录后即可编辑':'登录后即可发布帖子',send))return
 saving.value=true
 try{
  const d=editing.value||form.value
  const payload={title:d.title,body:d.body}
  // PATCH 通过 has("eventId") 区分字段缺失和显式 null。前者跳过更新，后者将外键置空。
  if(!comment && (!d.id||selectedEvent.value?.id!==d.event?.id))payload.eventId=selectedEvent.value?.id??null
  const r=d.id?await api('contributions/'+d.id,payload,'PATCH'):await api('contributions',{...payload,kind:props.kind,parent:props.parent})
  form.value={};editing.value=null
  if(comment||d.id){page.value=1;await load()}else go('posts/'+r.id)
  msg(d.id?'修改已保存':comment?'评论已发表':'已发布')
 }catch(e){msg(e.message)}finally{saving.value=false}
}
async function remove(c){
 if(!await confirmDialog({title:'删除内容',message:'确定删除这条内容吗？删除后其他用户将不再看到它。',confirmText:'确认删除',danger:true}))return
 try{await api('contributions/'+c.id,{delete:true},'PATCH');if(comment)await load();else go('posts');msg('已删除')}catch(e){msg(e.message)}
}
async function flag(c){
 if(!requireLogin('登录后即可举报',()=>flag(c)))return
 const reason=await promptDialog({title:'举报',label:'理由',multiline:true,maxLength:500})
 if(!reason)return
 try{await api('contributions/'+c.id+'/flag',{reason});msg('已提交举报')}catch(e){msg(e.message)}
}
async function adminHide(c){
 try{await api('admin/manage/content/'+c.id,{visibility:'HIDDEN'});msg('已隐藏');session().catch(()=>{});if(comment)await load();else go('posts')}catch(e){msg(e.message)}
}
async function adminRemove(c){
 if(!await confirmDialog({title:'确认删除',message:'删除后不可恢复。',confirmText:'删除',danger:true}))return
 try{await api('admin/manage/content/'+c.id,{visibility:'DELETED'});msg('已删除');session().catch(()=>{});if(comment)await load();else go('posts')}catch(e){msg(e.message)}
}
const initialAnim=ref(true)
let ro=null
watch(grid,(el,old)=>{if(old)ro?.unobserve(old);if(el)ro?.observe(el)},{flush:'post'})
onMounted(()=>{
 if(comment){initialAnim.value=false;return}
 setTimeout(()=>{initialAnim.value=false},1300)
 api('feed?kind=POST&sort=hot&today=true&size=1').then(r=>{hotPost.value=r.items?.[0]||null}).catch(()=>{})
 if(typeof ResizeObserver!=='undefined'){ro=new ResizeObserver(scheduleLayout);if(grid.value)ro.observe(grid.value)}
 if(document.fonts?.ready)document.fonts.ready.then(scheduleLayout)
 window.addEventListener('resize',scheduleLayout)
})
onBeforeUnmount(()=>{window.removeEventListener('resize',scheduleLayout);cancelAnimationFrame(raf);ro?.disconnect()})
</script>

<template>
<!-- 评论区 -->
<section v-if="comment" class="entry comments">
 <h2>评论 <small>{{data.total}} 条</small></h2>
 <form @submit.prevent="send">
  <label v-if="editing">编辑评论<textarea v-model="editing.body" required maxlength="3000" rows="3"></textarea></label>
  <label v-else>发表评论<textarea v-model="form.body" required maxlength="3000" rows="3" placeholder="写下你的看法，引用来源时请附上链接"></textarea></label>
  <div class="row"><button class="primary" :disabled="saving">{{editing?'保存修改':'发表评论'}}</button><button v-if="editing" type="button" @click="editing=null">取消</button></div>
 </form>
 <Pages v-bind="{data,error,pending}" @page="turnComments" @retry="load">
  <template #empty>暂无评论</template>
  <article class="entry feed-item comment-item" :id="'comment-'+c.id" :class="{flash:highlightId===c.id}" v-for="c in data.items" :key="c.id">
   <div class="row author"><Avatar :nickname="c.nickname" :avatar="c.avatar" :id="c.author"/><b>{{c.nickname}}</b><small>{{time(c.createdAt)}}</small><a class="c-anchor" :href="commentHrefOf(c)" title="评论链接">#</a></div>
   <p class="prose">{{c.body}}</p>
   <div class="row actions"><template v-if="state.user?.id===c.author"><button @click="editing={...c}">编辑</button><button @click="remove(c)">删除</button></template><button v-if="state.user?.role!=='ADMIN'" @click="flag(c)">举报</button></div>
   <div v-if="state.user?.role==='ADMIN'" class="row actions admin-actions"><button type="button" @click="adminHide(c)">隐藏</button><button type="button" class="ad-del" @click="adminRemove(c)">删除</button></div>
  </article>
 </Pages>
</section>

<!-- 发起讨论 -->
<section v-else-if="id==='new'" class="narrow post-form">
 <a class="back" href="/posts">← 返回社区</a>
 <h1>发起讨论</h1>
  <form @submit.prevent="send">
  <label>标题<input v-model="form.title" required maxlength="250" placeholder="一句话说清你想讨论的问题"></label>
  <div class="event-picker"><label>关联事件<input v-model="eventSearch" type="search" placeholder="输入事件标题或关键词"></label><small role="status" v-if="problem">{{problem}}</small><div v-if="selectedEvent" class="selected-event"><span>{{selectedEvent.title}}</span><button type="button" class="link" @click="selectedEvent=null">移除</button></div><div v-if="eventOptions.length" class="choices event-options"><button type="button" v-for="e in eventOptions" :key="e.id" @click="chooseEvent(e)">{{e.title}}</button></div></div>
  <label>正文<textarea v-model="form.body" required maxlength="10000" rows="8" placeholder="描述背景、你的观察和想讨论的问题"></textarea></label>
  <div class="row"><button class="primary" :disabled="saving">{{saving?'发布中…':'发布帖子'}}</button></div>
 </form>
</section>

<!-- 帖子详情 -->
<section v-else-if="id" class="narrow post-detail">
 <a class="back" href="/posts">← 返回社区</a>
 <p v-if="error" class="empty">{{error}}</p>
 <div v-else-if="!data.id" class="empty">加载中…</div>
 <article v-else class="entry story-item">
  <div class="story-cover"><PostCover :id="data.id"/></div>
  <h1 class="story-title">{{data.title}}</h1>
  <div class="row author story-byline"><Avatar :nickname="data.nickname" :avatar="data.avatar" :id="data.author"/><b>{{data.nickname}}</b><small>{{time(data.createdAt)}}</small><span class="reply-count">{{data.comments}} 条评论</span></div>
  <p class="prose">{{data.body}}</p>
  <a v-if="data.event" class="linked-event" :href="'/events/'+data.event.id"><span>关联事件 · {{data.event.title}}</span><small>查看事件 →</small></a>
  <div class="row actions">
   <template v-if="data.author===state.user?.id"><button @click="startEdit(data)">编辑</button><button @click="remove(data)">删除</button></template>
   <button v-if="state.user?.role!=='ADMIN'" @click="flag(data)">举报</button>
  </div>
  <div v-if="state.user?.role==='ADMIN'" class="row actions admin-actions"><button type="button" @click="adminHide(data)">隐藏</button><button type="button" class="ad-del" @click="adminRemove(data)">删除</button></div>
  <form v-if="editing" class="edit-form" @submit.prevent="send">
   <label>标题<input v-model="editing.title" required maxlength="250"></label>
   <div class="event-picker"><label>关联事件<input v-model="eventSearch" type="search" placeholder="输入事件标题或关键词"></label><small role="status" v-if="problem">{{problem}}</small><div v-if="selectedEvent" class="selected-event"><span>{{selectedEvent.title}}</span><button type="button" class="link" @click="selectedEvent=null">移除</button></div><div v-if="eventOptions.length" class="choices event-options"><button type="button" v-for="e in eventOptions" :key="e.id" @click="chooseEvent(e)">{{e.title}}</button></div></div>
   <label>正文<textarea v-model="editing.body" required maxlength="10000" rows="6"></textarea></label>
   <div class="row"><button class="primary" :disabled="saving">{{saving?'保存中…':'保存修改'}}</button><button type="button" @click="editing=null">取消</button></div>
  </form>
  <Community kind="COMMENT" :parent="-data.id"/>
 </article>
</section>

<!-- 社区列表：3 列瀑布流 -->
<section v-else class="community-page">
 <PageBanner title="社区" kind="posts"><template #count>{{totalPosts}} 个话题</template><a class="button primary" href="/posts/new">＋ 发起讨论</a></PageBanner>
 <div class="ctools">
  <input class="csearch" type="search" v-model.trim="keyword" aria-label="搜索帖子" placeholder="搜索帖子标题、正文或关联事件">
 </div>
 <div class="csub">
  <div class="seg" role="tablist" aria-label="帖子排序">
   <button type="button" :class="{on:sort==='latest'}" @click="setSort('latest')">最新发布</button>
   <button type="button" :class="{on:sort==='hot'}" @click="setSort('hot')">评论最多</button>
   <button type="button" :class="{on:sort==='mine'}" @click="setSort('mine')">我参与的</button>
  </div>
 </div>
 <Pages v-bind="{data,error,pending}" @page="turn" @retry="load">
  <template #empty>{{keyword?'没有找到包含“'+keyword+'”的帖子。':'还没有帖子，来发起第一个话题吧。'}}</template>
  <section class="masonry" :class="{animate:initialAnim}" ref="grid" aria-label="帖子瀑布流">
   <a v-if="showHot" class="tile hot" :href="'/posts/'+hotPost.id">
    <span class="spot-flag"><i></i>今日热议</span>
    <h2>{{hotPost.title}}</h2>
    <p class="excerpt">{{hotPost.body}}</p>
    <div class="spot-meta"><span class="spot-author">{{hotPost.nickname}}</span><span class="dot"></span><span>{{hotPost.comments}} 条评论</span><span class="spot-go">加入讨论 →</span></div>
   </a>
   <article class="tile" v-for="(p,i) in tiles" :key="p.id" :style="{'--i':i}">
    <a class="cover" :href="'/posts/'+p.id" tabindex="-1" aria-hidden="true"><PostCover :id="p.id"/></a>
    <div class="t-body">
     <h3><a :href="'/posts/'+p.id">{{p.title}}</a></h3>
     <p class="excerpt">{{p.body}}</p>
     <a v-if="p.eventId" class="ev-chip" :href="'/events/'+p.eventId">关联事件 ↗</a>
     <div class="t-meta"><Avatar :nickname="p.nickname" :avatar="p.avatar" :id="p.author" size="sm"/><span class="uname">{{p.nickname}}</span><span class="replies"><b>{{p.comments}}</b> 回复</span></div>
    </div>
   </article>
  </section>
 </Pages>
</section>
</template>

<style scoped>
.back{display:inline-flex;align-items:center;gap:7px;padding:8px 16px;border:1px solid #cfddfa;border-radius:999px;background:#eef3ff;color:#2445c4;font-size:13.5px;font-weight:650;margin-bottom:18px;box-shadow:0 2px 8px #3158e814;transition:background .2s,transform .2s}
.back:hover{background:#dfe9ff;color:#1d3aa8;transform:translateX(-2px)}
.post-form h1,.community-page h1{font-size:32px;font-weight:700;letter-spacing:-.035em;line-height:1.1;margin:8px 0 6px}
.post-form .hint{font-size:13.5px;color:#5b6c86;margin:0}
.post-form form,.post-detail .edit-form{margin-top:18px}
.post-detail .story-cover{height:230px;border-radius:14px;overflow:hidden;margin-bottom:20px;border:1px solid #e1e8f2}
.post-detail .story-title{font-size:28px;line-height:1.32;letter-spacing:-.02em;font-weight:700;margin:0 0 14px}
.post-detail .story-byline{padding-bottom:18px;border-bottom:1px solid #edf1f7}
.post-detail .story-byline b{color:#172540}
.post-detail .reply-count{margin-left:auto;font-size:12.5px;color:#5b6c86;font-weight:600}
.post-detail .linked-event{display:flex;align-items:center;gap:10px;padding:12px 15px;border:1px solid #dce7fb;border-radius:10px;background:#f5f8ff;color:#2445c4;font-size:13.5px;font-weight:600}
.post-detail .linked-event span{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.post-detail .linked-event small{margin-left:auto;font-size:12px;color:#7b8aa3;font-weight:500;white-space:nowrap}
.post-detail .linked-event:hover{background:#eaf0ff}
.post-detail .edit-form{padding:18px 20px;border:1px solid #dfe5ef;border-radius:14px;background:#f7faff}
.post-detail .actions{margin-top:16px}

/* 社区列表 */
.community-page{padding-top:6px}
.ctools{display:flex;align-items:center;justify-content:flex-end;gap:20px;padding-bottom:12px}
.csearch{width:360px}
.csub{display:flex;align-items:center;justify-content:space-between;gap:16px;padding-bottom:16px}
.seg{display:inline-flex;gap:2px;padding:3px;border-radius:10px;background:#eef2f8}
.seg button{padding:6px 13px;border:0;border-radius:7px;background:transparent;font-size:13px;color:#5b6c86;font-weight:500}
.seg button:hover{color:#172540;background:transparent}
.seg button.on{background:#fff;color:#172540;font-weight:650;box-shadow:0 1px 3px #1725401a}

/* 3 列瀑布流：卡片更大 */
.masonry{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));grid-auto-rows:8px;column-gap:18px;row-gap:18px;grid-auto-flow:dense;align-items:start}
.tile{display:flex;flex-direction:column;border:1px solid #e1e8f2;border-radius:14px;background:#fff;overflow:hidden;min-width:0;transition:border-color .25s,box-shadow .25s,transform .25s}
.tile:hover{border-color:#c3d2f8;box-shadow:0 14px 32px #3158e816;transform:translateY(-2px)}
.cover{position:relative;display:block;height:208px;flex:none;overflow:hidden;padding:0;border-bottom:0;background:none}
.tile:hover .cover :deep(.post-cover){transform:scale(1.06) rotate(-1deg)}
.t-body{display:flex;flex-direction:column;flex:1;padding:15px 18px 14px;min-width:0}
.tile h3{font-size:17px;line-height:1.45;letter-spacing:-.012em;font-weight:650;margin:0 0 6px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.tile h3 a:hover{color:#3158e8}
.tile .excerpt{font-size:13.5px;line-height:1.72;color:#5b6c86;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.ev-chip{align-self:flex-start;display:inline-flex;align-items:center;gap:5px;margin-top:9px;padding:3px 9px;border-radius:6px;background:#eef3ff;color:#3158e8;font-size:12px;font-weight:600;white-space:nowrap}
.ev-chip:hover{background:#e0e9ff}
.t-meta{display:flex;align-items:center;gap:7px;margin-top:auto;padding-top:11px;font-size:12.5px;color:#7b8aa3}
.avatar.sm{width:22px;height:22px;font-size:10px;display:inline-flex;align-items:center;justify-content:center}
.uname{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.t-meta .replies{margin-left:auto;color:#5b6c86;font-weight:600;white-space:nowrap}
.t-meta .replies b{color:#172540;font-variant-numeric:tabular-nums}
.hot{grid-column:span 2;position:relative;border:0;border-radius:16px;padding:26px 30px 22px;color:#fff;background:linear-gradient(118deg,#2445c4 0%,#3158e8 46%,#4f7bff 100%);box-shadow:0 18px 44px #3158e82b}
.hot:before{content:"";position:absolute;right:-70px;top:-100px;width:360px;height:360px;border-radius:50%;background:radial-gradient(circle at 35% 35%,#ffffff42,transparent 62%);animation:drift 9s ease-in-out infinite alternate}
.hot:after{content:"";position:absolute;right:48px;bottom:-84px;width:220px;height:220px;border-radius:50%;border:28px solid #ffffff14}
.hot>*{position:relative}
.spot-flag{display:inline-flex;align-items:center;gap:8px;align-self:flex-start;padding:4px 11px;border-radius:20px;background:#ffffff24;font-size:11.5px;font-weight:650;letter-spacing:.08em}
.spot-flag i{width:6px;height:6px;border-radius:50%;background:#ffd66b;animation:pulse 2.2s ease-in-out infinite}
.hot h2{font-size:24px;line-height:1.36;letter-spacing:-.02em;font-weight:700;margin:14px 0 10px;max-width:640px}
.hot .excerpt{font-size:14px;line-height:1.8;color:#dbe5ff;max-width:620px;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.hot .spot-meta{display:flex;align-items:center;gap:12px;margin-top:auto;padding-top:20px;font-size:13px;color:#dbe5ff}
.hot .spot-meta .dot{width:3px;height:3px;border-radius:50%;background:#ffffff8c}
.hot .spot-go{margin-left:auto;display:inline-flex;align-items:center;gap:7px;padding:9px 15px;border-radius:8px;background:#fff;color:#2445c4;font-size:13px;font-weight:650;white-space:nowrap}
@keyframes drift{from{transform:translate(0,0)}to{transform:translate(-24px,18px)}}
@keyframes pulse{0%,100%{opacity:1;box-shadow:0 0 0 0 #ffd66b66}50%{opacity:.7;box-shadow:0 0 0 5px #ffd66b00}}
@media(prefers-reduced-motion:no-preference){
 .ctools,.csub{animation:rise .42s var(--ease) backwards}
 .masonry.animate .tile{animation:tileIn .46s var(--ease) backwards;animation-delay:calc(var(--i,0)*38ms)}
 @keyframes tileIn{from{opacity:0;transform:translateY(14px) scale(.985)}}
 @keyframes rise{from{opacity:0;transform:translateY(10px)}}
}
@media(prefers-reduced-motion:reduce){
 .hot:before,.spot-flag i{animation:none}
}
.admin-actions{margin-top:8px;gap:12px}
.admin-actions button{font-size:12.5px;color:#52658a}
.admin-actions button:hover{color:#3158e8}
.admin-actions .ad-del,.admin-actions .ad-del:hover{color:#c53030}
.comment-item{scroll-margin-top:120px;border-radius:12px;transition:background .25s,box-shadow .25s}
.comment-item.flash{background:#eef4ff;box-shadow:0 0 0 6px #eef4ff}
.c-anchor{font-size:12px;color:#b6c2d6;text-decoration:none;padding:0 3px}
.c-anchor:hover{color:#3158e8}
</style>
