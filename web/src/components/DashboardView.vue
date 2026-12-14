<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  ScanLine, ShieldAlert, AlertTriangle, CircleCheck,
  CalendarDays, RefreshCw, ArrowRight, ChevronRight, AlertCircle
} from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { StatsResponse, TaskListItem, UserProfile } from '../types'
import { formatTime, riskClass, riskLabel, statusClass, statusLabel } from '../utils/format'

const props = defineProps<{ user: UserProfile }>()
const emit = defineEmits<{
  (e: 'navigate', tab: string, filter?: Record<string, string>): void
  (e: 'open-task', taskId: number): void
}>()

const days = ref(7)
const loading = ref(false)
const error = ref('')
const stats = ref<StatsResponse | null>(null)
const recentTasks = ref<TaskListItem[]>([])
const hoverIdx = ref<number | null>(null)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [s, t] = await Promise.all([
      api.stats(days.value),
      api.tasks({ page: 0, size: 6 }),
    ])
    stats.value = s
    recentTasks.value = t.items
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '加载风险概览失败'
  } finally {
    loading.value = false
  }
}

watch(days, load)
onMounted(load)

const kpis = computed(() => {
  const s = stats.value
  return [
    {
      label: '扫描文件数',
      value: s ? s.scannedFiles.toLocaleString() : '—',
      hint: s ? `任务 ${s.totalTasks} 次 · 失败/跳过 ${s.failedFiles + s.skippedFiles}` : '',
      icon: ScanLine,
      color: '#93aaff',
      bg: 'rgba(147, 170, 255, 0.14)',
      filter: {} as Record<string, string>,
    },
    {
      label: '高风险命中',
      value: s ? s.highRiskBefore.toLocaleString() : '—',
      hint: s ? `总命中 ${s.hitFiles} 个文件` : '',
      icon: ShieldAlert,
      color: '#ff859d',
      bg: 'rgba(255, 133, 157, 0.14)',
      filter: { risk: 'HIGH' } as Record<string, string>,
    },
    {
      label: '残留高风险',
      value: s ? s.highRiskAfter.toLocaleString() : '—',
      hint: s ? `部分清理 ${s.partialFiles} · 未处理 ${s.untouchedFiles}` : '',
      icon: AlertTriangle,
      color: '#ffbf71',
      bg: 'rgba(255, 191, 113, 0.14)',
      filter: { status: 'PARTIAL' } as Record<string, string>,
    },
    {
      label: '彻底清理率',
      value: s ? (s.cleanRate !== null ? `${s.cleanRate.toFixed(1)}%` : '暂无数据') : '—',
      hint: s ? `复检无残留 ${s.cleanedFiles} / 命中 ${s.hitFiles}` : '',
      icon: CircleCheck,
      color: '#58dfb9',
      bg: 'rgba(88, 223, 185, 0.14)',
      filter: { status: 'CLEANED' } as Record<string, string>,
    },
  ]
})

const trend = computed(() => stats.value?.trend ?? [])
const peak = computed(() => {
  const m = Math.max(4, ...trend.value.map(t => Math.max(t.hit, t.scanned)))
  return Math.ceil(m / 4) * 4
})
const tx = (i: number) => (trend.value.length <= 1 ? 300 : (i * 600) / (trend.value.length - 1))
const ty = (v: number) => 168 - (v * 168) / peak.value
function poly(key: 'hit' | 'cleaned') {
  return trend.value.map((p, i) => `${tx(i)},${ty(p[key])}`).join(' ')
}

