import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { JSDOM } from 'jsdom'
import { parse, compileScript } from '@vue/compiler-sfc'

const dom = new JSDOM('<div id="career-test"></div>', { url: 'http://localhost/' })
Object.assign(globalThis, { window: dom.window, document: dom.window.document, Element: dom.window.Element, SVGElement: dom.window.SVGElement })
const Vue = await import('vue')
const i18n = await import('../i18n/index.js')
const tick = async () => { for (let i = 0; i < 15; i++) { await Promise.resolve(); await Vue.nextTick() } }
const source = await readFile(new URL('./JobApplicationCenter.vue', import.meta.url), 'utf8')
function compile(modules) {
  const exposed = 'applications, suggestions, choices, explicitChoices, draft, editing, editor, editorStale, linkTargetId, linkMailId, load, openEditor, save, refreshApplications'
  const { descriptor } = parse(source.replace('</script>', `\ndefineExpose({ ${exposed} })\n</script>`))
  const script = compileScript(descriptor, { id: 'career-test', inlineTemplate: true })
  const compiled = script.content.replace(/^import\s+(.+?)\s+from\s+['"]([^'"]+)['"];?\s*$/gm, (_statement, binding, path) => {
    assert.ok(path in modules, 'Unmocked import: ' + path)
    return 'const ' + (binding.startsWith('{') ? binding.replace(/\bas\b/g, ':') : binding) + ' = modules[' + JSON.stringify(path) + '];'
  }).replace('export default', 'return')
  return new Function('modules', compiled)(modules)
}
function seed() {
  const application = (id, company, version) => ({ id, company, version, role: 'Software Engineer Intern', stage: 'APPLIED', result: null, location: '', jobUrl: '', notes: '', appliedAt: null, nextActionAt: null, linkedMails: [] })
  const nex = application('nex', 'NEX', 3), bex = application('bex', 'BEX', 7)
  nex.linkedMails = Array.from({ length: 4 }, (_, index) => ({ id: 100 + index, subject: `Recruiting email ${index + 1}`, receivedAt: '2026-09-20T12:00:00Z' }))
  return {
    applications: [nex, bex], stageCounts: { APPLIED: 2 }, analysis: { status: 'IDLE' },
    suggestions: [{ mailId: 50, mailSubject: 'BEX assessment', sender: 'hiring@example.com', receivedAt: '2026-09-20T12:00:00Z', company: 'BEX', role: bex.role, suggestedStage: 'ASSESSMENT', summary: 'Assessment invitation', evidence: 'Complete the assessment', preparations: [{ title: 'Practice', details: 'Review the assessment format' }], matchedApplicationId: 'bex', version: 9 }]
  }
}
async function mountCareer(options = {}) {
  i18n.setLocale('zh-CN')
  const state = options.state || seed(), calls = [], messages = [], events = []
  const axios = {
    async get(url, config) { calls.push({ method: 'get', url, config }); return options.get ? options.get(state, calls) : { data: structuredClone(state) } },
    async post(url, body, config) { calls.push({ method: 'post', url, body, config }); return { data: url.endsWith('/analysis') ? { status: 'IDLE' } : { tasksCreated: 1 } } },
    async put(url, body, config) {
      calls.push({ method: 'put', url, body, config })
      if (options.put) return options.put(url, body, state)
      const parts = url.split('/'), source = state.applications.find(item => item.id === parts[3])
      if (parts[4] === 'mails') {
        const target = state.applications.find(item => item.id === body.targetApplicationId)
        const mail = source.linkedMails.find(item => item.id === Number(parts[5]))
        source.linkedMails = source.linkedMails.filter(item => item.id !== mail.id); source.version++
        target.linkedMails.push(mail); target.version++
        return { data: structuredClone({ source, target }) }
      }
      Object.assign(source, body, { version: source.version + 1 })
      return { data: structuredClone(source) }
    },
    async delete(url, config) {
      calls.push({ method: 'delete', url, config })
      if (options.delete) return options.delete(url, config, state)
      const parts = url.split('/'), source = state.applications.find(item => item.id === parts[3])
      source.linkedMails = source.linkedMails.filter(item => item.id !== Number(parts[5])); source.version++
      return { data: structuredClone(source) }
    }
  }
  const component = compile({
    '../utils/applicationExport.js': { ...await import('../utils/applicationExport.js'), downloadApplications: (items, english) => calls.push({ method: 'export', count: items.length, english }) },
    vue: Vue, axios, '../i18n/index.js': i18n, '../utils/applicationRows.js': await import('../utils/applicationRows.js'),
    'element-plus': {
      ElMessage: Object.fromEntries(['error', 'success', 'warning'].map(type => [type, message => messages.push({ type, message })])),
      ElMessageBox: { async confirm(message, title, config) { calls.push({ method: 'confirm', message, title, config }); if (options.confirm) return options.confirm() } }
    }
  })
  const app = Vue.createApp(component, { onOpenMail: value => events.push(value) }), vm = app.mount('#career-test')
  await tick()
  return { vm, calls, messages, events, state, cleanup() { app.unmount(); document.querySelector('#career-test').innerHTML = ''; i18n.setLocale('zh-CN') } }
}
async function select(element, value) { element.value = value; element.dispatchEvent(new dom.window.Event('change', { bubbles: true })); await tick() }
async function click(element) { assert.ok(element, 'Expected an actionable element'); element.click(); await tick() }
const suggestionSelect = () => document.querySelector('.suggestion-decision > label select')
const suggestionConfirm = () => document.querySelector('.suggestion-actions .confirm')
const firstMailButtons = () => document.querySelectorAll('.editor-mail > .mail-link-actions button')

