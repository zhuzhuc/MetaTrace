import type {
  AuditEvent,
  AuditOverview,
  AuthTokenResponse,
  CredentialResult,
  PageResponse,
  RoleItem,
  RuleDraft,
  RuleFieldItem,
  RuleVersion,
  SessionItem,
  StatsResponse,
  TaskDetail,
  TaskListItem,
  UserProfile,
  UserSummary,
} from '../types'

export class ApiError extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

interface TimeFilter { from?: string; to?: string }
interface AuditFilters extends TimeFilter { category?: string; actor?: string; action?: string; outcome?: string }

const STORAGE_SERVER_KEY = 'metatrace_server_url'

function detectDefaultBase(): string {
  const saved = localStorage.getItem(STORAGE_SERVER_KEY)
  if (saved) return saved.replace(/\/+$/, '')
  if (window.location.protocol === 'file:') {
    return 'http://127.0.0.1:8080'
  }
  return ''
}

let serverBase = detectDefaultBase()
let accessToken: string | null = null
let refreshInFlight: Promise<boolean> | null = null
let onAuthLost: (() => void) | null = null

export function getServerBase(): string {
  return serverBase
}

export function setServerBase(url: string) {
  const cleaned = url.trim().replace(/\/+$/, '')
  serverBase = cleaned
  if (cleaned) localStorage.setItem(STORAGE_SERVER_KEY, cleaned)
  else localStorage.removeItem(STORAGE_SERVER_KEY)
}

export function setAuthLostHandler(handler: () => void) {
  onAuthLost = handler
}

export function clearMemoryToken() {
  accessToken = null
}

export function hasMemoryToken(): boolean {
  return Boolean(accessToken)
}

function buildUrl(path: string, params?: Record<string, string | number | undefined | null>): string {
  const full = `${serverBase}/api/v1${path}`
  if (!params) return full
  const qs = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && String(v).trim() !== '') {
      qs.set(k, String(v).trim())
    }
  }
  const s = qs.toString()
  return s ? `${full}?${s}` : full
}

async function tryRefresh(): Promise<boolean> {
  if (refreshInFlight) return refreshInFlight
  refreshInFlight = (async () => {
    try {
      const res = await fetch(buildUrl('/auth/refresh'), {
        method: 'POST',
        signal: AbortSignal.timeout(12000),
        credentials: 'include',
        headers: {
          'Content-Type': 'application/json',
          'X-MetaTrace-Client': 'WEB',
        },
        body: '{}',
      })
      if (!res.ok) {
        accessToken = null
        return false
      }
      const data = (await res.json()) as AuthTokenResponse
      accessToken = data.accessToken
      return true
    } catch {
      return false
    } finally {
      refreshInFlight = null
    }
  })()
  return refreshInFlight
}

async function request<T>(
  path: string,
  options: {
    method?: string
    body?: unknown
    params?: Record<string, string | number | undefined | null>
    skipAuth?: boolean
    rawText?: boolean
    retried?: boolean
  } = {}
): Promise<T> {
  const headers: Record<string, string> = {
    'X-MetaTrace-Client': 'WEB',
  }
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }
  if (!options.skipAuth && accessToken) {
    headers['Authorization'] = `Bearer ${accessToken}`
  }

  let res: Response
  try {
    res = await fetch(buildUrl(path, options.params), {
      signal: AbortSignal.timeout(15000),
      method: options.method || 'GET',
      credentials: 'include',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    })
  } catch (e) {
    if (e instanceof DOMException && e.name === 'TimeoutError') {
      throw new ApiError(0, 'TIMEOUT', '请求超时，请检查网络后重试')
    }
    throw new ApiError(0, 'NETWORK_ERROR', '无法连接到服务，请检查网络和服务地址')
  }

  if (res.status === 401 && !options.skipAuth) {
    if (!options.retried && await tryRefresh()) {
      return request<T>(path, { ...options, retried: true })
    }
    accessToken = null
    onAuthLost?.()
  }

  if (!res.ok) {
    let code = 'HTTP_' + res.status
    let msg = res.status === 403 ? '当前账号无权查看，请联系管理员' : `请求失败 (${res.status})`
    try {
      const err = await res.json()
      if (err?.code) code = err.code
      if (err?.message) msg = err.message
    } catch {
      // ignore non-json error body
    }
    throw new ApiError(res.status, code, msg)
  }

  if (options.rawText) {
    return (await res.text()) as unknown as T
  }
  return (await res.json()) as T
}

