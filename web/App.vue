<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  Layers, FolderOpen, LayoutDashboard, ListChecks, SlidersHorizontal, Users, ShieldCheck,
  FileSearch, UserCircle, LogOut, ChevronRight, Server, CheckCircle2, AlertCircle
} from 'lucide-vue-next'
import { api, setAuthLostHandler } from './src/api/client'
import type { UserProfile } from './src/types'
import { roleClass } from './src/utils/format'
import Workspace from './src/components/Workspace.vue'
import LoginView from './src/components/LoginView.vue'
import DashboardView from './src/components/DashboardView.vue'
import TasksView from './src/components/TasksView.vue'
import RulesView from './src/components/RulesView.vue'
import UsersView from './src/components/UsersView.vue'
import RolesView from './src/components/RolesView.vue'
import AuditView from './src/components/AuditView.vue'
import ProfileView from './src/components/ProfileView.vue'

const booting = ref(true)
const user = ref<UserProfile | null>(null)
const currentTab = ref('dashboard')
const taskFilter = ref<Record<string, string> | undefined>()
const openTaskId = ref<number | null>(null)

const toast = ref<{ msg: string; ok: boolean } | null>(null)
let toastTimer: number | undefined

function showToast(msg: string, ok = true) {
  toast.value = { msg, ok }
  if (toastTimer) window.clearTimeout(toastTimer)
  toastTimer = window.setTimeout(() => (toast.value = null), 3600)
}

interface NavDef {
  id: string
  label: string
  icon: unknown
  group: string
  perm?: string
  anyPerm?: string[]
}

const navItems = computed<NavDef[]>(() => {
  if (!user.value) return []
  if (user.value.mustChangePassword) {
    return [{ id: 'profile', label: '修改初始密码', icon: UserCircle, group: '账号安全' }]
  }
  const perms = new Set(user.value.permissions)
  const defs: NavDef[] = [
    { id: 'workspace', label: '文件工作台', icon: FolderOpen, group: '监测中心', perm: 'task:create' },
    { id: 'dashboard', label: '风险概览', icon: LayoutDashboard, group: '监测中心', perm: 'stats:read' },
    { id: 'tasks', label: user.value.dataScope === 'SELF' ? '我的任务' : '清理记录', icon: ListChecks, group: '监测中心', perm: 'task:read' },
    { id: 'rules', label: '清理规则', icon: SlidersHorizontal, group: '策略管理', perm: 'rule:read' },
    { id: 'users', label: '用户管理', icon: Users, group: '系统管理', perm: 'user:manage' },
    { id: 'roles', label: '角色权限', icon: ShieldCheck, group: '系统管理', anyPerm: ['role:assign', 'role:read'] },
    { id: 'audit', label: '审计中心', icon: FileSearch, group: '合规审计', perm: 'audit:read' },
    { id: 'profile', label: '个人中心', icon: UserCircle, group: '账号安全' },
  ]
  return defs.filter(d => {
    if (d.perm) return perms.has(d.perm)
    if (d.anyPerm) return d.anyPerm.some(p => perms.has(p))
    return true
  })
})

const currentNavLabel = computed(() => navItems.value.find(n => n.id === currentTab.value)?.label || '首页')

function pickHomeTab(u: UserProfile) {
  if (u.mustChangePassword) return 'profile'
  if (u.permissions.includes('task:create')) return 'workspace'
  return u.homeRoute || 'dashboard'
}

function onLoggedIn(u: UserProfile) {
  user.value = u
  currentTab.value = pickHomeTab(u)
}

async function doLogout() {
  try {
    await api.logout()
  } catch {
    // ignore
  }
  user.value = null
  taskFilter.value = undefined
  openTaskId.value = null
  showToast('已安全退出当前会话', true)
}

function handleNavigate(tab: string, filter?: Record<string, string>) {
  taskFilter.value = filter
  currentTab.value = tab
}

function handleOpenTask(id: number) {
  openTaskId.value = id
  currentTab.value = 'tasks'
}

