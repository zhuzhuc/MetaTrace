<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Check, RotateCcw, History, ShieldCheck, AlertCircle, X, RefreshCw, Sparkles } from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { RuleFieldItem, RuleVersion, UserProfile } from '../types'
import { formatTime, riskClass, riskLabel } from '../utils/format'

const props = defineProps<{ user: UserProfile; initialVersion?: number }>()
const emit = defineEmits<{ (e: 'toast', msg: string, ok?: boolean): void }>()

const canPublish = computed(() => props.user.permissions.includes('rule:publish'))

const loading = ref(false)
const error = ref('')
const versions = ref<RuleVersion[]>([])
const activeVersion = ref<RuleVersion | null>(null)
const viewingVersion = ref<RuleVersion | null>(null)
const draftItems = ref<RuleFieldItem[]>([])

const showPublishModal = ref(false)
const publishReason = ref('')
const publishing = ref(false)

const rollbackTarget = ref<RuleVersion | null>(null)
const rollbackReason = ref('')

const clone = <T,>(v: T): T => JSON.parse(JSON.stringify(v))

const isDirty = computed(() => {
  if (!activeVersion.value || !canPublish.value) return false
  return JSON.stringify(draftItems.value) !== JSON.stringify(activeVersion.value.items)
})

const diffSummary = computed(() => {
  if (!activeVersion.value) return [] as string[]
  const base = activeVersion.value.items
  const changes: string[] = []
  for (const item of draftItems.value) {
    const old = base.find(b => b.fieldKey === item.fieldKey)
    if (!old) continue
    if (old.enabled !== item.enabled) changes.push(`${item.fieldLabel}：${item.enabled ? '启用' : '停用'}`)
    if (old.riskLevel !== item.riskLevel) changes.push(`${item.fieldLabel} 风险：${riskLabel(old.riskLevel)} → ${riskLabel(item.riskLevel)}`)
    if (old.defaultClean !== item.defaultClean) changes.push(`${item.fieldLabel} 默认清理：${item.defaultClean ? '勾选' : '不勾选'}`)
  }
  return changes
})

interface VersionDiffRow {
  fieldKey: string
  fieldLabel: string
  details: string[]
}

const historyDiff = computed<VersionDiffRow[]>(() => {
  if (!activeVersion.value || !viewingVersion.value || viewingVersion.value.id === activeVersion.value.id) return []
  const actMap = new Map(activeVersion.value.items.map(i => [i.fieldKey, i]))
  const viewMap = new Map(viewingVersion.value.items.map(i => [i.fieldKey, i]))
  const keys = Array.from(new Set([...actMap.keys(), ...viewMap.keys()]))
  const rows: VersionDiffRow[] = []
  for (const key of keys) {
    const hist = viewMap.get(key)
    const cur = actMap.get(key)
    const details: string[] = []
    if (!hist && cur) {
      details.push('该历史版本不含此字段')
    } else if (hist && !cur) {
      details.push('当前生效版本已移除此字段')
    } else if (hist && cur) {
      if (hist.enabled !== cur.enabled) details.push(`启用状态：${hist.enabled ? '启用' : '停用'}（生效版为${cur.enabled ? '启用' : '停用'}）`)
      if (hist.riskLevel !== cur.riskLevel) details.push(`风险等级：${riskLabel(hist.riskLevel)}（生效版为${riskLabel(cur.riskLevel)}）`)
      if (hist.defaultClean !== cur.defaultClean) details.push(`默认清理：${hist.defaultClean ? '勾选' : '保留'}（生效版为${cur.defaultClean ? '勾选' : '保留'}）`)
    }
    if (details.length) {
      rows.push({ fieldKey: key, fieldLabel: hist?.fieldLabel ?? cur?.fieldLabel ?? key, details })
    }
  }
  return rows
})

