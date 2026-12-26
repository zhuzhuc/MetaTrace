export type RoleCode = 'USER' | 'ADMIN' | 'AUDITOR'
export type RiskLevel = 'HIGH' | 'MEDIUM' | 'LOW' | 'NONE'

export interface UserProfile {
  id: number
  username: string
  displayName: string
  email: string | null
  department: string | null
  roleCode: RoleCode
  roleName: string
  dataScope: 'SELF' | 'ALL' | 'ALL_READONLY'
  homeRoute: string
  status: string
  mustChangePassword: boolean
  lastLoginAt: string | null
  createdAt: string
  permissions: string[]
}

export interface AuthTokenResponse {
  accessToken: string
  refreshToken: string | null
  expiresInSeconds: number
  user: UserProfile
}

export interface PageResponse<T> {
  items: T[]
  total: number
  page: number
  size: number
  totalPages: number
}

export interface UserSummary {
  id: number
  username: string
  displayName: string
  email: string | null
  department: string | null
  roleCode: RoleCode
  roleName: string
  status: 'ACTIVE' | 'DISABLED'
  locked: boolean
  lockedUntil: string | null
  failedAttempts: number
  mustChangePassword: boolean
  lastLoginAt: string | null
  createdAt: string
}

export interface CredentialResult {
  user: UserSummary
  initialPassword: string
  expiresAt: string
  notice: string
}

export interface PermissionItem {
  code: string
  name: string
  category: string
  description: string
}

export interface RoleItem {
  id: number
  code: RoleCode
  name: string
  description: string
  homeRoute: string
  dataScope: string
  permissions: PermissionItem[]
}

export interface RuleFieldItem {
  fieldKey: string
  fieldLabel: string
  formats: string
  riskLevel: 'HIGH' | 'MEDIUM' | 'LOW'
  enabled: boolean
  defaultClean: boolean
  sortOrder: number
}

export interface RuleVersion {
  id: number
  versionNumber: number
  active: boolean
  publishedByUsername: string
  publishReason: string
  sourceVersionNumber: number | null
  publishedAt: string
  items: RuleFieldItem[]
}

export interface RuleDraft {
  id: number
  baseVersionNumber: number
  updatedByUsername: string
  updatedAt: string
  items: RuleFieldItem[]
}

export interface TaskListItem {
  id: number
  taskUuid: string
  displayId: string
  userId: number
  username: string
  userDisplayName: string
  ruleVersionNumber: number
  primaryFormat: string
  primaryRiskBefore: RiskLevel
  primaryStatus: string
  totalFiles: number
  scannedFiles: number
  hitFiles: number
  cleanedFiles: number
  partialFiles: number
  untouchedFiles: number
  noHitFiles: number
  failedFiles: number
  skippedFiles: number
  highRiskBefore: number
  highRiskAfter: number
  startedAt: string
  completedAt: string
}

export interface TaskSummaryGroup {
  fileFormat: string
  detectStatus: string
  cleanOutcome: string
  riskBefore: RiskLevel
  riskAfter: RiskLevel
  errorCode: string | null
  fileCount: number
}

export interface TaskFieldStat {
  fieldKey: string
  fieldLabel: string
  hitCount: number
  cleanedCount: number
  residualCount: number
}

export interface TaskDetail {
  summary: TaskListItem
  mediumRiskBefore: number
  lowRiskBefore: number
  mediumRiskAfter: number
  lowRiskAfter: number
  summaryItems: TaskSummaryGroup[]
  fieldStats: TaskFieldStat[]
}

export interface DailyTrendPoint {
  date: string
  scanned: number
  hit: number
  cleaned: number
  residualHigh: number
}

export interface FieldDistItem {
  fieldKey: string
  fieldLabel: string
  hitCount: number
  cleanedCount: number
  residualCount: number
}

export interface StatsResponse {
  totalTasks: number
  scannedFiles: number
  hitFiles: number
  cleanedFiles: number
  partialFiles: number
  untouchedFiles: number
  failedFiles: number
  skippedFiles: number
  highRiskBefore: number
  mediumRiskBefore: number
  lowRiskBefore: number
  highRiskAfter: number
  mediumRiskAfter: number
  lowRiskAfter: number
  cleanRate: number | null
  trend: DailyTrendPoint[]
  fieldDistribution: FieldDistItem[]
}

export interface AuditEvent {
  id: number
  eventCategory: 'LOGIN' | 'OPERATION'
  actorUserId: number | null
  actorUsername: string
  actorRole: string
  action: string
  targetType: string | null
  targetId: string | null
  outcome: 'SUCCESS' | 'FAILURE' | 'DENIED'
  reason: string | null
  requestId: string | null
  ipAddress: string | null
  createdAt: string
}

export interface AuditOverview {
  totalEvents: number
  loginFailures: number
  tokenReuseAlerts: number
  authDeniedCount: number
  ruleChanges: number
  auditExports: number
  lockedUsersCount: number
}

export interface SessionItem {
  id: string
  clientType: 'WEB' | 'DESKTOP' | string
  ipAddress: string | null
  userAgent: string | null
  createdAt: string
  lastActiveAt: string
  expiresAt: string
  current: boolean
}