test('an ambiguous suggestion has no default, asks for a manual choice, and cannot apply while empty', async () => {
  const state = seed(); state.suggestions[0].matchedApplicationId = null
  const app = await mountCareer({ state })
  try {
    assert.equal(suggestionSelect().value, '')
    assert.equal(suggestionConfirm().disabled, true)
    assert.equal(document.querySelector('.match-hint').textContent, '请手动选择公司与岗位')
    await click(suggestionConfirm())
    assert.equal(app.calls.some(call => call.url?.endsWith('/apply')), false)
    i18n.setLocale('en-US'); await tick()
    assert.equal(document.querySelector('.match-hint').textContent, 'Select a company and role manually')
    assert.match(document.querySelector('.suggestion-main h4').textContent, /BEX assessment/)
    await select(suggestionSelect(), 'bex')
    assert.equal(suggestionConfirm().disabled, false)
  } finally { app.cleanup() }
})

test('saving a company correction replaces a previous automatic choice with the refreshed match', async () => {
  const state = seed(); state.applications[1].company = 'IDM'; state.suggestions[0].matchedApplicationId = 'nex'
  const app = await mountCareer({ state, put: async (_url, body, current) => {
    Object.assign(current.applications[1], body, { version: 8 }); current.suggestions[0].matchedApplicationId = 'bex'
    return { data: structuredClone(current.applications[1]) }
  } })
  try {
    assert.equal(suggestionSelect().value, 'nex')
    await click(document.querySelectorAll('.edit-app')[1])
    const companyInput = document.querySelector('.editor form input')
    companyInput.value = 'BEX'; companyInput.dispatchEvent(new dom.window.Event('input', { bubbles: true })); await tick()
    await app.vm.save(); await tick()
    assert.equal(app.vm.editor, false)
    assert.equal(suggestionSelect().value, 'bex')
    assert.deepEqual(Object.keys(app.vm.explicitChoices), [])
    await click(suggestionConfirm())
    const apply = app.calls.find(call => call.url?.endsWith('/apply'))
    assert.equal(apply.body.applicationId, 'bex')
    assert.equal(apply.body.applicationVersion, 8)
    assert.equal(apply.body.suggestionVersion, 9)
  } finally { app.cleanup() }
})

