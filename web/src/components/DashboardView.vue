<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  ScanLine, ShieldAlert, AlertTriangle, CircleCheck,
  RefreshCw, ArrowRight, ChevronRight, AlertCircle, ChartLine, ChartColumn, CalendarDays, FolderOpen, ListChecks, ArrowUpRight
} from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { StatsResponse, TaskListItem, UserProfile } from '../types'
import { vGlide } from '../utils/glide'
import DateFields from './DateFields.vue'
import { bounds, recent, dateError } from '../utils/calendar'
import { formatTime, statusClass, statusLabel } from '../utils/format'

const props = defineProps<{ user: UserProfile }>()
const emit = defineEmits<{
  (e: 'navigate', tab: string, filter?: Record<string, string>): void
  (e: 'open-task', taskId: number, filter: Record<string, string>): void
}>()

const bars = ref(false)
const days = ref(7)
const range = ref(recent(7))
const draft = ref(recent(7))
const dateMessage = ref('')
const custom = ref(false)
function choose(n: number) {
  dateMessage.value = ''
  if (!n) {
    custom.value = !custom.value
    draft.value = { ...range.value }
    return
  }
  custom.value = false
  days.value = n
  load()
}
function applyRange() {
  dateMessage.value = dateError(draft.value, true)
  if (dateMessage.value) return
  range.value = { ...draft.value }
  days.value = 0
  custom.value = false
  load()
}
const loading = ref(false)
const error = ref('')
const stats = ref<StatsResponse | null>(null)
const recentTasks = ref<TaskListItem[]>([])
const hoverIdx = ref<number | null>(null)

