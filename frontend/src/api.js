import { reactive,ref,watch,onUnmounted } from 'vue'
export const state=reactive({user:null,csrf:'',facets:{items:[],years:[],total:0},toast:'',auth:false,authHint:'',afterLogin:null})
// 标准路径路由：/home、/reports、/events/123 等。
const clean=()=>location.pathname.replace(/^\/+/,'')||'home'
export const path=ref(clean())
export const go=to=>{const p=String(to).replace(/^\/+/,'');history.pushState({},'','/'+p);path.value=p;window.scrollTo(0,0)}
window.addEventListener('popstate',()=>{path.value=clean();window.scrollTo(0,0)})
let timer
export function msg(s){clearTimeout(timer);state.toast=s;timer=setTimeout(()=>state.toast='',4500)}
export async function api(url,body,method=body===undefined?'GET':'POST'){
 const call=async()=>{
  const ctl=new AbortController()
  const timer=setTimeout(()=>ctl.abort(),90000)
  try{return await fetch('/api/'+url,{method,signal:ctl.signal,
   headers:body===undefined?{}:{'Content-Type':'application/json','X-CSRF-TOKEN':state.csrf},
   body:body===undefined?undefined:JSON.stringify(body)})}
  catch(e){if(e.name==='AbortError')throw Error('请求超时，请稍后重试');throw e}
  finally{clearTimeout(timer)}
 }
 let res=await call()
 if(res.status===403 && url!=='session'){await session();res=await call()}
 const data=await res.text()
 let result
 try{result=data?JSON.parse(data):null}catch{throw Error('服务不可用，请稍后重试')}
 if(!res.ok){
   if(res.status===401){state.user=null;state.auth=true}
   throw Error(result?.message||({401:'请先登录',403:'会话已变化或权限不足，请重试',404:'内容不存在或已下线',409:'内容有变化，请刷新重试'}[res.status])||'请求失败，请检查网络和输入')
 }
 return result
}
export async function session(){const r=await api('session');state.user=r.user;state.csrf=r.csrf}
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
export async function follow(t){
 if(!requireLogin('登录后即可订阅标签',()=>follow(t)))return
 const follow=!state.user.tags.includes(t.id)
 await api('subscriptions/'+t.id,{follow},'PUT')
 await session()
 msg((follow?'已订阅 ':'已取消订阅 ')+t.name)
}
export function results(url){
 const data=ref({items:[],total:0,pages:1,page:1}),error=ref(''),pending=ref(false)
 let seq=0
 async function load(){
  const target=url()
  if(!target){pending.value=false;return}
  const id=++seq
  pending.value=true;error.value=''
  try{const r=await api(target);if(seq===id)data.value=r}
  catch(e){if(seq===id)error.value=e.message}
  finally{if(seq===id)pending.value=false}
 }
 watch(url,load,{immediate:true})
 onUnmounted(()=>seq++)
 return {data,error,pending,load}
}
