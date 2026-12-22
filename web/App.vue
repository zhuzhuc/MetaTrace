<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  Menu, X, FolderOpen, LayoutDashboard, ListChecks, SlidersHorizontal, Users, ShieldCheck,
  FileSearch, UserCircle, LogOut, CheckCircle2, AlertCircle
} from 'lucide-vue-next'
import { api, setAuthLostHandler } from './src/api/client'
import type { UserProfile } from './src/types'
import { vGlide } from './src/utils/glide'
import ThemeButton from './src/components/ThemeButton.vue'
import Brand from './src/components/Brand.vue'
import Workspace from './src/components/Workspace.vue'
import LoginView from './src/components/LoginView.vue'
import DashboardView from './src/components/DashboardView.vue'
import TasksView from './src/components/TasksView.vue'
import RulesView from './src/components/RulesView.vue'
import UsersView from './src/components/UsersView.vue'
import RolesView from './src/components/RolesView.vue'
import AuditView from './src/components/AuditView.vue'
import ProfileView from './src/components/ProfileView.vue'

const menuOpen = ref(false)
const ruleTarget = ref<number>()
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
    { id: 'dashboard', label: '风险概览', icon: LayoutDashboard, group: '监测中心', perm: 'stats:read' },
    { id: 'workspace', label: '文件工作台', icon: FolderOpen, group: '监测中心', perm: 'task:create' },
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

const menuToggle = ref<HTMLButtonElement>()
function closeMenu() {
  menuOpen.value = false
  menuToggle.value?.focus()
}

function pickHomeTab(u: UserProfile) {
  if (u.mustChangePassword) return 'profile'
  const visible = navItems.value
  return visible.find(n => n.id === u.homeRoute)?.id ?? visible[0].id
}

function onLoggedIn(u: UserProfile) {
  user.value = u
  currentTab.value = pickHomeTab(u)
}

watch(currentTab, () => {
  menuOpen.value = false
  window.scrollTo(0, 0)
})

function clearView() {
  user.value = null
  menuOpen.value = false
  taskFilter.value = undefined
  openTaskId.value = null
  ruleTarget.value = undefined
}

async function doLogout() {
  try {
    await api.logout()
  } catch {
    clearView()
    showToast('本地视图已关闭，未能确认服务端注销。请检查网络后重试。', false)
    return
  }
  clearView()
  showToast('已安全退出当前会话', true)
}

function handleNavigate(tab: string, filter?: Record<string, string>) {
  menuOpen.value = false
  if (!navItems.value.some(n => n.id === tab)) return
  ruleTarget.value = undefined
  taskFilter.value = filter
  currentTab.value = tab
}

function handleOpenTask(id: number, filter?: Record<string, string>) {
  handleNavigate('tasks', filter)
  openTaskId.value = id
}

onMounted(async () => {
  setAuthLostHandler(() => {
    if (user.value) {
      clearView()
      showToast('登录会话已过期或被撤销，请重新登录', false)
    }
  })
  try {
    const restored = await api.restoreSession()
    if (restored) {
      onLoggedIn(restored)
    }
  } finally {
    booting.value = false
  }
})
</script>

<template>
  <div v-if="booting" class="splash" role="status"><Brand />正在连接服务…</div>
  <LoginView v-else-if="!user" @logged-in="onLoggedIn" />

  <div v-else class="app-shell" @keydown.esc="menuOpen && closeMenu()">
    <header class="topbar">
      <div class="topbar-inner">
        <button ref="menuToggle" class="icon-button mobile-menu" aria-label="打开菜单" aria-controls="navigation"
                :aria-expanded="menuOpen" @click="menuOpen = !menuOpen">
          <X v-if="menuOpen" /><Menu v-else />
        </button>
        <Brand />
        <nav v-glide id="navigation" aria-label="主导航" class="glide" :class="{ expanded: menuOpen }">
          <template v-for="(item, idx) in navItems" :key="item.id">
            <span v-if="idx && navItems[idx - 1].group !== item.group" class="nav-divider" aria-hidden="true" />
            <button class="nav-item" :class="{ active: currentTab === item.id }"
                    :aria-current="currentTab === item.id ? 'page' : undefined" @click="handleNavigate(item.id)">
              <component :is="item.icon" />
              {{ item.label }}
            </button>
          </template>
        </nav>
        <div class="account">
          <ThemeButton />
          <button class="profile-chip" :title="user.displayName + ' · ' + user.roleName" @click="handleNavigate('profile')">
            <span class="avatar">{{ user.displayName.slice(0, 1) }}</span>
            <span>{{ user.displayName }}</span>
          </button>
          <button class="icon-button" aria-label="退出登录" title="退出登录" @click="doLogout"><LogOut /></button>
        </div>
      </div>
    </header>
    <button v-if="menuOpen" class="menu-shade" aria-label="收起菜单" @click="closeMenu" />

    <main class="content" :key="currentTab">
        <Workspace
          v-if="currentTab === 'workspace' && user.permissions.includes('task:create') && !user.mustChangePassword"
          @open-task="id => handleOpenTask(id)"
          @navigate="handleNavigate"
          @toast="showToast"
        />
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
          :initial-version="ruleTarget"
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
          @jump-rules="version => { handleNavigate('rules'); ruleTarget = version }"
        />
        <ProfileView
          v-else-if="currentTab === 'profile'"
          :user="user"
          @updated="u => (user = u)"
          @password-changed="clearView"
          @toast="showToast"
        />
    </main>
  </div>

  <Transition name="notice">
  <div v-if="toast" role="status" class="toast" :class="toast.ok ? 'ok' : 'err'">
    <CheckCircle2 v-if="toast.ok" />
    <AlertCircle v-else />
    <span>{{ toast.msg }}</span>
  </div>
  </Transition>
</template>
