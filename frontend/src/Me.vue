<script setup>
import {ref,computed,watch,onMounted} from 'vue'
import {state,api,results,time,go,msg,session,logout as logoutSession,facets,follow,requireLogin,kinds} from './api'
import Pages from './Pages.vue'
import Avatar from './Avatar.vue'
import {AVATARS} from './avatars'
import {promptDialog,confirmDialog} from './ui'

const props=defineProps(['path'])
const sub=computed(()=>props.path.split('/')[1]||'')
const libSeg=computed(()=>props.path.split('/')[2]||'')
const tabs=[{key:'',label:'工作台'},{key:'notices',label:'通知'},{key:'reports',label:'我的报告'},{key:'posts',label:'帖子与评论'},{key:'subscriptions',label:'订阅'},{key:'library',label:'收藏与浏览'},{key:'settings',label:'账号设置'}]
function login(){requireLogin('登录后查看个人中心')}

// ---------- 工作台总览 ----------
const overview=ref(null),overviewError=ref('')
async function loadOverview(){
 if(!state.user)return
 overviewError.value=''
 try{overview.value=await api('me/overview')}catch(e){overviewError.value=e.message}
}
watch([sub,()=>state.user?.id],()=>{if(sub.value==='')loadOverview()},{immediate:true})

// ---------- 通知 ----------
const noticePage=ref(1)
const {data:noticeData,error:noticeError,pending:noticePending,load:loadNotices}=results(()=>sub.value==='notices'?'notices?page='+noticePage.value:'')
async function readNotice(n){
 try{
  await api('notices/'+n.id,n.source==='MSG'?{type:'MSG'}:{})
  await session()
  const link=n.link||(n.eventId?'/events/'+n.eventId:null)
  if(link)go(link)
  else await Promise.all([loadOverview(),loadNotices()])
 }catch(e){msg(e.message)}
}
async function readAll(){
 if(!state.user?.unread)return
 try{await api('notices/0',{});await session();await loadNotices();msg('已全部标为已读')}catch(e){msg(e.message)}
}

// ---------- 我的报告 ----------
const reportPage=ref(1),reportFilter=ref('')
watch(reportFilter,()=>reportPage.value=1)
const {data:myReportData,error:myReportError,pending:myReportPending,load:loadMyReports}=results(()=>sub.value==='reports'?'me/reports?'+new URLSearchParams({page:reportPage.value,state:reportFilter.value}):'')

// ---------- 我的帖子与评论 ----------
const contentTab=ref('posts'),contentPage=ref(1)
watch(contentTab,()=>contentPage.value=1)
const {data:contentData,error:contentError,pending:contentPending,load:loadContent}=results(()=>sub.value==='posts'?'me/'+(contentTab.value==='posts'?'posts':'comments')+'?page='+contentPage.value:'')

// ---------- 订阅标签 ----------
const tagSearch=ref(''),tagCategory=ref(''),subscribedOnly=ref(false)
const shownTags=computed(()=>state.facets.items.filter(t=>
 (!tagCategory.value||t.kind===tagCategory.value)&&
 (!subscribedOnly.value||state.user?.tags.includes(t.id))&&
 t.name.toLowerCase().includes(tagSearch.value.trim().toLowerCase())
))
onMounted(()=>{if(!state.facets.items.length)facets().catch(()=>{})})

// ---------- 收藏与浏览 ----------
const libTab=ref(libSeg.value==='history'?'history':'favorites'),libPage=ref(1)
watch(libSeg,v=>{libTab.value=v==='history'?'history':'favorites';libPage.value=1})
watch(libTab,()=>{libPage.value=1})
const {data:libData,error:libError,pending:libPending,load:loadLib}=results(()=>sub.value==='library'?(libTab.value==='favorites'?'me/favorites?page='+libPage.value:'me/history?page='+libPage.value):'')
async function unfavorite(item){
 try{await api('me/favorites/'+item.id,{saved:false},'PUT');await loadLib();msg('已取消收藏')}catch(e){msg(e.message)}
}
async function clearHistory(){
 if(!await confirmDialog({title:'清空浏览记录',message:'确定清空全部最近浏览记录吗？这只会清除你的浏览历史，不影响已收藏的事件。',confirmText:'清空记录',danger:true}))return
 try{await api('me/history/clear',{});await loadLib();msg('浏览记录已清空')}catch(e){msg(e.message)}
}