test('refresh retains a deliberate valid choice, but discards it when the application identity changes', async () => {
  const state = seed(); state.applications.push({ ...state.applications[1], id: 'bex-other', role: 'Backend Intern', linkedMails: [] })
  const app = await mountCareer({ state })
  try {
    await select(suggestionSelect(), 'bex-other')
    state.suggestions[0].matchedApplicationId = null; state.applications[2].version++
    await app.vm.load(); await tick()
    assert.equal(suggestionSelect().value, 'bex-other')
    assert.equal(suggestionConfirm().disabled, false)
    state.applications[2].company = 'Different company'
    await app.vm.load(); await tick()
    assert.equal(suggestionSelect().value, '')
    assert.equal(suggestionConfirm().disabled, true)
    assert.deepEqual(Object.keys(app.vm.explicitChoices), [])
    await select(suggestionSelect(), 'bex')
    state.applications = state.applications.filter(item => item.id !== 'bex')
    await app.vm.load(); await tick()
    assert.equal(suggestionSelect().value, '')
  } finally { app.cleanup() }
})

test('an intentional empty choice is preserved while invalid automatic IDs remain empty', async () => {
  const app = await mountCareer()
  try {
    await select(suggestionSelect(), '')
    await app.vm.load(); await tick()
    assert.equal(suggestionSelect().value, '')
    app.state.suggestions[0].company = 'New company'; app.state.suggestions[0].matchedApplicationId = 'removed-application'
    await app.vm.load(); await tick()
    assert.equal(suggestionSelect().value, '')
    assert.equal(suggestionConfirm().disabled, true)
  } finally { app.cleanup() }
})

test('a delayed refresh cannot restore an old automatic selection after a newer response', async () => {
  let resolveOld, requests = 0
  const app = await mountCareer({ get: (state) => {
    if (++requests === 2) return new Promise(resolve => { resolveOld = resolve })
    return { data: structuredClone(state) }
  } })
  try {
    const old = structuredClone(app.state), pending = app.vm.load()
    app.state.suggestions[0].matchedApplicationId = null
    await app.vm.load(); await tick()
    resolveOld({ data: old }); await pending; await tick()
    assert.equal(suggestionSelect().value, '')
    assert.equal(suggestionConfirm().disabled, true)
  } finally { app.cleanup() }
})

test('the editor lists every linked email and moves one with source and target versions while preserving its draft', async () => {
  const app = await mountCareer()
  try {
    await click(document.querySelector('.edit-app'))
    assert.equal(document.querySelectorAll('.editor-mail').length, 4)
    assert.match(document.querySelector('.editor-linked-mails > p').textContent, /不会更改申请阶段或已有准备任务/)
    app.vm.draft.notes = 'Unsaved preparation notes'
    await click(document.querySelectorAll('.editor-mail-subject')[3])
    assert.deepEqual(app.events, [{ id: 103 }])
    await click(firstMailButtons()[0])
    const selector = document.querySelector('.mail-link-editor select')
    assert.equal(selector.querySelector('option[value="nex"]'), null)
    assert.equal(document.querySelector('.mail-link-editor .primary').disabled, true)
    await select(selector, 'bex'); await click(document.querySelector('.mail-link-editor .primary'))
    const write = app.calls.find(call => call.method === 'put')
    assert.equal(write.url, '/api/job-applications/nex/mails/100')
    assert.deepEqual(write.body, { targetApplicationId: 'bex', applicationVersion: 3, targetApplicationVersion: 7 })
    assert.equal(app.vm.editing.version, 4)
    assert.equal(app.vm.editor, true)
    assert.equal(app.vm.draft.notes, 'Unsaved preparation notes')
    assert.equal(document.querySelectorAll('.editor-mail').length, 3)
    assert.equal(document.querySelector('.mail-link-editor'), null)
    assert.equal(app.state.applications[1].linkedMails[0].id, 100)
    assert.ok(app.state.applications.every(item => item.stage === 'APPLIED'))
    assert.equal(app.calls.some(call => call.url?.endsWith('/apply')), false)
    await app.vm.save()
    assert.equal(app.calls.filter(call => call.method === 'put').at(-1).body.version, 4)
  } finally { app.cleanup() }
})

