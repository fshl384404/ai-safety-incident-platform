<script setup>
import {ref,computed,watch} from 'vue'
import {DialogRoot,DialogPortal,DialogOverlay,DialogContent,DialogTitle,DialogClose} from 'reka-ui'
import {api,time,msg,session,contentHref} from './api'
import {adminMod,closeAdminMod,confirmDialog} from './ui'

const note=ref(''),busy=ref(false),flags=ref([]),detail=ref(null)
const events=ref([]),evSearch=ref(''),evMatches=ref([])
const openFlags=()=>flags.value.filter(f=>!f.result)
let evTimer=0,evSeq=0

watch(()=>adminMod.open,async open=>{
 if(!open)return
 const item=adminMod.item||{}
 note.value=item.answer||''
 // 弹窗关闭不会卸载组件，下一次打开时必须清空之前的响应式引用。
 flags.value=[];events.value=[];evSearch.value='';evMatches.value=[];detail.value=null
 try{
  flags.value=await api('admin/complaints?target='+item.id)
  if(item.kind==='REPORT'){
   const full=await api('feed/'+item.id)
   detail.value=full
   events.value=(full.events||[]).map(e=>({id:e.id,title:e.title}))
  }
 }catch(e){msg(e.message)}
},{immediate:true})

watch(evSearch,v=>{
 // 清空输入也会递增序号，防止旧搜索返回后重新填充候选列表。
 const kw=v.trim(),seq=++evSeq
 clearTimeout(evTimer);evMatches.value=[]
 if(!kw)return
 evTimer=setTimeout(async()=>{
  try{
   const r=await api('events?'+new URLSearchParams({keyword:kw,page:1,size:6}))
   if(seq===evSeq)evMatches.value=r.items.filter(e=>!events.value.some(x=>x.id===e.id))
  }catch{/* 搜索候选失败可继续输入 */}
 },220)
})

const originHref=computed(()=>{
 const it=adminMod.item||{}
 if(adminMod.kind==='REPORT')return '/reports/'+it.id
 if(adminMod.kind==='COMMENT')return contentHref('COMMENT',it.id,it.postId||detail.value?.postId,it.eventId||detail.value?.eventId)
 return '/posts/'+it.id
})

function addEv(e){events.value.push({id:e.id,title:e.title});evSearch.value='';evMatches.value=[]}
function removeEv(id){events.value=events.value.filter(e=>e.id!==id)}

async function finish(action){
 if(busy.value)return
 busy.value=true
 const item=adminMod.item,kind=adminMod.kind
 try{
  if(action==='save'){
   // 后端先删除再重建 report_event，必须发送完整的事件编号集合，不能只传新增项。
   await api('admin/reports/'+item.id,{reason:note.value.trim(),events:events.value.map(e=>e.id)})
   msg('已保存')
  }else if(action==='hide'||action==='restore'){
   await api('admin/manage/content/'+item.id,{visibility:action==='hide'?'HIDDEN':'VISIBLE',reason:note.value.trim()})
   msg(action==='hide'?'已隐藏':'已恢复')
  }else if(action==='remove'){
   const ok=await confirmDialog({title:'确认删除',message:'删除后不可恢复。',confirmText:'删除',cancelText:'取消',danger:true})
   if(!ok){busy.value=false;return}
   await api('admin/manage/content/'+item.id,{visibility:'DELETED',reason:note.value.trim()})
   msg('已删除')
  }
  const cb=adminMod.onDone
  closeAdminMod()
  session().catch(()=>{})
  if(cb)await cb(action)
 }catch(e){msg(e.message)}finally{busy.value=false}
}
</script>

