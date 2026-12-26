<script setup lang="ts">
import SearchField from './SearchField.vue'
import { onMounted, ref } from 'vue'
import { Download, RefreshCw, ShieldAlert, AlertCircle, X, ExternalLink, ShieldBan, KeyRound, Lock, FileCheck2 } from 'lucide-vue-next'
import { vGlide } from '../utils/glide'
import DateFields from './DateFields.vue'
import { bounds, dateError, recent } from '../utils/calendar'
import { api, ApiError } from '../api/client'
import type { AuditEvent, AuditOverview } from '../types'
import { actionLabel, formatTime, roleClass } from '../utils/format'

const emit = defineEmits<{
  (e: 'toast', msg: string, ok?: boolean): void
  (e: 'jump-task', taskId: number): void
  (e: 'jump-rules', version: number): void
}>()

const category = ref('')
const actor = ref('')
const action = ref('')
const outcome = ref('')
const page = ref(0)
const size = 20

const loading = ref(false)
const error = ref('')
const events = ref<AuditEvent[]>([])
const overview = ref<AuditOverview | null>(null)
const total = ref(0)
const totalPages = ref(0)

const showExportModal = ref(false)
const exporting = ref(false)

const range = ref({ start: '', end: '' })
let requestId = 0
function filters() {
  return {
    category: category.value, actor: actor.value.trim(), action: action.value,
    outcome: outcome.value, ...bounds(range.value)
  }
}
const snapshot = ref(filters())

async function load() {
  const id = ++requestId
  error.value = dateError(range.value)
  loading.value = !error.value
  if (error.value) return false
  try {
    const query = filters()
    const [res, ov] = await Promise.all([
      api.auditEvents({ ...query, page: page.value, size }),
      api.auditOverview().catch(() => null),
    ])
    if (id !== requestId) return false
    snapshot.value = query
    events.value = res.items
    total.value = res.total
    totalPages.value = res.totalPages
    if (ov) overview.value = ov
    return true
  } catch (e) {
    if (id !== requestId) return false
    events.value = []
    total.value = totalPages.value = 0
    error.value = e instanceof ApiError ? e.message : '加载审计日志失败'
  } finally {
    if (id === requestId) loading.value = false
  }
}

function switchCategory(cat: string) {
  category.value = cat
  page.value = 0
  load()
}

function quickFilterAction(act: string) {
  action.value = action.value === act ? '' : act
  category.value = ''
  page.value = 0
  load()
}

async function prepareExport() {
  page.value = 0
  if (await load()) {
    if (total.value === 0) emit('toast', '没有符合条件的审计事件', false)
    else showExportModal.value = true
  }
}

async function confirmExport() {
  if (exporting.value) return
  exporting.value = true
  error.value = ''
  try {
    const csv = await api.exportAuditCsv(snapshot.value)
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `metatrace-audit-${recent(1).end}.csv`
    document.body.appendChild(a)
    a.click()
    a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 15000)
    showExportModal.value = false
    emit('toast', '脱敏审计 CSV 报告已导出，本次导出行为已写入审计日志', true)
    await load()
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '导出失败'
  } finally {
    exporting.value = false
  }
}

function outcomeClass(o: string) {
  if (o === 'SUCCESS') return 'pill-green'
  if (o === 'DENIED') return 'pill-amber'
  return 'pill-red'
}

