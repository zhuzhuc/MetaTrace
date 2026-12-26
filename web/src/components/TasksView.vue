<script setup lang="ts">
import SearchField from './SearchField.vue'
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { RefreshCw, ChevronRight, AlertCircle, X, FileCheck2 } from 'lucide-vue-next'
import DateFields from './DateFields.vue'
import { bounds, dateError } from '../utils/calendar'
import { api, ApiError } from '../api/client'
import type { AuditEvent, TaskDetail, TaskListItem, UserProfile } from '../types'
import { formatTime, riskClass, riskLabel, statusClass, statusLabel } from '../utils/format'

const props = defineProps<{
  user: UserProfile
  initialFilter?: Record<string, string>
  openTaskId?: number | null
}>()
const emit = defineEmits<{ (e: 'clear-open-task'): void }>()

const metric = ref(props.initialFilter?.metric ?? '')
const range = ref({start: props.initialFilter?.start ?? '', end: props.initialFilter?.end ?? ''})
const q = ref('')
const filterUser = ref('')
const format = ref('')
const ruleVersion = ref<number | ''>('')
const risk = ref('')
const status = ref('')
const page = ref(0)
const size = 15

const loading = ref(false)
const error = ref('')
const items = ref<TaskListItem[]>([])
const total = ref(0)
const totalPages = ref(0)

const detailLoading = ref(false)
const detail = ref<TaskDetail | null>(null)
const submission = ref<AuditEvent>()
const auditError = ref('')
async function showSubmission(taskId: number) {
  auditError.value = ''
  try {
    const { items } = await api.auditEvents({ taskId, size: 1 })
    if (detail.value?.summary.id !== taskId) return
    submission.value = items[0]
    if (!submission.value) auditError.value = '未找到上报事件'
  } catch (e) {
    if (detail.value?.summary.id === taskId) auditError.value = e instanceof ApiError ? e.message : '未能读取审计事件'
  }
}

let requestId = 0
async function load() {
  const id = ++requestId
  error.value = dateError(range.value)
  loading.value = !error.value
  if (error.value) { items.value = []; total.value = totalPages.value = 0; return }
  try {
    const res = await api.tasks({
      ...bounds(range.value),
      metric: metric.value,
      q: q.value,
      username: props.user.dataScope !== 'SELF' ? filterUser.value : undefined,
      format: format.value,
      ruleVersion: ruleVersion.value,
      risk: risk.value,
      status: status.value,
      page: page.value,
      size,
    })
    if (id !== requestId) return
    items.value = res.items
    total.value = res.total
    totalPages.value = res.totalPages
  } catch (e) {
    if (id !== requestId) return
    items.value = []
    total.value = totalPages.value = 0
    error.value = e instanceof ApiError ? e.message : '加载任务记录失败'
  } finally {
    if (id === requestId) loading.value = false
  }
}

async function openDetail(id: number) {
  detailLoading.value = true
  submission.value = undefined
  auditError.value = ''
  try {
    detail.value = await api.taskDetail(id)
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '获取任务详情失败'
  } finally {
    detailLoading.value = false
  }
}

function resetFilters() {
  metric.value = ''
  range.value = { start: '', end: '' }
  q.value = ''
  filterUser.value = ''
  format.value = ''
  ruleVersion.value = ''
  risk.value = ''
  status.value = ''
  page.value = 0
  load()
}

