<script setup lang="ts">
import {ref,computed,shallowRef,onUnmounted} from 'vue'
import {FolderOpen,LoaderCircle,ShieldCheck,FileSearch,Files,ArrowRight,Download,FileText,LockKeyhole,X,Eye,EyeOff,Check,FileCheck2} from 'lucide-vue-next'
import { vGlide } from '../utils/glide'
import {inspectFile,chunkOptions,maxBytes} from '../local'
import {api,ApiError} from '../api/client'
import {riskLabel,riskClass} from '../utils/format'
import type {RuleFieldItem} from '../types'

const emit=defineEmits<{
  (e:'open-task',taskId:number):void
  (e:'navigate',tab:string):void
  (e:'toast',msg:string,ok?:boolean):void
}>()

const picker=ref<HTMLInputElement>(),file=shallowRef<File>(),cleanedBlob=shallowRef<Blob>(),drag=ref(false)
const busy=ref(''),error=ref(''),url=ref(''),plain=ref(false)
const fields=ref<RuleFieldItem[]>([]),chosen=ref<string[]>([]),version=ref(0)
const before=ref<Record<string,string>>({}),after=ref<Record<string,string>>({})
const syncing=ref(false),syncError=ref(''),syncedTask=ref<{id:number;displayId:string}|null>(null)
const elapsedMs=ref<number|null>(null),exportingCert=ref(false)
let pendingPayload:Parameters<typeof api.submitTask>[0]|null=null
const format=computed(()=>file.value?.name.split('.').pop()?.toUpperCase().replace(/^JPG$/,'JPEG')||'')
const outputName=computed(()=>file.value?.name.replace(/(\.[^.]+)$/,'_clean$1'))
const isLargeFile=computed(()=>(file.value?.size??0)>=20*1024*1024)
const riskSummary=computed(()=>{
  const counts={HIGH:0,MEDIUM:0,LOW:0}
  for(const f of fields.value){
    if(f.riskLevel==='HIGH')counts.HIGH++
    else if(f.riskLevel==='MEDIUM')counts.MEDIUM++
    else counts.LOW++
  }
  return counts
})
const formatMeta=[
  {ext:'DOCX',color:'#2454bd'},
  {ext:'XLSX',color:'#087860'},
  {ext:'PPTX',color:'#c25420'},
  {ext:'PDF',color:'#b02b4b'},
  {ext:'JPEG',color:'#6941b4'},
  {ext:'PNG',color:'#0284c7'},
]
const chunkMiB=ref(4), percent=ref(0)
let reading:AbortController|undefined
function formatFileSize(bytes:number){
  if(bytes>=1024*1024)return `${(bytes/(1024*1024)).toFixed(bytes>=10*1024*1024?1:2)} MiB`
  if(bytes>=1024)return `${Math.ceil(bytes/1024)} KB`
  return `${bytes} B`
}
function makeUuid(){
  if(typeof crypto!=='undefined'&&typeof crypto.randomUUID==='function')return crypto.randomUUID()
  return 'web-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2,10)+'-'+Math.random().toString(36).slice(2,10)
}
function riskRank(r:string){return r==='HIGH'?3:r==='MEDIUM'?2:r==='LOW'?1:0}
function highestRisk(list:RuleFieldItem[]){
  const max=list.reduce((m,f)=>Math.max(m,riskRank(f.riskLevel)),0)
  return max===3?'HIGH':max===2?'MEDIUM':max===1?'LOW':'NONE'
}
function read(f:Blob,remove:string[]=[]){
  if(!reading)throw Error()
  percent.value=0
  return inspectFile(f,format.value,chunkMiB.value,reading.signal,n=>percent.value=n,remove)
}
let alive=true
function clear(){
  if(url.value) URL.revokeObjectURL(url.value)
  url.value='';error.value='';file.value=undefined;cleanedBlob.value=undefined;plain.value=false;fields.value=[];chosen.value=[];before.value={};after.value={}
  syncing.value=false;syncError.value='';syncedTask.value=null;pendingPayload=null;elapsedMs.value=null
}
onUnmounted(()=>{alive=false;reading?.abort();clear()})
async function reportTaskSummary(payload:Parameters<typeof api.submitTask>[0]){
  pendingPayload=payload
  syncing.value=true
  syncError.value=''
  try{
    const detail=await api.submitTask(payload)
    if(!alive)return
    syncedTask.value={id:detail.summary.id,displayId:detail.summary.displayId}
    emit('toast',`清理记录已同步：${detail.summary.displayId}`,true)
  }catch(e){
    if(!alive)return
    syncError.value=e instanceof ApiError?e.message:'上报清理记录失败，请检查网络后重试'
    emit('toast','清理副本已生成，但记录同步失败：'+syncError.value,false)
  }finally{
    if(alive)syncing.value=false
  }
}
async function retryReport(){
  if(pendingPayload&&!syncing.value)await reportTaskSummary(pendingPayload)
}
async function load(files:FileList|null){
  drag.value=false
  if(!files?.length||busy.value)return
  const f=files[0],count=files.length
  if(picker.value)picker.value.value=''
  if(count!==1||!/^.+\.(docx|xlsx|pptx|jpe?g|pdf|png)$/i.test(f.name)||f.size>maxBytes){
    if(count!==1)error.value='浏览器一次仅处理一个文件，批量清理请使用桌面端。'
    else if(f.size>maxBytes)error.value='文件超过 100 MiB，请缩小文件后再试。'
    else error.value='不支持此文件类型。请选择 DOCX、XLSX、PPTX、PDF、JPEG 或 PNG。'
    return
  }
  clear()
  reading=new AbortController()
  percent.value=0
  busy.value='正在读取规则与文件…'
  const t0=performance.now()
  try{
    const rules=await api.activeRule()
    if(!alive)return
    reading.signal.throwIfAborted()
    file.value=f
    const result=await read(f)
    if(!alive)return
    elapsedMs.value=Math.max(1,Math.round(performance.now()-t0))
    version.value=rules.versionNumber
    before.value=result.values
    const ruleHasPng=rules.items.some(r=>r.formats.split(',').includes('PNG'))
    fields.value=rules.items.filter(r=>{
      if(!r.enabled || !result.values[r.fieldKey])return false
      const fmts=r.formats.split(',')
      if(fmts.includes(format.value))return true
      return format.value==='PNG' && !ruleHasPng && (fmts.includes('JPEG') || fmts.includes('PDF'))
    })
    chosen.value=fields.value.filter(r=>r.defaultClean).map(r=>r.fieldKey)
  }catch(e){
    clear()
    if(reading.signal.aborted)return
    error.value=e instanceof ApiError ? '未能加载清理规则：'+e.message+'。请重新选择文件。'
      : '无法完整检测。加密、签名、损坏或复杂文件暂不支持。'
  }finally{reading=undefined;busy.value=''}
}
async function clean(){
  if(!file.value||busy.value||!chosen.value.length)return
  const startedAt=new Date().toISOString()
  const t0=performance.now()
  reading=new AbortController()
  busy.value='正在生成副本…';error.value='';syncError.value='';syncedTask.value=null;pendingPayload=null
  try{
    const {copy}=await read(file.value,chosen.value)
    if(!copy)throw Error()
    busy.value='正在复检副本…'
    const result=await read(copy)
    if(!alive)return
    for(const [key,val] of Object.entries(before.value)){
      if(chosen.value.includes(key)?result.values[key]!==undefined:result.values[key]!==val)throw Error()
    }
    after.value=result.values
    cleanedBlob.value=copy
    url.value=URL.createObjectURL(copy)
    elapsedMs.value=Math.max(1,Math.round(performance.now()-t0))
    const remainingFields=fields.value.filter(f=>result.values[f.fieldKey]!==undefined)
    const riskBefore=highestRisk(fields.value)
    const riskAfter=highestRisk(remainingFields)
    const cleanOutcome=remainingFields.length===0?'CLEANED':'PARTIAL'
    const completedAt=new Date().toISOString()
    const payload:Parameters<typeof api.submitTask>[0]={
      taskUuid:makeUuid(),
      ruleVersionNumber:version.value,
      startedAt,
      completedAt:completedAt<startedAt?startedAt:completedAt,
      summaryItems:[{
        fileFormat:format.value,
        detectStatus:'SCANNED',
        cleanOutcome,
        riskBefore,
        riskAfter,
        errorCode:null,
        fileCount:1,
      }],
      fieldStats:fields.value.map(f=>{
        const residual=result.values[f.fieldKey]!==undefined?1:0
        return {
          fieldKey:f.fieldKey,
          fieldLabel:f.fieldLabel,
          hitCount:1,
          cleanedCount:residual?0:1,
          residualCount:residual,
        }
      }),
    }
    void reportTaskSummary(payload)
  }catch{if(!reading.signal.aborted)error.value='处理或复检失败，没有生成下载文件。请尝试桌面端。'}
  finally{reading=undefined;busy.value=''}
}
function display(v:string){return plain.value?v:'••••••'}
function escHtml(s:string){return s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;')}
async function sha256Hex(blob:Blob){
  if(typeof crypto==='undefined'||!crypto.subtle)return '当前浏览器环境不支持 SubtleCrypto'
  const buf=await blob.arrayBuffer()
  const digest=await crypto.subtle.digest('SHA-256',buf)
  return Array.from(new Uint8Array(digest),b=>b.toString(16).padStart(2,'0')).join('')
}
async function exportCertificate(){
  if(!file.value||!cleanedBlob.value||exportingCert.value)return
  exportingCert.value=true
  try{
    const [origHash,copyHash]=await Promise.all([sha256Hex(file.value),sha256Hex(cleanedBlob.value)])
    const now=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hour12:false}).format(new Date())
    const rows=fields.value.map(r=>{
      const cleaned=!after.value[r.fieldKey]
      return `<tr><td><strong>${escHtml(r.fieldLabel)}</strong> <span class="mono">(${escHtml(r.fieldKey)})</span></td><td>${escHtml(riskLabel(r.riskLevel))}</td><td>${escHtml(display(before.value[r.fieldKey]))}</td><td>${cleaned?'—':escHtml(display(after.value[r.fieldKey]))}</td><td><span class="badge ${cleaned?'ok':'warn'}">${cleaned?'✓ 已清除':'保留'}</span></td></tr>`
    }).join('')
    const html=`<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>MetaTrace 元数据清理合规凭证</title><style>body{font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei UI",sans-serif;background:#f4f6fa;color:#101114;margin:0;padding:28px}.sheet{max-width:860px;margin:0 auto;background:#fff;border:1px solid #dfe2ea;border-radius:14px;padding:30px 34px;box-shadow:0 8px 24px rgba(15,23,42,.06)}h1{margin:0;font-size:22px}.lead{color:#626675;font-size:13px;margin:6px 0 20px}.grid{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-bottom:20px}.kv{background:#f8f9fc;border:1px solid #dfe2ea;border-radius:10px;padding:11px 14px;font-size:12.5px}.kv span{display:block;color:#626675;margin-bottom:4px}.mono{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;word-break:break-all;font-size:11.5px}table{width:100%;border-collapse:collapse;font-size:13px;margin-top:10px}th{background:#f4f6fa;color:#626675;text-align:left;padding:10px;border-bottom:1.5px solid #cdd3e0}td{padding:10px;border-bottom:1px solid #dfe2ea}.badge{display:inline-block;padding:2px 9px;border-radius:99px;font-size:12px;font-weight:600}.ok{background:#e1f7f0;color:#087860}.warn{background:#fff2dc;color:#914e03}.foot{margin-top:20px;font-size:12px;color:#626675;border-top:1px solid #dfe2ea;padding-top:12px;display:flex;justify-content:space-between}@media print{body{background:#fff;padding:0}.sheet{border:0;box-shadow:none}}</style></head><body><div class="sheet"><h1>净迹 MetaTrace · 元数据清理合规凭证</h1><p class="lead">本凭证完全在浏览器本机生成，未上传任何原文件、文件名或元数据原值（支持打印或另存为 PDF）。</p><div class="grid"><div class="kv"><span>原文件</span><strong>${escHtml(file.value.name)} (${format.value} · ${formatFileSize(file.value.size)})</strong></div><div class="kv"><span>清理副本</span><strong>${escHtml(outputName.value||'')} (${formatFileSize(cleanedBlob.value.size)})</strong></div><div class="kv"><span>原件 SHA-256</span><strong class="mono">${escHtml(origHash)}</strong></div><div class="kv"><span>副本 SHA-256</span><strong class="mono">${escHtml(copyHash)}</strong></div><div class="kv"><span>生效规则 / 任务编号</span><strong>规则 v${version.value}${syncedTask.value?' · '+escHtml(syncedTask.value.displayId):''}</strong></div><div class="kv"><span>复检结论 / 生成时间</span><strong>已清除 ${chosen.value.length} 项，保留 ${fields.value.length-chosen.value.length} 项 · ${escHtml(now)}</strong></div></div><table><thead><tr><th>元数据字段</th><th>风险等级</th><th>清除前（${plain.value?'本机明文':'脱敏遮罩'}）</th><th>清除后</th><th>复检状态</th></tr></thead><tbody>${rows}</tbody></table><div class="foot"><span>净迹 MetaTrace Web 工作台</span><span>原件保持只读未被修改</span></div></div></body></html>`
    const certBlob=new Blob([html],{type:'text/html;charset=utf-8'})
    const certUrl=URL.createObjectURL(certBlob)
    const a=document.createElement('a')
    a.href=certUrl
    a.download=file.value.name.replace(/(\.[^.]+)$/,'_合规凭证.html')
    document.body.appendChild(a)
    a.click()
    a.remove()
    setTimeout(()=>URL.revokeObjectURL(certUrl),15000)
    emit('toast','已在本机生成可打印《元数据清理合规凭证》HTML',true)
  }finally{exportingCert.value=false}
}
</script>