test('unlink requires confirmation, honors cancellation, and sends the displayed application version', async () => {
  let cancel = true
  const app = await mountCareer({ confirm: () => cancel ? Promise.reject('cancel') : Promise.resolve() })
  try {
    await click(document.querySelector('.edit-app'))
    app.vm.draft.company = 'Draft company'
    await click(firstMailButtons()[1])
    assert.equal(app.calls.some(call => call.method === 'delete'), false)
    assert.equal(document.querySelectorAll('.editor-mail').length, 4)
    cancel = false
    await click(firstMailButtons()[1])
    const confirmation = app.calls.find(call => call.method === 'confirm'), write = app.calls.find(call => call.method === 'delete')
    assert.match(confirmation.message, /申请阶段和已有准备任务会保留/)
    assert.equal(write.url, '/api/job-applications/nex/mails/100')
    assert.equal(write.config.params.version, 3)
    assert.equal(app.vm.editing.version, 4)
    assert.equal(app.vm.draft.company, 'Draft company')
    assert.equal(app.vm.editor, true)
    assert.equal(document.querySelectorAll('.editor-mail').length, 3)
    assert.ok(app.state.applications.every(item => item.stage === 'APPLIED'))
    assert.equal(app.calls.some(call => call.url?.endsWith('/apply')), false)
  } finally { app.cleanup() }
})

test('a rejected move shows its translated error and keeps the selected target and draft for correction', async () => {
  const app = await mountCareer({ put: () => Promise.reject({ response: { status: 400, data: { message: '邮件中的公司与所选申请不一致，请核对公司后再关联' } } }) })
  try {
    await click(document.querySelector('.edit-app'))
    app.vm.draft.notes = 'Keep my draft'
    await click(firstMailButtons()[0]); await select(document.querySelector('.mail-link-editor select'), 'bex')
    await click(document.querySelector('.mail-link-editor .primary'))
    assert.match(document.querySelector('.editor [role="alert"]').textContent, /公司与所选申请不一致/)
    assert.equal(app.vm.linkTargetId, 'bex')
    assert.equal(app.vm.draft.notes, 'Keep my draft')
    assert.equal(document.querySelectorAll('.editor-mail').length, 4)
    assert.equal(app.vm.editor, true)
    assert.equal(app.messages.some(message => message.type === 'success'), false)
    i18n.setLocale('en-US'); await tick()
    assert.match(document.querySelector('.editor [role="alert"]').textContent, /email company does not match/)
  } finally { app.cleanup() }
})

test('an unlink version conflict refreshes the board, preserves the draft, and requires reopening current data', async () => {
  const app = await mountCareer({ delete: (_url, _config, state) => {
    state.applications[0].version = 12; state.applications[0].notes = 'Updated elsewhere'
    return Promise.reject({ response: { status: 409, data: { message: '申请记录已被其他页面修改，请刷新后重试' } } })
  } })
  try {
    await click(document.querySelector('.edit-app'))
    app.vm.draft.notes = 'Keep this draft'
    await click(firstMailButtons()[1])
    assert.equal(app.calls.filter(call => call.method === 'get').length, 2)
    assert.equal(app.vm.applications[0].version, 12)
    assert.equal(app.vm.editing.version, 3)
    assert.equal(app.vm.draft.notes, 'Keep this draft')
    assert.equal(app.vm.editor, true)
    assert.equal(app.vm.editorStale, true)
    assert.equal(document.querySelector('.editor button[type="submit"]').disabled, true)
    assert.match(document.querySelector('.editor').textContent, /草稿已保留/)
    i18n.setLocale('en-US'); await tick()
    assert.match(document.querySelector('.editor').textContent, /Close and reopen the application/)
  } finally { app.cleanup() }
})