const historyDiffKeys = computed(() => new Set(historyDiff.value.map(d => d.fieldKey)))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const list = props.user.roleCode === 'USER' ? [await api.activeRule()] : await api.ruleVersions()
    versions.value = list
    const act = list.find(v => v.active) || list[0] || null
    activeVersion.value = act
    const linked = list.find(v => v.versionNumber === props.initialVersion)
    viewingVersion.value = linked ?? act
    if (props.initialVersion && !linked) error.value = '找不到该历史版本，已显示当前生效版本。'
    if (act) draftItems.value = clone(act.items)
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '加载清理规则失败'
  } finally {
    loading.value = false
  }
}

function resetDraft() {
  if (activeVersion.value) draftItems.value = clone(activeVersion.value.items)
}

type PresetId = 'STRICT' | 'STANDARD' | 'PHOTO' | 'LIGHT'
const PNG_CAPABLE = new Set(['gps', 'author', 'device_model', 'camera_make', 'capture_time', 'software', 'created_time'])

function ensurePngFormat(item: RuleFieldItem) {
  if (!PNG_CAPABLE.has(item.fieldKey)) return
  const list = item.formats.split(',').map(s => s.trim()).filter(Boolean)
  if (!list.includes('PNG')) item.formats = [...list, 'PNG'].join(',')
}

function applyPreset(id: PresetId) {
  if (!canPublish.value || !viewingVersion.value?.active) return
  const labels: Record<PresetId, string> = {
    STRICT: '严格涉密外发',
    STANDARD: '标准办公均衡',
    PHOTO: '图片隐私专项',
    LIGHT: '轻度协作保留',
  }
  for (const item of draftItems.value) {
    ensurePngFormat(item)
    if (id === 'STRICT') {
      item.enabled = true
      item.defaultClean = true
      if (['gps', 'machine_name', 'author', 'last_modified_by', 'company'].includes(item.fieldKey)) item.riskLevel = 'HIGH'
      else item.riskLevel = 'MEDIUM'
    } else if (id === 'STANDARD') {
      item.enabled = true
      if (['gps', 'machine_name'].includes(item.fieldKey)) { item.riskLevel = 'HIGH'; item.defaultClean = true }
      else if (['author', 'last_modified_by', 'company', 'device_model'].includes(item.fieldKey)) { item.riskLevel = 'MEDIUM'; item.defaultClean = true }
      else if (['camera_make', 'capture_time'].includes(item.fieldKey)) { item.riskLevel = 'LOW'; item.defaultClean = true }
      else { item.riskLevel = 'LOW'; item.defaultClean = false }
    } else if (id === 'PHOTO') {
      const photoKey = ['gps', 'device_model', 'camera_make', 'capture_time', 'author'].includes(item.fieldKey)
      item.enabled = photoKey
      item.defaultClean = photoKey
      if (item.fieldKey === 'gps' || item.fieldKey === 'device_model') item.riskLevel = 'HIGH'
      else if (photoKey) item.riskLevel = 'MEDIUM'
    } else if (id === 'LIGHT') {
      item.enabled = true
      const highOnly = ['gps', 'machine_name'].includes(item.fieldKey)
      item.defaultClean = highOnly
      item.riskLevel = highOnly ? 'HIGH' : (['author', 'company', 'device_model'].includes(item.fieldKey) ? 'MEDIUM' : 'LOW')
    }
  }
  emit('toast', `已将「${labels[id]}」策略模板加载至草稿（含 PNG 支持），确认差异后可点击发布。`, true)
}

async function confirmPublish() {
  if (!activeVersion.value || !publishReason.value.trim()) return
  publishing.value = true
  error.value = ''
  try {
    const draft = await api.createRuleDraft(activeVersion.value.versionNumber, draftItems.value)
    const published = await api.publishRuleDraft(draft.id, publishReason.value.trim())
    showPublishModal.value = false
    publishReason.value = ''
    emit('toast', `规则版本 v${published.versionNumber} 已发布，桌面端可同步新版本。`, true)
    await load()
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '发布规则失败'
  } finally {
    publishing.value = false
  }
}