<template>
<DialogRoot :open="adminMod.open" @update:open="v=>{if(!v)closeAdminMod()}">
 <DialogPortal>
  <DialogOverlay class="mm-shade"/>
  <DialogContent class="mm-card" :aria-describedby="undefined">
   <DialogTitle class="mm-title">{{adminMod.kind==='REPORT'?'处理报告':adminMod.kind==='COMMENT'?'评论':'帖子'}} #{{adminMod.item?.id}}</DialogTitle>
   <DialogClose class="mm-close" aria-label="关闭">×</DialogClose>

   <div class="mm-body" v-if="adminMod.item">
    <div class="mm-meta">{{detail?.nickname||adminMod.item.nickname||adminMod.item.cauthor}} · {{time(adminMod.item.createdAt)}}</div>
    <h3 v-if="detail?.title||adminMod.item.title">{{detail?.title||adminMod.item.title}}</h3>
    <p class="mm-text">{{detail?.body||adminMod.item.body}}</p>
    <div class="mm-links">
     <a v-if="detail?.url||adminMod.item.url" :href="detail?.url||adminMod.item.url" target="_blank" rel="noreferrer">来源 ↗</a>
     <a :href="originHref">原页面 ↗</a>
    </div>

    <div v-if="flags.length" class="mm-flags">
     <b>举报记录</b>
     <ul><li v-for="f in flags" :key="f.id"><span>{{f.reporter}}</span>{{f.reason}}<small v-if="f.result">（已处理）</small></li></ul>
    </div>

    <label class="mm-label">处理说明<textarea v-model="note" :rows="adminMod.kind==='REPORT'?3:2" maxlength="500"></textarea></label>
    <template v-if="adminMod.kind==='REPORT'">
     <div class="mm-events">
      <span class="mm-sub">关联事件</span>
      <div v-if="events.length" class="mm-chips"><span v-for="e in events" :key="e.id">#{{e.id}} {{e.title}}<button type="button" @click="removeEv(e.id)">×</button></span></div>
      <input type="search" v-model="evSearch" placeholder="搜索事件">
      <div v-if="evMatches.length" class="mm-matches"><button type="button" v-for="e in evMatches" :key="e.id" @click="addEv(e)">#{{e.id}} {{e.title}}</button></div>
     </div>
    </template>
   </div>

   <div class="mm-foot">
    <button type="button" class="mm-btn" :disabled="busy" @click="closeAdminMod">取消</button>
    <template v-if="adminMod.kind==='REPORT'">
     <button v-if="adminMod.item?.visibility!=='HIDDEN'" type="button" class="mm-btn" :disabled="busy" @click="finish('hide')">隐藏</button>
     <button v-else type="button" class="mm-btn" :disabled="busy" @click="finish('restore')">恢复</button>
     <button type="button" class="mm-btn mm-danger" :disabled="busy" @click="finish('remove')">删除</button>
     <button type="button" class="mm-btn mm-primary" :disabled="busy||!note.trim()" @click="finish('save')">保存</button>
    </template>
    <template v-else>
     <button v-if="adminMod.item?.visibility==='HIDDEN'" type="button" class="mm-btn" :disabled="busy" @click="finish('restore')">恢复</button>
     <button v-else type="button" class="mm-btn" :disabled="busy" @click="finish('hide')">隐藏</button>
     <button type="button" class="mm-btn mm-danger" :disabled="busy" @click="finish('remove')">删除</button>
    </template>
   </div>
  </DialogContent>
 </DialogPortal>
</DialogRoot>
</template>

<style scoped>
.mm-shade{position:fixed;inset:0;z-index:7;background:#14254b4d;backdrop-filter:blur(3px)}
.mm-card{position:fixed;z-index:8;left:50%;top:50%;transform:translate(-50%,-50%);width:min(94vw,680px);max-height:88dvh;display:flex;flex-direction:column;background:#fff;border-radius:16px;padding:24px 28px 18px;box-shadow:0 24px 70px #10265b2e}
.mm-title{font-size:19px;font-weight:700;color:#172540;margin:0;padding-right:40px}
.mm-close{position:absolute;right:12px;top:12px;width:32px;height:32px;border:0;background:transparent;font-size:22px;color:#7b8aa3;border-radius:50%;padding:0}
.mm-close:hover{background:#f1f5fb;color:#172540}
.mm-body{overflow:auto;padding:6px 2px 14px;margin-top:10px;display:grid;gap:12px;align-content:start}
.mm-meta{font-size:12.5px;color:#7b8aa3}
.mm-body h3{font-size:17px;font-weight:650;color:#172540;line-height:1.45;margin:0}
.mm-text{margin:0;font-size:14.5px;line-height:1.8;color:#2c3b57;white-space:pre-line;word-break:break-word}
.mm-links{display:flex;gap:16px;font-size:12.5px}
.mm-flags{border-left:3px solid #e3b3a8;padding:2px 0 2px 12px}
.mm-flags>b{font-size:12.5px;color:#6b554e;display:block;margin-bottom:4px}
.mm-flags ul{list-style:none;margin:0;padding:0;display:grid;gap:4px;font-size:13px;color:#334560}
.mm-flags li span{color:#7b8aa3;margin-right:8px;font-size:12px}
.mm-flags small{color:#8a99b1;font-size:11.5px}
.mm-label{display:grid;gap:6px;font-size:13px;font-weight:600;color:#334560}
.mm-label textarea{font-weight:400}
.mm-events{display:grid;gap:7px}
.mm-sub{font-size:13px;font-weight:600;color:#334560}
.mm-chips{display:flex;flex-wrap:wrap;gap:6px}
.mm-chips span{display:inline-flex;align-items:center;gap:6px;padding:3px 9px;background:#f0f4fc;border-radius:6px;font-size:12px;color:#2d4ea8}
.mm-chips button{border:0;background:transparent;padding:0;line-height:1;color:#7b8aa3;min-height:0}
.mm-matches{display:grid;border:1px solid #e3eaf6;border-radius:8px;padding:4px;max-height:150px;overflow:auto}
.mm-matches button{border:0;background:transparent;justify-content:flex-start;text-align:left;font-size:12.5px;padding:5px 8px;border-radius:5px;font-weight:400}
.mm-foot{display:flex;justify-content:flex-end;gap:8px;padding-top:14px;border-top:1px solid #edf1f7}
.mm-btn{padding:7px 18px;border-radius:20px;font-size:13.5px;font-weight:600;border:1px solid #d5deed;background:#fff;color:#40536f}
.mm-btn:hover:not(:disabled){background:#f5f8ff;border-color:#b6c6e8}
.mm-btn.mm-primary{background:#3158e8;border-color:#3158e8;color:#fff}
.mm-btn.mm-primary:hover:not(:disabled){background:#2445c4;border-color:#2445c4}
.mm-btn.mm-danger{color:#c53030;border-color:#f0caca}
.mm-btn.mm-danger:hover:not(:disabled){background:#fff5f5;border-color:#e8a3a3}
</style>
