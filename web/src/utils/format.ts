export function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export function riskLabel(risk: string): string {
  switch (risk) {
    case 'HIGH': return '高风险'
    case 'MEDIUM': return '中风险'
    case 'LOW': return '低风险'
    default: return '无风险'
  }
}

export function riskClass(risk: string): string {
  switch (risk) {
    case 'HIGH': return 'pill-red'
    case 'MEDIUM': return 'pill-amber'
    case 'LOW': return 'pill-blue'
    default: return 'pill-green'
  }
}

export function statusLabel(status: string): string {
  switch (status) {
    case 'CLEANED': return '已清理'
    case 'PARTIAL': return '部分清理'
    case 'UNTOUCHED': return '未处理'
    case 'NO_HIT': return '未命中'
    case 'FAILED': return '失败'
    case 'SKIPPED': return '跳过'
    default: return status
  }
}

export function statusClass(status: string): string {
  switch (status) {
    case 'CLEANED':
    case 'NO_HIT': return 'pill-green'
    case 'PARTIAL': return 'pill-amber'
    case 'UNTOUCHED':
    case 'FAILED': return 'pill-red'
    default: return 'pill-muted'
  }
}

export function roleClass(role: string): string {
  switch (role) {
    case 'ADMIN': return 'pill-purple'
    case 'AUDITOR': return 'pill-amber'
    default: return 'pill-blue'
  }
}

export function actionLabel(action: string): string {
  const map: Record<string, string> = {
    LOGIN_SUCCESS: '登录成功',
    LOGIN_FAILED: '登录失败',
    LOGOUT: '退出登录',
    TOKEN_REUSE_DETECTED: '令牌重用告警',
    PASSWORD_CHANGED: '修改密码',
    PROFILE_UPDATED: '更新资料',
    USER_CREATED: '创建用户',
    USER_STATUS_CHANGED: '变更账号状态',
    USER_UNLOCKED: '解锁账号',
    USER_ROLE_CHANGED: '变更角色',
    USER_PASSWORD_RESET: '重置密码',
    RULE_PUBLISHED: '发布规则',
    RULE_ROLLED_BACK: '回滚规则',
    TASK_SUBMITTED: '上报任务',
    AUTH_DENIED: '越权拦截',
    AUDIT_EXPORTED: '导出审计报告',
    SYSTEM_BOOTSTRAP: '系统初始化',
  }
  return map[action] || action
}