function tableSeed() {
  const state = seed()
  const stamp = day => new Date(2026, 11, day, 12).getTime()
  const [a, b] = state.applications
  Object.assign(a, { location: 'Toronto', role: 'Developer', appliedAt: stamp(5), createdAt: stamp(1), updatedAt: stamp(12), notes: 'Follow up' })
  Object.assign(b, { location: 'Remote', appliedAt: null, createdAt: stamp(8), updatedAt: stamp(8), nextActionAt: stamp(15) })
  state.applications.push(
    { ...b, id: 'z', company: 'Zen', stage: 'RESULT', result: 'OFFER', appliedAt: stamp(10), createdAt: stamp(10), nextActionAt: stamp(14) },
    { ...b, id: 'a', company: 'Alpha', stage: 'PREPARING', createdAt: stamp(12), location: '', nextActionAt: null },
    { ...b, id: 'y', company: 'Yard', stage: 'INTERVIEW', appliedAt: stamp(10), createdAt: stamp(11), nextActionAt: null }
  )
  state.stageCounts = { APPLIED: 2, RESULT: 1, INTERVIEW: 1, PREPARING: 1 }
  return state
}
const names = () => [...document.querySelectorAll('.application-row .row-toggle span')].map(node => node.textContent)
const query = selector => document.querySelector('.pipeline ' + selector)
async function type(selector, value) {
  const el = query(selector)
  el.value = value
  el.dispatchEvent(new dom.window.Event('input', { bubbles: true }))
  await tick()
}

test('applied day descending, ties by creation time, clearly labelled fallback and undated drafts last', async () => {
  const app = await mountCareer({ state: tableSeed() })
  try {
    assert.deepEqual(names(), ['Yard', 'Zen', 'BEX', 'NEX', 'Alpha'])
    assert.equal(query('th[aria-sort]').getAttribute('aria-sort'), 'descending')
    assert.equal(query('.date-edit small').textContent, '录入')
    assert.equal(app.vm.applications[1].appliedAt, null)
    await click(query('th.appliedAt button'))
    assert.deepEqual(names(), ['NEX', 'BEX', 'Zen', 'Yard', 'Alpha'])
    assert.equal(query('th[aria-sort]').getAttribute('aria-sort'), 'ascending')
    await click(query('th.company button'))
    assert.deepEqual(names(), ['Alpha', 'BEX', 'NEX', 'Yard', 'Zen'])
    await click(query('th.nextActionAt button'))
    assert.deepEqual(names().slice(0,2), ['Zen', 'BEX'])
    await click(query('.direction'))
    assert.deepEqual(names().slice(0,2), ['BEX', 'Zen'])
    await click(query('th.linkedMails button'))
    assert.equal(names()[0], 'NEX')
    await click(query('th.stage button'))
    assert.deepEqual(names(), ['Alpha', 'BEX', 'NEX', 'Yard', 'Zen'])
    await select(query('.order-tools select'), 'updatedAt')
    assert.equal(names()[0], 'NEX')
    await click(query('.reset-view'))
    assert.deepEqual(names(), ['Yard', 'Zen', 'BEX', 'NEX', 'Alpha'])
    assert.deepEqual(app.vm.applications.map(item => item.company), ['NEX', 'BEX', 'Zen', 'Alpha', 'Yard'])
  } finally { app.cleanup() }
})

