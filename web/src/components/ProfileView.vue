<script setup lang="ts">
import { ref } from 'vue'
import { User, KeyRound, ShieldCheck, AlertCircle, CheckCircle2 } from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { UserProfile } from '../types'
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
