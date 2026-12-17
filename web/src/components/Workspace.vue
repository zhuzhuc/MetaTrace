<script setup lang="ts">
import {ref,computed,shallowRef,onUnmounted} from 'vue'
import {FolderOpen,LoaderCircle,ShieldCheck,FileSearch,Files,ArrowRight,Download,FileText,LockKeyhole,X,Eye,EyeOff,Check} from 'lucide-vue-next'
import {inspect} from '../local'
import {api,ApiError} from '../api/client'
import {riskLabel,riskClass} from '../utils/format'
import type {RuleFieldItem} from '../types'

const picker=ref<HTMLInputElement>(),file=shallowRef<File>(),drag=ref(false)
const busy=ref(''),error=ref(''),url=ref(''),plain=ref(false)
const fields=ref<RuleFieldItem[]>([]),chosen=ref<string[]>([]),version=ref(0)
const before=ref<Record<string,string>>({}),after=ref<Record<string,string>>({})
const format=computed(()=>file.value?.name.split('.').pop()?.toUpperCase().replace(/^JPG$/,'JPEG')||'')
const outputName=computed(()=>file.value?.name.replace(/(\.[^.]+)$/,'_clean$1'))
let alive=true
function clear(){
  if(url.value) URL.revokeObjectURL(url.value)
  url.value='';error.value='';file.value=undefined;plain.value=false;fields.value=[];chosen.value=[];before.value={};after.value={}
}
onUnmounted(()=>{alive=false;clear()})
async function load(files:FileList|null){
  drag.value=false
  if(!files?.length||busy.value)return
  const f=files[0],count=files.length
  if(picker.value)picker.value.value=''
  if(count!==1||!/^.+\.(docx|xlsx|pptx|jpe?g|pdf)$/i.test(f.name)||f.size>20_000_000){
    if(count!==1)error.value='浏览器一次仅处理一个文件，批量清理请使用桌面端。'
    else if(f.size>20_000_000)error.value='文件超过 20 MB。请使用桌面端处理（单个文件不超过 100 MB）。'
    else error.value='不支持此文件类型。请选择 DOCX、XLSX、PPTX、PDF 或 JPEG。'
    return
  }
  clear()
  busy.value='正在读取规则与文件…'
  try{
    const rules=await api.activeRule()
    if(!alive)return
    file.value=f
    const result=await inspect(new Uint8Array(await f.arrayBuffer()),format.value)
    if(!alive)return
    version.value=rules.versionNumber
    before.value=result.values
    fields.value=rules.items.filter(r=>r.enabled&&r.formats.split(',').includes(format.value)&&result.values[r.fieldKey])
    chosen.value=fields.value.filter(r=>r.defaultClean).map(r=>r.fieldKey)
  }catch(e){
    clear()
    error.value=e instanceof ApiError ? '未能加载清理规则：'+e.message+'。请重新选择文件。'
      : '无法完整检测。加密、签名、损坏或复杂文件暂不支持。'
  }finally{busy.value=''}
}
async function clean(){
  if(!file.value||busy.value||!chosen.value.length)return
  busy.value='正在生成并复检副本…';error.value=''
  try{
    const {output}=await inspect(new Uint8Array(await file.value.arrayBuffer()),format.value,chosen.value)
    const result=await inspect(output,format.value)
    if(!alive)return
    for(const [key,val] of Object.entries(before.value)){
      if(chosen.value.includes(key)?result.values[key]!==undefined:result.values[key]!==val)throw Error()
    }
    after.value=result.values
    url.value=URL.createObjectURL(new Blob([new Uint8Array(output)],{type:file.value.type}))
  }catch{error.value='处理或复检失败，没有生成下载文件。请尝试桌面端。'}
  finally{busy.value=''}
}
function display(v:string){return plain.value?v:'••••••'}
</script>