test('stage, location, mail, inclusive dates and free text combine without writes or loss on refresh', async () => {
  const app = await mountCareer({ state: tableSeed() })
  try {
    await click(document.querySelectorAll('.stage-strip button')[1])
    assert.deepEqual(names(), ['BEX', 'NEX'])
    await select(query('.place-filter'), 'toronto')
    await select(query('.mail-filter'), 'linked')
    await type('.job-search input', 'nEx follow Recruiting')
    await click(query('.more-filters'))
    await type('.from','2026-12-05')
    await type('.to','2026-12-05')
    await app.vm.load()
    await tick()
    assert.deepEqual(names(), ['NEX'])
    await type('.from','2026-12-06')
    assert.match(query('.empty').textContent, /起始日期/)
    await click(query('.empty button'))
    assert.equal(names().length, 5)
    await click(query('.more-filters'))
    await select(query('.outcome-filter'), 'OFFER')
    assert.deepEqual(names(), ['Zen'])
    await click(document.querySelectorAll('.stage-strip button')[1])
    await click(query('.missing-date input'))
    assert.deepEqual(names(), ['BEX'])
    await select(query('.mail-filter'), 'none')
    await type('.from','2026-12-08')
    assert.deepEqual(names(), ['BEX'])
    assert.equal(app.calls.some(c => c.method !== 'get' && !c.url.endsWith('/analysis')),false)
    await click(query('.edit-app'))
    assert.equal(app.vm.editing.id,'bex')
    assert.equal(app.vm.draft.appliedDate,'')
  } finally { app.cleanup() }
})

test('background refresh shows new receipts, leaves the editor alone and preserves submission time', async () => {
  const app = await mountCareer()
  const appliedAt = new Date('2026-12-11T13:42:09').getTime()
  Object.defineProperty(document, 'hidden', { configurable: true, value: false })
  try {
    app.state.applications.push({ ...app.state.applications[1], id:'new', company:'Example', appliedAt })
    await app.vm.refreshApplications(); await tick()
    assert.ok(names().includes('Example'))
    app.vm.openEditor(app.vm.applications.find(item => item.id === 'new'))
    const previous = app.calls.length
    app.vm.draft.notes = 'New notes'
    await app.vm.refreshApplications()
    assert.equal(previous,app.calls.length)
    await app.vm.save()
    assert.equal(app.calls.find(call => call.method === 'put').body.appliedAt,appliedAt)
  } finally { delete document.hidden; app.cleanup() }
})

test('expand the sorted record, open any linked email and advance the intended application', async () => {
  const app = await mountCareer({ state: tableSeed() })
  try {
    i18n.setLocale('en-US'); await tick()
    await click(query('.mail-cell button'))
    assert.equal(document.querySelectorAll('.detail-row .linked-mails button').length, 4)
    assert.match(query('.detail-row').textContent, /Follow up/)
    assert.doesNotMatch(document.querySelector('.pipeline').textContent, /[\u4e00-\u9fff]/)
    await click(document.querySelectorAll('.detail-row .linked-mails button')[3])
    assert.deepEqual(app.events, [{ id: 103 }])
    await click(query('th.company button'))
    assert.equal(query('.expanded .row-toggle span').textContent,'NEX')
    await click(query('.advance'))
    assert.equal(app.vm.editing.id,'nex')
    assert.equal(app.vm.draft.stage,'ASSESSMENT')
    assert.equal(app.vm.draft.appliedDate,'2026-12-05')
    assert.equal(app.calls.some(c => c.method==='put'),false)
  } finally { app.cleanup() }
})

test('Excel export includes all records even with a different stage selected', async () => {
  const app = await mountCareer()
  try {
    await click(document.querySelector('.stage-strip button'))
    await click(document.querySelector('.export-xlsx'))
    assert.deepEqual(app.calls.at(-1), { method: 'export', count: 2, english: false })
    i18n.setLocale('en-US'); await tick()
    await click(document.querySelector('.export-xlsx'))
    assert.equal(app.calls.at(-1).english, true)
  } finally { app.cleanup() }
})

test('reviewed progress appears on the correct job row in both languages', async () => {
  const state = tableSeed()
  state.applications[0].notes = '【邮件核对 · 审核中】示例'
  const app = await mountCareer({ state })
  try {
    const tag = () => document.querySelectorAll('.application-row .stage-tag')[names().indexOf('NEX')].textContent
    assert.equal(tag(), '审核中')
    i18n.setLocale('en-US'); await tick()
    assert.equal(tag(), 'Under review')
  } finally { app.cleanup() }
})
