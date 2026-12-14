<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Layers, Lock, User, Eye, EyeOff, Server, AlertCircle, CheckCircle2, RefreshCw } from 'lucide-vue-next'
import { api, ApiError, getServerBase, setServerBase } from '../api/client'
import type { UserProfile } from '../types'

const emit = defineEmits<{
  (e: 'logged-in', user: UserProfile): void
}>()

const username = ref('')
const password = ref('')
const showPwd = ref(false)
const loading = ref(false)
const errorMsg = ref('')

const showServer = ref(false)
const serverUrl = ref(getServerBase() || 'http://127.0.0.1:8080')
const serverOnline = ref<'checking' | 'online' | 'offline'>('checking')

async function checkServer() {
  serverOnline.value = 'checking'
  try {
    await api.health()
    serverOnline.value = 'online'
  } catch {
    serverOnline.value = 'offline'
  }
}

function applyServer() {
  setServerBase(serverUrl.value)
  checkServer()
}

function fillAccount(u: string, p: string) {
  username.value = u
  password.value = p
  errorMsg.value = ''
}

async function submit() {
  if (!username.value.trim() || !password.value) {
    errorMsg.value = '请输入用户名和密码'
    return
  }
  loading.value = true
  errorMsg.value = ''
  try {
    const resp = await api.login(username.value.trim(), password.value)
    emit('logged-in', resp.user)
  } catch (err) {
    if (err instanceof ApiError) {
      errorMsg.value = err.message
      if (err.status === 0) serverOnline.value = 'offline'
    } else {
      errorMsg.value = '登录请求失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

onMounted(checkServer)
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-header">
        <div class="login-logo"><Layers /></div>
        <h1>净迹 · MetaTrace</h1>
        <p>文件元数据清理与风险监测平台</p>
        <div style="margin-top: 12px; display: flex; justify-content: center; gap: 8px; align-items: center;">
          <span v-if="serverOnline === 'online'" class="pill pill-green"><CheckCircle2 /> Spring Boot 服务在线</span>
          <span v-else-if="serverOnline === 'checking'" class="pill pill-muted"><RefreshCw /> 正在检测后端...</span>
          <span v-else class="pill pill-red"><AlertCircle /> 后端未连接</span>
          <button type="button" class="btn btn-sm btn-ghost" @click="showServer = !showServer">
            <Server /> 服务地址
          </button>
        </div>
      </div>

      <div v-if="showServer" class="form-group" style="background: #101626; padding: 12px; border-radius: 10px; border: 1px solid var(--line);">
        <label class="field-label">后端 API 地址（默认同源代理或 http://127.0.0.1:8080）</label>
        <div style="display: flex; gap: 8px;">
          <input v-model="serverUrl" class="input" style="flex: 1;" placeholder="http://127.0.0.1:8080" />
          <button type="button" class="btn btn-sm" @click="applyServer">测试连接</button>
        </div>
      </div>

      <div v-if="errorMsg" class="alert alert-error">
        <AlertCircle />
        <span>{{ errorMsg }}</span>
      </div>

      <form @submit.prevent="submit">
        <div class="form-group">
          <label class="field-label">用户名</label>
          <div class="search-box" style="width: 100%;">
            <User />
            <input v-model="username" autocomplete="username" placeholder="请输入账号名" />
          </div>
        </div>

        <div class="form-group">
          <label class="field-label">密码</label>
          <div class="search-box" style="width: 100%;">
            <Lock />
            <input
              v-model="password"
              :type="showPwd ? 'text' : 'password'"
              autocomplete="current-password"
              placeholder="请输入密码"
            />
            <button type="button" style="padding: 4px; color: var(--dim);" @click="showPwd = !showPwd">
              <EyeOff v-if="showPwd" />
              <Eye v-else />
            </button>
          </div>
        </div>

        <button class="btn btn-primary" type="submit" style="width: 100%; padding: 11px; margin-top: 6px;" :disabled="loading">
          {{ loading ? '正在验证身份...' : '登录管理平台' }}
        </button>
      </form>

      <div class="quick-accounts">
        <div style="font-size: 12px; color: var(--dim); display: flex; justify-content: space-between;">
          <span>快速体验账号（点击自动填入）</span>
          <span>支持三角色 RBAC</span>
        </div>
        <div class="quick-grid">
          <button type="button" class="quick-btn" @click="fillAccount('admin', 'Admin@123456')">
            <strong>admin · 管理员</strong>
            <span>规则管理 / 用户管理 / 全局统计</span>
          </button>
          <button type="button" class="quick-btn" @click="fillAccount('auditor', 'Meta@123456')">
            <strong>auditor · 审计员</strong>
            <span>日志审计 / 报告导出 / 全局只读</span>
          </button>
          <button type="button" class="quick-btn" @click="fillAccount('alice', 'Meta@123456')">
            <strong>alice · 用户甲</strong>
            <span>普通用户 · 仅本人任务与统计</span>
          </button>
          <button type="button" class="quick-btn" @click="fillAccount('bob', 'Meta@123456')">
            <strong>bob · 用户乙</strong>
            <span>普通用户 · 数据隔离对照账号</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
