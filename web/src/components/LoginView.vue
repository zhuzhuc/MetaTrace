<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ArrowRight, Lock, User, Eye, EyeOff, Server, AlertCircle, CheckCircle2, RefreshCw } from 'lucide-vue-next'
import ThemeButton from './ThemeButton.vue'
import Brand from './Brand.vue'
import { api, ApiError, getServerBase, setServerBase } from '../api/client'
import type { UserProfile } from '../types'

const emit = defineEmits<{
  (e: 'logged-in', user: UserProfile): void
}>()

// Demo credentials are omitted from the normal production bundle.
const demo = import.meta.env.MODE === 'demo'
const username = ref('')
const password = ref('')
const showPwd = ref(false)
const loading = ref(false)
const errorMsg = ref('')

const showServer = ref(false)
const serverUrl = ref(getServerBase() || window.location.origin)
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
  try {
    const url = new URL(serverUrl.value)
    if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash) throw Error()
    setServerBase(url.href === window.location.origin + '/' ? '' : url.href)
    password.value = ''
    errorMsg.value = ''
  } catch {
    errorMsg.value = '请输入有效的 HTTP 或 HTTPS 服务地址'
    return
  }
  checkServer()
}

function fillAccount(u: string, p: string) {
  username.value = u
  password.value = p
  errorMsg.value = ''
}

async function submit() {
  if (loading.value) return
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
  <main class="login">
    <header><Brand /><ThemeButton /></header>
    <section class="login-frame">
      <div class="login-card">
        <h1>{{ demo ? '演示登录' : '登录' }}</h1>
        <p>使用你的平台账号登录</p>
        <div v-if="errorMsg" role="alert" class="alert alert-error"><AlertCircle />{{ errorMsg }}</div>
        <form @submit.prevent="submit">
          <label for="account" class="field-label">用户名</label>
          <div class="search-box">
            <User />
            <input id="account" v-model="username" autocomplete="username" placeholder="请输入用户名" required />
          </div>
          <label for="password" class="field-label">密码</label>
          <div class="search-box">
            <Lock />
            <input id="password" v-model="password" :type="showPwd ? 'text' : 'password'"
                   autocomplete="current-password" placeholder="请输入密码" required />
            <button :aria-label="showPwd ? '隐藏密码' : '显示密码'" type="button" @click="showPwd = !showPwd">
              <EyeOff v-if="showPwd" /><Eye v-else />
            </button>
          </div>
          <button class="btn btn-primary sign-in" type="submit" :disabled="loading">
            {{ loading ? '正在验证身份…' : '登录' }}<ArrowRight />
          </button>
        </form>
        <div class="connection">
          <span v-if="serverOnline === 'online'" class="connected"><CheckCircle2 />服务已连接</span>
          <span v-else-if="serverOnline === 'checking'"><RefreshCw class="spin" />连接中…</span>
          <button v-else class="retry" @click="checkServer"><RefreshCw />连接失败，重试</button>
          <button :aria-expanded="showServer" @click="showServer = !showServer"><Server />服务地址</button>
        </div>
        <form v-if="showServer" class="server-settings" @submit.prevent="applyServer">
          <input v-model="serverUrl" aria-label="服务地址" class="input" type="url" required />
          <button class="btn" :disabled="loading || serverOnline === 'checking'">应用并测试</button>
        </form>
        <div v-if="demo" class="quick-grid">
          <button v-for="(label, key) in {admin:'管理员', auditor:'审计员', alice:'用户甲', bob:'用户乙'}"
            :key="key" class="btn quick-btn" @click="fillAccount(key, key === 'admin' ? 'Admin@123456' : 'Meta@123456')">
            {{ key }} · {{ label }}
          </button>
        </div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.login { min-height:100svh; display:grid; grid-template-rows: auto 1fr; background:var(--bg); }
.login > header { display:flex; justify-content:space-between; align-items:center; border-bottom:1px solid var(--line); background:var(--panel); padding: 16px 4%; }
.login-frame {
  width:min(454px,92%); margin:36px auto; align-self:center; padding:38px;
  background:var(--panel); border-radius:26px; border:1px solid var(--line);
  box-shadow:0 18px 52px #10111409,0 3px 8px #10111406; animation:pop .32s var(--ease);
}
.login-card > h1,.login-card > p { text-align:center; }
.login-card .alert-error { border-radius:20px; animation:fadeUp .22s var(--ease); }
.login-card { width: min(100%,390px); min-width: 0; }
h1 { font-size: 28px; margin: 0; letter-spacing: -.03em; }
.login-card > p { color: var(--dim); margin: 6px 0 28px; font-size: 15px; }
.field-label { font-size: 14px; margin-bottom: 9px; color: var(--text); font-weight: 600; }
.search-box { border-radius: 99px; background:var(--subtle); gap: 12px; padding: 0 14px; margin-bottom: 23px; }
.search-box input { padding: 14px 0; font-size: 15px; }
.search-box svg { width: 19px; height: 19px; }
.search-box button { display: grid; place-items: center; padding: 5px; }
.sign-in { margin-top: 7px; padding: 13px; width: 100%; font-size: 16px; }
.connection, .connection > *, .server-settings { display: flex; align-items: center; gap: 7px; }
.connection { margin-top: 28px; border-top: 1px solid var(--line); padding-top: 18px; justify-content: space-between; color: var(--dim); font-size: 13px; }
.connection button { padding: 6px 0; }
.connection button:hover { color: var(--accent); }
.connected { color: var(--green); }
.retry { color: var(--red); }
.server-settings { animation:fadeUp .26s var(--ease); margin-top: 12px; }
.server-settings input { flex: 1; min-width: 0; }
.quick-grid { margin-top: 16px; display: grid; grid-template-columns: repeat(2,1fr); gap: 8px; }
@media(max-width: 800px) {
  .login > header { padding: 12px 6%; }
  .login-frame { margin:22px auto; padding:28px 20px; }
  h1 { font-size:26px; }
  .login-card > p { margin-bottom:22px; }
  .search-box input { font-size:16px; }
}
</style>
