<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { User, KeyRound, ShieldCheck, AlertCircle, CheckCircle2, Monitor, Laptop, LogOut, RefreshCw } from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { SessionItem, UserProfile } from '../types'
import { formatTime, roleClass } from '../utils/format'

const props = defineProps<{ user: UserProfile }>()
const emit = defineEmits<{
  (e: 'updated', user: UserProfile): void
  (e: 'password-changed'): void
  (e: 'toast', msg: string, ok?: boolean): void
}>()

const displayName = ref(props.user.displayName)
const email = ref(props.user.email || '')
const department = ref(props.user.department || '')
const savingProfile = ref(false)

const currentPwd = ref('')
const newPwd = ref('')
const confirmPwd = ref('')
const changingPwd = ref(false)
const pwdError = ref('')

const sessions = ref<SessionItem[]>([])
const loadingSessions = ref(false)
const revokingId = ref<string | null>(null)
const otherSessionCount = computed(() => sessions.value.filter(s => !s.current).length)

async function loadSessions() {
  if (props.user.mustChangePassword) return
  loadingSessions.value = true
  try {
    sessions.value = await api.mySessions()
  } catch {
    sessions.value = []
  } finally {
    loadingSessions.value = false
  }
}

async function revokeOne(s: SessionItem) {
  revokingId.value = s.id
  try {
    await api.revokeSession(s.id)
    if (s.current) {
      emit('toast', '当前会话已注销，请重新登录', true)
      emit('password-changed')
      return
    }
    emit('toast', `已下线 ${s.clientType === 'DESKTOP' ? '桌面端' : 'Web 端'} 会话`, true)
    await loadSessions()
  } catch (e) {
    emit('toast', e instanceof ApiError ? e.message : '下线会话失败', false)
  } finally {
    revokingId.value = null
  }
}

async function revokeOthers() {
  revokingId.value = 'OTHERS'
  try {
    const res = await api.revokeOtherSessions()
    emit('toast', res.message, true)
    await loadSessions()
  } catch (e) {
    emit('toast', e instanceof ApiError ? e.message : '操作失败', false)
  } finally {
    revokingId.value = null
  }
}

function shortUa(ua: string | null): string {
  if (!ua) return '未知终端'
  if (ua.includes('Java')) return 'JavaFX 桌面客户端'
  if (ua.includes('Edg/')) return 'Microsoft Edge'
  if (ua.includes('Chrome/')) return 'Chrome / Chromium'
  if (ua.includes('Safari/') && !ua.includes('Chrome')) return 'Safari'
  if (ua.includes('Firefox/')) return 'Firefox'
  return ua.length > 42 ? ua.slice(0, 42) + '…' : ua
}

onMounted(loadSessions)

async function saveProfile() {
  if (!displayName.value.trim()) return
  savingProfile.value = true
  try {
    const updated = await api.updateProfile(displayName.value.trim(), email.value.trim(), department.value.trim())
    emit('updated', updated)
    emit('toast', '个人资料已更新', true)
  } catch (e) {
    emit('toast', e instanceof ApiError ? e.message : '保存失败', false)
  } finally {
    savingProfile.value = false
  }
}

