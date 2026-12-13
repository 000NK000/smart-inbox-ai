export const labels = {
  TODAY: '今天到期', WEATHER: '今日天气', MAIL: '重点邮件', REVIEW: '邮件提醒',
  OVERDUE: '已逾期', UPCOMING: '即将到期', UNDATED: '未设期限',
  SECURITY: '安全提醒', INTERVIEW: '面试与考试', DEADLINE: '截止提醒',
  ACTION: '需要处理', CHANGE: '安排变更', STARRED: '星标邮件', REMINDER: '提醒到期'
}

// The PC owns the 09:00 issue boundary. Keep the previous report visible while the next is built.
export function currentReport(report) {
  return Array.isArray(report?.lines) ? report : null
}

// Keep actionable findings from ordinary mail in the main report, even if the subject
// didn't trigger a deadline rule. Informational items stay available in the appendix.
export function splitReport(rows) {
  const main = [], appendix = []
  for (const row of rows) {
    const actionable = /请于|请在|务必|必须|尽快|需要你|要求你|截止|截至|面试邀请|需回复|需提交|异常登录|可疑活动|停课|改期/.test(row.text)
    const passive = /无需|无须|不需要|仅供|已过期|已截止|已结束|已失效/.test(row.text)
    if (!row.keptOn && row.group === 'REVIEW' && (!actionable || passive)) appendix.push(row)
    else main.push(row)
  }
  return { main, appendix }
}

export function reportRows(report, tasks) {
  const byId = new Map(tasks.map(task => [String(task.id), task]))
  return (report?.lines || []).flatMap(line => {
    const task = line.taskId == null ? null : byId.get(String(line.taskId))
    if (!line.keptOn && task?.status === 'COMPLETED') return []
    const id = line.itemId || (line.taskId != null ? 'task-' + line.taskId : line.mailId != null ? 'mail-' + line.mailId : 'weather')
    const label = task?.status === 'COMPLETED' ? '已完成' : line.archived ? '历史简报' : labels[line.reason] || labels[line.group]
    return [{ ...line, id, task, label }]
  })
}