<template>
<div class="studio">
  <input hidden ref="picker" type="file" accept=".docx,.xlsx,.pptx,.pdf,.jpeg,.jpg,.png" @change="load(($event.target as HTMLInputElement).files)">
  <div class="page-head">
    <div><h1>文件工作台</h1><p class="page-sub">检查并清理文件中隐藏的作者、设备和位置信息</p></div>
    <span class="pill pill-green"><LockKeyhole/>仅在浏览器本地处理</span>
  </div>
  <ol class="stepper" aria-label="清理流程">
    <li :class="{ active: !file, done: !!file }"><span class="step-num"><Check v-if="file" /><template v-else>1</template></span>导入本机文件</li>
    <li class="step-line" :class="{ filled: !!file }" aria-hidden="true" />
    <li :class="{ active: !!file && !url, done: !!url }"><span class="step-num"><Check v-if="url" /><template v-else>2</template></span>勾选风险元数据</li>
    <li class="step-line" :class="{ filled: !!url }" aria-hidden="true" />
    <li :class="{ active: !!url, done: !!syncedTask }"><span class="step-num"><Check v-if="syncedTask" /><template v-else>3</template></span>复检下载并同步记录</li>
  </ol>
  <div v-if="error" class="alert alert-error" role="alert">{{error}}</div>
  <div v-if="busy" class="paper waiting" role="status"><LoaderCircle class="spin"/><strong>{{busy}}</strong>
    <progress :value="percent" max="100" aria-label="读取进度"/>
    <span class="progress-meta">{{percent===100?'正在本机解析与校验结构…':'分块读取 '+percent+'%'}} <template v-if="file"> · {{formatFileSize(file.size)}}（{{chunkMiB}} MiB/块）</template></span>
    <button class="btn" @click="reading?.abort()">取消</button>
  </div>
  <div v-else-if="!file" class="paper landing" :class="{over:drag}" @dragover.prevent="drag=true" @dragleave="drag=false" @drop.prevent="load($event.dataTransfer?.files||null)">
    <div class="drop-icon" aria-hidden="true"><FolderOpen /></div>
    <h2>拖放文件到这里</h2>
    <p>单个文件最多 100 MiB，批量处理请使用桌面端</p>
    <button class="btn btn-primary" @click="picker?.click()"><FolderOpen/>选择文件</button>
    <div class="chunk">
      <span>分块读取</span>
      <div v-glide class="glide seg-tabs" role="group" aria-label="分块大小">
        <button type="button" v-for="n in chunkOptions" :key="n" :aria-label="n+' MiB / 块'"
                :aria-pressed="chunkMiB===n" @click="chunkMiB=n">{{ n }}</button>
      </div>
      <span>MiB</span>
    </div>
    <div class="formats">
      <span v-for="f in formatMeta" :key="f.ext"><i class="dot" :style="{background:f.color}" />{{f.ext}}</span>
    </div>
  </div>
  <div v-else class="paper">
    <div class="fileline"><FileText/><div>
      <div class="file-title-row">
        <strong>{{file.name}}</strong>
        <span v-if="isLargeFile" class="pill pill-purple">大文件</span>
      </div>
      <small>{{format}}　·　{{formatFileSize(file.size)}}　·　规则 v{{version}}<template v-if="elapsedMs!==null">　·　{{url?'清理复检':'检测'}}耗时 {{elapsedMs>=1000?(elapsedMs/1000).toFixed(2)+' s':elapsedMs+' ms'}}</template></small>
    </div>
    <button class="btn" aria-label="移除文件" @click="clear"><X/></button></div>
    <div class="tools">
      <div class="tools-left">
        <h2>{{url?'复检结果':'检测结果'}} <span>{{fields.length}}</span></h2>
        <div v-if="fields.length" class="risk-badges">
          <span v-if="riskSummary.HIGH" class="pill pill-red">高风险 {{riskSummary.HIGH}}</span>
          <span v-if="riskSummary.MEDIUM" class="pill pill-amber">中风险 {{riskSummary.MEDIUM}}</span>
          <span v-if="riskSummary.LOW" class="pill pill-blue">低风险 {{riskSummary.LOW}}</span>
        </div>
      </div>
      <button v-if="fields.length" class="btn btn-ghost" @click="plain=!plain"><component :is="plain?EyeOff:Eye"/>{{plain?'隐藏原值':'显示原值'}}</button>
    </div>
    <div v-if="fields.length" class="table-wrap">
      <table><thead><tr><th><input type="checkbox" aria-label="全选" :disabled="!!url" :checked="chosen.length===fields.length" :indeterminate="chosen.length>0&&chosen.length<fields.length" @change="chosen=chosen.length===fields.length?[]:fields.map(r=>r.fieldKey)"></th><th>元数据</th><th>风险</th><th>原始值</th><th>{{url?'副本中的值':'处理方式'}}</th></tr></thead>
      <tbody><tr v-for="r in fields" :key="r.fieldKey"><td><input type="checkbox" :aria-label="r.fieldLabel" :value="r.fieldKey" v-model="chosen" :disabled="!!url"></td>
      <td>{{r.fieldLabel}}</td><td><span class="pill" :class="riskClass(r.riskLevel)">{{riskLabel(r.riskLevel)}}</span></td>
      <td class="value">{{display(before[r.fieldKey])}}</td>
      <td class="value">
        <template v-if="url">
          <span v-if="!after[r.fieldKey]" class="pill pill-green"><Check/>已清除</span>
          <span v-else class="kept-val">{{display(after[r.fieldKey])}}</span>
        </template>
        <template v-else>
          <span class="pill" :class="chosen.includes(r.fieldKey) ? 'pill-blue' : 'pill-muted'">
            {{chosen.includes(r.fieldKey) ? '待清除' : '保留'}}
          </span>
        </template>
      </td></tr></tbody></table>
    </div>
    <p v-else class="empty-state">浏览器支持范围内未命中当前规则。</p>
    <div class="actions" v-if="fields.length">
      <template v-if="url">
        <div class="result-meta">
          <span class="result-summary"><Check/>复检通过，已清除 {{chosen.length}} 项，保留 {{fields.length-chosen.length}} 项</span>
          <span v-if="syncing" class="pill pill-blue"><LoaderCircle class="spin"/>同步记录中…</span>
          <span v-else-if="syncedTask" class="pill pill-green">已记录 <strong class="mono">{{syncedTask.displayId}}</strong></span>
          <span v-else-if="syncError" class="pill pill-red" :title="syncError">记录同步失败</span>
        </div>
        <div class="action-buttons">
          <button type="button" class="btn" :disabled="exportingCert" @click="exportCertificate"><FileCheck2/>{{exportingCert?'生成凭证中…':'导出合规凭证'}}</button>
          <button v-if="syncedTask" type="button" class="btn" @click="emit('open-task', syncedTask.id)">查看清理记录</button>
          <button v-else-if="syncError" type="button" class="btn" :disabled="syncing" @click="retryReport">重试同步</button>
          <a class="btn btn-primary" :href="url" :download="outputName"><Download/>下载副本</a>
        </div>
      </template>
      <template v-else><span>已选 {{chosen.length}} 项，原件保持不变</span>
      <button class="btn btn-primary" :disabled="!chosen.length" @click="clean">生成清理副本<ArrowRight/></button></template>
    </div>
  </div>
  <footer>
    <div class="trust-card"><span class="trust-icon tone-green"><ShieldCheck/></span><strong>原件不上传</strong><span>原件仅在浏览器本地处理，复检通过后仅上报脱敏计数摘要至清理记录，离开工作台后清空本次文件信息。</span></div>
    <div class="trust-card"><span class="trust-icon tone-blue"><FileSearch/></span><strong>检测范围</strong><span>Office 文档属性、PDF Info 与未压缩文档级 XMP、JPEG EXIF 及 PNG tEXt/iTXt/eXIf/tIME。</span></div>
    <div class="trust-card"><span class="trust-icon tone-purple"><Files/></span><strong>另存为副本</strong><span>复检通过后可下载 _clean 副本。正文、批注和附件请另行核对。</span></div>
  </footer>