async function submitPassword() {
  pwdError.value = ''
  if (newPwd.value.length < 8) {
    pwdError.value = '新密码长度不能少于 8 位'
    return
  }
  if (newPwd.value !== confirmPwd.value) {
    pwdError.value = '两次输入的新密码不一致'
    return
  }
  changingPwd.value = true
  try {
    await api.changePassword(currentPwd.value, newPwd.value)
    emit('toast', '密码已更新，请使用新密码重新登录', true)
    emit('password-changed')
  } catch (e) {
    pwdError.value = e instanceof ApiError ? e.message : '修改密码失败'
  } finally {
    changingPwd.value = false
  }
}
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1>{{ user.mustChangePassword ? '修改初始密码' : '个人中心' }}</h1>
        <p v-if="!user.mustChangePassword" class="page-sub">查看当前身份与权限范围、更新个人资料或修改登录密码。</p>
      </div>
    </div>

    <div v-if="props.user.mustChangePassword" class="alert alert-warn">
      <AlertCircle />
      <span><strong>首次登录安全提示：</strong>您当前使用的是初始或管理员重置密码，请先在下方完成密码修改，修改后需重新登录方可访问全部业务功能。</span>
    </div>

    <section v-if="!user.mustChangePassword" class="card profile-banner">
      <div class="profile-avatar">{{ props.user.displayName.slice(0, 1) }}</div>
      <div class="profile-identity">
        <div class="profile-title-row">
          <h2>{{ props.user.displayName }}</h2>
          <span class="pill" :class="roleClass(props.user.roleCode)">{{ props.user.roleName }} ({{ props.user.roleCode }})</span>
          <span class="pill pill-muted">范围：{{ { SELF: '仅本人', ALL: '全局可管理', ALL_READONLY: '全局只读' }[props.user.dataScope] || props.user.dataScope }}</span>
        </div>
        <p class="profile-meta">
          <span class="mono">@{{ props.user.username }}</span>
          <span v-if="props.user.department">· {{ props.user.department }}</span>
          <span v-if="props.user.email">· {{ props.user.email }}</span>
          <span>· 最近登录 {{ formatTime(props.user.lastLoginAt) }}</span>
        </p>
      </div>
      <span class="pill pill-green" style="margin-left: auto;"><ShieldCheck /> {{ props.user.permissions.length }} 项权限已生效</span>
    </section>

    <div class="profile-grid" :class="{ forced: user.mustChangePassword }">
      <div v-if="!user.mustChangePassword" class="card">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 16px;">
          <User style="color: var(--accent);" />
          <h2 style="margin: 0; font-size: 16px;">基本资料</h2>
          <span class="pill" :class="roleClass(props.user.roleCode)" style="margin-left: auto;">{{ props.user.roleName }}</span>
        </div>

        <form @submit.prevent="saveProfile">
          <div class="form-group">
            <label class="field-label">登录用户名（不可修改）</label>
            <input :value="props.user.username" class="input mono" style="width: 100%; opacity: 0.7;" disabled />
          </div>
          <div class="form-group">
            <label class="field-label">显示姓名</label>
            <input v-model="displayName" maxlength="64" class="input" style="width: 100%;" :disabled="props.user.mustChangePassword" />
          </div>
          <div class="form-row">
            <div class="form-group">
              <label class="field-label">所属部门</label>
              <input v-model="department" maxlength="64" class="input" style="width: 100%;" :disabled="props.user.mustChangePassword" />
            </div>
            <div class="form-group">
              <label class="field-label">工作邮箱</label>
              <input v-model="email" maxlength="128" class="input" style="width: 100%;" :disabled="props.user.mustChangePassword" />
            </div>
          </div>
          <div style="font-size: 12px; color: var(--dim); margin-bottom: 14px;">
            最近登录：{{ formatTime(props.user.lastLoginAt) }} · 注册时间：{{ formatTime(props.user.createdAt) }}
          </div>
          <button type="submit" class="btn btn-primary" :disabled="savingProfile || props.user.mustChangePassword">
            <CheckCircle2 /> {{ savingProfile ? '保存中...' : '保存资料' }}
          </button>
        </form>
      </div>

      <div class="card">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 16px;">
          <KeyRound style="color: var(--amber);" />
          <h2 style="margin: 0; font-size: 16px;">修改密码</h2>
        </div>

        <div v-if="pwdError" class="alert alert-error"><AlertCircle /><span>{{ pwdError }}</span></div>

        <form @submit.prevent="submitPassword">
          <div class="form-group">
            <label class="field-label">当前密码</label>
            <input v-model="currentPwd" autocomplete="current-password" type="password" class="input" style="width: 100%;" required />
          </div>
          <div class="form-group">
            <label class="field-label">新密码（8-64位，需同时包含字母和数字）</label>
            <input v-model="newPwd" autocomplete="new-password" maxlength="64" minlength="8" type="password" class="input" style="width: 100%;" required />
          </div>
          <div class="form-group">
            <label class="field-label">确认新密码</label>
            <input v-model="confirmPwd" autocomplete="new-password" maxlength="64" type="password" class="input" style="width: 100%;" required />
          </div>
          <p style="font-size: 12px; color: var(--dim); margin-top: 0;">
            修改密码后，系统将立即吊销您在 Web 端和桌面客户端的全部旧令牌，需使用新密码重新登录。
          </p>
          <button type="submit" class="btn btn-primary" :disabled="changingPwd">
            {{ changingPwd ? '提交中...' : '更新密码并重新登录' }}
          </button>
        </form>
      </div>
    </div>

    <div v-if="!user.mustChangePassword" class="card card-table" style="margin-top: 18px;">
      <div class="card-head">
        <h2><Monitor style="color: var(--accent);" /> 活跃会话与登录设备 <span class="pill pill-blue">{{ sessions.length }}</span></h2>
        <div class="head-actions">
          <button class="btn btn-sm" :disabled="loadingSessions" @click="loadSessions"><RefreshCw :class="{ spin: loadingSessions }" /> 刷新</button>
          <button class="btn btn-danger btn-sm" :disabled="!otherSessionCount || revokingId !== null" @click="revokeOthers">
            <LogOut /> 下线其他设备 ({{ otherSessionCount }})
          </button>
        </div>
      </div>
      <div v-if="loadingSessions" class="empty-state" role="status">正在加载活跃会话…</div>
      <div v-else class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>终端类型</th>
              <th>客户端信息</th>
              <th>来源 IP</th>
              <th>登录时间</th>
              <th>最近活跃</th>
              <th>到期时间</th>
              <th style="text-align: right;">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="s in sessions" :key="s.id">
              <td>
                <div style="display:flex;align-items:center;gap:7px;">
                  <Laptop v-if="s.clientType === 'DESKTOP'" style="color: var(--purple);" />
                  <Monitor v-else style="color: var(--accent);" />
                  <strong>{{ s.clientType === 'DESKTOP' ? '桌面客户端' : 'Web 管理平台' }}</strong>
                  <span v-if="s.current" class="pill pill-green">当前设备</span>
                </div>
              </td>
              <td>{{ shortUa(s.userAgent) }}</td>
              <td class="mono">{{ s.ipAddress || '—' }}</td>
              <td>{{ formatTime(s.createdAt) }}</td>
              <td>{{ formatTime(s.lastActiveAt) }}</td>
              <td>{{ formatTime(s.expiresAt).slice(0, 10) }}</td>
              <td style="text-align: right;">
                <button class="btn btn-sm" :class="s.current ? '' : 'btn-danger'" :disabled="revokingId !== null" @click="revokeOne(s)">
                  {{ s.current ? '退出当前' : '强制下线' }}
                </button>
              </td>
            </tr>
            <tr v-if="!sessions.length">
              <td colspan="7" class="empty-state">暂无活跃会话记录</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <div v-if="!user.mustChangePassword" class="card" style="margin-top: 18px;">
      <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 12px;">
        <ShieldCheck style="color: var(--green);" />
        <h2 style="margin: 0; font-size: 15px;">当前账号已授予权限点（{{ props.user.permissions.length }} 项）</h2>
      </div>
      <div style="display: flex; flex-wrap: wrap; gap: 8px;">
        <span v-for="p in props.user.permissions" :key="p" class="pill pill-blue mono">{{ p }}</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.profile-banner {
  display: flex;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
  margin-bottom: 18px;
  background: radial-gradient(460px 180px at 0% 0%, color-mix(in srgb, var(--accent) 8%, transparent), transparent 70%), var(--panel);
}
.profile-avatar {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  font-size: 22px;
  font-weight: 700;
  color: white;
  flex-shrink: 0;
  background: radial-gradient(ellipse at 90% 0%, #54e9de, transparent 58%), linear-gradient(145deg, #528fff, #2038b8);
  box-shadow: 0 6px 18px color-mix(in srgb, var(--accent) 26%, transparent);
}
.profile-identity { min-width: 0; }
.profile-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.profile-title-row h2 { margin: 0; font-size: 19px; letter-spacing: -.02em; }
.profile-meta { margin: 6px 0 0; font-size: 12.5px; color: var(--dim); display: flex; flex-wrap: wrap; gap: 6px; }
</style>
