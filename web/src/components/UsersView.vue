<script setup lang="ts">
import SearchField from './SearchField.vue'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import {
  UserPlus, RefreshCw, Shield, KeyRound, LockOpen, Ban, CheckCircle,
  Copy, Check, X, AlertCircle
} from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { CredentialResult, UserProfile, UserSummary } from '../types'
import { formatTime, roleClass } from '../utils/format'

const props = defineProps<{ user: UserProfile }>()
const emit = defineEmits<{ (e: 'toast', msg: string, ok?: boolean): void }>()

const q = ref('')
const roleFilter = ref('')
const statusFilter = ref('')
const page = ref(0)
const size = 15

const loading = ref(false)
const error = ref('')
const users = ref<UserSummary[]>([])
const total = ref(0)
const totalPages = ref(0)

// Create user modal
const showCreate = ref(false)
const form = ref({ username: '', displayName: '', roleCode: 'USER', department: '', email: '', reason: '' })
const submitting = ref(false)

// Action confirm modal
type ActionMode = 'DISABLE' | 'ENABLE' | 'UNLOCK' | 'ROLE' | 'RESET'
const actionModal = ref<{ target: UserSummary; mode: ActionMode } | null>(null)
const actionReason = ref('')
const targetRole = ref('USER')

// One-time credential display modal
const credResult = ref<CredentialResult | null>(null)
const copied = ref(false)

const stats = computed(() => ({
  total: total.value,
  active: users.value.filter(u => u.status === 'ACTIVE' && !u.locked).length,
  locked: users.value.filter(u => u.locked).length,
  disabled: users.value.filter(u => u.status === 'DISABLED').length,
}))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.users({
      q: q.value,
      role: roleFilter.value,
      status: statusFilter.value,
      page: page.value,
      size,
    })
    users.value = res.items
    total.value = res.total
    totalPages.value = res.totalPages
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '加载用户列表失败'
  } finally {
    loading.value = false
  }
}

async function submitCreate() {
  if (!form.value.username.trim() || !form.value.displayName.trim() || !form.value.reason.trim()) return
  submitting.value = true
  error.value = ''
  try {
    const res = await api.createUser({
      username: form.value.username.trim(),
      displayName: form.value.displayName.trim(),
      roleCode: form.value.roleCode,
      department: form.value.department.trim(),
      email: form.value.email.trim(),
      reason: form.value.reason.trim(),
    })
    showCreate.value = false
    form.value = { username: '', displayName: '', roleCode: 'USER', department: '', email: '', reason: '' }
    credResult.value = res
    copied.value = false
    emit('toast', `已创建账号 ${res.user.username}`, true)
    await load()
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '创建用户失败'
  } finally {
    submitting.value = false
  }
}

function openAction(target: UserSummary, mode: ActionMode) {
  actionModal.value = { target, mode }
  actionReason.value = ''
  targetRole.value = target.roleCode
}

async function confirmAction() {
  if (!actionModal.value || !actionReason.value.trim()) return
  const { target, mode } = actionModal.value
  submitting.value = true
  error.value = ''
  try {
    if (mode === 'DISABLE' || mode === 'ENABLE' || mode === 'UNLOCK') {
      await api.updateUserStatus(target.id, mode, actionReason.value.trim())
      const label = mode === 'DISABLE' ? '已停用并撤销全部会话' : mode === 'ENABLE' ? '已启用账号' : '已解除临时锁定'
      emit('toast', `${target.username}：${label}`, true)
    } else if (mode === 'ROLE') {
      await api.updateUserRole(target.id, targetRole.value, actionReason.value.trim())
      emit('toast', `${target.username} 角色已变更为 ${targetRole.value}，旧会话已失效`, true)
    } else if (mode === 'RESET') {
      const res = await api.resetUserPassword(target.id, actionReason.value.trim())
      credResult.value = res
      copied.value = false
      emit('toast', `${target.username} 密码已重置`, true)
    }
    actionModal.value = null
    await load()
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '操作执行失败'
  } finally {
    submitting.value = false
  }
}

async function copyPassword() {
  if (!credResult.value) return
  try {
    await navigator.clipboard.writeText(credResult.value.initialPassword)
    copied.value = true
    setTimeout(() => (copied.value = false), 2000)
  } catch {
    emit('toast', '复制失败，请手动选中复制', false)
  }
}