// ---------- 账号设置 ----------
const nickname=ref(state.user?.nickname||''),avatar=ref(state.user?.avatar||''),password=ref({})
watch(()=>state.user?.nickname,v=>nickname.value=v||'')
watch(()=>state.user?.avatar,v=>avatar.value=v||'')
const profileBusy=ref(false),passwordBusy=ref(false)
async function saveProfile(){
 if(profileBusy.value)return
 profileBusy.value=true
 try{await api('me',{nickname:nickname.value,avatar:avatar.value||null},'PATCH');await session();msg('个人资料已保存')}catch(e){msg(e.message)}finally{profileBusy.value=false}
}
async function savePassword(){
 if(passwordBusy.value)return
 passwordBusy.value=true
 try{await api('me',{old:password.value.old,password:password.value.password},'PATCH');password.value={};await session();go('home');state.auth=true;msg('密码已更新，请重新登录')}catch(e){msg(e.message)}finally{passwordBusy.value=false}
}
async function deactivate(){
 const typed=await promptDialog({title:'注销账户',message:'注销后不可恢复。',label:'用户名',rawCompare:true,maxLength:60})
 if(typed===null)return
 try{await api('me',{},'DELETE');await session();go('home');msg('账户已注销')}catch(e){msg(e.message)}
}
async function logout(){
 try{await logoutSession();go('home');msg('已退出登录')}catch(e){msg(e.message)}
}
</script>

<template>
<section v-if="!state.user" class="empty me-empty">
 <h2>个人中心</h2>
 <p>登录后可以查看工作台、通知、我的报告、订阅、收藏与浏览记录。</p>
 <button class="primary" @click="login">登录 / 注册</button>
</section>