const riskDist = computed(() => {
  const s = stats.value
  if (!s) return { total: 0, items: [] as { label: string; count: number; color: string }[], bg: '#222b44' }
  const items = [
    { label: '高风险', count: s.highRiskBefore, color: '#ff859d' },
    { label: '中风险', count: s.mediumRiskBefore, color: '#ffbf71' },
    { label: '低风险', count: s.lowRiskBefore, color: '#81a7ff' },
  ]
  const total = items.reduce((a, b) => a + b.count, 0)
  if (total === 0) return { total: 0, items, bg: '#222b44' }
  let start = 0
  const stops = items
    .filter(x => x.count > 0)
    .map(x => {
      const a = start
      start += (360 * x.count) / total
      return `${x.color} ${a}deg ${Math.max(a, start - 2)}deg, transparent ${Math.max(a, start - 2)}deg ${start}deg`
    })
  return { total, items, bg: `conic-gradient(${stops.join(',')})` }
})
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1>风险概览</h1>
        <p class="page-sub">
          {{ props.user.dataScope === 'SELF' ? '仅统计本人提交的脱敏任务摘要' : '实时聚合全平台终端上报的脱敏任务摘要（不含原文件与元数据原值）' }}
        </p>
      </div>
      <div class="head-actions">
        <div class="search-box" style="min-width: auto; padding: 0 10px;">
          <CalendarDays />
          <select v-model="days" class="select" style="border: 0; background: transparent; padding: 7px 4px;">
            <option :value="7">近 7 天</option>
            <option :value="14">近 14 天</option>
            <option :value="30">近 30 天</option>
            <option :value="90">近 90 天</option>
          </select>
        </div>
        <button class="btn" :disabled="loading" @click="load">
          <RefreshCw /> {{ loading ? '刷新中...' : '刷新数据' }}
        </button>
      </div>
    </div>

    <div v-if="error" class="alert alert-error">
      <AlertCircle />
      <span>{{ error }}</span>
      <button class="btn btn-sm" style="margin-left: auto;" @click="load">重试</button>
    </div>

    <div class="kpi-grid">
      <div
        v-for="k in kpis"
        :key="k.label"
        class="kpi-card"
        @click="emit('navigate', 'tasks', k.filter)"
      >
        <div class="kpi-top">
          <span>{{ k.label }}</span>
          <div class="kpi-icon" :style="{ background: k.bg, color: k.color }">
            <component :is="k.icon" />
          </div>
        </div>
        <div class="kpi-value">{{ k.value }}</div>
        <div class="kpi-hint">{{ k.hint }}</div>
      </div>
    </div>

    <div class="charts-grid">
      <div class="card">
        <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px;">
          <h2 style="margin: 0; font-size: 15.5px;">每日风险检测与清理趋势</h2>
          <div style="display: flex; gap: 14px; font-size: 12px; color: var(--text-soft);">
            <span style="display: inline-flex; align-items: center; gap: 6px;"><i class="dot" style="background: #91a6ff;" /> 命中文件</span>
            <span style="display: inline-flex; align-items: center; gap: 6px;"><i class="dot" style="background: #58dfb9;" /> 彻底清理</span>
          </div>
        </div>
        <div v-if="trend.length" class="chart-plot">
          <svg viewBox="-40 -10 660 205" @mouseleave="hoverIdx = null">
            <defs>
              <linearGradient id="mtArea" x1="0" x2="0" y1="0" y2="1">
                <stop stop-color="#8b9fff" stop-opacity="0.32" />
                <stop offset="1" stop-color="#8b9fff" stop-opacity="0" />
              </linearGradient>
            </defs>
            <g v-for="n in 5" :key="n">
              <line x1="0" x2="600" :y1="42 * (n - 1)" :y2="42 * (n - 1)" stroke="#26304b" stroke-dasharray="4 4" />
              <text x="-10" :y="42 * (n - 1) + 4" text-anchor="end">{{ Math.round((peak * (5 - n)) / 4) }}</text>
            </g>
            <polygon :points="`0,168 ${poly('hit')} 600,168`" fill="url(#mtArea)" />
            <polyline :points="poly('hit')" stroke="#91a6ff" stroke-width="2.8" fill="none" stroke-linejoin="round" />
            <polyline :points="poly('cleaned')" stroke="#58dfb9" stroke-width="2.8" fill="none" stroke-linejoin="round" />
            <g v-for="(p, i) in trend" :key="p.date">
              <circle :cx="tx(i)" :cy="ty(p.hit)" :r="hoverIdx === i ? 5.5 : 3.2" fill="#151b2b" stroke="#91a6ff" stroke-width="2.3" />
              <circle :cx="tx(i)" :cy="ty(p.cleaned)" :r="hoverIdx === i ? 5.5 : 3.2" fill="#151b2b" stroke="#58dfb9" stroke-width="2.3" />
              <text v-if="i % Math.max(1, Math.ceil(trend.length / 7)) === 0 || i === trend.length - 1" :x="tx(i)" y="190" text-anchor="middle">{{ p.date }}</text>
              <rect
                :x="tx(i) - (600 / Math.max(1, trend.length)) / 2"
                y="0"
                :width="600 / Math.max(1, trend.length)"
                height="175"
                fill="transparent"
                @mouseenter="hoverIdx = i"
              />
            </g>
          </svg>
          <div v-if="hoverIdx !== null && trend[hoverIdx]" class="chart-tip">
            <strong>{{ trend[hoverIdx].date }}</strong> · 扫描 {{ trend[hoverIdx].scanned }} · 命中 {{ trend[hoverIdx].hit }} · 清理 {{ trend[hoverIdx].cleaned }}
          </div>
        </div>
        <div v-else class="empty-state">暂无趋势数据</div>
      </div>

      <div class="card" style="display: flex; flex-direction: column;">
        <h2 style="margin: 0 0 8px; font-size: 15.5px;">风险等级分布 & 高频字段</h2>
        <div class="donut-wrap">
          <div class="donut-ring" :style="{ background: riskDist.bg }">
            <div class="donut-hole">
              <strong>{{ riskDist.total }}</strong>
              <span>命中文件</span>
            </div>
          </div>
          <div class="donut-legend">
            <div v-for="item in riskDist.items" :key="item.label" class="legend-row">
              <i class="dot" :style="{ background: item.color }" />
              <span>{{ item.label }}</span>
              <b>{{ item.count }}</b>
            </div>
          </div>
        </div>

        <div v-if="stats?.fieldDistribution?.length" style="margin-top: 8px; padding-top: 12px; border-top: 1px solid var(--line);">
          <div style="font-size: 12px; color: var(--dim); margin-bottom: 10px;">高频检出元数据类别（清理 / 残留）</div>
          <div v-for="f in stats.fieldDistribution.slice(0, 4)" :key="f.fieldKey" class="bar-row">
            <span>{{ f.fieldLabel }}</span>
            <div class="bar-track">
              <div class="bar-clean" :style="{ width: f.hitCount ? `${(f.cleanedCount / f.hitCount) * 100}%` : '0%' }" />
              <div class="bar-left" :style="{ width: f.hitCount ? `${(f.residualCount / f.hitCount) * 100}%` : '0%' }" />
            </div>
            <span style="text-align: right; color: var(--dim);">{{ f.cleanedCount }}/{{ f.hitCount }}</span>
          </div>
        </div>
      </div>
    </div>

    <div class="card card-table">
      <div class="card-head">
        <h2>最近清理任务</h2>
        <button class="btn btn-ghost btn-sm" @click="emit('navigate', 'tasks')">
          全部记录 <ArrowRight />
        </button>
      </div>
      <div class="table-wrap">
        <table>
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
            <tr v-for="t in recentTasks" :key="t.id" class="clickable" @click="emit('open-task', t.id)">
              <td class="mono code-link">{{ t.displayId }}</td>
              <td>{{ formatTime(t.completedAt) }}</td>
              <td>{{ t.userDisplayName }} <span style="color: var(--dim);">({{ t.username }})</span></td>
              <td><span class="pill pill-muted">{{ t.primaryFormat }}</span></td>
              <td class="mono">v{{ t.ruleVersionNumber }}</td>
              <td>{{ t.scannedFiles }} / {{ t.hitFiles }} / {{ t.cleanedFiles }}</td>
              <td>
                <span :class="t.highRiskAfter > 0 ? 'pill pill-red' : 'pill pill-green'">
                  {{ t.highRiskAfter }}
                </span>
              </td>
              <td><span class="pill" :class="statusClass(t.primaryStatus)">{{ statusLabel(t.primaryStatus) }}</span></td>
              <td><ChevronRight style="color: var(--dim);" /></td>
            </tr>
            <tr v-if="!recentTasks.length && !loading">
              <td colspan="9" class="empty-state">暂无任务记录，使用桌面端登录后清理文件即可同步上报。</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>
</template>
