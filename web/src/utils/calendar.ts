// Calendar filters are Beijing civil days, independent of the browser's timezone.
// The API uses inclusive Instant bounds; keep the last microsecond of the day.
export interface DateRange { start: string; end: string }
const calendar = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit'
})
export function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const date = new Date(iso)
  if (!Number.isFinite(+date)) return '—'
  return calendar.format(date) + ' ' + date.toLocaleTimeString('en-GB', {
    timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hourCycle: 'h23'
  })
}
export function recent(days: number): DateRange {
  const now = Date.now()
  return { start: calendar.format(now - (days - 1) * 86400000), end: calendar.format(now) }
}
export function bounds({ start, end }: DateRange) {
  return {
    from: start ? start + 'T00:00:00+08:00' : undefined,
    to: end ? end + 'T23:59:59.999999+08:00' : undefined
  }
}
export function dateError({ start, end }: DateRange, stats = false) {
  if (stats && (!start || !end)) return '请选择起止日期'
  if (start && end && start > end) return '开始日期不能晚于结束日期'
  if (stats && Date.parse(end) - Date.parse(start) >= 365 * 86400000) return '统计范围不能超过 365 天'
  return ''
}
