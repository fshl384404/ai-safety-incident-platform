import { reactive,ref,watch,onUnmounted } from 'vue'
export const state=reactive({user:null,csrf:'',facets:{items:[],years:[],total:0},toast:'',auth:false})
export const path=ref(location.hash.slice(2)||'home')
export const go=to=>{location.hash='/'+to}
window.addEventListener('hashchange',()=>{path.value=location.hash.slice(2)||'home';window.scrollTo(0,0)})
let timer
export function msg(s){clearTimeout(timer);state.toast=s;timer=setTimeout(()=>state.toast='',4500)}
export async function api(url,body,method=body===undefined?'GET':'POST'){
 const res=await fetch('/api/'+url,{method,headers:body===undefined?{}:{'Content-Type':'application/json','X-CSRF-TOKEN':state.csrf},body:JSON.stringify(body)})
 const data=await res.text()
 let result
 try{result=data?JSON.parse(data):null}catch{throw Error('服务不可用，请稍后重试')}
 if(!res.ok){
   if(res.status===401){state.user=null;state.auth=true}
   if(res.status===403 && url!=='session') await session()
   throw Error(result?.message||({401:'请先登录',403:'会话已变化或权限不足，请重试',404:'内容不存在或已下线',409:'内容有变化，请刷新重试'}[res.status])||'请求失败，请检查网络和输入')
 }
 return result
}
export async function session(){const r=await api('session');state.user=r.user;state.csrf=r.csrf}
export async function facets(){state.facets=await api('tags')}
export function signed(){if(!state.user)state.auth=true;return !!state.user}
export const date=(v,p='日')=>!v?'':(p==='估计'?'约 ':'')+v.slice(0,p==='年'?4:p==='月'?7:10)
export const time=v=>v?.slice(0,16).replace('T',' ')
export const kinds=()=>[...new Set(state.facets.items.map(t=>t.kind))]
export async function follow(t){
 if(!signed())return
 const follow=!state.user.tags.includes(t.id)
 await api('subscriptions/'+t.id,{follow},'PUT')
 await session()
 msg((follow?'已订阅 ':'已取消订阅 ')+t.name)
}
export function results(url){
 const data=ref({items:[],total:0,pages:1,page:1}),error=ref(''),pending=ref(false)
 let seq=0
 async function load(){
  const id=++seq
  pending.value=true;error.value=''
  try{const r=await api(url());if(seq===id)data.value=r}
  catch(e){if(seq===id)error.value=e.message}
  finally{if(seq===id)pending.value=false}
 }
 watch(url,load,{immediate:true})
 onUnmounted(()=>seq++)
 return {data,error,pending,load}
}
