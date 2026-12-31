import {reactive} from 'vue'
// 统一 Promise 式对话框状态：由 App.vue 中全局唯一的 PromptHost 渲染，替代原生 prompt/confirm。
export const promptState=reactive({open:false,opts:{},value:'',error:''})
// 两类弹窗共享一个 resolver，覆盖前先用 null 结束上一个 Promise，避免调用方一直等待。
let resolver=null

function finish(result){
 const done=resolver;resolver=null
 promptState.open=false
 if(done)done(result)
}

export function confirmDialog(options={}){
 if(resolver)finish(null)
 return new Promise(resolve=>{
  resolver=resolve
  promptState.opts={mode:'confirm',title:'确认操作',message:'',confirmText:'确认',cancelText:'取消',danger:false,...options}
  promptState.value='';promptState.error='';promptState.open=true
 })
}

export function promptDialog(options={}){
 if(resolver)finish(null)
 return new Promise(resolve=>{
  resolver=resolve
  promptState.opts={
   mode:'prompt',title:'请输入',message:'',label:'内容',placeholder:'',value:'',
   confirmText:'确认',cancelText:'取消',maxLength:500,required:true,multiline:false,danger:false,...options
  }
  promptState.value=options.value??''
  promptState.error='';promptState.open=true
 })
}

export function submitPrompt(){
 const opts=promptState.opts
 if(opts.mode==='confirm'){finish(true);return}
 // rawCompare 控制校验和返回值是否使用原始字符串，两处必须一致，避免 trim 改变精确匹配结果。
 const raw=promptState.value,v=raw.trim()
 if(opts.required!==false&&!v){promptState.error='请填写内容后再提交';return}
 if(v.length>(opts.maxLength||500)){promptState.error=`内容不能超过 ${opts.maxLength||500} 字`;return}
 if(typeof opts.validate==='function'){
  const message=opts.validate(opts.rawCompare?raw:v)
  if(message){promptState.error=message;return}
 }
 finish(opts.rawCompare?raw:v)
}

export function cancelPrompt(){finish(null)}

// 统一内容/报告处理弹窗状态（由 App.vue 挂载的 ModerateModal 渲染）
export const adminMod=reactive({open:false,item:null,kind:'POST',onDone:null})
export function openAdminMod(item,kind,onDone){
 adminMod.item=item
 adminMod.kind=kind||item?.kind||'POST'
 adminMod.onDone=typeof onDone==='function'?onDone:null
 adminMod.open=true
}
export function closeAdminMod(){adminMod.open=false}
