import { reactive,ref,watch,onUnmounted } from 'vue'
export const state=reactive({user:null,csrf:'',facets:{items:[],years:[],total:0},toast:'',auth:false,authHint:'',afterLogin:null,userEpoch:0})
// 标准路径 SPA 路由：path 仅保存去首斜杠的 pathname（不含查询串），search 单独保存 location.search。
const cleanPath=()=>location.pathname.replace(/^\/+/,'')||'home'
export const path=ref(cleanPath())
export const search=ref(location.search)
export const hash=ref(location.hash)
function syncRoute(){path.value=cleanPath();search.value=location.search;hash.value=location.hash}
/** 内容原文精确地址：评论定位到具体评论锚点，帖子和报告直达详情。 */
export function contentHref(kind,id,postId,eventId){
 if(kind==='POST')return '/posts/'+id
 if(kind==='REPORT')return '/reports/'+id
 if(postId)return '/posts/'+postId+'#comment-'+id
 if(eventId)return '/events/'+eventId+'#comment-'+id
 return '/home'
}
function pushUrl(url,replace=false){
 if(replace)history.replaceState({},'',url.pathname+url.search+url.hash)
 else history.pushState({},'',url.pathname+url.search+url.hash)
 syncRoute()
}
// 路由滚动记忆：新页面进栈滚到顶部，浏览器前进/后退恢复离开时的滚动位置。
history.scrollRestoration='manual'
const scrollPositions=new Map()
const currentKey=()=>location.pathname+location.search
function rememberScroll(){scrollPositions.set(currentKey(),window.scrollY)}
function restoreScroll(y){
 const target=Math.max(0,y||0)
 // 路由切换后首帧可能还没有列表数据。按页面实际高度判定是否可恢复，延后重试以覆盖异步渲染。
 const apply=()=>{if(target===0||document.documentElement.scrollHeight>=target)window.scrollTo(0,target)}
 requestAnimationFrame(apply)
 setTimeout(apply,180)
 setTimeout(apply,420)
}
export function go(to){
 const raw=String(to),url=new URL(raw.startsWith('/')?raw:'/'+raw,location.origin)
 if(url.origin!==location.origin){location.href=url.href;return}
 rememberScroll()
 pushUrl(url)
 window.scrollTo(0,0)
}
window.addEventListener('popstate',()=>{
 const key=location.pathname+location.search
 syncRoute()
 restoreScroll(scrollPositions.get(key)||0)
})
// 事件委托拦截同源左键链接：保留 Ctrl/中键新标签打开、下载链接与外链行为，内部跳转不再整页刷新。
document.addEventListener('click',e=>{
 if(e.defaultPrevented||e.button!==0||e.metaKey||e.ctrlKey||e.shiftKey||e.altKey)return
 const target=e.target instanceof Element?e.target:null
 const a=target&&target.closest('a[href]')
 if(!a||a.hasAttribute('download'))return
 const targetAttr=(a.getAttribute('target')||'').toLowerCase()
 if(targetAttr&&targetAttr!=='_self')return
 const href=a.getAttribute('href')
 if(!href||href.startsWith('#')||href.startsWith('mailto:')||href.startsWith('tel:'))return
 const url=new URL(href,location.origin)
 if(url.origin!==location.origin||url.pathname.startsWith('/api/'))return
 if(url.pathname===location.pathname&&url.search===location.search){
  if(url.hash)return
  e.preventDefault()
  window.scrollTo({top:0,behavior:'smooth'})
  return
 }
 e.preventDefault()
 rememberScroll()
 pushUrl(url)
 window.scrollTo(0,0)
})
let timer
export function msg(s){clearTimeout(timer);state.toast=s;timer=setTimeout(()=>state.toast='',4500)}
export async function api(url,body,method=body===undefined?'GET':'POST',signal){
 const call=async()=>{
  const ctl=new AbortController()
  const timer=setTimeout(()=>ctl.abort(),90000)
  // 外部 signal 和超时定时器都会触发 ctl.abort()。捕获 AbortError 后靠外部 signal 区分取消与超时。
  const forward=()=>ctl.abort()
  if(signal){if(signal.aborted)ctl.abort();else signal.addEventListener('abort',forward,{once:true})}
  try{return await fetch('/api/'+url,{method,signal:ctl.signal,
   headers:body===undefined?{}:{'Content-Type':'application/json','X-CSRF-TOKEN':state.csrf},
   body:body===undefined?undefined:JSON.stringify(body)})}
  catch(e){
   if(e.name==='AbortError'){
    const cancelled=signal?.aborted
    throw Object.assign(Error(cancelled?'已取消':'请求超时，请稍后重试'),{cancelled,aborted:true})
   }
   throw e
  }
  finally{clearTimeout(timer);signal?.removeEventListener('abort',forward)}
 }
 let res=await call()
 if(signal?.aborted)throw Object.assign(Error('已取消'),{cancelled:true,aborted:true})
 // 会话切换可能使 CSRF 令牌失效。刷新后只重试一次，避免会话接口递归调用自身。
 if(res.status===403 && url!=='session'){await session();if(signal?.aborted)throw Object.assign(Error('已取消'),{cancelled:true,aborted:true});res=await call()}
 const data=await res.text()
 let result
 try{result=data?JSON.parse(data):null}catch{throw Error('服务不可用，请稍后重试')}
 if(!res.ok){
   if(res.status===401 && !signal?.aborted && state.user){state.user=null;handleAccountChange(null);state.auth=true}
   throw Error(result?.message||({401:'请先登录',403:'会话已变化或权限不足，请重试',404:'内容不存在或已下线',409:'内容有变化，请刷新重试'}[res.status])||'请求失败，请检查网络和输入')
 }
 return result
}
/** 防抖 ref：列表搜索框输入停顿后再触发请求，卸载时自动清理定时器。 */
export function debounced(source,ms=280){
 const out=ref(source.value)
 let t
 watch(source,v=>{clearTimeout(t);t=setTimeout(()=>out.value=v,ms)})
 onUnmounted(()=>clearTimeout(t))
 return out
}
// 账号切换/退出登录时清空本地搜索与筛选缓存，避免串到下一个账号。
let lastUserId=null,uidInitialized=false
export function resetSearchStorage(){
 try{
  for(const key of Object.keys(sessionStorage)){
   if(key==='catalog'||key==='community-post-keyword'||key.startsWith('filter:')) sessionStorage.removeItem(key)
  }
 }catch{/* 隐私模式下 sessionStorage 可能不可写，忽略 */}
}
function handleAccountChange(nextId){
 if(!uidInitialized){uidInitialized=true;lastUserId=nextId;return}
 if(lastUserId!==nextId){resetSearchStorage();state.userEpoch++;lastUserId=nextId}
}
export async function session(){const r=await api('session');handleAccountChange(r.user?r.user.id:null);state.user=r.user;state.csrf=r.csrf}
export async function logout(){
 try{await api('auth/logout',{})}catch{/* 会话已失效也按本地退出处理 */}
 resetSearchStorage()
 await session()
 lastUserId=null
 handleAccountChange(null)
 state.userEpoch++
}
export async function facets(){state.facets=await api('tags')}
/** 需要登录的操作入口：未登录时弹登录框并记录提示语与后续动作，登录成功后继续原操作。 */
export function requireLogin(hint='',action=null){
 if(state.user) return true
 state.authHint=hint
 state.afterLogin=typeof action==='function'?action:null
 state.auth=true
 return false
}
export function signed(){return requireLogin()}
export const date=(v,p='日')=>!v?'':(p==='估计'?'约 ':'')+v.slice(0,p==='年'?4:p==='月'?7:10)
export const time=v=>v?.slice(0,16).replace('T',' ')
export const kinds=()=>[...new Set(state.facets.items.map(t=>t.kind))]
/** 订阅/取消订阅标签：内部布尔变量不与函数同名，登录后续订回调可安全执行；失败统一弹出提示。 */
export async function follow(t){
 if(!requireLogin('登录后即可订阅标签',()=>follow(t)))return false
 const nextFollow=!(state.user.tags||[]).includes(t.id)
 try{
  await api('subscriptions/'+t.id,{follow:nextFollow},'PUT')
  await session()
  msg((nextFollow?'已订阅 ':'已取消订阅 ')+t.name)
  return true
 }catch(e){msg(e.message);return false}
}
/**
 * watch 跟踪 url() 读取的响应式依赖。返回空地址时暂停查询并保留上次成功的数据。
 * abort 无法撤销已经排队的回调，因此通过 seq 限制只有最新请求能写入数据、错误和加载状态。
 */
export function results(url){
 const data=ref({items:[],total:0,pages:1,page:1}),error=ref(''),pending=ref(false)
 let seq=0,controller=null
 async function load(){
  const target=url()
  if(!target){controller?.abort();pending.value=false;return}
  controller?.abort()
  const ctl=new AbortController();controller=ctl
  const id=++seq
  pending.value=true;error.value=''
  try{const r=await api(target,undefined,'GET',ctl.signal);if(seq===id)data.value=r}
  catch(e){if(seq===id&&!e.cancelled)error.value=e.message}
  finally{if(seq===id)pending.value=false}
 }
 watch(url,load,{immediate:true})
 onUnmounted(()=>{seq++;controller?.abort()})
 return {data,error,pending,load}
}
