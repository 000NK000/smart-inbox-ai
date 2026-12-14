import test from 'node:test'
import assert from 'node:assert/strict'
import { unzipSync, strFromU8 } from 'fflate'
import { applicationData, applicationWorkbook, submissionState } from './applicationExport.js'

test('export preserves all stages, duplicate roles and missing dates', () => {
  const items = ['PREPARING', 'APPLIED', 'ASSESSMENT', 'INTERVIEW', 'RESULT'].map(stage =>
    ({ stage, company: 'Example', role: 'Developer', createdAt: Date.now() }))
  items[4].result = 'WITHDRAWN'
  const rows = applicationData(items)
  assert.deepEqual(rows.map(r => r[3]), ['未投递', '已投递', '已投递', '已投递', '已投递'])
  assert.equal(rows[4][5], '已撤回')
  assert.ok(rows.every(r => r[6] === null))
  assert.equal(submissionState({stage:'PREPARING',appliedAt:Date.now()}), 'check')
  assert.equal(submissionState({stage:'UNKNOWN'}), 'check')
  assert.equal(applicationData([{stage:'APPLIED',appliedAt:new Date(2026,0,1,23).getTime()}], true)[0][6], 46023)
})

test('Excel cells are literal text with no notes, private links, mail or formulas', () => {
  const record = { stage: 'PREPARING', role: '=1+1', company: 'A&B <示例>', location: '@Test',
    notes: 'secret1', jobUrl: 'secret2', linkedMails: [{ subject: 'secret3' }] }
  const files = unzipSync(applicationWorkbook([record], true))
  const sheet = strFromU8(files['xl/worksheets/sheet1.xml'])
  assert.match(sheet, /A&amp;B &lt;示例&gt;/)
  assert.match(sheet, /Not submitted/)
  assert.match(sheet, /inlineStr"><is><t xml:space="preserve">=1\+1/)
  assert.match(sheet, /autoFilter ref="A1:H2"/)
  assert.match(sheet, /state="frozen"/)
  for (const file of Object.values(files)) assert.doesNotMatch(strFromU8(file), /secret|<f[ >]|TargetMode="External"/)
})

test('reviewed status distinguishes assessment expiry and termination without exporting notes', () => {
  const data = [
    {stage: 'ASSESSMENT', notes: '【邮件核对 · 笔试邀请已过期】private'},
    {stage: 'ASSESSMENT', notes: '【邮件核对 · 笔试已提交】private'},
    {stage: 'RESULT', result: 'OTHER', notes: '【邮件核对 · 已终止】private'},
    {stage: 'INTERVIEW', notes: '【邮件核对 · 审核中】private'},
    {stage: 'RESULT', result: 'OFFER', notes: '【邮件核对 · 已终止】private'}
  ]
  const rows = applicationData(data)
  assert.deepEqual(rows.map(r => r[4]), ['笔试邀请已过期','笔试已提交','结果','面试','结果'])
  assert.deepEqual(rows.map(r => r[5]), [undefined,undefined,'已终止',undefined,'Offer'])
  assert.doesNotMatch(JSON.stringify(rows), /private/)
})
