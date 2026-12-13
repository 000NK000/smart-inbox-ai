import { test } from 'node:test'
import assert from 'node:assert/strict'
import { currentReport, reportRows, splitReport } from './dailyBrief.js'

test('only ordinary FYIs are folded, with all precomputed text retained', () => {
  const news = { group: 'REVIEW', text: '周报已发布，无需回复。' }
  const request = { group: 'REVIEW', text: '请在本周五之前提交。' }
  const task = { group: 'UNDATED', text: '整理材料。' }
  assert.deepEqual(splitReport([news, request, task]), { main: [request, task], appendix: [news] })
})

test('issue stays available across midnight and retained items stay accessible even after task completion', () => {
  const report = { date: '2026-12-12', issue: '2026-12-12', lines: [
    { taskId: 'a', keptOn: '2026-12-11', archived: true, group: 'TODAY' },
    { mailId: 3, keptOn: '2026-12-11', archived: true, group: 'REVIEW', text: '无需回复。' },
    { itemId: 'weather-2026-12-11', group: 'WEATHER', keptOn: '2026-12-11', archived: true },
    { itemId: 'weather-2026-12-12', group: 'WEATHER' }
  ] }
  const rows = reportRows(currentReport(report), [{ id: 'a', status: 'COMPLETED' }])
  assert.equal(rows[0].label, '已完成')
  assert.equal(rows[1].label, '历史简报')
  assert.equal(splitReport(rows).main.length, 4)
  assert.notEqual(rows[2].id, rows[3].id)
})

test('never match by title or present completed tasks as pending while the snapshot is refreshing', () => {
  const report = { lines: [
    { taskId: 'a', title: 'same', group: 'TODAY' }, { taskId: 'b', title: 'same', group: 'OVERDUE', mailId: 3 },
    { mailId: 1, title: 'same', group: 'MAIL' }, { group: 'WEATHER' }
  ] }
  const rows = reportRows(report, [{ id: 'b', notes: 'correct' }, { id: 'a', status: 'COMPLETED' }])
  assert.deepEqual(rows.map(r => r.id), ['task-b', 'mail-1', 'weather'])
  assert.equal(rows[0].task.notes, 'correct')
  assert.equal(rows[0].mailId, 3)
})
