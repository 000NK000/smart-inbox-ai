import { zipSync, strToU8 } from 'fflate'

// Only these fields leave the app. Keep one row per application, including repeat roles.
const headers = {
  zh: ['公司', '岗位', '地点', '投递状态', '当前阶段', '申请结果', '投递日期', '下次跟进日期'],
  en: ['Company', 'Role', 'Location', 'Submission status', 'Stage', 'Outcome', 'Applied on', 'Follow-up date']
}
const stages = {
  PREPARING: ['准备中', 'Preparing'], APPLIED: ['已投递', 'Applied'],
  ASSESSMENT: ['笔试', 'Assessment'], INTERVIEW: ['面试', 'Interview'], RESULT: ['结果', 'Outcome']
}
const outcomes = {
  OFFER: ['Offer', 'Offer'], REJECTED: ['未通过', 'Rejected'],
  WITHDRAWN: ['已撤回', 'Withdrawn'], OTHER: ['其他结果', 'Other']
}

// Specific progress from a reviewed note is only valid while the saved stage still agrees.
// Never export free-form notes or let an old assessment mask a later outcome.
const reviewedStates = [
  ['APPLIED', null, '审核中', 'Under review'],
  ['ASSESSMENT', null, '笔试已提交', 'Assessment submitted'],
  ['ASSESSMENT', null, '笔试邀请已过期', 'Assessment expired'],
  ['RESULT', 'OTHER', '已终止', 'Process ended']
]

export function reviewedProgress(item, english = false) {
  const tag = item.notes?.match(/^【邮件核对 · ([^】\n]+)】/m)?.[1]
  const state = reviewedStates.find(([stage, result, label]) =>
    item.stage === stage && (item.result || null) === result && label === tag)
  return state?.[english ? 3 : 2]
}

export function submissionState(item) {
  if (item.stage === 'PREPARING') return item.appliedAt == null ? 'pending' : 'check'
  return ['APPLIED', 'ASSESSMENT', 'INTERVIEW', 'RESULT'].includes(item.stage) ? 'submitted' : 'check'
}

// Store the local calendar day as an Excel date. Never substitute the record creation date.
function day(value) {
  if (value == null || value === '') return null
  const d = new Date(value)
  if (!Number.isFinite(d.getTime())) return null
  return Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 86400000 + 25569
}

const statuses = { submitted: ['已投递', 'Submitted'], pending: ['未投递', 'Not submitted'], check: ['待核实', 'Check status'] }

export function applicationData(items, english = false) {
  const index = english ? 1 : 0
  return [...items].sort((a, b) => (b.appliedAt ?? -1) - (a.appliedAt ?? -1)).map(item => {
    const state = submissionState(item)
    const detail = reviewedProgress(item, english)
    const stage = item.stage !== 'RESULT' && detail ? detail : stages[item.stage]?.[index]
    const outcome = item.stage === 'RESULT' && detail ? detail : outcomes[item.result]?.[index]
    return [item.company, item.role, item.location, statuses[state][index], stage,
      outcome, day(item.appliedAt), day(item.nextActionAt)]
  })
}

function escapeText(value) {
  return String(value).replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\ufffe\uffff]/g, '')
    .replace(/_x[\da-f]{4}_/gi, token => '_x005F_' + token.slice(1))
    .replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
}

const ns = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
const rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
const xml = text => strToU8('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' + text)
function relationships(entries) {
  return xml(`<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">${entries.map(([type, target], i) =>
    `<Relationship Id="rId${i+1}" Type="${rel}/${type}" Target="${target}"/>`).join('')}</Relationships>`)
}

