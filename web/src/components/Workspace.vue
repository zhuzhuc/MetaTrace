<script setup lang="ts">
import {ref,computed,shallowRef,onUnmounted} from 'vue'
import {ArrowUp,ArrowRight,Download,FileText,LockKeyhole,X,Eye,EyeOff,Check} from 'lucide-vue-next'
import {inspect} from '../local'
import {api} from '../api/client'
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
    error.value='请一次选择一个支持的文件，大小不超过 20 MB。';return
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
  }catch{
    clear();error.value='无法完整检测。请检查服务连接。加密、签名和部分复杂格式暂不支持。'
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
  <div class="page-head"><h1>文件工作台</h1><span class="local"><LockKeyhole/>仅在浏览器处理</span></div>
  <div v-if="error" class="alert alert-error" role="alert">{{error}}</div>
  <div v-if="busy" class="paper waiting" role="status">{{busy}}</div>
  <div v-else-if="!file" class="paper landing" :class="{over:drag}" @dragover.prevent="drag=true" @dragleave="drag=false" @drop.prevent="load($event.dataTransfer?.files||null)">
    <div class="stack" aria-hidden="true"><b>PDF</b><b>JPG</b><b>DOCX</b></div>
    <h2>把文件拖到这里</h2>
    <p>检查作者、设备和位置等隐藏信息</p>
    <button class="btn btn-primary" @click="picker?.click()"><ArrowUp/>选择文件</button>
    <small>DOCX · XLSX · PPTX · PDF · JPEG　/　<span style="white-space:nowrap">单个文件 ≤ 20 MB</span></small>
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
  <footer>仅检查 Office 文档属性、PDF 信息字典与未压缩的文档级 XMP、JPEG EXIF。正文、批注和附件请另行检查。<br>原件和副本均不上传，本次操作不写入平台记录。离开工作台后需重新选择文件。</footer>
</div>
</template>

<style scoped>
.studio{max-width:1080px;margin:0 auto}
.paper{background:white;border:1px solid #e1e6f0;border-radius:22px;overflow:hidden}
.landing,.waiting{min-height:clamp(380px,58vh,600px);display:flex;flex-direction:column;justify-content:center;align-items:center;text-align:center;padding:24px}
.landing.over{background:#edf2ff;outline:2px solid #4866d2}
.landing>*:not(button){pointer-events:none}
.stack{position:relative;width:184px;height:110px;margin-bottom:20px}
.stack b{display:flex;align-items:end;justify-content:center;position:absolute;top:17px;width:70px;height:86px;padding-bottom:12px;border:3px solid white;border-radius:12px;box-shadow:0 6px 14px #25367312;background:#ffe5eb;color:#bd4662;font-size:12px;transform:rotate(-17deg)}
.stack b:nth-child(2){right:0;transform:rotate(17deg);background:#ffedc8;color:#ad7023}
.stack b:last-child{left:57px;top:5px;transform:none;background:#4766db;color:white}
.stack b:before{content:'';position:absolute;top:18px;width:32px;height:4px;background:currentColor;box-shadow:0 9px currentColor;opacity:.5;border-radius:6px}
h2{font-size:18px;margin:0}
.landing h2{font-size:26px;letter-spacing:-.6px}
p,small,footer,.local,.actions span{color:var(--dim)}
p{margin:8px 0 25px}
.btn-primary{padding:12px 26px;text-decoration:none}
small{display:block;margin-top:18px;font-size:12px}
footer{margin:22px auto;font-size:13px;line-height:2;text-align:center}
.local,.fileline,.tools,.actions,.actions span{display:flex;gap:10px;align-items:center}
.local{font-size:13px}
.fileline,.tools,.actions{padding:20px 26px;justify-content:space-between;flex-wrap:wrap}
.fileline{background:#f9faff;border-bottom:1px solid var(--line)}
.fileline>svg{width:26px;height:26px;color:var(--accent)}
.fileline>div{flex:1;min-width:0;overflow-wrap:anywhere}
.fileline small{margin-top:4px}
h2 span{color:var(--accent);font-size:14px}
input{accent-color:var(--accent);width:16px;height:16px}
.value{white-space:normal;overflow-wrap:anywhere;max-width:290px;min-width:110px}
.actions{border-top:1px solid var(--line)}
.actions svg{color:inherit}
@media(max-width:600px){.fileline,.tools,.actions{padding:16px}.actions .btn{width:100%}.local{font-size:11px}}
@media(max-width:600px){
  .studio .table-wrap table{min-width:0;width:100%}
  .studio tbody tr{display:grid;grid-template-columns:30px 1fr auto;gap:8px;padding:14px;border-bottom:1px solid var(--line)}
  .studio tbody td{padding:0;border:0;align-self:center}
  .studio tbody .value{grid-column:2/-1;max-width:none;min-width:0}
  .value:before{content:"原始值　";color:var(--dim)}
  .value:last-child:before{content:"副本　　"}
  .studio thead th:not(:first-child){display:none}
  .studio thead th:first-child{display:flex;align-items:center;gap:10px;padding:10px 14px}
  .studio thead th:first-child:after{content:"全选"}
  .studio thead,.studio tbody{display:block}
  .landing{min-height:400px;padding:14px}
}
</style>
