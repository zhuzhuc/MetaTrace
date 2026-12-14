<script setup lang="ts">
import {computed,ref} from 'vue'
import {LayoutDashboard, ListChecks, SlidersHorizontal, Layers, ScanLine, ShieldAlert, CircleCheck, ChartPie, ArrowRight, Search, X, Download, CalendarDays, ChevronRight, Database, Check, RotateCcw, ShieldCheck} from 'lucide-vue-next'
const tabs=['风险概览','任务记录','清理规则']
const icons=[LayoutDashboard,ListChecks,SlidersHorizontal]
const page=ref(0), days=ref(7), query=ref(''), status=ref('全部状态')
const levels=['高风险','中风险','低风险']
const colors=['#ff829a','#ffbd75','#81a0ff']
const defaults=[
 ['GPS 坐标','JPEG',0],['计算机名','Office',0],['作者','Office / PDF / JPEG',1],
 ['最后修改者','Office',1],['公司','Office',1],['设备型号','JPEG',1],
 ['拍摄时间','JPEG',2],['生成软件','PDF',2]
].map(([name,formats,risk])=>({name:String(name),formats:String(formats),risk:Number(risk),active:true,clean:true}))
const clone=<T,>(v:T):T=>JSON.parse(JSON.stringify(v))
const saved=ref(clone(defaults)), rules=ref(clone(defaults)), version=ref(1)
const dirty=computed(()=>JSON.stringify(rules.value)!==JSON.stringify(saved.value))
function publish(){saved.value=clone(rules.value);version.value++}
const today=new Date()
function date(d:number){
 const t=new Date(today);t.setDate(t.getDate()-d)
 return [t.getMonth()+1,t.getDate()].map(n=>String(n).padStart(2,'0')).join('/')
}
const states=['已清理','部分清理','未命中','未处理']
const tasks=Array.from({length:240},(_,i)=>{
 const day=Math.floor(i/8), id='MT-'+(8326-i)
 const field=defaults[[0,2,7,1,3,5,4,6,2,0,3,2,5][i%13]]
 const n=8+(i*17+day*day*3)%37+(day*11%21)
 const found=i%9===2?0:Math.ceil(n*(0.12+((i*3+day)%9)/17))
 const open=!found?0:i%11===3?found:i%4===0?Math.ceil(found/3):0
 return {day,id,time:date(day)+' '+(17-i%8)+':'+String(54-i*7%54).padStart(2,'0'),
 user:['林晓','周航','陈思远','许宁','吴雨桐'][i%5],format:field.formats.split(' / ')[0]==='Office'?['DOCX','XLSX','PPTX'][i%3]:field.formats.split(' / ')[0],
 n,found,open,risk:found?field.risk:-1,field:found?field.name:'—',state:!found?2:open===found?3:open?1:0}
})
type Task=typeof tasks[number]
const selected=ref<Task>()
window.addEventListener("keydown",event=>{if(event.key==="Escape") selected.value=undefined})
const period=computed(()=>tasks.filter(t=>t.day<days.value))
const filtered=computed(()=>period.value.filter(t=>(t.id+t.user+t.format+t.field).toLowerCase().includes(query.value.trim().toLowerCase())&&(status.value==='全部状态'||states[t.state]===status.value)))
function sum(list:Task[],key:'found'|'open'|'n'){return list.reduce((s,t)=>s+t[key],0)}
const distribution=computed(()=>levels.map((_,i)=>sum(period.value.filter(t=>t.risk===i),'found')))
const total=computed(()=>sum(period.value,'found'))
const metrics=computed(()=>{
 const left=sum(period.value,'open')
 return [
  ['扫描文件',sum(period.value,'n').toLocaleString(),ScanLine,'#93aaff'],
  ['高风险文件',distribution.value[0],ShieldAlert,colors[0]],
  ['残留高风险',sum(period.value.filter(t=>t.risk===0),'open'),ChartPie,colors[1]],
  ['清理率',total.value?((1-left/total.value)*100).toFixed(1)+'%':'—',CircleCheck,'#56d8bc']
 ] as const
})
const trend=computed(()=>Array.from({length:days.value},(_,i)=>{
 const day=days.value-i-1, group=period.value.filter(t=>t.day===day)
 return {name:date(day),hit:sum(group,'found'),clean:sum(group,'found')-sum(group,'open')}
}))
const peak=computed(()=>Math.ceil(Math.max(...trend.value.map(x=>x.hit))/40)*40)
const x=(i:number)=>i*600/(days.value-1)
const y=(n:number)=>168-n*168/peak.value
function points(key:'hit'|'clean'){return trend.value.map((t,i)=>x(i)+','+y(t[key])).join(' ')}
const hover=ref<number>()
const ring=computed(()=>{
 let start=0
 return 'conic-gradient('+distribution.value.map((v,i)=>{
 const a=start;start+=360*v/total.value
 return colors[i]+' '+a+'deg '+(start-2)+'deg, transparent '+(start-2)+'deg '+start+'deg'
 }).join(',')+')'
})
function go(i:number){page.value=i;query.value='';status.value='全部状态';window.scrollTo(0,0)}
function download(){
 const data=filtered.value.map(t=>[t.id,t.time,t.user,t.format,t.n,t.found,t.open,states[t.state]].join(','))
 const a=document.createElement('a');document.body.appendChild(a)
 a.href=URL.createObjectURL(new Blob(['\ufeff任务,时间,用户,类型,扫描,命中,残留,状态\n'+data.join('\n')],{type:'text/csv;charset=utf-8'}))
 a.download='净迹-演示任务.csv';a.click();a.remove();setTimeout(()=>URL.revokeObjectURL(a.href),30000)
}
</script>