function handleTargetClick(e: AuditEvent) {
  if (e.targetType === 'TASK' && e.targetId && /^\d+$/.test(e.targetId)) {
    emit('jump-task', Number(e.targetId))
  } else if (e.targetType === 'RULE_VERSION') {
    emit('jump-rules', Number(e.targetId?.replace(/^v/, '')))
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <div style="display:flex;align-items:center;gap:10px;flex-wrap:wrap;">
          <h1>安全审计中心</h1>
          <span class="pill pill-purple"><ShieldAlert /> 不可篡改 · 仅审计员可见</span>
        </div>
        <p class="page-sub">独立审阅全部登录事件、账号管理、规则发布、任务上报与越权拦截记录。审计日志不可改写或删除。</p>
      </div>
      <div class="head-actions">
        <div v-glide class="seg-tabs glide" role="group" aria-label="审计分类">
          <button :aria-pressed="category === ''" @click="switchCategory('')">全部日志</button>
          <button :aria-pressed="category === 'LOGIN'" @click="switchCategory('LOGIN')">登录日志</button>
          <button :aria-pressed="category === 'OPERATION'" @click="switchCategory('OPERATION')">操作审计</button>
        </div>
        <button class="btn" :disabled="loading" @click="load"><RefreshCw /> 刷新</button>
        <button class="btn btn-primary" :disabled="loading || exporting" @click="prepareExport"><Download /> 导出审计报告</button>
      </div>
    </div>

    <div v-if="error" class="alert alert-error"><AlertCircle /><span>{{ error }}</span></div>

    <div v-if="overview" class="kpi-grid" style="margin-bottom: 14px;">
      <button type="button" class="kpi-card" :class="{ 'audit-kpi-active': action === 'AUTH_DENIED' }" @click="quickFilterAction('AUTH_DENIED')">
        <div class="kpi-top"><span style="display:inline-flex;align-items:center;gap:6px;"><ShieldBan style="color:var(--red)" />越权拦截</span><span class="pill pill-red">高危告警</span></div>
        <div class="kpi-value">{{ overview.authDeniedCount }}</div>
        <div class="kpi-hint">点击筛选 AUTH_DENIED 事件</div>
      </button>
      <button type="button" class="kpi-card" :class="{ 'audit-kpi-active': action === 'TOKEN_REUSE_DETECTED' }" @click="quickFilterAction('TOKEN_REUSE_DETECTED')">
        <div class="kpi-top"><span style="display:inline-flex;align-items:center;gap:6px;"><KeyRound style="color:var(--amber)" />令牌重用告警</span><span class="pill pill-amber">会话异常</span></div>
        <div class="kpi-value">{{ overview.tokenReuseAlerts }}</div>
        <div class="kpi-hint">已轮换刷新令牌异常复用拦截</div>
      </button>
      <button type="button" class="kpi-card" :class="{ 'audit-kpi-active': action === 'LOGIN_FAILED' }" @click="quickFilterAction('LOGIN_FAILED')">
        <div class="kpi-top"><span style="display:inline-flex;align-items:center;gap:6px;"><Lock style="color:var(--blue)" />登录失败事件</span><span class="pill" :class="overview.lockedUsersCount > 0 ? 'pill-red' : 'pill-muted'">锁定 {{ overview.lockedUsersCount }} 人</span></div>
        <div class="kpi-value">{{ overview.loginFailures }}</div>
        <div class="kpi-hint">连续输错 5 次自动临时锁定 15 分钟</div>
      </button>
      <button type="button" class="kpi-card" :class="{ 'audit-kpi-active': action === 'AUDIT_EXPORTED' }" @click="quickFilterAction('AUDIT_EXPORTED')">
        <div class="kpi-top"><span style="display:inline-flex;align-items:center;gap:6px;"><FileCheck2 style="color:var(--green)" />合规与策略留痕</span><span class="pill pill-green">共 {{ overview.totalEvents }} 条</span></div>
        <div class="kpi-value">{{ overview.ruleChanges + overview.auditExports }}</div>
        <div class="kpi-hint">规则变更 {{ overview.ruleChanges }} 次 · 报告导出 {{ overview.auditExports }} 次</div>
      </button>
    </div>

    <div class="card card-table">
      <div class="toolbar">
        <DateFields v-model="range" />
        <SearchField v-model="actor" placeholder="按操作者账号筛选" @search="page = 0; load()" />
        <select v-model="action" class="select" @change="page = 0; load()">
          <option value="">全部动作</option>
          <option value="LOGIN_SUCCESS">登录成功</option>
          <option value="LOGIN_FAILED">登录失败</option>
          <option value="LOGOUT">退出登录</option>
          <option value="SESSION_REVOKED">下线指定会话</option>
          <option value="OTHER_SESSIONS_REVOKED">下线其他设备</option>
          <option value="TOKEN_REUSE_DETECTED">令牌重用告警</option>
          <option value="USER_CREATED">创建用户</option>
          <option value="USER_STATUS_CHANGED">变更账号状态</option>
          <option value="USER_ROLE_CHANGED">变更角色</option>
          <option value="USER_PASSWORD_RESET">重置密码</option>
          <option value="RULE_PUBLISHED">发布规则</option>
          <option value="RULE_ROLLED_BACK">回滚规则</option>
          <option value="TASK_SUBMITTED">上报任务</option>
          <option value="AUTH_DENIED">越权拦截</option>
          <option value="AUDIT_EXPORTED">导出审计报告</option>
        </select>
        <select v-model="outcome" class="select" @change="page = 0; load()">
          <option value="">全部结果</option>
          <option value="SUCCESS">成功 (SUCCESS)</option>
          <option value="FAILURE">失败 (FAILURE)</option>
          <option value="DENIED">拒绝 (DENIED)</option>
        </select>
        <button class="btn btn-primary btn-sm" @click="page = 0; load()">筛选</button>
      </div>

      <div v-if="loading" class="empty-state" role="status">正在加载审计日志…</div>
      <div v-else-if="!error || events.length" class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>时间</th>
              <th>分类</th>
              <th>操作者</th>
              <th>动作</th>
              <th>对象</th>
              <th>结果</th>
              <th>说明 / 理由</th>
              <th>来源 IP</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="e in events" :key="e.id">
              <td>{{ formatTime(e.createdAt) }}</td>
              <td><span class="pill" :class="e.eventCategory === 'LOGIN' ? 'pill-blue' : 'pill-purple'">{{ e.eventCategory === 'LOGIN' ? '登录' : '操作' }}</span></td>
              <td>
                <strong class="mono">{{ e.actorUsername }}</strong>
                <span class="pill" :class="roleClass(e.actorRole)" style="margin-left: 6px; font-size: 11px;">{{ e.actorRole }}</span>
              </td>
              <td>{{ actionLabel(e.action) }}</td>
              <td>
                <button
                  v-if="(e.targetType === 'TASK' && e.targetId && /^\d+$/.test(e.targetId)) || e.targetType === 'RULE_VERSION'"
                  class="btn btn-ghost btn-sm mono"
                  @click="handleTargetClick(e)"
                >
                  {{ e.targetType }}:{{ e.targetId }} <ExternalLink style="width: 13px; height: 13px;" />
                </button>
                <span v-else class="mono" style="color: var(--dim); max-width:180px; display:block; white-space:normal; overflow-wrap:anywhere">{{ e.targetType ? `${e.targetType}:${e.targetId || '—'}` : '—' }}</span>
              </td>
              <td><span class="pill" :class="outcomeClass(e.outcome)">{{ { SUCCESS: '成功', FAILURE: '失败', DENIED: '拒绝' }[e.outcome] || e.outcome }}</span></td>
              <td style="min-width: 155px; max-width: 340px; white-space: normal; overflow-wrap:anywhere; line-height: 1.5;">{{ e.reason || '—' }}</td>
              <td class="mono" style="color: var(--dim);">{{ e.ipAddress || '—' }}</td>
            </tr>
            <tr v-if="!events.length && !loading">
              <td colspan="8" class="empty-state">没有匹配的审计日志记录</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="pagination">
        <span>共 {{ total }} 条审计事件 · 第 {{ page + 1 }} / {{ Math.max(1, totalPages) }} 页</span>
        <div style="display: flex; gap: 8px;">
          <button class="btn btn-sm" :disabled="page <= 0" @click="page--; load()">上一页</button>
          <button class="btn btn-sm" :disabled="page + 1 >= totalPages" @click="page++; load()">下一页</button>
        </div>
      </div>
    </div>

    <!-- Export Confirm Modal -->
    <div v-if="showExportModal" class="modal-mask" @click.self="showExportModal = false">
      <div class="modal-box">
        <div class="modal-head">
          <h3>确认导出脱敏审计报告</h3>
          <button class="btn btn-ghost btn-sm" @click="showExportModal = false"><X /></button>
        </div>
        <div class="alert alert-info">
          <ShieldAlert />
          <div>
            将按当前筛选条件导出约 <strong>{{ total }}</strong> 条审计事件为防公式注入的 UTF-8 CSV 文件。导出行为本身会自动记录审计事件（操作人、时间、范围与条数）。
          </div>
        </div>
        <div v-if="error" role="alert" class="alert alert-error">{{ error }}</div>
        <div class="detail-kv">
          <div class="detail-item"><span>开始日期（北京时间）</span><strong>{{ snapshot.from?.slice(0,10) || '不限' }}</strong></div>
          <div class="detail-item"><span>结束日期（北京时间）</span><strong>{{ snapshot.to?.slice(0,10) || '不限' }}</strong></div>
          <div class="detail-item"><span>日志分类</span><strong>{{ snapshot.category || '全部' }}</strong></div>
          <div class="detail-item"><span>操作者筛选</span><strong>{{ snapshot.actor || '全部' }}</strong></div>
          <div class="detail-item"><span>动作筛选</span><strong>{{ snapshot.action ? actionLabel(snapshot.action) : '全部' }}</strong></div>
          <div class="detail-item"><span>结果筛选</span><strong>{{ snapshot.outcome || '全部' }}</strong></div>
        </div>
        <div class="modal-foot">
          <button class="btn" @click="showExportModal = false">取消</button>
          <button class="btn btn-primary" :disabled="exporting" @click="confirmExport">
            <Download /> {{ exporting ? '正在生成 CSV...' : '确认导出 CSV' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.audit-kpi-active {
  border-color: var(--accent);
  background: color-mix(in srgb, var(--blue-bg) 40%, var(--panel));
}
</style>
