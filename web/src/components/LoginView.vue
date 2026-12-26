<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ChevronDown, ArrowRight, Lock, User, Eye, EyeOff, Server, AlertCircle, CheckCircle2, RefreshCw } from 'lucide-vue-next'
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
        <div class="login-emblem" aria-hidden="true">
          <svg viewBox="0 0 40 40" width="32" height="32">
            <path fill="#2754df" d="M1 34 8 8Q9 4 13 5L21 21 17 31 11 19 7 34Z"/>
            <path fill="#1539ac" d="M13 5 21 21 17 31 11 19Z"/>
            <path fill="#3979ff" d="M13 23 17 31 29 16 33 34H40L34 11Q33 7 29 8L17 23 14 17Z"/>
            <path fill="#00bcae" d="M21 0Q22 6 28 7 22 8 21 14 20 8 14 7 20 6 21 0Z"/>
          </svg>
        </div>
        <h1>{{ demo ? '演示登录' : '登录净迹平台' }}</h1>
        <p>使用平台账号进入文件元数据风险监测工作台</p>
        <div class="trust-pills" aria-label="安全特性">
          <span>原件不出本机</span>
          <span>JWT 双令牌</span>
          <span>三权分立审计</span>
        </div>
        <div v-if="errorMsg" role="alert" class="alert alert-error"><AlertCircle />{{ errorMsg }}</div>
        <form @submit.prevent="submit">
          <label for="account" class="field-label">用户名</label>
          <div class="search-box">
            <User />
            <input id="account" v-model="username" type="text" autocomplete="username" placeholder="请输入用户名" required />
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
        <details class="account-help">
          <summary>如何获取账号？<ChevronDown aria-hidden="true" /></summary>
          <p>请联系管理员创建账号并分配角色。首次登录时，请使用管理员提供的临时密码，并按提示设置新密码。</p>
        </details>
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
.login {
  min-height:100svh; display:grid; grid-template-rows: auto 1fr;
  background:
    radial-gradient(640px 360px at 18% 18%, color-mix(in srgb, var(--accent) 8%, transparent), transparent 68%),
    radial-gradient(560px 340px at 84% 82%, color-mix(in srgb, var(--aqua) 8%, transparent), transparent 68%),
    var(--bg);
}
.login > header { display:flex; justify-content:space-between; align-items:center; border-bottom:1px solid var(--line); background:color-mix(in srgb, var(--panel) 88%, transparent); backdrop-filter: blur(14px); padding: 14px 4%; }
.account-help { margin-top:17px; font-size:13px; }
.account-help summary { display:flex; gap:4px; align-items:center; justify-content:center; width:fit-content; margin:auto; cursor:pointer; color:var(--text-soft); padding:4px 10px; border-radius:20px; }
.account-help summary::-webkit-details-marker { display:none; }
.account-help summary:hover { background:var(--rail); }
.account-help svg { transition:transform .28s var(--ease); }
.account-help[open] svg { transform:rotate(180deg); }
.account-help p { animation:fadeUp .24s var(--ease); margin:10px 0 0; color:var(--text-soft); line-height:1.75; padding:12px 16px; border-radius:14px; background:var(--subtle); border: 1px solid var(--line); }
.login-frame {
  width:min(450px,92%); margin:28px auto; align-self:center; padding:34px 34px;
  background:var(--panel); border-radius:18px; border:1px solid var(--line-strong);
  box-shadow:var(--shadow),0 22px 60px color-mix(in srgb, var(--accent) 8%, transparent); animation:pop .32s var(--ease);
}
.login-card > h1,.login-card > p { text-align:center; }
.login-emblem {
  width: 52px; height: 52px; margin: 0 auto 14px; border-radius: 13px;
  display: grid; place-items: center;
  background: var(--blue-bg);
  border: 1px solid color-mix(in srgb, var(--accent) 24%, transparent);
  box-shadow: 0 0 0 6px color-mix(in srgb, var(--accent) 6%, transparent);
}
.login-card .alert-error { border-radius:10px; animation:fadeUp .22s var(--ease); }
.login-card { width: min(100%,390px); min-width: 0; }
h1 { font-size: 25px; margin: 0; letter-spacing: -.025em; }
.login-card > p { color: var(--dim); margin: 6px 0 14px; font-size: 14px; }
.trust-pills { display:flex; justify-content:center; flex-wrap:wrap; gap:6px; margin-bottom:22px; }
.trust-pills span {
  font-size:11.5px; font-weight:580; color:var(--text-soft); background:var(--subtle);
  border:1px solid var(--line); border-radius:6px; padding:3px 9px;
}
.field-label { font-size: 13.5px; margin-bottom: 8px; color: var(--text); font-weight: 620; }
.search-box { border-radius: 10px; background:var(--subtle); gap: 11px; padding: 0 13px; margin-bottom: 18px; }
.search-box:focus-within { background:var(--panel); }
.search-box:focus-within > svg { color:var(--accent); }
.search-box input { padding: 12px 0; font-size: 14.5px; }
.search-box svg { width: 18px; height: 18px; }
.search-box button { display: grid; place-items: center; padding: 5px; }
.sign-in { margin-top: 6px; padding: 12px; width: 100%; font-size: 15px; border-radius: 10px; }
.connection, .connection > *, .server-settings { display: flex; align-items: center; gap: 7px; }
.connection { margin-top: 18px; border-top: 1px solid var(--line); padding-top: 18px; justify-content: space-between; color: var(--dim); font-size: 13px; }
.connection button { padding: 6px 0; }
.connection button:hover { color: var(--accent); }
.connected { color:var(--green); background:var(--green-bg); padding:5px 10px; border-radius:99px; }
.retry { color: var(--red); }
.server-settings { animation:fadeUp .26s var(--ease); margin-top: 12px; }
.server-settings input { flex: 1; min-width: 0; }
.quick-grid { margin-top: 16px; display: grid; grid-template-columns: repeat(2,1fr); gap: 8px; }
@media(max-width: 800px) {
  .login > header { padding: 12px 6%; }
  .login-frame { margin:22px auto; padding:28px 20px; }
  h1 { font-size:26px; }
  .login-card > p { margin-bottom:22px; }
  .search-box:focus-within { background:var(--panel); }
.search-box:focus-within > svg { color:var(--accent); }
.search-box input { font-size:16px; }
}
</style>