</div>
</template>

<style scoped>
.studio{max-width:1320px;margin:0 auto}
.studio .page-sub{margin:4px 0 0}
.studio .page-head .pill{padding:6px 12px}
.stepper{
  list-style:none;margin:0 0 14px;padding:10px 18px;display:flex;align-items:center;gap:12px;flex-wrap:wrap;
  background:var(--panel);border:1px solid var(--line);border-radius:12px;box-shadow:var(--shadow);font-size:13px;color:var(--dim);
}
.stepper li:not(.step-line){display:inline-flex;align-items:center;gap:9px;font-weight:560;transition:color .2s}
.step-num{
  width:22px;height:22px;border-radius:7px;display:grid;place-items:center;font-size:12px;font-weight:700;
  background:var(--rail);color:var(--dim);transition:background-color .22s,color .22s,box-shadow .22s;
}
.step-num svg{width:14px;height:14px}
.step-line{flex:1;min-width:24px;max-width:90px;height:2px;border-radius:99px;background:var(--line);transition:background-color .25s}
.step-line.filled{background:var(--green)}
.stepper li.active{color:var(--text)}
.stepper li.active .step-num{background:var(--primary);color:white;box-shadow:0 0 0 4px var(--focus)}
.stepper li.done{color:var(--green)}
.stepper li.done .step-num{background:var(--green-bg);color:var(--green)}
.tools-left,.risk-badges{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.risk-badges{gap:6px}
.kept-val{color:var(--amber);font-weight:520}
.file-title-row{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.progress-meta{font-size:13px;color:var(--dim)}
.paper{background:var(--panel);border:1px solid var(--line);border-radius:var(--radius);overflow:hidden;box-shadow:var(--shadow)}
.landing,.waiting{min-height:clamp(340px,43vh,440px);display:flex;flex-direction:column;justify-content:center;align-items:center;text-align:center;padding:24px}
.landing{background:radial-gradient(560px 260px at 50% 0%, color-mix(in srgb, var(--accent) 8%, transparent), transparent 72%), var(--panel);outline:1.5px dashed var(--line-strong);outline-offset:-13px}
.landing.over{background:var(--blue-bg);outline:2px dashed var(--accent)}
.drop-icon{
  width:56px;height:56px;border-radius:14px;display:grid;place-items:center;margin-bottom:14px;
  background:var(--blue-bg);color:var(--accent);
  border:1px solid color-mix(in srgb, var(--accent) 26%, transparent);
  box-shadow:0 0 0 7px color-mix(in srgb, var(--accent) 6%, transparent);
  pointer-events:none;transition:transform .28s var(--spring),box-shadow .28s var(--ease);
}
.landing:hover .drop-icon{transform:translateY(-2px);box-shadow:0 0 0 12px color-mix(in srgb, var(--accent) 8%, transparent)}
.drop-icon svg{width:25px;height:25px}
.result-meta,.action-buttons{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.result-summary{display:inline-flex;align-items:center;gap:6px;color:var(--text-soft);font-weight:520}
.result-summary svg{color:var(--green)}
.waiting{gap:14px;color:var(--accent)}
.waiting svg{width:30px;height:30px}
.landing>:is(h2,p,small){pointer-events:none}
.chunk{display:flex;align-items:center;gap:10px;font-size:13px;color:var(--dim);margin-top:16px}
.chunk{flex-wrap:wrap;justify-content:center;gap:8px;margin-top:22px}
.chunk button{min-width:32px;padding:5px 9px}
.formats{display:flex;flex-wrap:wrap;justify-content:center;gap:7px;margin-top:18px}
.formats span{display:inline-flex;align-items:center;gap:5px;font-size:11.5px;font-weight:620;letter-spacing:.03em;color:var(--text-soft);background:var(--subtle);border:1px solid var(--line);border-radius:99px;padding:4px 10px}
.formats .dot{width:6px;height:6px}
.landing.over>*{pointer-events:none}
.waiting progress{width:min(280px,80%);accent-color:var(--accent)}
h2{font-size:18px;margin:0}
.landing h2{font-size:23px;letter-spacing:-.6px}
p,small,footer,.actions span{color:var(--dim)}
p{margin:8px 0 25px}
.btn-primary{padding:12px 26px;text-decoration:none}
small{display:block;margin-top:18px;font-size:12px}
footer{display:grid;grid-template-columns:repeat(3,1fr);gap:18px;padding:20px 0;font-size:13px;line-height:1.75}
footer .trust-card{border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);box-shadow:var(--shadow);padding:18px;display:grid;grid-template-columns:auto 1fr;column-gap:12px;row-gap:4px;align-content:start}
.trust-icon{width:36px;height:36px;border-radius:11px;grid-row:1 / span 2;display:grid;place-items:center}
.trust-icon svg{width:18px;height:18px}
.tone-green{background:var(--green-bg);color:var(--green)}
.tone-blue{background:var(--blue-bg);color:var(--blue)}
.tone-purple{background:var(--purple-bg);color:var(--purple)}
footer strong{font-size:14px;color:var(--text)}
footer span:last-child{grid-column:2}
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
  .landing{min-height:340px;padding:24px}
}
.landing { transition: outline-color .2s; }
.landing:is(:focus-within,:hover) { outline-color:var(--accent); }
.paper:not(.landing),.actions { animation:fadeUp .28s var(--ease); }
footer div { animation:fadeUp .35s var(--ease) backwards; }
footer div:nth-child(2) { animation-delay:45ms; }
footer div:nth-child(3) { animation-delay:90ms; }
</style>