function worksheet(items, english) {
  const widths = [34, 56, 32, 23, 28, 20, 18, 21]
  const rows = [english ? headers.en : headers.zh, ...applicationData(items, english)]
  const cells = rows.map((values, i) => {
    let lines = 1
    const row = values.map((v, j) => {
      const ref = String.fromCharCode(65+j) + (i+1)
      if (v == null || v === '') return ''
      if (i > 0 && j >= 6) return `<c r="${ref}" s="2"><v>${v}</v></c>`
      const count = String(v).split('\n').reduce((n, part) =>
        n + Math.max(1, Math.ceil(part.replace(/[^\x00-\x7f]/g, 'xx').length / (widths[j]-4))), 0)
      lines = Math.max(lines, count)
      let style = i === 0 ? 1 : 0
      if (i && j === 3) style = statuses.submitted.includes(v) ? 3 : statuses.pending.includes(v) ? 4 : 5
      // Inline text keeps leading =, +, - and @ literal, including text sourced from email.
      return `<c r="${ref}" s="${style}" t="inlineStr"><is><t xml:space="preserve">${escapeText(v)}</t></is></c>`
    }).join('')
    return `<row r="${i+1}" ht="${i ? Math.min(400, 6 + 18*lines) : 30}" customHeight="1">${row}</row>`
  }).join('')
  const range = 'A1:H' + rows.length
  const cols = widths.map((w, i) => `<col min="${i+1}" max="${i+1}" width="${w}" customWidth="1"/>`).join('')
  return xml(`<worksheet xmlns="${ns}"><dimension ref="${range}"/>
    <sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>
    <cols>${cols}</cols><sheetData>${cells}</sheetData><autoFilter ref="${range}"/></worksheet>`)
}

function styles() {
  const fills = ['FF193457', 'FFDDF5EA', 'FFFFF0CD', 'FFFFDFE0'].map(color =>
    `<fill><patternFill patternType="solid"><fgColor rgb="${color}"/><bgColor indexed="64"/></patternFill></fill>`).join('')
  const formats = [0, 2, 0, 3, 4, 5].map((fill, i) =>
    `<xf numFmtId="${i === 2 ? 164 : 0}" fontId="${i === 1 ? 1 : 0}" fillId="${fill}" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center" horizontal="${i === 0 ? 'left' : 'center'}" wrapText="1"/></xf>`).join('')
  return xml(`<styleSheet xmlns="${ns}">
    <numFmts count="1"><numFmt numFmtId="164" formatCode="yyyy-mm-dd"/></numFmts>
    <fonts count="2"><font><sz val="10"/><name val="Helvetica Neue"/><color rgb="FF193457"/></font><font><b/><sz val="10"/><name val="Helvetica Neue"/><color rgb="FFFFFFFF"/></font></fonts>
    <fills count="6"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>${fills}</fills>
    <borders count="1"><border/></borders>
    <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
    <cellXfs count="6">${formats}</cellXfs>
    <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>`)
}

export function applicationWorkbook(items, english = false) {
  const type = 'application/vnd.openxmlformats-officedocument.spreadsheetml'
  return zipSync({
    '[Content_Types].xml': xml(`<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
      <Default Extension="xml" ContentType="application/xml"/>
      <Override PartName="/xl/workbook.xml" ContentType="${type}.sheet.main+xml"/>
      <Override PartName="/xl/styles.xml" ContentType="${type}.styles+xml"/>
      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="${type}.worksheet+xml"/></Types>`),
    '_rels/.rels': relationships([['officeDocument','xl/workbook.xml']]),
    'xl/workbook.xml': xml(`<workbook xmlns="${ns}" xmlns:r="${rel}"><sheets><sheet name="${english ? 'Applications' : '求职申请'}" sheetId="1" r:id="rId1"/></sheets></workbook>`),
    'xl/_rels/workbook.xml.rels': relationships([['worksheet','worksheets/sheet1.xml'], ['styles','styles.xml']]),
    'xl/styles.xml': styles(),
    'xl/worksheets/sheet1.xml': worksheet(items, english)
  }, { level: 4 })
}

export function downloadApplications(items, english = false) {
  const bytes = applicationWorkbook(items, english)
  const url = URL.createObjectURL(new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }))
  const link = document.createElement('a')
  link.href = url
  const today = new Date()
  const date = [today.getFullYear(), today.getMonth()+1, today.getDate()].map(n => String(n).padStart(2,'0')).join('-')
  link.download = 'job-applications-' + date + '.xlsx'
  document.body.append(link)
  try { link.click() } finally {
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
  }
}