<template>
<aside>
 <div class="brand"><Layers/> MetaTrace</div>
 <small>管理中心</small>
 <nav><button v-for="(tab,i) in tabs" :key="tab" :class="{active:page===i}" @click="go(i)"><component :is="icons[i]"/>{{tab}}</button></nav>
 <div class="profile"><b>净</b><div>演示管理员<small>本地预览</small></div></div>
</aside>
<main>
 <header><span>净迹管理平台</span><ChevronRight/>{{tabs[page]}}<em><Database/>演示数据</em></header>
 <section>
 <div class="title"><h1>{{tabs[page]}}</h1>
 <label v-if="page!==2" class="period"><CalendarDays/><select v-model="days" @change="hover=undefined"><option v-for="n in [7,14,30]" :value="n">近 {{n}} 天</option></select></label>
 <button v-else class="primary" :disabled="!dirty" @click="publish"><Check/>保存演示版本</button></div>
 <template v-if="page===0">
 <div class="stats"><article v-for="[label,value,icon,color] in metrics" :key="label" :style="{'--accent':color}"><div>{{label}}<component :is="icon"/></div><strong>{{value}}</strong></article></div>
 <div class="charts">
 <article><div class="row"><h2>风险处理趋势</h2><span><i/>命中</span><span><i style="background:#56d8bc"/>已清理</span></div>
 <div class="plot">
 <svg viewBox="-42 -12 665 210" role="img" aria-label="每日命中与清理的文件数" @mouseleave="hover=undefined">
 <defs><linearGradient id="wash" x1="0" x2="0" y1="0" y2="1"><stop stop-color="#899fff" stop-opacity=".35"/><stop offset="1" stop-color="#899fff" stop-opacity="0"/></linearGradient></defs>
 <g v-for="n in 5"><line x1="0" x2="600" :y1="42*(n-1)" :y2="42*(n-1)" stroke="#30364a" stroke-dasharray="4 4"/><text x="-12" :y="42*(n-1)+4" text-anchor="end">{{peak*(5-n)/4}}</text></g>
 <polygon :points="'0,168 '+points('hit')+' 600,168'" fill="url(#wash)"/>
 <g v-for="key in (['hit','clean'] as const)" :stroke="key==='hit'?'#91a6ff':'#56d8bc'">
 <polyline :points="points(key)" stroke-width="3" stroke-linejoin="round" fill="none"/>
 <circle v-for="(t,i) in trend" :cx="x(i)" :cy="y(t[key])" :r="hover===i?6:days===7?4:2" stroke-width="2.5" fill="#171c2a"/></g>
 <g v-for="(t,i) in trend"><text v-if="i%Math.ceil(days/7)===0" :x="x(i)" y="194" text-anchor="middle">{{t.name}}</text>
 <rect :x="x(i)-x(1)/2" y="0" :width="x(1)" height="176" fill="transparent" @mouseenter="hover=i"/></g></svg>
 <b class="tip" v-if="hover!==undefined && trend[hover]">{{trend[hover].name}}　命中 {{trend[hover].hit}}　已清理 {{trend[hover].clean}}</b>
 </div></article>
 <article><h2>风险等级分布</h2><div class="donut"><div class="ring" :style="{background:ring}"><div><strong>{{total}}</strong>命中文件</div></div>
 <div class="legend"><div v-for="(l,i) in levels"><i :style="{background:colors[i]}"/>{{l}}<b>{{distribution[i]}}</b></div></div></div></article>
 </div>
 </template>
 <article v-if="page!==2" class="table">
 <div class="row" v-if="page===0"><h2>最近任务</h2><button @click="go(1)">全部记录 <ArrowRight/></button></div>
 <div v-else class="tools"><label><Search/><input placeholder="任务编号、用户或类型" v-model="query"/></label><select v-model="status"><option>全部状态</option><option v-for="s in states">{{s}}</option></select><button @click="download" :disabled="!filtered.length"><Download/>导出 CSV</button></div>
 <div class="scroll"><table><thead><tr><th v-for="h in ['任务编号','完成时间','用户','格式','扫描','命中','残留','状态','']">{{h}}</th></tr></thead>
 <tbody><tr v-for="t in page?filtered:period.slice(0,5)" :key="t.id" tabindex="0" @click="selected=t" @keydown.enter="selected=t">
 <td>{{t.id}}</td><td>{{t.time}}</td><td>{{t.user}}</td><td>{{t.format}}</td><td>{{t.n}}</td><td>{{t.found}}</td><td>{{t.open}}</td><td><span :class="'s'+t.state">{{states[t.state]}}</span></td><td><ChevronRight/></td></tr></tbody></table></div>
 <p v-if="!filtered.length">没有符合条件的任务</p>
 </article>
 <article v-else class="table">
 <div class="row"><h2>检测字段 · v{{version}}</h2><button @click="rules=clone(saved)" :disabled="!dirty"><RotateCcw/>撤销更改</button></div>
 <p>规则仅在当前页面演示。刷新后恢复默认值，不会下发到桌面端或改变历史统计。</p>
 <div class="scroll"><table><thead><tr><th>字段</th><th>适用格式</th><th>风险等级</th><th>默认清理</th><th>启用</th></tr></thead><tbody>
 <tr v-for="r in rules" :key="r.name"><td>{{r.name}}</td><td>{{r.formats}}</td><td><select v-model="r.risk" :disabled="!r.active" :aria-label="r.name+'风险'"><option v-for="(l,i) in levels" :value="i">{{l}}</option></select></td>
 <td><input type="checkbox" v-model="r.clean" :disabled="!r.active" :aria-label="r.name+'默认清理'"/></td>
 <td><button class="switch" :class="{on:r.active}" role="switch" :aria-checked="r.active" :aria-label="r.name+'启用'" @click="r.active=!r.active"></button></td></tr></tbody></table></div>
 </article>
 <footer><ShieldCheck/>仅展示模拟统计，不含真实文件或元数据原值</footer>
 </section>
</main>
<div v-if="selected" class="veil" @click.self="selected=undefined" @keydown.esc="selected=undefined">
 <article role="dialog" aria-modal="true" aria-label="任务详情"><div class="row"><h2>{{selected.id}} · 任务详情</h2><button aria-label="关闭" @click="selected=undefined" :ref="el=>(el as HTMLButtonElement)?.focus()"><X/></button></div>
 <div class="detail" v-for="[k,v] in [['处理状态',states[selected.state]],['完成时间',selected.time],['用户',selected.user],['格式',selected.format],['规则版本','v1'],['命中类别',selected.field],['风险等级',levels[selected.risk]||'—'],['扫描文件',selected.n],['命中文件',selected.found],['已清理',selected.found-selected.open],['残留风险文件',selected.open]]"><span>{{k}}</span>{{v}}</div>
 </article>
</div>
</template>