<template>
<div class="studio">
  <input hidden ref="picker" type="file" accept=".docx,.xlsx,.pptx,.pdf,.jpeg,.jpg" @change="load(($event.target as HTMLInputElement).files)">
  <div class="page-head">
    <div><h1>文件工作台</h1><p class="page-sub">检查并清理文件中隐藏的作者、设备和位置信息</p></div>
    <span class="pill pill-green"><LockKeyhole/>仅在浏览器处理</span>
  </div>
  <div v-if="error" class="alert alert-error" role="alert">{{error}}</div>
  <div v-if="busy" class="paper waiting" role="status"><LoaderCircle class="spin"/>{{busy}}</div>
  <div v-else-if="!file" class="paper landing" :class="{over:drag}" @dragover.prevent="drag=true" @dragleave="drag=false" @drop.prevent="load($event.dataTransfer?.files||null)">
    <h2>拖放文件到这里</h2>
    <p>单个文件不超过 20 MB，批量处理请使用桌面端</p>
    <button class="btn btn-primary" @click="picker?.click()"><FolderOpen/>选择文件</button>
    <small>DOCX · XLSX · PPTX · PDF · JPEG</small>
  </div>
  <div v-else class="paper">
    <div class="fileline"><FileText/><div><strong>{{file.name}}</strong><small>{{format}}　·　{{Math.ceil(file.size/1024)}} KB　·　规则 v{{version}}</small></div>
    <button class="btn" aria-label="移除文件" @click="clear"><X/></button></div>
    <div class="tools"><h2>{{url?'复检结果':'检测结果'}} <span>{{fields.length}}</span></h2>
    <button v-if="fields.length" class="btn btn-ghost" @click="plain=!plain"><component :is="plain?EyeOff:Eye"/>{{plain?'隐藏原值':'显示原值'}}</button></div>
    <div v-if="fields.length" class="table-wrap">
      <table><thead><tr><th><input type="checkbox" aria-label="全选" :disabled="!!url" :checked="chosen.length===fields.length" :indeterminate="chosen.length>0&&chosen.length<fields.length" @change="chosen=chosen.length===fields.length?[]:fields.map(r=>r.fieldKey)"></th><th>元数据</th><th>风险</th><th>原始值</th><th>{{url?'副本中的值':'处理方式'}}</th></tr></thead>
      <tbody><tr v-for="r in fields" :key="r.fieldKey"><td><input type="checkbox" :aria-label="r.fieldLabel" :value="r.fieldKey" v-model="chosen" :disabled="!!url"></td>
      <td>{{r.fieldLabel}}</td><td><span class="pill" :class="riskClass(r.riskLevel)">{{riskLabel(r.riskLevel)}}</span></td>
      <td class="value">{{display(before[r.fieldKey])}}</td>
      <td class="value">{{url?(after[r.fieldKey]?display(after[r.fieldKey]):'已清除'):chosen.includes(r.fieldKey)?'清除':'保留'}}</td></tr></tbody></table>
    </div>
    <p v-else class="empty-state">浏览器支持范围内未命中当前规则。</p>
    <div class="actions" v-if="fields.length">
      <template v-if="url"><span><Check/>复检通过，已清除 {{chosen.length}} 项，保留 {{fields.length-chosen.length}} 项</span>
      <a class="btn btn-primary" :href="url" :download="outputName"><Download/>下载副本</a></template>
      <template v-else><span>已选 {{chosen.length}} 项，原件保持不变</span>
      <button class="btn btn-primary" :disabled="!chosen.length" @click="clean">生成清理副本<ArrowRight/></button></template>
    </div>
  </div>
  <footer>
    <div><ShieldCheck/><strong>原件不上传</strong><span>只从平台读取规则，不上报任务。离开工作台后清空本次文件信息。</span></div>
    <div><FileSearch/><strong>检测范围</strong><span>Office 文档属性、PDF Info 与未压缩的文档级 XMP、JPEG EXIF。</span></div>
    <div><Files/><strong>另存为副本</strong><span>复检通过后可下载 _clean 副本。正文、批注和附件请另行核对。</span></div>
  </footer>