<div v-else class="me">
 <div class="bench-head">
  <div class="who">
   <Avatar :nickname="state.user.nickname" :avatar="state.user.avatar" :id="state.user.id" size="xl"/>
   <div>
    <span class="eyebrow">Personal Center · 个人中心</span>
    <h1>{{state.user.nickname}}</h1>
    <p><b>{{state.user.email}}</b><template v-if="state.user.nickname!==state.user.username"> · 用户名 {{state.user.username}}</template></p>
   </div>
  </div>
 </div>
 <nav class="bench-tabs" aria-label="个人中心导航">
  <a v-for="t in tabs" :key="t.key" :href="'/me'+(t.key?'/'+t.key:'')" :class="{on:sub===t.key}">
   {{t.label}}<span v-if="t.key==='notices'&&state.user.unread" class="count">{{state.user.unread}}</span>
  </a>
 </nav>

 <!-- 工作台：只做总览 -->
 <section v-if="sub===''" class="wb">
  <p v-if="overviewError" class="empty">{{overviewError}} <button @click="loadOverview">重试</button></p>
  <div v-else class="wb-grid">
   <section class="mod notices" :class="{'has-unread':(overview?.unread??0)>0}" aria-label="未读通知">
    <div class="mod-head"><h3>未读通知</h3><a class="more" href="/me/notices">查看通知 →</a></div>
    <div class="mod-num"><b>{{overview?.unread??0}}</b><span>条未读</span></div>
    <p class="mod-latest" v-if="overview?.latestNotice"><b>{{time(overview.latestNotice.createdAt)}}</b> · <button type="button" class="link latest-link" @click="readNotice(overview.latestNotice)">{{overview.latestNotice.title}}</button></p>
    <p class="mod-latest" v-else>暂时没有未读通知</p>
    <div class="mod-foot" v-if="overview?.latestNotice"><span>{{overview.latestNotice.source==='MSG'?'通知类型':'命中标签'}}</span><span class="chip">{{overview.latestNotice.matched}}</span></div>
   </section>

   <section class="mod reports" aria-label="我的报告">
    <div class="mod-head"><h3>我的报告</h3><a class="more" href="/me/reports">查看全部 →</a></div>
    <div class="mod-num"><b>{{overview?.reportPending??0}}</b><span>条待审核 · 共 {{overview?.reportTotal??0}} 条</span></div>
    <p class="mod-latest" v-if="overview?.latestReport"><b>最新：</b>{{overview.latestReport.title}}</p>
    <p class="mod-latest" v-else>还没有提交过报告</p>
    <div class="mod-foot"><a href="/reports/new">＋ 提交报告</a><template v-if="overview?.latestReport"><span class="dot"></span><span>最近提交 {{time(overview.latestReport.createdAt).slice(5,10)}}</span></template></div>
   </section>

   <section class="mod activity" aria-label="我的帖子与评论">
    <div class="mod-head"><h3>我的帖子与评论</h3><a class="more" href="/me/posts">查看全部 →</a></div>
    <div class="mod-num"><b>{{overview?.activityTotal??0}}</b><span>条动态</span></div>
    <p class="mod-latest" v-if="overview?.latestActivity"><b>最新：</b>{{overview.latestActivity.title||overview.latestActivity.excerpt}}</p>
    <p class="mod-latest" v-else>还没有发帖或评论</p>
    <div class="mod-foot"><a href="/posts/new">＋ 发起讨论</a><span class="dot"></span><span>{{overview?.postTotal??0}} 篇帖子 · {{overview?.commentTotal??0}} 条评论</span></div>
   </section>

   <section class="mod subs" aria-label="订阅标签">
    <div class="mod-head"><h3>订阅标签</h3><a class="more" href="/me/subscriptions">管理订阅 →</a></div>
    <div class="mod-num"><b>{{overview?.tagCount??0}}</b><span>个标签</span></div>
    <div class="tags" v-if="overview?.tags?.length"><span class="tag" v-for="t in overview.tags" :key="t.id">{{t.name}}</span></div>
    <p class="mod-latest" v-else>还没有订阅标签</p>
    <div class="mod-foot"><span>新通报命中任一标签即生成站内通知</span></div>
   </section>

   <section class="mod saved" aria-label="收藏的事件">
    <div class="mod-head"><h3>收藏的事件</h3><a class="more" href="/me/library">查看全部 →</a></div>
    <div class="mod-num"><b>{{overview?.favoriteCount??0}}</b><span>条收藏</span></div>
    <p class="mod-latest" v-if="overview?.latestFavorite"><b>最近收藏：</b>{{overview.latestFavorite.title}}</p>
    <p class="mod-latest" v-else>还没有收藏事件</p>
    <div class="mod-foot"><span v-if="overview?.latestFavorite">最近收藏于 {{time(overview.latestFavorite.savedAt).slice(5,10)}}</span><span v-else>在事件详情页可以收藏</span></div>
   </section>

   <section class="mod recent" aria-label="最近浏览记录">
    <div class="mod-head"><h3>最近浏览记录</h3><a class="more" href="/me/library/history">查看全部 →</a></div>
    <div class="mod-num"><b>{{overview?.historyCount??0}}</b><span>条记录</span></div>
    <p class="mod-latest" v-if="overview?.latestHistory"><b>{{time(overview.latestHistory.viewedAt)}}：</b>{{overview.latestHistory.title}}</p>
    <p class="mod-latest" v-else>还没有浏览记录</p>
    <div class="mod-foot"><span>仅自己可见</span></div>
   </section>
  </div>
 </section>

 <!-- 通知 -->
 <section v-else-if="sub==='notices'" class="panel-page">
  <div class="page-head"><h2>站内通知 <small>{{state.user.unread}} 条未读</small></h2><button class="ghost" :disabled="!state.user.unread" @click="readAll">全部标为已读</button></div>
  <Pages v-bind="{data:noticeData,error:noticeError,pending:noticePending}" @page="noticePage=$event" @retry="loadNotices">
   <template #empty>还没有通知。<a href="/me/subscriptions">订阅标签</a></template>
   <article class="row-card notice-row" :class="{unseen:!n.seen}" v-for="n in noticeData.items" :key="(n.source||'EVENT')+'-'+n.id">
    <span class="n-state">{{n.seen?'已读':'● 未读'}}</span>
    <div class="rc-main"><h3><button class="link" @click="readNotice(n)">{{n.title}}</button></h3><p v-if="n.source==='MSG'"><span class="msg-kind" :class="{bcast:n.matched==='管理员广播'}">{{n.matched}}</span></p><p v-else>命中标签 · {{n.matched}}</p><p v-if="n.body" class="msg-body">{{n.body}}</p><small>{{time(n.createdAt)}}</small></div>
    <button v-if="!n.seen" class="ghost sm" @click="readNotice({...n,link:null,eventId:null})">标为已读</button>
   </article>
  </Pages>
 </section>

 <!-- 我的报告 -->
 <section v-else-if="sub==='reports'" class="panel-page">
  <div class="page-head"><h2>我的报告 <small>{{myReportData.total}} 份</small></h2><a class="cnew sm" href="/reports/new">＋ 提交报告</a></div>
  <div class="seg" role="tablist" aria-label="报告状态">
   <button type="button" :class="{on:reportFilter===''}" @click="reportFilter=''">全部</button>
   <button type="button" :class="{on:reportFilter==='待审核'}" @click="reportFilter='待审核'">待审核</button>
   <button type="button" :class="{on:reportFilter==='已处理'}" @click="reportFilter='已处理'">已处理</button>
  </div>
  <Pages v-bind="{data:myReportData,error:myReportError,pending:myReportPending}" @page="reportPage=$event" @retry="loadMyReports">
   <template #empty>还没有提交过报告。<a href="/reports/new">提交第一份报告</a></template>
   <article class="row-card" v-for="r in myReportData.items" :key="r.id">
    <span class="stamp" :class="r.state==='已处理'?'done':'pending'">{{r.state}}</span>
    <div class="rc-main">
     <h3><a :href="'/reports/'+r.id">{{r.title}}</a></h3>
     <p v-if="r.state==='已处理'&&r.answer"><b class="reply-tag">管理员回复 · </b>{{r.answer}}</p>
     <p v-else>{{r.excerpt}}</p>
     <small>{{time(r.createdAt)}}<template v-if="r.events"> · {{r.events}}</template></small>
    </div>
    <a class="go" :href="'/reports/'+r.id">查看 →</a>
   </article>
  </Pages>
 </section>

 <!-- 帖子与评论 -->
 <section v-else-if="sub==='posts'" class="panel-page">
  <div class="page-head"><h2>帖子与评论</h2><a class="cnew sm" href="/posts/new">＋ 发起讨论</a></div>
  <div class="seg" role="tablist" aria-label="内容类型">
   <button type="button" :class="{on:contentTab==='posts'}" @click="contentTab='posts'">我的帖子</button>
   <button type="button" :class="{on:contentTab==='comments'}" @click="contentTab='comments'">我的评论</button>
  </div>
  <Pages v-bind="{data:contentData,error:contentError,pending:contentPending}" @page="contentPage=$event" @retry="loadContent">
   <template #empty>{{contentTab==='posts'?'还没有发过帖子。':'还没有发表过评论。'}}</template>
   <template v-if="contentTab==='posts'">
    <article class="row-card" v-for="p in contentData.items" :key="p.id">
     <div class="rc-main"><h3><a :href="'/posts/'+p.id">{{p.title}}</a></h3><p>{{p.excerpt}}</p><small>{{time(p.createdAt)}} · {{p.comments}} 条评论</small></div>
     <a class="go" :href="'/posts/'+p.id">查看 →</a>
    </article>
   </template>
   <template v-else>
    <article class="row-card" v-for="c in contentData.items" :key="c.id">
     <span class="cat">评论</span>
     <div class="rc-main">
      <h3><a v-if="c.postId" :href="'/posts/'+c.postId">回复了《{{c.postTitle}}》</a><a v-else-if="c.eventId" :href="'/events/'+c.eventId">评论了《{{c.eventTitle}}》</a></h3>
      <p>{{c.excerpt}}</p><small>{{time(c.createdAt)}}</small>
     </div>
    </article>
   </template>
  </Pages>
 </section>

 <!-- 订阅 -->
 <section v-else-if="sub==='subscriptions'" class="panel-page">
  <div class="page-head"><h2>订阅标签 <small>{{state.user.tags.length}} 个已订阅</small></h2></div>
  <div class="sub-tools">
   <input type="search" v-model.trim="tagSearch" placeholder="搜索标签" aria-label="搜索标签">
   <select v-model="tagCategory" aria-label="标签分类"><option value="">全部分类</option><option v-for="k in kinds()" :key="k">{{k}}</option></select>
   <button type="button" class="ghost" :aria-pressed="subscribedOnly" :class="{chosen:subscribedOnly}" @click="subscribedOnly=!subscribedOnly">只看已订阅</button>
  </div>
  <div v-if="!shownTags.length" class="empty">没有匹配的标签 <button class="link" @click="tagCategory='';tagSearch='';subscribedOnly=false">查看全部</button></div>
  <div v-for="kind in kinds()" :key="kind" v-show="shownTags.some(t=>t.kind===kind)" class="tag-group">
   <h3>{{kind}}</h3>
   <div class="row wrap-tags">
    <button v-for="t in shownTags.filter(t=>t.kind===kind)" :key="t.id" class="pill" :class="{blue:state.user.tags.includes(t.id)}" :disabled="!t.active&&!state.user.tags.includes(t.id)" @click="follow(t)">{{t.name}} {{state.user.tags.includes(t.id)?'✓':'＋'}}</button>
   </div>
  </div>
 </section>

 <!-- 收藏与浏览 -->
 <section v-else-if="sub==='library'" class="panel-page">
  <div class="page-head"><h2>收藏与浏览</h2><button v-if="libTab==='history'&&libData.items.length" class="ghost" @click="clearHistory">清空浏览记录</button></div>
  <div class="seg" role="tablist" aria-label="收藏与浏览">
   <a :class="{on:libTab==='favorites'}" href="/me/library">收藏的事件</a>
   <a :class="{on:libTab==='history'}" href="/me/library/history">最近浏览</a>
  </div>
  <Pages v-bind="{data:libData,error:libError,pending:libPending}" @page="libPage=$event" @retry="loadLib">
   <template #empty>{{libTab==='favorites'?'还没有收藏事件，在事件详情页点“收藏”即可。':'还没有浏览记录。'}}</template>
   <template v-if="libTab==='favorites'">
    <article class="row-card" v-for="f in libData.items" :key="f.id">
     <div class="rc-main"><h3><a :href="'/events/'+f.id">{{f.title}}</a></h3><p v-if="f.tags">{{f.tags}}</p><small>收藏于 {{time(f.savedAt)}} · 发生于 {{f.occurredOn||'未注明'}}</small></div>
     <button class="ghost sm" @click="unfavorite(f)">取消收藏</button>
    </article>
   </template>
   <template v-else>
    <article class="row-card" v-for="h in libData.items" :key="h.id">
     <div class="rc-main"><h3><a :href="'/events/'+h.id">{{h.title}}</a></h3><small>浏览于 {{time(h.viewedAt)}} · 发生于 {{h.occurredOn||'未注明'}}</small></div>
     <a class="go" :href="'/events/'+h.id">查看 →</a>
    </article>
   </template>
  </Pages>
 </section>

 <!-- 账号设置 -->
 <section v-else-if="sub==='settings'" class="panel-page settings">
  <div class="page-head"><h2>账号设置</h2><button class="ghost" @click="logout">退出登录</button></div>
  <div class="profile-preview">
   <Avatar :nickname="nickname" :avatar="avatar" :id="state.user.id" size="xl"/>
   <div><h3>{{nickname||'未设置昵称'}}</h3><p>@{{state.user.username}} · {{state.user.email}}</p></div>
  </div>
  <div class="settings-grid">
   <form @submit.prevent="saveProfile">
    <h3>个人资料</h3>
    <label>昵称<input v-model="nickname" required maxlength="60"></label>
    <div class="avatar-field">
     <span>头像</span>
     <div class="avatar-options">
      <button type="button" class="avatar-opt" :class="{on:!avatar}" @click="avatar=''" title="按账号自动分配">
       <Avatar :nickname="nickname" :id="state.user.id" size="pick"/><small>默认</small>
      </button>
      <button type="button" v-for="a in AVATARS" :key="a.key" class="avatar-opt" :class="{on:avatar===a.key}" @click="avatar=a.key" :title="a.label">
       <Avatar :nickname="nickname" :avatar="a.key" size="pick"/><small>{{a.label}}</small>
      </button>
     </div>
    </div>
    <button class="primary" :disabled="profileBusy">{{profileBusy?'保存中…':'保存资料'}}</button>
   </form>
   <form @submit.prevent="savePassword">
    <h3>账号安全</h3>
    <label>当前密码<input v-model="password.old" type="password" required autocomplete="current-password"></label>
    <label>新密码<input v-model="password.password" type="password" required minlength="8" autocomplete="new-password"></label>
    <button class="primary" :disabled="passwordBusy">{{passwordBusy?'提交中…':'修改密码'}}</button>
   </form>
  </div>
  <div class="danger-zone">
   <div><h3>注销账户</h3><p>注销后无法恢复：登录凭据失效，通知、订阅、收藏与浏览记录会被清除；已发布的报告、帖子与评论保留，作者显示为「已注销用户」。管理员账号不可注销。</p></div>
   <button type="button" class="danger-btn" @click="deactivate">注销账户</button>
  </div>
 </section>