watch(() => props.openTaskId, (id) => {
  if (id) {
    openDetail(id)
    emit('clear-open-task')
  }
}, { immediate: true })

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && detail.value) detail.value = null
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  load()
})
onUnmounted(() => window.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1>{{ props.user.dataScope === 'SELF' ? '我的清理任务' : '全平台任务记录' }}</h1>
        <p class="page-sub">
          {{ props.user.dataScope === 'SELF' ? '仅展示当前账号从桌面端或文件工作台上报的脱敏清理记录' : '按账号、格式、风险与清理状态检索所有终端上报的脱敏摘要' }}
        </p>
      </div>
      <div class="head-actions">
        <button class="btn" :disabled="loading" @click="load"><RefreshCw /> 刷新</button>
      </div>
    </div>

    <div v-if="error" class="alert alert-error">
      <AlertCircle />
      <span>{{ error }}</span>
    </div>

    <div class="card card-table">
      <div class="toolbar">
        <DateFields v-model="range" />
        <select v-model="metric" aria-label="统计指标" class="select" @change="page = 0; load()">
          <option value="">全部指标</option>
          <option value="SCANNED">已扫描文件</option>
          <option value="HIGH_BEFORE">命中高风险</option>
          <option value="HIGH_AFTER">残留高风险</option>
          <option value="HIT">清理率 · 全部命中</option>
        </select>
        <input v-model.number="ruleVersion" type="number" min="1" class="input" aria-label="规则版本" placeholder="规则版本" style="width:106px" @keyup.enter="page = 0; load()" />
        <SearchField v-model="q" placeholder="搜索任务 UUID / 格式" @search="page = 0; load()" />
        <input
          v-if="props.user.dataScope !== 'SELF'"
          v-model="filterUser"
          class="input"
          style="width: 150px;"
          placeholder="按账号筛选"
          @keyup.enter="page = 0; load()"
        />
        <select v-model="format" class="select" @change="page = 0; load()">
          <option value="">全部格式</option>
          <option value="DOCX">DOCX</option>
          <option value="XLSX">XLSX</option>
          <option value="PPTX">PPTX</option>
          <option value="PDF">PDF</option>
          <option value="JPEG">JPEG</option>
          <option value="PNG">PNG</option>
          <option value="MIXED">MIXED (混合)</option>
        </select>
        <select v-model="risk" class="select" @change="page = 0; load()">
          <option value="">全部风险</option>
          <option value="HIGH">高风险</option>
          <option value="MEDIUM">中风险</option>
          <option value="LOW">低风险</option>
          <option value="NONE">无风险</option>
        </select>
        <select v-model="status" class="select" @change="page = 0; load()">
          <option value="">全部状态</option>
          <option value="CLEANED">已清理</option>
          <option value="PARTIAL">部分清理</option>
          <option value="UNTOUCHED">未处理</option>
          <option value="NO_HIT">未命中</option>
          <option value="FAILED">失败</option>
        </select>
        <button class="btn btn-primary btn-sm" @click="page = 0; load()">查询</button>
        <button class="btn btn-sm" @click="resetFilters">重置</button>
      </div>

      <div v-if="loading || detailLoading" class="empty-state" role="status">正在加载任务…</div>
      <div v-else-if="!error || items.length" class="table-wrap">
        <table class="task-table">
          <thead>
            <tr>
              <th>任务编号</th>
              <th>完成时间</th>
              <th>提交账号</th>
              <th>格式</th>
              <th>规则</th>
              <th>扫描</th>
              <th>命中</th>
              <th>彻底清理</th>
              <th>原最高风险</th>
              <th>残留高风险</th>
              <th>结果状态</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="t in items" :key="t.id" class="clickable" @click="openDetail(t.id)">
              <td class="mono code-link">{{ t.displayId }}</td>
              <td>{{ formatTime(t.completedAt) }}</td>
              <td>{{ t.userDisplayName }} <span style="color: var(--dim);">({{ t.username }})</span></td>
              <td><span class="pill pill-muted">{{ t.primaryFormat }}</span></td>
              <td class="mono">v{{ t.ruleVersionNumber }}</td>
              <td>{{ t.scannedFiles }}</td>
              <td>{{ t.hitFiles }}</td>
              <td>{{ t.cleanedFiles }}</td>
              <td><span class="pill" :class="riskClass(t.primaryRiskBefore)">{{ riskLabel(t.primaryRiskBefore) }}</span></td>
              <td><span :class="t.highRiskAfter > 0 ? 'pill pill-red' : 'pill pill-green'">{{ t.highRiskAfter }}</span></td>
              <td><span class="pill" :class="statusClass(t.primaryStatus)">{{ statusLabel(t.primaryStatus) }}</span></td>
              <td><button class="detail-link" @click.stop="openDetail(t.id)">详情<ChevronRight /></button></td>
            </tr>
            <tr v-if="!items.length && !loading && !error">
              <td colspan="12" class="empty-state">没有符合条件的任务记录</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="pagination">
        <span>共 {{ total }} 条记录 · 第 {{ page + 1 }} / {{ Math.max(1, totalPages) }} 页</span>
        <div style="display: flex; gap: 8px;">
          <button class="btn btn-sm" :disabled="page <= 0" @click="page--; load()">上一页</button>
          <button class="btn btn-sm" :disabled="page + 1 >= totalPages" @click="page++; load()">下一页</button>
        </div>
      </div>
    </div>

    <!-- Task Detail Modal -->
    <div v-if="detail" class="modal-mask" @click.self="detail = null">
      <div class="modal-box wide" role="dialog" aria-modal="true" :aria-label="detail.summary.displayId + ' 任务脱敏详情'">
        <div class="modal-head">
          <div style="display: flex; align-items: center; gap: 10px;">
            <FileCheck2 style="color: var(--accent);" />
            <h3>{{ detail.summary.displayId }} · 任务脱敏详情</h3>
            <span class="pill" :class="statusClass(detail.summary.primaryStatus)">{{ statusLabel(detail.summary.primaryStatus) }}</span>
          </div>
          <button class="btn btn-ghost btn-sm" aria-label="关闭" @click="detail = null"><X /></button>
        </div>

        <div class="detail-kv">
          <div class="detail-item"><span>任务 UUID</span><strong class="mono">{{ detail.summary.taskUuid }}</strong></div>
          <div class="detail-item"><span>提交账号</span><strong>{{ detail.summary.userDisplayName }} ({{ detail.summary.username }})</strong></div>
          <div class="detail-item"><span>生效规则版本</span><strong class="mono">v{{ detail.summary.ruleVersionNumber }}</strong></div>
          <div class="detail-item"><span>完成时间</span><strong>{{ formatTime(detail.summary.completedAt) }}</strong></div>
          <div class="detail-item"><span>文件统计</span><strong>扫描 {{ detail.summary.scannedFiles }} · 命中 {{ detail.summary.hitFiles }} · 清理 {{ detail.summary.cleanedFiles }} · 失败/跳过 {{ detail.summary.failedFiles + detail.summary.skippedFiles }}</strong></div>
          <div class="detail-item"><span>风险变化（高/中/低）</span><strong>{{ detail.summary.highRiskBefore }}/{{ detail.mediumRiskBefore }}/{{ detail.lowRiskBefore }} → {{ detail.summary.highRiskAfter }}/{{ detail.mediumRiskAfter }}/{{ detail.lowRiskAfter }}</strong></div>
        </div>

        <h4 style="margin: 16px 0 8px; font-size: 13.5px; color: var(--text-soft);">分组处理明细（仅聚合计数，不含文件名与路径）</h4>
        <div class="table-wrap" style="border: 1px solid var(--line); border-radius: 10px; margin-bottom: 14px;">
          <table>
            <thead>
              <tr>
                <th>格式</th>
                <th>检测状态</th>
                <th>清理结果</th>
                <th>清理前风险</th>
                <th>复检后风险</th>
                <th>文件数</th>
                <th>错误码</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(g, i) in detail.summaryItems" :key="i">
                <td><span class="pill pill-muted">{{ g.fileFormat }}</span></td>
                <td>{{ g.detectStatus }}</td>
                <td><span class="pill" :class="statusClass(g.cleanOutcome)">{{ statusLabel(g.cleanOutcome) }}</span></td>
                <td><span class="pill" :class="riskClass(g.riskBefore)">{{ riskLabel(g.riskBefore) }}</span></td>
                <td><span class="pill" :class="riskClass(g.riskAfter)">{{ riskLabel(g.riskAfter) }}</span></td>
                <td><strong>{{ g.fileCount }}</strong></td>
                <td class="mono">{{ g.errorCode || '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <template v-if="detail.fieldStats.length">
          <h4 style="margin: 14px 0 8px; font-size: 13.5px; color: var(--text-soft);">元数据字段类别统计（仅计数，不含原值）</h4>
          <div class="table-wrap" style="border: 1px solid var(--line); border-radius: 10px;">
            <table>
              <thead>
                <tr>
                  <th>字段名称</th>
                  <th>命中次数</th>
                  <th>已清除次数</th>
                  <th>残留次数</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="f in detail.fieldStats" :key="f.fieldKey">
                  <td><strong>{{ f.fieldLabel }}</strong> <span class="mono" style="color: var(--dim);">({{ f.fieldKey }})</span></td>
                  <td>{{ f.hitCount }}</td>
                  <td style="color: var(--green);">{{ f.cleanedCount }}</td>
                  <td :style="{ color: f.residualCount > 0 ? 'var(--amber)' : 'var(--dim)' }">{{ f.residualCount }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>

        <div v-if="submission" class="detail-item" style="margin-top: 14px;" role="status">
          <span>上报事件 #{{ submission.id }} · {{ formatTime(submission.createdAt) }}</span>
          <strong>{{ submission.actorUsername }} · {{ submission.reason }}</strong>
          <span>请求编号 {{ submission.requestId || '—' }}</span>
        </div>
        <div v-if="auditError" role="alert" class="alert alert-error">{{ auditError }}</div>
        <div class="modal-foot">
          <button v-if="user.permissions.includes('audit:read')" class="btn btn-ghost"
                  @click="showSubmission(detail.summary.id)">查看上报事件</button>
          <button class="btn" @click="detail = null">关闭</button>
        </div>
      </div>
    </div>
  </div>
</template>