onMounted(async () => {
  setAuthLostHandler(() => {
    if (user.value) {
      user.value = null
      showToast('登录会话已过期或被撤销，请重新登录', false)
    }
  })
  try {
    const restored = await api.restoreSession()
    if (restored) {
      user.value = restored
      currentTab.value = pickHomeTab(restored)
    }
  } finally {
    booting.value = false
  }
})
</script>

<template>
  <div v-if="booting" class="login-page">
    <div style="text-align: center; color: var(--dim);">
      <div class="login-logo"><Layers /></div>
      <p>正在连接 MetaTrace 服务端...</p>
    </div>
  </div>

  <LoginView v-else-if="!user" @logged-in="onLoggedIn" />

  <div v-else class="app-shell">
    <aside class="sidebar">
      <div class="brand">
        <div class="brand-logo"><Layers /></div>
        <div>
          <div class="brand-name">MetaTrace</div>
          <div class="brand-sub">净迹 · 元数据风险监测</div>
        </div>
      </div>

      <nav style="flex: 1; overflow-y: auto;">
        <template v-for="(item, idx) in navItems" :key="item.id">
          <div v-if="idx === 0 || navItems[idx - 1].group !== item.group" class="nav-section">
            {{ item.group }}
          </div>
          <button
            class="nav-item"
            :class="{ active: currentTab === item.id }"
            @click="currentTab = item.id; taskFilter = undefined"
          >
            <component :is="item.icon" />
            <span>{{ item.label }}</span>
          </button>
        </template>
      </nav>

      <div class="sidebar-footer">
        <div class="user-card" @click="currentTab = 'profile'">
          <div class="avatar">{{ user.displayName.slice(0, 1) }}</div>
          <div class="user-meta">
            <strong>{{ user.displayName }}</strong>
            <span>{{ user.username }} · {{ user.roleName }}</span>
          </div>
        </div>
        <button class="btn btn-sm" style="width: 100%; justify-content: center;" @click="doLogout">
          <LogOut /> 退出登录
        </button>
      </div>
    </aside>

    <main class="main-area">
      <header class="topbar">
        <div class="crumb">
          <span>净迹管理平台</span>
          <ChevronRight style="width: 14px; height: 14px;" />
          <strong>{{ currentNavLabel }}</strong>
        </div>
        <div class="topbar-right">
          <span>{{ user.displayName }}</span>
          <span class="pill pill-blue">{{ user.roleName }}</span>
        </div>
      </header>

      <div class="content">
        <Workspace v-if="currentTab === 'workspace' && user.permissions.includes('task:create') && !user.mustChangePassword" />
        <DashboardView
          v-else-if="currentTab === 'dashboard'"
          :user="user"
          @navigate="handleNavigate"
          @open-task="handleOpenTask"
        />
        <TasksView
          v-else-if="currentTab === 'tasks'"
          :user="user"
          :initial-filter="taskFilter"
          :open-task-id="openTaskId"
          @clear-open-task="openTaskId = null"
        />
        <RulesView
          v-else-if="currentTab === 'rules'"
          :user="user"
          @toast="showToast"
        />
        <UsersView
          v-else-if="currentTab === 'users'"
          :user="user"
          @toast="showToast"
        />
        <RolesView v-else-if="currentTab === 'roles'" />
        <AuditView
          v-else-if="currentTab === 'audit'"
          @toast="showToast"
          @jump-task="handleOpenTask"
          @jump-rules="currentTab = 'rules'"
        />
        <ProfileView
          v-else-if="currentTab === 'profile'"
          :user="user"
          @updated="u => (user = u)"
          @password-changed="user = null"
          @toast="showToast"
        />
      </div>
    </main>
  </div>

  <div v-if="toast" class="toast" :class="toast.ok ? 'ok' : 'err'">
    <CheckCircle2 v-if="toast.ok" />
    <AlertCircle v-else />
    <span>{{ toast.msg }}</span>
  </div>
</template>