function actionTitle(mode: ActionMode): string {
  return {
    DISABLE: '停用账号（二次确认）',
    ENABLE: '重新启用账号',
    UNLOCK: '解除密码锁定',
    ROLE: '调整账号角色（二次确认）',
    RESET: '重置用户密码（二次确认）',
  }[mode]
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    showCreate.value = false
    actionModal.value = null
  }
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
        <h1>用户管理</h1>
        <p class="page-sub">管理平台账号、分配角色、启停与解锁。所有敏感操作均需填写原因并自动撤销相关会话与记入审计日志。</p>
      </div>
      <div class="head-actions">
        <button class="btn" :disabled="loading" @click="load"><RefreshCw /> 刷新</button>
        <button class="btn btn-primary" @click="showCreate = true"><UserPlus /> 新增账号</button>
      </div>
    </div>

    <div v-if="error" class="alert alert-error">
      <AlertCircle />
      <span>{{ error }}</span>
    </div>

    <div class="kpi-grid">
      <div class="kpi-card user-kpi" style="cursor: default;">
        <div class="kpi-top"><span>账号总数</span><span class="pill pill-blue">全部</span></div>
        <div class="kpi-value">{{ stats.total }}</div>
        <div class="kpi-hint">平台已开通唯一账号</div>
      </div>
      <div class="kpi-card user-kpi" style="cursor: default;">
        <div class="kpi-top"><span>当前页正常</span><span class="pill pill-green">ACTIVE</span></div>
        <div class="kpi-value">{{ stats.active }}</div>
        <div class="kpi-hint">可正常认证登录</div>
      </div>
      <div class="kpi-card user-kpi" style="cursor: default;">
        <div class="kpi-top"><span>临时锁定</span><span class="pill pill-amber">LOCKED</span></div>
        <div class="kpi-value">{{ stats.locked }}</div>
        <div class="kpi-hint">连续输错 5 次触发 15 分钟锁定</div>
      </div>
      <div class="kpi-card user-kpi" style="cursor: default;">
        <div class="kpi-top"><span>已停用</span><span class="pill pill-red">DISABLED</span></div>
        <div class="kpi-value">{{ stats.disabled }}</div>
        <div class="kpi-hint">会话已撤销，用户名不可复用</div>
      </div>
    </div>

    <div class="card card-table">
      <div class="toolbar">
        <SearchField v-model="q" placeholder="搜索用户名、姓名或部门" @search="page = 0; load()" />
        <select v-model="roleFilter" class="select" @change="page = 0; load()">
          <option value="">全部角色</option>
          <option value="USER">普通用户 (USER)</option>
          <option value="ADMIN">管理员 (ADMIN)</option>
          <option value="AUDITOR">审计员 (AUDITOR)</option>
        </select>
        <select v-model="statusFilter" class="select" @change="page = 0; load()">
          <option value="">全部状态</option>
          <option value="ACTIVE">正常</option>
          <option value="DISABLED">已停用</option>
        </select>
        <button class="btn btn-primary btn-sm" @click="page = 0; load()">筛选</button>
      </div>

      <div class="table-wrap">
        <table class="users-table">
          <thead>
            <tr>
              <th>账号</th>
              <th>姓名 / 部门</th>
              <th>角色</th>
              <th>状态</th>
              <th>最近登录</th>
              <th>创建时间</th>
              <th style="text-align: right;">管理操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="u in users" :key="u.id">
              <td>
                <div class="user-cell">
                  <span class="mini-avatar" :class="'role-av-' + u.roleCode.toLowerCase()">{{ u.displayName.slice(0, 1) }}</span>
                  <div>
                    <div style="display:flex;align-items:center;gap:6px;">
                      <strong class="mono">{{ u.username }}</strong>
                      <span v-if="u.id === props.user.id" class="pill pill-blue">当前</span>
                    </div>
                  </div>
                </div>
              </td>
              <td>
                <div>{{ u.displayName }}</div>
                <div style="font-size: 11.5px; color: var(--dim);">{{ u.department || '未填部门' }} {{ u.email ? '· ' + u.email : '' }}</div>
              </td>
              <td><span class="pill" :class="roleClass(u.roleCode)" :title="u.roleCode">{{ u.roleName }}</span></td>
              <td>
                <div style="display: flex; gap: 5px; flex-wrap: wrap;">
                  <span v-if="u.status === 'DISABLED'" class="pill pill-red">已停用</span>
                  <span v-else-if="u.locked" class="pill pill-amber">临时锁定</span>
                  <span v-else class="pill pill-green">正常</span>
                  <span v-if="u.mustChangePassword" class="pill pill-purple">待改密</span>
                </div>
              </td>
              <td :title="formatTime(u.lastLoginAt)">{{ u.lastLoginAt ? formatTime(u.lastLoginAt).slice(5) : '—' }}</td>
              <td :title="formatTime(u.createdAt)">{{ u.createdAt ? formatTime(u.createdAt).slice(0, 10) : '—' }}</td>
              <td>
                <div style="display: flex; justify-content: flex-end; gap: 6px;">
                  <button
                    class="btn btn-sm"
                    :disabled="u.id === props.user.id"
                    :title="u.id === props.user.id ? '禁止修改自身角色' : '变更角色'"
                    @click="openAction(u, 'ROLE')"
                  >
                    <Shield /> 改角色
                  </button>
                  <button
                    class="btn btn-sm"
                    :disabled="u.id === props.user.id"
                    :title="u.id === props.user.id ? '请前往个人中心修改本人密码' : '重置为临时密码'"
                    @click="openAction(u, 'RESET')"
                  >
                    <KeyRound /> 重置密码
                  </button>
                  <button
                    v-if="u.locked && u.status === 'ACTIVE'"
                    class="btn btn-sm"
                    @click="openAction(u, 'UNLOCK')"
                  >
                    <LockOpen /> 解锁
                  </button>
                  <button
                    v-if="u.status === 'ACTIVE'"
                    class="btn btn-sm btn-danger"
                    :disabled="u.id === props.user.id"
                    :title="u.id === props.user.id ? '禁止停用自身账号' : '停用账号并踢出会话'"
                    @click="openAction(u, 'DISABLE')"
                  >
                    <Ban /> 停用
                  </button>
                  <button
                    v-else
                    class="btn btn-sm"
                    @click="openAction(u, 'ENABLE')"
                  >
                    <CheckCircle /> 启用
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="pagination">
        <span>共 {{ total }} 个账号 · 第 {{ page + 1 }} / {{ Math.max(1, totalPages) }} 页</span>
        <div style="display: flex; gap: 8px;">
          <button class="btn btn-sm" :disabled="page <= 0" @click="page--; load()">上一页</button>
          <button class="btn btn-sm" :disabled="page + 1 >= totalPages" @click="page++; load()">下一页</button>
        </div>
      </div>
    </div>

    <!-- Create User Modal -->
    <div v-if="showCreate" class="modal-mask" @click.self="showCreate = false">
      <div class="modal-box">
        <div class="modal-head">
          <h3>创建新账号</h3>
          <button aria-label="关闭" class="btn btn-ghost btn-sm" @click="showCreate = false"><X /></button>
        </div>
        <form @submit.prevent="submitCreate">
          <div class="form-row">
            <div class="form-group">
              <label class="field-label">用户名（唯一，不可复用）*</label>
              <input v-model.trim="form.username" minlength="3" maxlength="32" pattern="[a-zA-Z0-9._\-]{3,32}" title="3～32 位字母、数字或 . _ -" class="input" style="width: 100%;" placeholder="如 zhangsan" required />
            </div>
            <div class="form-group">
              <label class="field-label">显示姓名 *</label>
              <input v-model="form.displayName" maxlength="64" class="input" style="width: 100%;" placeholder="如 张三" required />
            </div>
          </div>
          <div class="form-row">
            <div class="form-group">
              <label class="field-label">分配角色 *</label>
              <select v-model="form.roleCode" class="select" style="width: 100%;">
                <option value="USER">普通用户 (USER)</option>
                <option value="ADMIN">管理员 (ADMIN)</option>
                <option value="AUDITOR">审计员 (AUDITOR)</option>
              </select>
            </div>
            <div class="form-group">
              <label class="field-label">所属部门</label>
              <input v-model="form.department" maxlength="64" class="input" style="width: 100%;" placeholder="如 研发部" />
            </div>
          </div>
          <div class="form-group">
            <label class="field-label">工作邮箱</label>
            <input v-model="form.email" maxlength="128" class="input" style="width: 100%;" placeholder="name@company.com" />
          </div>
          <div class="form-group">
            <label class="field-label">开通原因（必填，记入操作审计）*</label>
            <textarea maxlength="300" v-model="form.reason" class="textarea" placeholder="例如：研发部新员工入职申请账号" required />
          </div>
          <div v-if="error" class="alert alert-error" role="alert">{{ error }}</div>
        <div class="modal-foot">
            <button type="button" class="btn" @click="showCreate = false">取消</button>
            <button type="submit" class="btn btn-primary" :disabled="submitting">
              {{ submitting ? '正在创建...' : '创建并生成初始密码' }}
            </button>
          </div>
        </form>
      </div>
    </div>

    <!-- Action Confirm Modal -->
    <div v-if="actionModal" class="modal-mask" @click.self="actionModal = null">
      <div class="modal-box">
        <div class="modal-head">
          <h3>{{ actionTitle(actionModal.mode) }}</h3>
          <button class="btn btn-ghost btn-sm" @click="actionModal = null"><X /></button>
        </div>
        <div class="alert alert-warn">
          <div>
            目标账号：<strong>{{ actionModal.target.displayName }} ({{ actionModal.target.username }})</strong>
            <div v-if="actionModal.mode === 'DISABLE' || actionModal.mode === 'ROLE' || actionModal.mode === 'RESET'" style="font-size: 12px; margin-top: 3px;">
              该操作执行后，将立即撤销此账号在 Web 与桌面端的全部在线会话。
            </div>
          </div>
        </div>
        <div v-if="actionModal.mode === 'ROLE'" class="form-group">
          <label class="field-label">目标角色</label>
          <select v-model="targetRole" class="select" style="width: 100%;">
            <option value="USER">普通用户 (USER)</option>
            <option value="ADMIN">管理员 (ADMIN)</option>
            <option value="AUDITOR">审计员 (AUDITOR)</option>
          </select>
        </div>
        <div class="form-group">
          <label class="field-label">操作理由（必填，写入不可变审计日志）*</label>
          <textarea maxlength="300" v-model="actionReason" class="textarea" placeholder="请输入本次管理操作的审核理由" />
        </div>
        <div v-if="error" class="alert alert-error" role="alert">{{ error }}</div>
        <div class="modal-foot">
          <button class="btn" @click="actionModal = null">取消</button>
          <button
            class="btn"
            :class="actionModal.mode === 'DISABLE' ? 'btn-danger' : 'btn-primary'"
            :disabled="!actionReason.trim() || submitting"
            @click="confirmAction"
          >
            {{ submitting ? '执行中...' : '确认执行' }}
          </button>
        </div>
      </div>
    </div>

    <!-- One-time Credential Modal -->
    <div v-if="credResult" class="modal-mask">
      <div class="modal-box">
        <div class="modal-head">
          <h3>一次性初始 / 重置密码</h3>
        </div>
        <div class="alert alert-warn">
          <span>{{ credResult.notice }}</span>
        </div>
        <div style="font-size: 13px; color: var(--text-soft);">
          账号：<strong class="mono">{{ credResult.user.username }}</strong> · 角色：<strong>{{ credResult.user.roleName }}</strong>
        </div>
        <div class="cred-box">
          <code class="mono">{{ credResult.initialPassword }}</code>
          <button class="btn btn-primary btn-sm" @click="copyPassword">
            <Check v-if="copied" /><Copy v-else /> {{ copied ? '已复制' : '复制密码' }}
          </button>
        </div>
        <div style="font-size: 12px; color: var(--dim);">
          失效时间：{{ formatTime(credResult.expiresAt) }}（关闭此弹窗后无法再次查看明文密码）
        </div>
        <div v-if="error" class="alert alert-error" role="alert">{{ error }}</div>
        <div class="modal-foot">
          <button class="btn btn-primary" @click="credResult = null">我已安全保存，关闭窗口</button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.users-table th, .users-table td { padding-inline: 10px; }
.users-table th:first-child, .users-table td:first-child { padding-left: 18px; }
.users-table th:last-child, .users-table td:last-child { padding-right: 18px; }
.user-cell { display: flex; align-items: center; gap: 10px; }
.mini-avatar {
  width: 30px; height: 30px; border-radius: 50%; flex-shrink: 0;
  display: grid; place-items: center; font-size: 12.5px; font-weight: 700; color: white;
}
.role-av-admin { background: linear-gradient(145deg, #528fff, #2038b8); }
.role-av-auditor { background: linear-gradient(145deg, #986ef7, #5b32b8); }
.role-av-user { background: linear-gradient(145deg, #27c0ac, #087860); }
</style>