</div>
</template>

<style scoped>
.studio{max-width:1320px;margin:0 auto}
.studio .page-sub{margin:4px 0 0}
.studio .page-head .pill{padding:6px 11px}
.paper{background:var(--panel);border:1px solid var(--line);border-radius:var(--radius);overflow:hidden;box-shadow:var(--shadow)}
.landing,.waiting{min-height:clamp(290px,40vh,400px);display:flex;flex-direction:column;justify-content:center;align-items:center;text-align:center;padding:24px}
.landing{background:var(--panel);outline:1.5px dashed var(--line-strong);outline-offset:-13px}
.landing.over{background:var(--blue-bg);outline:2px dashed var(--accent)}
.waiting{gap:14px;color:var(--accent)}
.waiting svg{width:30px;height:30px}
.landing>*:not(button){pointer-events:none}
h2{font-size:18px;margin:0}
.landing h2{font-size:23px;letter-spacing:-.6px}
p,small,footer,.actions span{color:var(--dim)}
p{margin:8px 0 25px}
.btn-primary{padding:12px 26px;text-decoration:none}
small{display:block;margin-top:18px;font-size:12px}
footer{display:grid;grid-template-columns:repeat(3,1fr);gap:18px;padding:20px 0;font-size:13px;line-height:1.8}
footer div{border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);padding:18px;display:grid;grid-template-columns:auto 1fr;column-gap:10px;align-content:start}
footer svg{color:var(--accent);width:19px;height:19px;margin-top:3px}
footer strong{font-size:14px;color:var(--text)}
footer span{grid-column:2}
@media(max-width:760px){footer{grid-template-columns:1fr;gap:15px}}
.fileline,.tools,.actions,.actions span{display:flex;gap:10px;align-items:center}

.fileline,.tools,.actions{padding:20px 26px;justify-content:space-between;flex-wrap:wrap}
.fileline{background:var(--subtle);border-bottom:1px solid var(--line)}
.fileline>svg{width:26px;height:26px;color:var(--accent)}
.fileline>div{flex:1;min-width:0;overflow-wrap:anywhere}
.fileline small{margin-top:4px}
h2 span{color:var(--accent);font-size:14px}
input{accent-color:var(--accent);width:16px;height:16px}
.value{white-space:normal;overflow-wrap:anywhere;max-width:290px;min-width:110px}
.actions{border-top:1px solid var(--line)}
.actions svg{color:inherit}
@media(max-width:600px){.fileline,.tools,.actions{padding:16px}.actions .btn{width:100%}}
@media(max-width:600px){
  .studio .table-wrap table{min-width:0;width:100%}
  .studio tbody tr{display:grid;grid-template-columns:30px 1fr auto;gap:8px;padding:14px;border-bottom:1px solid var(--line)}
  .studio tbody td:first-child,.studio tbody td:last-child,.studio tbody td{padding:0;border:0;align-self:center}
  .studio tbody .value{grid-column:2/-1;max-width:none;min-width:0}
  .value:before{content:"原始值　";color:var(--dim)}
  .value:last-child:before{content:"副本　　"}
  .studio thead th:not(:first-child){display:none}
  .studio thead th:first-child{display:flex;align-items:center;gap:10px;padding:10px 14px}
  .studio thead th:first-child:after{content:"全选"}
  .studio thead,.studio tbody{display:block}
  .landing{min-height:300px;padding:14px}
}
.landing { transition: outline-color .2s; }
.landing:is(:focus-within,:hover) { outline-color:var(--accent); }
.paper:not(.landing),.actions { animation:fadeUp .28s var(--ease); }
footer div { animation:fadeUp .35s var(--ease) backwards; }
footer div:nth-child(2) { animation-delay:45ms; }
footer div:nth-child(3) { animation-delay:90ms; }
</style>