export const api = {
  health: () => request<{ status: string; service: string; version: string }>('/health', { skipAuth: true }),

  login: async (username: string, password: string): Promise<AuthTokenResponse> => {
    const resp = await request<AuthTokenResponse>('/auth/login', {
      method: 'POST',
      skipAuth: true,
      body: { username, password, clientType: 'WEB' },
    })
    accessToken = resp.accessToken
    return resp
  },

  restoreSession: async (): Promise<UserProfile | null> => {
    const ok = await tryRefresh()
    if (!ok) return null
    try {
      return await request<UserProfile>('/auth/me')
    } catch {
      accessToken = null
      return null
    }
  },

  me: () => request<UserProfile>('/auth/me'),

  updateProfile: (displayName: string, email: string, department: string) =>
    request<UserProfile>('/auth/profile', {
      method: 'PUT',
      body: { displayName, email, department },
    }),

  changePassword: async (currentPassword: string, newPassword: string) => {
    const res = await request<{ message: string }>('/auth/password', {
      method: 'POST',
      body: { currentPassword, newPassword },
    })
    accessToken = null
    return res
  },

  logout: async () => {
    try {
      await request<{ message: string }>('/auth/logout', { method: 'POST' })
    } finally {
      accessToken = null
    }
  },

  mySessions: () => request<SessionItem[]>('/auth/sessions'),
  revokeSession: (id: string) => request<{ message: string }>(`/auth/sessions/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  revokeOtherSessions: () => request<{ revokedCount: number; message: string }>('/auth/sessions/others', { method: 'DELETE' }),

  // Stats & Tasks
  stats: (range: TimeFilter) => request<StatsResponse>('/stats', { params: { ...range } }),

  tasks: (params: TimeFilter & {
    metric?: string
    q?: string
    username?: string
    format?: string
    risk?: string
    status?: string
    ruleVersion?: number | ''
    page?: number
    size?: number
  }) => request<PageResponse<TaskListItem>>('/tasks', { params: { ...params } }),

  taskDetail: (id: number) => request<TaskDetail>(`/tasks/${id}`),

  submitTask: (payload: {
    taskUuid: string
    ruleVersionNumber: number
    startedAt: string
    completedAt: string
    summaryItems: Array<{
      fileFormat: string
      detectStatus: string
      cleanOutcome: string
      riskBefore: string
      riskAfter: string
      errorCode?: string | null
      fileCount: number
    }>
    fieldStats?: Array<{
      fieldKey: string
      fieldLabel: string
      hitCount: number
      cleanedCount: number
      residualCount: number
    }>
  }) => request<TaskDetail>('/tasks', { method: 'POST', body: payload }),

  // Rules
  activeRule: () => request<RuleVersion>('/rules/active'),
  ruleVersions: () => request<RuleVersion[]>('/rules/versions'),
  ruleDrafts: () => request<RuleDraft[]>('/rules/drafts'),
  createRuleDraft: (baseVersionNumber: number, items: RuleFieldItem[]) =>
    request<RuleDraft>('/rules/drafts', {
      method: 'POST',
      body: { baseVersionNumber, items },
    }),
  publishRuleDraft: (draftId: number, reason: string) =>
    request<RuleVersion>(`/rules/drafts/${draftId}/publish`, {
      method: 'POST',
      body: { reason },
    }),
  rollbackRule: (versionId: number, reason: string) =>
    request<RuleVersion>(`/rules/versions/${versionId}/rollback`, {
      method: 'POST',
      body: { reason },
    }),

  // Users & Roles
  users: (params: { q?: string; role?: string; status?: string; page?: number; size?: number }) =>
    request<PageResponse<UserSummary>>('/users', { params }),

  createUser: (payload: {
    username: string
    displayName: string
    roleCode: string
    email: string
    department: string
    reason: string
  }) => request<CredentialResult>('/users', { method: 'POST', body: payload }),

  updateUserStatus: (id: number, action: 'ENABLE' | 'DISABLE' | 'UNLOCK', reason: string) =>
    request<UserSummary>(`/users/${id}/status`, { method: 'PATCH', body: { action, reason } }),

  updateUserRole: (id: number, roleCode: string, reason: string) =>
    request<UserSummary>(`/users/${id}/role`, { method: 'PATCH', body: { roleCode, reason } }),

  resetUserPassword: (id: number, reason: string) =>
    request<CredentialResult>(`/users/${id}/reset-password`, { method: 'POST', body: { reason } }),

  roles: () => request<RoleItem[]>('/roles'),

  // Audit
  auditOverview: () => request<AuditOverview>('/audit/overview'),
  auditEvents: (params: AuditFilters & { taskId?: number; page?: number; size?: number }) =>
    request<PageResponse<AuditEvent>>('/audit/events', { params: { ...params } }),

  exportAuditCsv: (filters: AuditFilters) =>
    request<string>('/audit/exports', {
      method: 'POST',
      body: {
        category: filters.category || null,
        actor: filters.actor || null,
        action: filters.action || null,
        outcome: filters.outcome || null,
        from: filters.from,
        to: filters.to,
      },
      rawText: true,
    }),
}