</div>
</template>

<style scoped>
.me{padding:26px 0 56px}
.me-empty{max-width:520px;margin:60px auto;padding:34px 30px;border:1px solid var(--line);border-radius:18px;background:linear-gradient(130deg,#f7faff,#fff);text-align:center}
.me-empty h2{font-size:24px;margin:0 0 8px}
.me-empty p{font-size:13.5px;color:#5b6c86;margin:0 0 16px}
.bench-head{display:flex;align-items:center;gap:18px;padding-bottom:14px}
.who{display:flex;align-items:center;gap:14px}
.eyebrow{display:block;font-size:11px;letter-spacing:.18em;text-transform:uppercase;color:#3158e8;font-weight:650}
.who h1{font-size:24px;font-weight:700;letter-spacing:-.03em;line-height:1.15;margin:5px 0 3px}
.who p{font-size:12.5px;color:#7b8aa3}
.who p b{color:#4b5d79;font-weight:600}
.bench-tabs{display:flex;gap:26px;border-bottom:1px solid #dfe5ef;margin-bottom:22px;position:sticky;top:74px;z-index:5;background:#fafbfeee;backdrop-filter:blur(10px);overflow-x:auto}
.bench-tabs a{display:inline-flex;align-items:center;gap:7px;padding:12px 0 11px;margin-bottom:-1px;border-bottom:2px solid transparent;font-size:14px;color:#66758d;font-weight:500;white-space:nowrap}
.bench-tabs a:hover{color:#3158e8}
.bench-tabs a.on{color:#172540;font-weight:650;border-bottom-color:#3158e8}
.bench-tabs .count{display:inline-flex;align-items:center;justify-content:center;min-width:18px;height:18px;padding:0 5px;border-radius:9px;background:#3158e8;color:#fff;font-size:11px;font-weight:700}

/* 工作台六模块 */
.wb-grid{display:grid;grid-template-columns:repeat(12,minmax(0,1fr));gap:18px}
.mod{display:flex;flex-direction:column;min-width:0;padding:20px 22px 18px;border:1px solid #e1e8f2;border-radius:14px;background:#fff;transition:border-color .25s,box-shadow .25s,transform .25s}
.mod:hover{border-color:#c3d2f8;box-shadow:0 12px 28px #3158e812;transform:translateY(-2px)}
.mod-head{display:flex;align-items:center;justify-content:space-between;gap:12px}
.mod-head h3{font-size:14.5px;font-weight:700;color:#172540}
.mod-head .more{font-size:12.5px;font-weight:600;color:#3158e8;white-space:nowrap}
.mod-head .more:hover{text-decoration:underline}
.mod-num{display:flex;align-items:baseline;gap:8px;margin:14px 0 8px}
.mod-num b{font-size:38px;line-height:1;font-weight:700;letter-spacing:-.03em;font-variant-numeric:tabular-nums}
.mod-num span{font-size:13px;color:#7b8aa3}
.mod-latest{font-size:13px;line-height:1.65;color:#5b6c86;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.mod-latest b{color:#334560;font-weight:600}
.mod-foot{display:flex;align-items:center;gap:10px;margin-top:auto;padding-top:14px;font-size:12.5px;color:#8a99b1}
.mod-foot a{color:#3158e8;font-weight:600;white-space:nowrap}
.mod-foot .dot{width:3px;height:3px;border-radius:50%;background:#c3cde0}
.notices{grid-column:span 7;background:#fff;border-color:#e1e8f2;position:relative;overflow:hidden}
.notices .mod-head h3{color:#172540}
.notices .mod-num span{color:#7b8aa3}
.notices .mod-foot{color:#8a99b1}
.chip{display:inline-flex;align-items:center;padding:2px 8px;border-radius:5px;background:#eef3ff;color:#3158e8;font-size:11.5px;font-weight:550}
/* 仅在存在未读通知时切换为深蓝高亮，避免未读为 0 时深色大卡压过其他模块。 */
.notices.has-unread{background:#101c3a;border-color:#101c3a;color:#fff}
.notices.has-unread:before{content:"";position:absolute;right:-80px;top:-120px;width:300px;height:300px;border-radius:50%;background:radial-gradient(circle at 40% 40%,#3b66ff55,transparent 65%);animation:glow 8s ease-in-out infinite alternate}
.notices.has-unread>*{position:relative}
.notices.has-unread .mod-head h3{color:#fff}
.notices.has-unread .mod-head .more{color:#b9c8ff}
.notices.has-unread .mod-num b{color:#fff}
.notices.has-unread .mod-num span{color:#9fb0d4}
.notices.has-unread .mod-latest{color:#c3cfea}
.notices.has-unread .mod-latest b{color:#fff}
.notices.has-unread .mod-foot{color:#8ea0c8}
.notices.has-unread .chip{background:#ffffff1c;color:#dbe4ff}
.reports{grid-column:span 5}
.activity{grid-column:span 7}
.subs{grid-column:span 5}
.saved{grid-column:span 6}
.recent{grid-column:span 6}
.tags{display:flex;flex-wrap:wrap;gap:7px;margin-top:2px}
.tag{display:inline-flex;align-items:center;padding:5px 11px;border-radius:18px;background:#f1f5fc;color:#334560;font-size:12.5px;font-weight:550}
@keyframes glow{from{transform:translate(0,0)}to{transform:translate(-18px,14px)}}

/* 子页通用 */
.panel-page{padding-top:2px}
.page-head{display:flex;align-items:center;justify-content:space-between;gap:16px;margin-bottom:14px}
.page-head h2{font-size:22px;letter-spacing:-.02em;margin:0}
.page-head h2 small{font-size:12.5px;color:#8a99b1;font-weight:500;margin-left:6px}
.ghost{display:inline-flex;align-items:center;padding:7px 14px;border:1px solid #d7dfed;border-radius:20px;background:#fff;color:#40536f;font-size:13px;font-weight:550}
.ghost:hover:not(:disabled){border-color:#9eb3fa;color:#3158e8;background:#f7f9ff}
.ghost.sm{padding:5px 11px;font-size:12px;white-space:nowrap}
.ghost.chosen{border-color:#9eb3fa;color:#3158e8;background:#eef3ff}
.cnew{display:inline-flex;align-items:center;gap:6px;padding:9px 16px;border-radius:24px;background:#3158e8;color:#fff;font-size:13px;font-weight:650;white-space:nowrap}
.cnew.sm{padding:7px 14px;font-size:12.5px}
.cnew:hover{background:#2445c4}
.seg{display:inline-flex;gap:2px;padding:3px;border-radius:10px;background:#eef2f8;margin-bottom:14px}
.seg button,.seg a{padding:6px 14px;border:0;border-radius:7px;background:transparent;font-size:13px;color:#5b6c86;font-weight:500}
.seg button:hover,.seg a:hover{color:#172540;background:transparent}
.seg button.on,.seg a.on{background:#fff;color:#172540;font-weight:650;box-shadow:0 1px 3px #1725401a}
.row-card{display:flex;align-items:flex-start;gap:14px;padding:15px 4px;border-top:1px solid #edf1f7}
.row-card:first-of-type{border-top:0}
.rc-main{flex:1;min-width:0}
.rc-main h3{font-size:15px;line-height:1.5;font-weight:650;margin:0 0 3px}
.rc-main h3 a:hover{color:#3158e8}
.rc-main p{font-size:13px;line-height:1.7;color:#5b6c86;margin:0 0 3px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.rc-main p b.reply-tag{color:#3158e8;font-weight:650}
.rc-main small{font-size:12px;color:#93a1b6}
.go{align-self:center;font-size:13px;font-weight:650;color:#3158e8;white-space:nowrap}
.go:hover{color:#2445c4}
.stamp{display:inline-flex;align-items:center;padding:2px 8px;border-radius:4px;font-size:11.5px;font-weight:650;white-space:nowrap;margin-top:2px}
.stamp.pending{color:#a05a09;background:#fff4e2;border:1px solid #f2cf96}
.stamp.done{color:#0e7a52;background:#e9f8f1;border:1px solid #a9dfc7}
.notice-row{align-items:center}
.notice-row.unseen{background:#f7faff;border-radius:10px;box-shadow:inset 3px 0 0 #3158e8;padding-left:12px}
.n-state{font-size:12px;color:#93a1b6;white-space:nowrap;width:54px}
.notice-row.unseen .n-state{color:#3158e8;font-weight:650}
.notice-row .link{padding:0;font-size:15px;font-weight:650;color:#172540;text-align:left}
.notice-row .link:hover{color:#3158e8}
.msg-kind{display:inline-block;padding:2px 8px;border-radius:6px;background:#eef3ff;color:#2445c4;font-size:11.5px;font-weight:650}
.msg-kind.bcast{background:#fff3e6;color:#a15c11}
.msg-body{white-space:pre-line;color:#344564;font-size:13.5px;line-height:1.65;margin:4px 0 6px}
.latest-link{display:inline;padding:0;font-size:inherit;font-weight:400;text-align:left;vertical-align:baseline;color:inherit}
.notices.has-unread .latest-link{color:#fff}
.notices:not(.has-unread) .latest-link{color:#25334b}
.latest-link:hover{text-decoration:underline}

/* 订阅 */
.sub-tools{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-bottom:18px}
.sub-tools input[type=search]{flex:1;max-width:360px}
.sub-tools select{max-width:170px}
.tag-group{display:grid;grid-template-columns:120px 1fr;gap:14px;align-items:start;padding:16px 0;border-top:1px solid #edf1f7}
.tag-group h3{font-size:14px;font-weight:650;margin:6px 0 0;color:#334560}
.wrap-tags{gap:9px}
.wrap-tags .pill{font-size:13px;border-radius:20px;padding:6px 13px;background:#f1f5fc;color:#394d71;border:1px solid transparent}
.wrap-tags .pill:hover{border-color:#9eb3fa;color:#3158e8;background:#f7f9ff}
.wrap-tags .pill.blue{background:#3158e8;color:#fff}
.wrap-tags .pill.blue:hover{background:#2445c4;color:#fff}

/* 账号设置 */
.profile-preview{display:flex;align-items:center;gap:16px;padding:20px 24px;margin-bottom:18px;border:1px solid #e1e8f2;border-radius:14px;background:linear-gradient(120deg,#f3f7ff,#fff)}
.profile-preview h3{font-size:18px;margin:0 0 3px}
.profile-preview p{font-size:12.5px;color:#6b7b95;margin:0}
.settings-grid{display:grid;grid-template-columns:1fr 1fr;gap:18px}
.settings-grid form{display:grid;gap:14px;align-content:start;padding:22px 24px;border:1px solid #e1e8f2;border-radius:14px;background:#fff}
.settings-grid h3{font-size:16px;margin:0 0 2px}
.settings-grid label{font-size:13px;color:#435576}
.settings-grid input:disabled{background:#f6f8fc;color:#8a99b1}
.settings-grid .primary{justify-self:start}
.avatar-field{font-size:13px;color:#435576}
.avatar-options{display:flex;flex-wrap:wrap;gap:10px;margin-top:9px}
.avatar-opt{display:flex;flex-direction:column;align-items:center;gap:5px;width:62px;padding:7px 4px;border:1px solid #e1e8f2;border-radius:10px;background:#fff;cursor:pointer;transition:border-color .2s,box-shadow .2s}
.avatar-opt small{font-size:11px;color:#6b7b95}
.avatar-opt:hover{border-color:#9eb3fa}
.avatar-opt.on{border-color:#3158e8;box-shadow:0 0 0 2px #3158e828}
.avatar-opt.on small{color:#2445c4;font-weight:650}
.danger-zone{display:flex;align-items:center;justify-content:space-between;gap:24px;margin-top:18px;padding:20px 24px;border:1px solid #f3d0d0;border-radius:14px;background:#fff8f8}
.danger-zone h3{font-size:15px;margin:0 0 5px;color:#a12b2b}
.danger-zone p{font-size:12.5px;line-height:1.65;color:#7b5c5c;margin:0;max-width:720px}
.danger-btn{flex:none;padding:8px 16px;border:1px solid #dc8f8f;border-radius:9px;background:#fff;color:#b02a2a;font:inherit;font-size:13px;font-weight:650;cursor:pointer;transition:background .2s}
.danger-btn:hover{background:#fdeaea;border-color:#c95b5b}
@media(max-width:760px){.settings-grid{grid-template-columns:1fr}.danger-zone{flex-direction:column;align-items:flex-start}}

@media(prefers-reduced-motion:no-preference){
 .mod{animation:rise .44s var(--ease) backwards}
 .mod:nth-child(2){animation-delay:40ms}
 .mod:nth-child(3){animation-delay:70ms}
 .mod:nth-child(4){animation-delay:100ms}
 .mod:nth-child(5){animation-delay:130ms}
 .mod:nth-child(6){animation-delay:160ms}
 .row-card{animation:rise .38s var(--ease) backwards}
 @keyframes rise{from{opacity:0;transform:translateY(10px)}}
}
@media(prefers-reduced-motion:reduce){.notices.has-unread:before{animation:none}}
</style>
