<script setup>
import PageBanner from './PageBanner.vue'
import {ref,onMounted,onBeforeUnmount,nextTick} from 'vue'
import {init,use} from 'echarts/core'
import {BarChart,LineChart,PieChart} from 'echarts/charts'
import {GridComponent,TooltipComponent} from 'echarts/components'
import {SVGRenderer} from 'echarts/renderers'
import {api,go} from './api'

use([BarChart,LineChart,PieChart,GridComponent,TooltipComponent,SVGRenderer])
const metrics={totalEvents:'事件',totalTags:'在用标签',totalSources:'来源链接',avgSources:'平均来源数'}
const groups={years:'事件发生年份',threats:'威胁类型',vendors:'供应商 · 前十',models:'模型 · 前十'}
const data=ref(null),error=ref(''),elements={},charts=[]
// 将图表维度映射到 Home.vue 的筛选键。威胁类型使用 threatTagId，供应商和模型共用 tagId。
function browse(key,row){
 const filter=key==='years'?{year:String(row.label)}:key==='threats'?{threatTagId:String(row.id)}:{tagId:String(row.id)}
 sessionStorage.setItem('catalog',JSON.stringify(filter))
 go('home?'+new URLSearchParams(filter).toString())
}
const colors=['#284fff','#098681','#7056cc','#e29c32','#dc6672','#398fc1','#7b9a42','#a56a9e','#5c789e','#bd7548','#668a9a','#ae9d45','#8e75ba','#3a977d']
function draw(el,key,rows){
 const years=key==='years',threats=key==='threats'
 // SQL 按年份分组会跳过零记录年份。先补齐年份，再用同一份 lineRows 生成横轴和数据点索引。
 const lineRows=years?(()=>{
  const counts=new Map(rows.map(r=>[Number(r.label),r.total]))
  const first=Number(rows[0].label),last=Number(rows.at(-1).label)
  return Array.from({length:last-first+1},(_,i)=>({label:String(first+i),total:counts.get(first+i)||0}))
 })():rows
 const category={type:'category',data:lineRows.map(r=>String(r.label)),inverse:!years,
  axisTick:{show:false},axisLine:{show:false},
  axisLabel:{color:'#465776',...(years?{hideOverlap:true}:{interval:0,width:104,overflow:'truncate'})}}
 const count={type:'value',minInterval:1,splitNumber:4,axisLabel:{show:years},splitLine:{lineStyle:{color:'#eef1f7'}}}
 const chart=init(el,null,{renderer:'svg'})
 charts.push(chart)
 if(matchMedia('(prefers-reduced-motion: reduce)').matches||sessionStorage.getItem('orbit')==='off')chart.setOption({animation:false})
 if(years){
  chart.setOption({tooltip:{trigger:'axis',renderMode:'richText',confine:true},grid:{top:20,left:38,bottom:34,right:22},
   xAxis:{...category,boundaryGap:false,axisLabel:{...category.axisLabel,interval:'auto',showMaxLabel:true}},yAxis:{...count,axisLabel:{show:true}},
   series:[{type:'line',name:'收录事件数',data:lineRows.map(r=>r.total||{value:0,symbol:'none'}),showAllSymbol:true,symbol:'circle',symbolSize:7,
    lineStyle:{width:3,color:'#284fff'},itemStyle:{color:'#284fff'},
    areaStyle:{color:{type:'linear',x:0,y:0,x2:0,y2:1,colorStops:[{offset:0,color:'#284fff66'},{offset:1,color:'#284fff04'}]}},emphasis:{focus:'series'}}]})
  chart.on('click','series',e=>{const row=lineRows[e.dataIndex];if(row?.total)browse(key,row)})
 }else if(threats){
   chart.setOption({color:colors,tooltip:{trigger:'item',renderMode:'richText',confine:true,
    formatter:p=>`${p.name}\n${p.value} 条 · ${p.percent}%`},
   series:[{type:'pie',name:'事件数',radius:['52%','91%'],center:['50%','50%'],avoidLabelOverlap:true,
    itemStyle:{borderColor:'#fff',borderWidth:0.4},label:{show:false},labelLine:{show:false},
    emphasis:{scale:true,scaleSize:6},data:rows.map((r,i)=>({name:r.label,value:r.total,itemStyle:{color:colors[i%colors.length]}}))}]})
  chart.on('click','series',e=>browse(key,rows[e.dataIndex]))
 }else{
  chart.setOption({tooltip:{trigger:'axis',renderMode:'richText',confine:true,axisPointer:{type:'shadow'}},
   grid:{top:12,left:116,bottom:8,right:42},xAxis:count,yAxis:category,
   series:[{type:'bar',name:'事件数',data:rows.map(r=>r.total),barMaxWidth:16,barMinHeight:3,
    label:{show:true,position:'right',color:'#30405d'},
    itemStyle:{color:key==='vendors'?'#098681':'#7056cc',borderRadius:[0,4,4,0]}}]})
  chart.on('click','series',e=>browse(key,rows[e.dataIndex]))
 }
}
function resize(){for(const chart of charts)chart.resize()}
function dispose(){for(const chart of charts)chart.dispose();charts.length=0}
async function load(){
 error.value=''
 try{
  data.value=await api('statistics')
  // 统计数据到达后模板才会创建图表容器，等 DOM 更新完再初始化 ECharts。
  await nextTick()
  for(const key in groups)if(elements[key])draw(elements[key],key,data.value[key])
 }catch(e){dispose();error.value=e.message}
}
onMounted(()=>{load();window.addEventListener('resize',resize)})
onBeforeUnmount(()=>{window.removeEventListener('resize',resize);dispose()})
</script>
<template>
<section class="stats-page">
 <PageBanner title="统计" kind="stats"><a href="/home">返回事件 →</a></PageBanner>
 <div v-if="error" class="empty">{{error}} <button @click="load">重试</button></div>
 <div v-else-if="!data" class="empty">正在加载统计…</div>
 <template v-else>
  <div class="stats-overview">
   <div v-for="(name,key) in metrics" :key="key"><small>{{name}}</small><b>{{key==='avgSources'?Number(data.overview[key]).toFixed(2):data.overview[key].toLocaleString('zh-CN')}}</b></div>
  </div>
  <div class="chart-grid">
   <article v-for="(name,key) in groups" :key="key" class="chart-card">
    <h2>{{name}}</h2>
    <template v-if="data[key].length">
     <div :class="key==='threats'?'threat-layout':'plot-layout'">
      <div :ref="el=>elements[key]=el" class="chart" role="img" :aria-label="name+'统计图，点击图中项目查看对应事件'"></div>
      <div v-if="key==='threats'" class="threat-legend" aria-label="威胁类型筛选">
       <button v-for="(row,i) in data[key]" :key="row.id" @click="browse(key,row)">
        <i :style="{background:colors[i%colors.length]}"></i><span>{{row.label}}</span><b>{{row.total}}</b>
       </button>
      </div>
     </div>
    </template>
    <p v-else class="empty">暂无数据</p>
   </article>
  </div>
 </template>
</section>
</template>