async function load() {
  if (loading.value) return
  if (days.value) range.value = recent(days.value)
  const period = bounds(range.value)
  hoverIdx.value = null
  loading.value = true
  error.value = ''
  try {
    const [s, t] = await Promise.all([
      api.stats(period),
      api.tasks({ ...period, page: 0, size: 6 }),
    ])
    stats.value = s
    recentTasks.value = t.items
  } catch (e) {
    stats.value = null
    recentTasks.value = []
    error.value = e instanceof ApiError ? e.message : '加载风险概览失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)

const kpis = computed(() => {
  const s = stats.value
  return [
    {
      label: '扫描文件数',
      value: s ? s.scannedFiles.toLocaleString() : '—',
      hint: s ? `任务 ${s.totalTasks} 次 · 失败 ${s.failedFiles} · 跳过 ${s.skippedFiles}` : '',
      icon: ScanLine,
      color: '#3566ed',
      metric: 'SCANNED',
    },
    {
      label: '高风险命中',
      value: s ? s.highRiskBefore.toLocaleString() : '—',
      hint: s ? `总命中 ${s.hitFiles} 个文件` : '',
      icon: ShieldAlert,
      color: '#ee5976',
      metric: 'HIGH_BEFORE',
    },
    {
      label: '残留高风险',
      value: s ? s.highRiskAfter.toLocaleString() : '—',
      hint: s ? `部分清理 ${s.partialFiles} · 未处理 ${s.untouchedFiles}` : '',
      icon: AlertTriangle,
      color: '#f0a638',
      metric: 'HIGH_AFTER',
    },
    {
      label: '清理率',
      value: s ? (s.cleanRate !== null ? `${s.cleanRate.toFixed(1)}%` : '暂无数据') : '—',
      hint: s ? `复检无残留 ${s.cleanedFiles} / 命中 ${s.hitFiles}` : '',
      icon: CircleCheck,
      color: '#0aa893',
      metric: 'HIT',
    },
  ]
})

const trend = computed(() => stats.value?.trend ?? [])
const peak = computed(() => {
  const m = Math.max(4, ...trend.value.map(t => t.hit))
  return Math.ceil(m / 4) * 4
})
const stepX = computed(() => 600 / Math.max(1, trend.value.length))
const tx = (i: number) => (i + .5) * stepX.value
const barWidth = computed(() => Math.min(21, stepX.value * .33))
const ty = (v: number) => 168 - (v * 168) / peak.value
function showDate(i: number) {
  const count = trend.value.length
  const step = Math.max(1, Math.ceil((count - 1) / 6))
  return i === count - 1 || (i % step === 0 && i + step < count)
}
// Horizontal tangents keep the curve inside the two measured values.
function curve(key: 'hit' | 'cleaned') {
  return trend.value.map((point, i, values) => {
    const x = tx(i)
    const y = ty(point[key])
    if (!i) return `M${x} ${y}`
    const mid = x - stepX.value / 2
    return `C${mid} ${ty(values[i-1][key])} ${mid} ${y} ${x} ${y}`
  }).join(' ')
}
const lines = computed(() => ({ hit: curve('hit'), cleaned: curve('cleaned') }))
const riskDist = computed(() => [
  { label: '高风险', count: stats.value?.highRiskBefore ?? 0, color: '#eb5972' },
  { label: '中风险', count: stats.value?.mediumRiskBefore ?? 0, color: '#edaa39' },
  { label: '低风险', count: stats.value?.lowRiskBefore ?? 0, color: '#12ad96' },
])
const riskTotal = computed(() => riskDist.value.reduce((sum, item) => sum + item.count, 0))
const donutSegments = computed(() => {
  const total = riskTotal.value
  const circ = 2 * Math.PI * 36
  if (!total) return []
  let offset = 0
  return riskDist.value
    .filter(item => item.count > 0)
    .map(item => {
      const ratio = item.count / total
      const length = Math.max(0, ratio * circ - (riskDist.value.filter(i => i.count > 0).length > 1 ? 3 : 0))
      const seg = { label: item.label, color: item.color, dash: `${length} ${circ - length}`, offset: -offset }
      offset += ratio * circ
      return seg
    })
})
</script>

<template>
  <div>
    <div class="page-head">
      <div class="heading">
        <h1>风险概览</h1>
        <p class="period"><CalendarDays />{{ range.start }} — {{ range.end }} · 北京时间</p>
      </div>
      <div class="head-actions">
        <div v-glide class="range-picker glide" role="group" aria-label="统计时间范围">
          <button v-for="n in [7, 14, 30]" :key="n" type="button"
                  :aria-pressed="days === n" :disabled="loading"
                  @click="choose(n)">近 {{ n }} 天</button>
          <button :aria-pressed="days === 0" :aria-expanded="custom" :disabled="loading" @click="choose(0)">自定义</button>
        </div>
        <button class="btn btn-primary refresh" :disabled="loading" @click="load">
          <RefreshCw :class="{ spin: loading }" /> {{ loading ? '刷新中' : '刷新' }}
        </button>
      </div>
    </div>

    <form v-if="custom" class="head-actions custom-range" @submit.prevent="applyRange">
      <DateFields v-model="draft" />
      <button class="btn btn-primary" :disabled="loading">应用日期</button>
      <span v-if="dateMessage" role="alert" style="color:var(--red)">{{ dateMessage }}</span>
    </form>
    <div v-if="error" class="alert alert-error" role="alert">
      <AlertCircle />
      <span>{{ error }}</span>
      <button class="btn btn-sm" style="margin-left: auto;" @click="load">重试</button>
    </div>

    <div v-else-if="loading" class="card empty-state" role="status">正在加载风险概览…</div>
    <template v-else-if="stats">
    <div v-if="!stats.totalTasks" class="alert alert-info">
      <span>该时段没有任务，请调整日期或在文件工作台、桌面端清理文件后同步脱敏摘要。</span>
      <button v-if="user.permissions.includes('task:create')" class="btn btn-sm" style="margin-left:auto" @click="emit('navigate','workspace')">前往文件工作台</button>
    </div>
    <section class="summary" aria-label="任务摘要">
      <strong><ListChecks />{{ user.dataScope === 'SELF' ? '我的任务' : '全部任务' }} {{ stats.totalTasks }}</strong>
      <div class="summary-chips">
        <span><i class="dot" style="background:var(--ink)" />命中文件 <b>{{ stats.hitFiles }}</b></span>
        <span><i class="dot" style="background:var(--aqua)" />已清理 <b>{{ stats.cleanedFiles }}</b></span>
        <span><i class="dot" style="background:#eb5972" />失败 <b>{{ stats.failedFiles }}</b></span>
        <span><i class="dot" style="background:var(--dim)" />跳过 <b>{{ stats.skippedFiles }}</b></span>
      </div>
      <button v-if="user.permissions.includes('task:create')" class="btn btn-soft btn-sm summary-cta" @click="emit('navigate','workspace')"><FolderOpen /> 文件工作台 <ArrowUpRight /></button>
    </section>
    <div class="dashboard-grid">
    <section class="card card-table trend-panel">
    <div class="kpi-grid">
      <button type="button"
        v-for="k in kpis"
        :key="k.label"
        class="kpi-card"
        :style="{ '--kpi-tone': k.color }"
        @click="emit('navigate', 'tasks', { ...range, metric: k.metric })"
      >
        <div class="kpi-top">
          <span class="kpi-icon" :style="{ color: k.color, background: `color-mix(in srgb, ${k.color} 12%, transparent)` }"><component :is="k.icon" /></span>
          {{ k.label }}<ArrowUpRight />
        </div>
        <div class="kpi-value">{{ k.value }}</div>
        <div class="kpi-hint">{{ k.hint }}</div>
      </button>
    </div>

      <div class="plot-head">
        <h2>检测与清理趋势</h2>
        <span><i class="dot" style="background: var(--ink)" />命中文件</span>
        <span><i class="dot" style="background: var(--aqua)" />已清理</span>
        <div v-glide class="plot-switch glide" role="group" aria-label="趋势图类型">
          <button aria-label="折线图" title="折线图" :aria-pressed="!bars" @click="bars=false; hoverIdx=null"><ChartLine /></button>
          <button aria-label="柱状图" title="柱状图" :aria-pressed="bars" @click="bars=true; hoverIdx=null"><ChartColumn /></button>
        </div>
      </div>
        <div v-if="stats.totalTasks && trend.length" class="chart-plot">
          <svg role="img" aria-label="每日命中文件数与已清理文件数" viewBox="-40 -10 660 205" @mouseleave="hoverIdx = null">
            <defs>
              <linearGradient id="mtArea" x1="0" x2="0" y1="0" y2="1">
                <stop stop-color="#3566ed" stop-opacity="0.16" />
                <stop offset="1" stop-color="#3566ed" stop-opacity="0" />
              </linearGradient>
              <linearGradient id="mtCleanArea" x1="0" x2="0" y1="0" y2="1">
                <stop stop-color="#009886" stop-opacity="0.12" />
                <stop offset="1" stop-color="#009886" stop-opacity="0" />
              </linearGradient>
            </defs>
            <g v-for="n in 5" :key="n">
              <line x1="0" x2="600" :y1="42 * (n - 1)" :y2="42 * (n - 1)" stroke="var(--line-strong)" stroke-dasharray="2 4" />
              <text x="-10" :y="42 * (n - 1) + 4" text-anchor="end">{{ Math.round((peak * (5 - n)) / 4) }}</text>
            </g>
            <g v-if="bars" class="draw-bars">
              <g v-for="(p, i) in trend" :key="p.date">
                <rect :x="tx(i)-barWidth" :y="ty(p.hit)" :width="barWidth" :height="168-ty(p.hit)" rx="4" fill="var(--ink)" />
                <rect :x="tx(i)" :y="ty(p.cleaned)" :width="barWidth" :height="168-ty(p.cleaned)" rx="4" fill="var(--aqua)" />
              </g>
            </g>
            <g v-else class="draw-lines">
              <path v-if="trend.length > 1" :d="lines.hit + ' V168 H' + tx(0) + ' Z'" fill="url(#mtArea)" />
              <path v-if="trend.length > 1" :d="lines.cleaned + ' V168 H' + tx(0) + ' Z'" fill="url(#mtCleanArea)" />
              <path :d="lines.hit" stroke="var(--ink)" stroke-width="2.4" fill="none" />
              <path :d="lines.cleaned" stroke="var(--aqua)" stroke-dasharray="5 3" stroke-width="2" fill="none" />
              <g v-for="(p, i) in trend" :key="p.date">
                <template v-if="trend.length <= 14 || hoverIdx === i">
                  <circle :cx="tx(i)" :cy="ty(p.hit)" :r="hoverIdx === i ? 5 : 3" fill="var(--ink)" stroke="var(--panel)" stroke-width="1.5" />
                  <circle :cx="tx(i)" :cy="ty(p.cleaned)" :r="hoverIdx === i ? 4 : 2" fill="var(--aqua)" stroke="var(--panel)" stroke-width="1" />
                </template>
              </g>
            </g>
            <g v-for="(p, i) in trend" :key="p.date">
              <line v-if="hoverIdx===i" :x1="tx(i)" :x2="tx(i)" y1="0" y2="168" stroke="var(--dim)" opacity=".45" stroke-dasharray="3 3" />
              <text v-if="showDate(i)" :x="tx(i)" y="190" text-anchor="middle">{{ p.date }}</text>
              <rect
                :x="i * stepX"
                y="0"
                :width="stepX"
                height="175"
                fill="transparent"
                @pointerenter="hoverIdx = i" @click="hoverIdx = i"
              />
            </g>
          </svg>
          <div v-if="hoverIdx !== null && trend[hoverIdx]" class="chart-tip">
            <strong>{{ trend[hoverIdx].date }}</strong> · 扫描 {{ trend[hoverIdx].scanned }} · 命中 {{ trend[hoverIdx].hit }} · 清理 {{ trend[hoverIdx].cleaned }}
          </div>
        </div>
        <div v-else class="empty-state">暂无趋势数据</div>
    </section>
    <section class="card risk-panel">
      <div class="risk-head">
        <h2>风险等级分布</h2>
        <button aria-label="查看命中任务" title="查看命中任务" @click="emit('navigate','tasks',{ ...range, metric:'HIT' })"><ArrowUpRight /></button>
      </div>
      <div class="risk-hero">
        <div class="donut-wrap" aria-hidden="true">
          <svg viewBox="0 0 92 92" width="94" height="94">
            <circle cx="46" cy="46" r="36" fill="none" stroke="var(--rail)" stroke-width="10" />
            <circle
              v-for="seg in donutSegments"
              :key="seg.label"
              cx="46" cy="46" r="36"
              fill="none"
              :stroke="seg.color"
              stroke-width="10"
              stroke-linecap="round"
              :stroke-dasharray="seg.dash"
              :stroke-dashoffset="seg.offset"
              transform="rotate(-90 46 46)"
            />
          </svg>
          <span class="donut-center">{{ riskTotal.toLocaleString() }}</span>
        </div>
        <div class="risk-total">
          <strong>{{ riskTotal.toLocaleString() }}</strong>
          <span>个风险文件</span>
          <div class="bar-track" aria-hidden="true">
            <i v-for="item in riskDist" :key="item.label" :style="{flex:item.count, background:item.color}" />
          </div>
        </div>
      </div>
      <div class="risk-tiles">
        <div v-for="item in riskDist" :key="item.label">
          <span><i class="dot" :style="{background:item.color}" />{{ item.label }}</span>
          <strong>{{ item.count }}</strong>
          <small>{{ riskTotal ? ((item.count * 100) / riskTotal).toFixed(1) + '%' : '—' }}</small>
        </div>
      </div>
    </section>
    <div class="card card-table recent-tasks">
      <div class="card-head">
        <h2>最近清理任务</h2>
        <button class="btn btn-ghost btn-sm" @click="emit('navigate', 'tasks', { ...range })">
          全部记录 <ArrowRight />
        </button>
      </div>
      <div class="table-wrap">
        <table class="task-table">
          <thead>
            <tr>
              <th>任务编号</th>
              <th>完成时间</th>
              <th>提交人</th>
              <th>格式</th>
              <th>规则版本</th>
              <th>扫描 / 命中 / 清理</th>
              <th>残留高风险</th>
              <th>状态</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="t in recentTasks" :key="t.id" class="clickable" @click="emit('open-task', t.id, { ...range })">
              <td class="mono code-link">{{ t.displayId }}</td>
              <td :title="formatTime(t.completedAt)">{{ formatTime(t.completedAt).slice(5) }}</td>
              <td>{{ t.username }}</td>
              <td><span class="pill pill-muted">{{ t.primaryFormat }}</span></td>
              <td class="mono">v{{ t.ruleVersionNumber }}</td>
              <td>{{ t.scannedFiles }} / {{ t.hitFiles }} / {{ t.cleanedFiles }}</td>
              <td>
                <span :class="t.highRiskAfter > 0 ? 'pill pill-red' : 'pill pill-green'">
                  {{ t.highRiskAfter }}
                </span>
              </td>
              <td><span class="pill" :class="statusClass(t.primaryStatus)">{{ statusLabel(t.primaryStatus) }}</span></td>
              <td><button class="detail-link" @click.stop="emit('open-task', t.id, { ...range })">详情<ChevronRight /></button></td>
            </tr>
            <tr v-if="!recentTasks.length && !loading">
              <td colspan="9" class="empty-state">暂无任务记录，使用文件工作台或桌面端清理文件后即可同步上报。</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
    <section class="card card-table fields">
      <div class="card-head">
        <h2>高频字段</h2>
        <div class="field-legend">
          <span><i class="dot" style="background: var(--ink)" />已清理</span>
          <span><i class="dot" style="background: #ffb856" />残留</span>
        </div>
      </div>
      <div v-if="!stats.fieldDistribution?.length" class="empty-state">该时段没有字段统计</div>
      <div v-for="f in stats.fieldDistribution.slice(0, 5)" :key="f.fieldKey" class="bar-row">
        <span>{{ f.fieldLabel }}</span>
        <strong>{{ f.cleanedCount }} / {{ f.hitCount }}</strong>
        <div class="bar-track">
          <div class="bar-clean" :style="{width: f.hitCount ? (f.cleanedCount / f.hitCount * 100)+'%' : '0%'}" />
          <div class="bar-left" :style="{width: f.hitCount ? (f.residualCount / f.hitCount * 100)+'%' : '0%'}" />
        </div>
      </div>
    </section>
    </div>
    </template>
  </div>
</template>

<style scoped>
.heading, .period, .summary, .summary button, .summary strong, .plot-head, .plot-head span, .risk-head, .risk-tiles span {
  display: flex; align-items: center; gap: 8px;
}
.heading { flex-wrap: wrap; gap: 16px; }
.period { margin: 0; padding-left: 16px; border-left: 1px solid var(--line-strong); font-size: 13px; color: var(--dim); }
.custom-range { margin: 0 0 18px; animation: fadeUp .25s var(--ease); }
.summary { box-shadow:var(--shadow); border: 1px solid var(--line); background: var(--panel); border-radius: var(--radius); min-height: 46px;
  padding: 7px 16px; margin-bottom: 14px; gap: 14px; font-size: 13px; color: var(--dim); }
.summary strong, .summary b { color: var(--text); }
.summary b { margin-left: 3px; font-weight: 680; }
.summary strong { border-right: 1px solid var(--line); padding-right: 16px; font-size: 13.5px; }
.summary-chips { display: flex; align-items: center; gap: 7px; flex-wrap: wrap; }
.summary-chips span {
  display: inline-flex; align-items: center; gap: 6px; padding: 3px 10px; border-radius: 7px;
  background: var(--subtle); border: 1px solid var(--line); font-size: 12px;
}
.summary-cta { margin-left: auto; }
.summary-cta :last-child { transition: transform .25s var(--spring); }
.summary-cta:hover :last-child { transform: translate(2px,-2px); }
.dashboard-grid { display: grid; grid-template-columns: minmax(0,2.22fr) minmax(320px,1fr); gap: 14px; align-items: start; }
.trend-panel { align-self: stretch; display: flex; flex-direction: column; }
.trend-panel .kpi-grid { gap: 0; margin: 0; border-bottom: 1px solid var(--line); }
.trend-panel .kpi-card {
  padding: 13px clamp(12px,1.4vw,20px); border: 0; box-shadow: none; border-radius: 0;
  position: relative; background: transparent; overflow-wrap: anywhere; transform: none;
}
.trend-panel .kpi-card + .kpi-card { border-left: 1px solid var(--line); }
.kpi-card::after, .kpi-card::before { content: ''; position: absolute; inset: 0; pointer-events: none; }
.kpi-card::before { background: linear-gradient(transparent, color-mix(in srgb, var(--kpi-tone, var(--ink)) 10%, transparent)); opacity: 0; transition: opacity .28s; }
.kpi-card::after { top: auto; height: 3px; background: var(--kpi-tone, var(--ink)); transform: scaleX(0); transition: transform .32s var(--spring); }
.kpi-card:is(:hover,:focus-visible)::after { transform: scaleX(1); }
.kpi-card:is(:hover,:focus-visible)::before { opacity: 1; }
.kpi-card:focus-visible { outline-offset: -4px; }
.kpi-top { justify-content: flex-start; gap: 8px; font-size: 12.5px; font-weight: 620; }
.kpi-icon {
  width: 26px; height: 26px; border-radius: 7px; display: inline-grid; place-items: center; flex-shrink: 0;
}
.kpi-top > svg:last-child { margin-left: auto; opacity: 0; transform: translate(-4px,4px); transition: .26s var(--ease); }
.kpi-card:is(:hover,:focus-visible) .kpi-top { color: var(--accent); }
.kpi-card:is(:hover,:focus-visible) > .kpi-top > svg:last-child { opacity: 1; transform: none; }
.field-legend { display: flex; align-items: center; gap: 12px; font-size: 12px; color: var(--dim); }
.field-legend span { display: inline-flex; align-items: center; gap: 5px; }
.kpi-value { font-size: clamp(24px,2.2vw,32px); margin: 3px 0; }
.plot-head { margin: 12px 18px 2px; font-size: 12px; color: var(--dim); gap: 14px; }
.plot-head h2 { color: var(--text); margin-right: auto; }
h2 { font-size: 15px; margin: 0; }
.plot-switch { border: 1px solid var(--line); border-radius: 8px; padding: 2px; }
.plot-switch[data-ready]::before { border-radius: 6px; }
.plot-switch button { display: grid; place-items: center; padding: 4px 7px; }
.chart-plot { position: relative; padding: 8px 16px 12px; margin-block: auto; }
.chart-plot svg { display: block; width: 100%; max-height: 205px; }
.chart-plot text { fill: var(--dim); font-size: 10px; }
.chart-tip { position: absolute; top: 0; left: 50%; transform: translateX(-50%); white-space: nowrap; font-size: 12px;
  background: var(--panel); border: 1px solid var(--line-strong); box-shadow: 0 6px 20px #10182a24; padding: 5px 12px; border-radius: 8px; pointer-events: none; }
.draw-bars { transform-origin: 0 168px; animation: grow .42s var(--ease); }
.draw-lines { animation: reveal .58s var(--ease); }
.risk-panel { align-self:stretch; display:flex; flex-direction:column; padding:16px 18px; gap:12px; }
.risk-head { justify-content:space-between; }
.risk-head button { display:grid; place-items:center; width:30px; height:30px; border-radius:8px; background:var(--rail); }
.risk-head button:hover { color:var(--accent); transform:translate(1px,-1px); }
.risk-hero { display: flex; align-items: center; gap: 15px; margin: 0; }
.donut-wrap { position: relative; width: 82px; height: 82px; flex-shrink: 0; display: grid; place-items: center; }
.donut-wrap svg { display: block; width: 82px; height: 82px; }
.donut-center { position: absolute; font-size: 18px; font-weight: 740; letter-spacing: -.03em; color: var(--text); }
.risk-total { flex: 1; min-width: 0; color:var(--dim); font-size:12.5px; }
.risk-total strong { font-size:28px; color:var(--text); margin-right:5px; letter-spacing: -.03em; }
.risk-total .bar-track { height:9px; margin-top:8px; gap: 3px; background: var(--rail); padding: 2px; }
.risk-total .bar-track i { border-radius: 99px; }
.risk-tiles { flex:1; display:grid; }
.risk-tiles > div { display:grid; grid-template-columns:1fr auto 62px; align-items:center; padding:9px 0; border-top:1px solid var(--line); }
.risk-tiles small { justify-self:end; background:var(--subtle); border: 1px solid var(--line); padding:2px 7px; border-radius:6px; text-align:right; color:var(--dim); font-size:12px; }
.risk-tiles strong { font-size:16px; }
.fields .card-head { min-height: 46px; color: var(--dim); font-size: 12px; }
.fields h2 { color: var(--text); }
.bar-row { display: grid; grid-template-columns: 1fr auto; gap: 7px; margin: 12px 18px; font-size: 13px; }
.bar-row strong { color: var(--text-soft); font-weight: 550; }
.bar-track { grid-column: 1/-1; background: var(--rail); display: flex; height: 6px; border-radius: 6px; overflow: hidden;
  transform-origin: left; animation: fill-bar .52s var(--ease); }
.bar-clean { background: var(--ink); }
.bar-left { background: #ffb856; }
.recent-tasks .task-table :is(td,th) { padding: 9.5px 10px; }
.recent-tasks .task-table :is(td,th):first-child { padding-left: 18px; }
@keyframes fill-bar { from { transform: scaleX(.1); } }
@keyframes reveal { from { clip-path: inset(0 100% 0 0); } to { clip-path: inset(0); } }
@keyframes grow { from { transform: scaleY(.22); opacity: .3; } }
@media(max-width: 1270px) {
  .recent-tasks tr > :nth-child(5) { display: none; }
  .risk-panel { padding: 18px; }
}
@media(max-width: 1080px) {
  .dashboard-grid { grid-template-columns: minmax(0,1fr) minmax(0,1fr); }
  .trend-panel, .recent-tasks { grid-column: 1/-1; }
  .trend-panel .kpi-grid { grid-template-columns: repeat(4,minmax(0,1fr)); }
  .risk-panel { min-height: 310px; grid-row: 2; }
  .fields { grid-row: 2; }
}
@media(max-width: 720px) {
  .heading { gap: 4px 14px; }
  .period { padding: 0; border: 0; font-size: 12px; }
  .summary { flex-wrap: wrap; gap: 10px 16px; padding: 12px 15px; font-size: 12px; margin-bottom: 14px; }
  .summary strong { border: 0; }
  .summary span { order: 1; }
  .summary button { padding: 0; }
  .dashboard-grid { grid-template-columns: minmax(0,1fr); gap: 14px; }
  .fields { grid-row: auto; }
  .risk-panel { min-height:0; gap:14px; }
  .trend-panel .kpi-grid { grid-template-columns: repeat(2,minmax(0,1fr)); }
  .trend-panel .kpi-card { padding: 13px; }
  .trend-panel .kpi-card:nth-child(3) { border-left: 0; }
  .trend-panel .kpi-card:nth-child(n+3) { border-top: 1px solid var(--line); }
  .kpi-value { font-size: 25px; }
  .kpi-hint { font-size: 11px; }
  .plot-head { flex-wrap: wrap; gap: 9px; margin: 13px; }
  .plot-head h2 { font-size: 14px; }
  .plot-head span { gap: 4px; font-size: 11px; }
  .plot-switch button { padding: 5px; }
  .chart-plot { padding: 10px; }
  .chart-plot text { font-size: 19px; }
  .chart-tip { font-size: 11px; }
  .recent-tasks .task-table :is(td,th) { padding-inline: 6px; }
  .head-actions .btn { padding-inline: 12px; }
}
@media(max-width: 410px) {
  .range-picker button { font-size: 12px; padding-inline: 7px; }
  .risk-panel { padding: 14px; }
}
</style>
