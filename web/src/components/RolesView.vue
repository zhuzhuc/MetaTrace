<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ShieldCheck, Check, Minus, RefreshCw, AlertCircle } from 'lucide-vue-next'
import { api, ApiError } from '../api/client'
import type { PermissionItem, RoleItem } from '../types'
import { roleClass } from '../utils/format'

const loading = ref(false)
const error = ref('')
const roles = ref<RoleItem[]>([])

const allPermissions = computed(() => {
  const map = new Map<string, PermissionItem>()
  for (const r of roles.value) {
    for (const p of r.permissions) {
      if (!map.has(p.code)) map.set(p.code, p)
    }
  }
  return Array.from(map.values())
})

function hasPerm(role: RoleItem, code: string) {
  return role.permissions.some(p => p.code === code)
}

function scopeLabel(scope: string) {
  return { SELF: '仅本人数据', ALL: '全局数据（可管理）', ALL_READONLY: '全局只读（独立审计）' }[scope] || scope
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    roles.value = await api.roles()
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '加载角色权限表失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1>角色与 RBAC 权限矩阵</h1>
        <p class="page-sub">系统采用单角色三权分立模型：普通用户、管理员、审计员职责隔离，权限点由服务端统一校验。</p>
      </div>
      <button class="btn" :disabled="loading" @click="load"><RefreshCw /> 刷新</button>
    </div>

    <div v-if="error" class="alert alert-error"><AlertCircle /><span>{{ error }}</span></div>

    <div style="display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px; margin-bottom: 18px;">
      <div v-for="r in roles" :key="r.id" class="card">
        <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px;">
          <span class="pill" :class="roleClass(r.code)"><ShieldCheck /> {{ r.name }}</span>
          <span class="mono" style="font-size: 12px; color: var(--dim);">{{ r.code }}</span>
        </div>
        <p style="font-size: 13px; color: var(--text-soft); margin: 0 0 12px; min-height: 40px;">{{ r.description }}</p>
        <div style="display: flex; justify-content: space-between; font-size: 12px; color: var(--dim); border-top: 1px solid var(--line); padding-top: 10px;">
          <span>数据范围：{{ scopeLabel(r.dataScope) }}</span>
          <span>权限数：{{ r.permissions.length }}</span>
        </div>
      </div>
    </div>

    <div class="card card-table">
      <div class="card-head">
        <h2>权限点对照矩阵</h2>
        <span style="font-size: 12px; color: var(--dim);">管理员不可读取审计日志，审计员不可提交或修改业务规则</span>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>模块</th>
              <th>权限标识</th>
              <th>能力说明</th>
              <th v-for="r in roles" :key="r.code" style="text-align: center;">{{ r.name }} ({{ r.code }})</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="p in allPermissions" :key="p.code">
              <td><span class="pill pill-muted">{{ p.category }}</span></td>
              <td class="mono" style="color: var(--accent);">{{ p.code }}</td>
              <td>
                <strong>{{ p.name }}</strong>
                <div style="font-size: 11.5px; color: var(--dim);">{{ p.description }}</div>
              </td>
              <td v-for="r in roles" :key="r.code" style="text-align: center;">
                <span v-if="hasPerm(r, p.code)" class="pill pill-green"><Check /> 允许</span>
                <span v-else style="color: #4d5873;"><Minus /></span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>
</template>