async function confirmRollback() {
  if (!rollbackTarget.value || !rollbackReason.value.trim()) return
  publishing.value = true
  error.value = ''
  try {
    const published = await api.rollbackRule(rollbackTarget.value.id, rollbackReason.value.trim())
    rollbackTarget.value = null
    rollbackReason.value = ''
    emit('toast', `已回滚并发布新版本 v${published.versionNumber}`, true)
    await load()
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '回滚失败'
  } finally {
    publishing.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1>清理规则与版本管理</h1>
        <p class="page-sub">
          <template v-if="canPublish">修改草稿并发布后，桌面端可同步新版本。回滚会创建新版本，不会改写历史。</template>
          <template v-else>只读视图 · 查看规则适用格式、风险等级和默认清理项。</template>
        </p>
      </div>
      <div class="head-actions">
        <button class="btn" :disabled="loading" @click="load"><RefreshCw /> 刷新</button>
        <template v-if="canPublish && viewingVersion?.active">
          <button class="btn" :disabled="!isDirty" @click="resetDraft"><RotateCcw /> 撤销修改</button>
          <button class="btn btn-primary" :disabled="!isDirty" @click="showPublishModal = true">
            <Check /> 发布新版本 ({{ diffSummary.length }} 项变更)
          </button>
        </template>
      </div>
    </div>

    <div v-if="error" class="alert alert-error">
      <AlertCircle />
      <span>{{ error }}</span>
    </div>

    <div :class="{ 'rules-grid': props.user.roleCode !== 'USER' }">
      <div class="card card-table">
        <div class="card-head">
          <div style="display: flex; align-items: center; gap: 10px;">
            <h2>规则字段配置 · v{{ viewingVersion?.versionNumber ?? '—' }}</h2>
            <span v-if="viewingVersion?.active" class="pill pill-green"><ShieldCheck /> 当前生效版本</span>
            <span v-else-if="viewingVersion" class="pill pill-muted">历史只读版本</span>
          </div>
          <span v-if="viewingVersion" style="font-size: 12px; color: var(--dim);">
            发布人：{{ viewingVersion.publishedByUsername }} · {{ formatTime(viewingVersion.publishedAt) }}
          </span>
        </div>

        <div v-if="viewingVersion" style="padding: 12px 20px; border-bottom: 1px solid var(--line); font-size: 12.5px; color: var(--text-soft); background: var(--subtle);">
          发布说明：{{ viewingVersion.publishReason }}
          <span v-if="viewingVersion.sourceVersionNumber" class="pill pill-amber" style="margin-left: 8px;">回滚自 v{{ viewingVersion.sourceVersionNumber }}</span>
        </div>

        <div v-if="canPublish && viewingVersion?.active" class="preset-bar">
          <span class="preset-label"><Sparkles /> 合规预设模板</span>
          <div class="preset-btns">
            <button type="button" class="btn btn-sm" @click="applyPreset('STRICT')">严格涉密外发</button>
            <button type="button" class="btn btn-sm" @click="applyPreset('STANDARD')">标准办公均衡</button>
            <button type="button" class="btn btn-sm" @click="applyPreset('PHOTO')">图片隐私专项</button>
            <button type="button" class="btn btn-sm" @click="applyPreset('LIGHT')">轻度协作保留</button>
          </div>
        </div>

        <div v-if="viewingVersion && activeVersion && !viewingVersion.active" class="version-compare">
          <div class="compare-head">
            <strong>版本对比：历史 v{{ viewingVersion.versionNumber }} vs 当前生效 v{{ activeVersion.versionNumber }}</strong>
            <span class="pill" :class="historyDiff.length ? 'pill-amber' : 'pill-green'">
              {{ historyDiff.length ? `${historyDiff.length} 项字段差异` : '与生效版配置一致' }}
            </span>
          </div>
          <ul v-if="historyDiff.length" class="compare-list">
            <li v-for="d in historyDiff" :key="d.fieldKey">
              <strong>{{ d.fieldLabel }}</strong>：{{ d.details.join('；') }}
            </li>
          </ul>
        </div>

        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>元数据字段</th>
                <th>适用格式</th>
                <th>风险等级</th>
                <th>默认勾选清理</th>
                <th>启用状态</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="r in (canPublish && viewingVersion?.active ? draftItems : (viewingVersion?.items || []))"
                :key="r.fieldKey"
                :class="{ 'diff-row': !viewingVersion?.active && historyDiffKeys.has(r.fieldKey) }"
                :style="{ opacity: r.enabled ? 1 : 0.52 }"
              >
                <td>
                  <div style="display:flex;align-items:center;gap:6px;">
                    <strong>{{ r.fieldLabel }}</strong>
                    <span v-if="!viewingVersion?.active && historyDiffKeys.has(r.fieldKey)" class="pill pill-amber">差异</span>
                  </div>
                  <div class="mono" style="font-size: 11px; color: var(--dim);">{{ r.fieldKey }}</div>
                </td>
                <td style="white-space:normal; min-width:140px">
                  <span v-for="fmt in r.formats.split(',')" :key="fmt" class="pill pill-muted" style="margin: 2px;">{{ fmt }}</span>
                </td>
                <td>
                  <select
                    v-if="canPublish && viewingVersion?.active"
                    v-model="r.riskLevel" :aria-label="r.fieldLabel + '风险等级'"
                    class="select"
                    style="padding: 5px 10px; font-size: 12.5px;"
                    :disabled="!r.enabled"
                  >
                    <option value="HIGH">高风险</option>
                    <option value="MEDIUM">中风险</option>
                    <option value="LOW">低风险</option>
                  </select>
                  <span v-else class="pill" :class="riskClass(r.riskLevel)">{{ riskLabel(r.riskLevel) }}</span>
                </td>
                <td>
                  <input
                    v-if="canPublish && viewingVersion?.active"
                    type="checkbox"
                    v-model="r.defaultClean" :aria-label="'默认清理' + r.fieldLabel"
                    :disabled="!r.enabled"
                    style="width: 17px; height: 17px; accent-color: var(--accent);"
                  />
                  <span v-else :class="r.defaultClean ? 'pill pill-green' : 'pill pill-muted'">
                    {{ r.defaultClean ? '默认清理' : '默认保留' }}
                  </span>
                </td>
                <td>
                  <button
                    v-if="canPublish && viewingVersion?.active"
                    type="button"
                    class="switch" role="switch" :aria-checked="r.enabled" :aria-label="'启用' + r.fieldLabel"
                    :class="{ on: r.enabled }"
                    @click="r.enabled = !r.enabled; if (!r.enabled) r.defaultClean = false"
                  />
                  <span v-else :class="r.enabled ? 'pill pill-green' : 'pill pill-muted'">
                    {{ r.enabled ? '已启用' : '已停用' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <!-- Version History Sidebar -->
      <div v-if="props.user.roleCode !== 'USER'" class="card">
        <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 14px;">
          <History style="color: var(--accent);" />
          <h2 style="margin: 0; font-size: 15px;">规则版本历史</h2>
          <span class="pill pill-muted" style="margin-left: auto;">{{ versions.length }} 版</span>
        </div>
        <div class="version-timeline">
          <div
            v-for="v in versions"
            :key="v.id"
            tabindex="0" @keydown.enter.self="viewingVersion = v"
            class="version-card"
            :class="{ selected: viewingVersion?.id === v.id, live: v.active }"
            @click="viewingVersion = v"
          >
            <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 5px;">
              <strong class="mono" style="display:inline-flex;align-items:center;gap:6px;">
                <i class="dot" :style="{ background: v.active ? 'var(--green)' : 'var(--dim)' }" />
                v{{ v.versionNumber }}
              </strong>
              <span v-if="v.active" class="pill pill-green">生效中</span>
              <button
                v-else-if="canPublish"
                class="btn btn-sm"
                @click.stop="rollbackTarget = v"
              >
                回滚至此版
              </button>
            </div>
            <div style="font-size: 12px; color: var(--text-soft); margin-bottom: 4px;">{{ v.publishReason }}</div>
            <div style="font-size: 11px; color: var(--dim);">{{ v.publishedByUsername }} · {{ formatTime(v.publishedAt) }}</div>
          </div>
        </div>
      </div>
    </div>

    <!-- Publish Modal -->
    <div v-if="showPublishModal" class="modal-mask" @click.self="showPublishModal = false">
      <div class="modal-box">
        <div class="modal-head">
          <h3>发布新规则版本</h3>
          <button aria-label="关闭" class="btn btn-ghost btn-sm" @click="showPublishModal = false"><X /></button>
        </div>
        <div class="alert alert-info">
          <div>
            <strong>本次变更摘要（基准 v{{ activeVersion?.versionNumber }} → 新版本 v{{ (activeVersion?.versionNumber ?? 0) + 1 }}）：</strong>
            <ul style="margin: 6px 0 0 18px; padding: 0;">
              <li v-for="c in diffSummary" :key="c">{{ c }}</li>
            </ul>
          </div>
        </div>
        <div class="form-group">
          <label class="field-label">发布理由（必填，将记入不可变审计日志）</label>
          <textarea maxlength="300" v-model="publishReason" class="textarea" placeholder="例如：根据外发安全合规要求，将文档作者字段提升为高风险" />
        </div>
        <div v-if="error" class="alert alert-error" role="alert">{{ error }}</div>
        <div class="modal-foot">
          <button class="btn" @click="showPublishModal = false">取消</button>
          <button class="btn btn-primary" :disabled="!publishReason.trim() || publishing" @click="confirmPublish">
            {{ publishing ? '正在发布...' : '确认发布' }}
          </button>
        </div>
      </div>
    </div>

    <!-- Rollback Modal -->
    <div v-if="rollbackTarget" class="modal-mask" @click.self="rollbackTarget = null">
      <div class="modal-box">
        <div class="modal-head">
          <h3>回滚至历史版本 v{{ rollbackTarget.versionNumber }}</h3>
          <button class="btn btn-ghost btn-sm" @click="rollbackTarget = null"><X /></button>
        </div>
        <p style="font-size: 13px; color: var(--text-soft); margin-top: 0;">
          回滚不会删除或改写历史版本，而是复制 <strong>v{{ rollbackTarget.versionNumber }}</strong> 的配置并发布为新的生效版本 <strong>v{{ (activeVersion?.versionNumber ?? 0) + 1 }}</strong>。
        </p>
        <div class="form-group">
          <label class="field-label">回滚理由（必填）</label>
          <textarea maxlength="300" v-model="rollbackReason" class="textarea" placeholder="请说明执行回滚的原因" />
        </div>
        <div v-if="error" class="alert alert-error" role="alert">{{ error }}</div>
        <div class="modal-foot">
          <button class="btn" @click="rollbackTarget = null">取消</button>
          <button class="btn btn-primary" :disabled="!rollbackReason.trim() || publishing" @click="confirmRollback">
            {{ publishing ? '正在回滚...' : '确认回滚并发布' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.version-compare {
  padding: 13px 20px;
  border-bottom: 1px solid var(--line);
  background: color-mix(in srgb, var(--amber-bg) 42%, var(--panel));
  font-size: 12.5px;
}
.compare-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.compare-list {
  margin: 8px 0 0 18px;
  padding: 0;
  color: var(--text-soft);
  line-height: 1.7;
}
.diff-row {
  background: color-mix(in srgb, var(--amber-bg) 35%, transparent);
}
.version-timeline {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 620px;
  overflow-y: auto;
  padding-right: 2px;
}
.version-card {
  padding: 12px 13px;
  border-radius: 13px;
  border: 1px solid var(--line);
  background: var(--subtle);
  cursor: pointer;
  overflow-wrap: anywhere;
  transition: border-color .16s, background-color .16s, transform .16s, box-shadow .16s;
}
.version-card:hover {
  border-color: color-mix(in srgb, var(--accent) 45%, var(--line));
  transform: translateY(-1px);
}
.version-card.selected {
  border-color: var(--accent);
  background: var(--blue-bg);
  box-shadow: 0 4px 12px color-mix(in srgb, var(--accent) 12%, transparent);
}
.preset-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding: 11px 18px;
  border-bottom: 1px solid var(--line);
  background: color-mix(in srgb, var(--blue-bg) 34%, var(--panel));
}
.preset-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 620;
  color: var(--accent);
}
.preset-btns {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}
</style>
