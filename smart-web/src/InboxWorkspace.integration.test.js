import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { JSDOM } from 'jsdom'
import { parse, compileScript } from '@vue/compiler-sfc'

// Compile the real SFC in memory; only external services and child async panels are
// replaced. No production source is rewritten and no HTTP listener is started.
const dom = new JSDOM('<div id="root"></div>', { url: 'http://localhost/', pretendToBeVisual: true })
globalThis.window = dom.window; globalThis.document = dom.window.document
globalThis.localStorage = dom.window.localStorage
globalThis.Element = dom.window.Element; globalThis.SVGElement = dom.window.SVGElement
Object.defineProperty(globalThis, 'navigator', { configurable: true, value: dom.window.navigator })
window.scrollTo = () => {}
const Vue = await import('vue')
const i18n = await import('./i18n/index.js')
const philosophyQuotes = await import('./utils/philosophyQuotes.js')
const { readPreview, savePreview } = await import('./utils/previewCache.js')
const tick = async () => { for (let i = 0; i < 20; i++) { await Promise.resolve(); await Vue.nextTick() } }
const panel = { render() { return Vue.h('div', { class: 'child-panel' }) } }
const templateElement = { setup(_props, { slots }) { return () => Vue.h('span', {}, slots.default?.()) } }

function compile(source, modules, exposed = '') {
  if (exposed) source = source.replace('</script>', `\ndefineExpose({ ${exposed} })\n</script>`)
  const { descriptor } = parse(source)
  const script = compileScript(descriptor, { id: 'integration-test', inlineTemplate: true })
  const compiled = script.content.replace(/^import\s+(.+?)\s+from\s+['"]([^'"]+)['"];?\s*$/gm, (_statement, binding, path) => {
    if (!(path in modules)) throw new Error('Unmocked import: ' + path)
    if (binding.startsWith('{')) {
      return 'const ' + binding.replace(/\bas\b/g, ':') + ' = modules[' + JSON.stringify(path) + '];'
    }
    return 'const ' + binding + ' = modules[' + JSON.stringify(path) + '];'
  }).replace('export default', 'return')
  return new Function('modules', compiled)(modules)
}
function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => { resolve = yes; reject = no })
  return { promise, resolve, reject }
}
function mail(id) { return { id, subject: 'Synthetic subject ' + id, sender: 'test@example.com', source: 'GMAIL', summary: 'Synthetic summary', createdTime: '2026-09-20T10:00:00', inboxRead: false, starred: false } }

async function mountWorkspace(overrides = {}) {
  localStorage.clear()
  i18n.setLocale('zh-CN')
  const calls = [], messages = [], timers = new Map()
  let timerId = 0
  const originalInterval = globalThis.setInterval, originalClear = globalThis.clearInterval
  globalThis.setInterval = fn => { const id = ++timerId; timers.set(id, fn); return id }
  globalThis.clearInterval = id => timers.delete(id)
  const axios = {
    async get(url, config = {}) {
      calls.push({ method: 'get', url, config })
      const override = overrides.get?.(url, config)
      if (override !== undefined) return override
      if (url === '/api/mails/revision') return { data: { totalElements: 25, version: 'v1' } }
      if (url === '/api/mails/summaries') return { data: { content: Array.from({ length: config.params.page === 1 ? 5 : 20 }, (_, n) => mail(config.params.page * 20 + n + 1)), totalElements: 25 } }
      if (url === '/api/outlook/status') return { data: { connected: true } }
      if (url === '/api/dashboard/preferences') return { data: { remindersEnabled: 'false' } }
      if (url === '/api/mails/reminders') return { data: [] }
      if (url === '/api/dashboard/weather') {
        const hour = new Date().toISOString().slice(0, 13) + ':00'
        return { data: { timezone: 'UTC', current: { time: hour, temperature_2m: 20, weather_code: 1 }, hourly: { time: [hour], temperature_2m: [20], weather_code: [1], precipitation_probability: [20] } } }
      }
      if (/^\/api\/mails\/\d+$/.test(url)) return { data: { ...mail(Number(url.split('/').at(-1))), content: 'Synthetic body' } }
      throw new Error('Unexpected GET ' + url)
    },
    async post(url, body, config) {
      calls.push({ method: 'post', url, body, config })
      const override = overrides.post?.(url, body, config)
      if (override !== undefined) return override
      if (url.endsWith('/retry')) return { data: {} }
      throw new Error('Unexpected POST ' + url)
    },
    async patch(url, body) {
      calls.push({ method: 'patch', url, body })
      const override = overrides.patch?.(url, body)
      return override === undefined ? { data: { inboxRead: true } } : override
    },
    async put(url, body) {
      calls.push({ method: 'put', url, body })
      const override = overrides.put?.(url, body)
      return override === undefined ? { data: {} } : override
    }
  }
  const modules = {
    './i18n/index.js': i18n,
    '../i18n/index.js': i18n,
    '../utils/philosophyQuotes.js': philosophyQuotes,
    vue: Vue, axios,
    './utils/asyncPanel.js': { createAsyncPanel: () => panel },
    'element-plus': { ElSwitch: templateElement, ElIcon: templateElement, ElMessage: { error(message) { messages.push({ type: 'error', message }) }, success(message) { messages.push({ type: 'success', message }) } }, ElNotification() {}, ElMessageBox: { confirm: overrides.confirm } },
    '@element-plus/icons-vue': { Loading: panel },
    './stores/taskStore': { refreshTasks: async () => {} },
    '../stores/taskStore': { useTaskStore: () => ({ summary: Vue.ref({ open: 12, dueToday: 5, overdue: 4, upcoming: 3, noDeadline: 3 }), error: Vue.ref('') }) },
    './utils/previewCache': { readPreview, savePreview }
  }
  if (overrides.realTasks) {
    const taskStore = modules['../stores/taskStore']
    const summary = taskStore.useTaskStore().summary
    Object.assign(taskStore, {
      useTaskStore: () => ({ summary, tasks: Vue.ref([]), error: Vue.ref(''), refresh: async () => {} }),
      createTask: input => axios.post('/api/tasks', input), parseDue: () => null,
      taskError: () => 'offline', priorities: { NORMAL: '一般' }
    })
    const tasks = compile(await readFile(new URL('./components/TaskManager.vue', import.meta.url), 'utf8'), modules)
    modules['./utils/asyncPanel.js'].createAsyncPanel = loader => String(loader).includes('TaskManager.vue') ? tasks : panel
  }
  if (overrides.realBrief) {
    modules['../utils/dailyBrief.js'] = await import('./utils/dailyBrief.js')
    const tasks = Vue.ref(overrides.tasks || [])
    modules['../stores/taskStore'].useTaskStore = () => ({
      tasks, summary: Vue.ref({ open: tasks.value.length, dueToday: 0, overdue: 0, upcoming: 0, noDeadline: 0 }),
      openTasks: Vue.computed(() => tasks.value.filter(row => row.status !== 'COMPLETED')),
      error: Vue.ref(overrides.taskError || ''), loading: Vue.ref(false), refresh: overrides.refresh || (() => {})
    })
    const brief = compile(await readFile(new URL('./components/DailyBrief.vue', import.meta.url), 'utf8'), modules)
    modules['./utils/asyncPanel.js'].createAsyncPanel = loader => String(loader).includes('DailyBrief.vue') ? brief : panel
  }
  if (overrides.realWeather) {
    const weather = compile(await readFile(new URL('./components/WeatherPanel.vue', import.meta.url), 'utf8'), modules)
    modules['./utils/asyncPanel.js'].createAsyncPanel = loader => String(loader).includes('WeatherPanel.vue') ? weather : panel
  }
  if (overrides.realNews) {
    const news = compile(await readFile(new URL('./components/DailyNews.vue', import.meta.url), 'utf8'), modules)
    modules['./utils/asyncPanel.js'].createAsyncPanel = loader => String(loader).includes('DailyNews.vue') ? news : panel
  }
  modules['./components/MainDashboard.vue'] = compile(await readFile(new URL('./components/MainDashboard.vue', import.meta.url), 'utf8'), modules)
  const component = compile(await readFile(new URL('./InboxWorkspace.vue', import.meta.url), 'utf8'), modules,
    'navigate, fetchSummaries, loadMoreMail, openMailDetail, closeMailDetail, selectedMail, mailDetailLoading, analyzeSelectedMail, mailInsightResult, mailInsightLoading, enableNotifications, remindersEnabled, reminderSettingBusy, markMailRead, mailPlanRevision, selectMailView, selectMailChannel, clearInbox, refreshMailbox')
  const app = Vue.createApp(component, overrides.props || {})
  const vm = app.mount('#root')
  await tick()
  return { vm, calls, messages, timers, cleanup() {
    app.unmount(); document.querySelector('#root').innerHTML = ''
    globalThis.setInterval = originalInterval; globalThis.clearInterval = originalClear
  } }
}

test('language switch updates the dashboard and mail interface without translating content or making requests', async () => {
  const context = await mountWorkspace({
    get(url) {
      if (url === '/api/mails/1') return { data: { ...mail(1), subject: '中文原始邮件主题', originalSubject: '中文原始邮件主题', sender: '中文发件人', summary: '原始中文摘要', content: '请保留中文邮件正文' } }
    }
  })
  try {
    const before = context.calls.length
    assert.equal(document.documentElement.lang, 'zh-CN')
    assert.ok(philosophyQuotes.chinesePhilosophyQuotes.some(quote => document.querySelector('.quote-block h1').textContent.includes(quote.text)))
    const languageButtons = document.querySelectorAll('.dashboard-language button')
    assert.equal(languageButtons.length, 2)
    languageButtons[1].click()
    await tick()
    assert.equal(document.documentElement.lang, 'en-US')
    assert.equal(localStorage.getItem(i18n.LANGUAGE_STORAGE_KEY), 'en-US')
    assert.match(document.querySelector('.dashboard-shell').textContent, /News brief/i)
    assert.match(document.querySelector('.dashboard-shell').textContent, /Job applications/i)
    assert.ok(philosophyQuotes.englishPhilosophyQuotes.some(quote =>
      document.querySelector('.quote-block h1').textContent.includes(quote.text)
      && document.querySelector('.quote-author').textContent.includes(quote.author)))
    assert.equal(context.calls.length, before)
    context.vm.navigate('mail')
    await tick()
    assert.equal(document.querySelector('.dashboard-language'), null)
    assert.match(document.querySelector('.inbox-tabs').textContent, /Mail task planner/i)
    assert.equal(document.querySelector('input[maxlength="200"]').placeholder, 'Search subject, sender or body')
    await context.vm.openMailDetail(mail(1))
    await tick()
    assert.match(document.querySelector('.mail-detail-sheet').textContent, /中文原始邮件主题/)
    assert.match(document.querySelector('.mail-detail-sheet').textContent, /中文发件人/)
    assert.match(document.querySelector('.mail-detail-sheet').textContent, /Analyze this email/)
    assert.equal(context.vm.selectedMail.content, '请保留中文邮件正文')
    context.vm.closeMailDetail()
    context.vm.navigate('home')
    await tick()
    const callsBeforeReturn = context.calls.length
    document.querySelector('.dashboard-language button').click()
    await tick()
    assert.match(document.querySelector('.dashboard-shell').textContent, /新闻简报/)
    assert.ok(philosophyQuotes.chinesePhilosophyQuotes.some(quote => document.querySelector('.quote-block h1').textContent.includes(quote.text)))
    assert.equal(context.calls.length, callsBeforeReturn)
  } finally { context.cleanup(); i18n.setLocale('zh-CN') }
})

test('phone navigation hides local administration and mail refresh never calls Outlook control endpoints', async () => {
  const context = await mountWorkspace({ props: { mobile: true } })
  try {
    assert.equal(document.querySelector('.credentials-shortcut'), null)
    assert.equal(document.querySelector('.mobile-entry'), null)
    assert.equal(document.querySelector('.operations-entry'), null)
    assert.equal(document.querySelectorAll('.more-grid button').length, 3)
    assert.equal(document.querySelector('.today-strip').textContent.includes('运行状态与备份'), false)
    for (const route of ['credentials', 'operations', 'mobile-connection']) { context.vm.navigate(route); await tick(); assert.ok(document.querySelector('.dashboard-shell')) }
    context.vm.navigate('mail'); await tick()
    document.querySelector('.refresh-button').click(); await tick()
    assert.equal(context.calls.some(call => call.url.startsWith('/api/outlook/')), false)
    assert.equal(document.querySelector('.mail-source-notice'), null)
    assert.match(document.querySelector('.mail-sync-status').textContent, /邮件采集在电脑运行/)
    assert.ok(context.calls.some(call => call.url === '/api/mails/summaries'))
  } finally { context.cleanup() }
})

test('mobile dashboard links directly to calendar and watch, with working shortcuts in More', async () => {
  const context = await mountWorkspace({ props: { mobile: true } })
  try {
    for (const [button, page] of [['calendar-entry', 'calendar'], ['watch-widget', 'watch-center']]) {
      document.querySelector('.widget-grid .' + button).click(); await tick()
      assert.equal(document.querySelector('.workspace-shell').dataset.page, page)
      document.querySelector('.home-button').click(); await tick()
    }
    for (const [button, view] of [['starred-entry', 'STARRED'], ['snoozed-entry', 'SNOOZED']]) {
      document.querySelector('.more-grid .' + button).click(); await tick()
      const { params } = context.calls.filter(call => call.url === '/api/mails/summaries').at(-1).config
      assert.equal(params.view, view)
      document.querySelector('.home-button').click(); await tick()
    }
    document.querySelector('.more-grid .today-entry').click(); await tick()
    assert.equal(document.querySelector('.workspace-shell').dataset.page, 'today')
  } finally { context.cleanup() }
})

test('desktop mobile connection card opens the setup panel and has an English label', async () => {
  const context = await mountWorkspace()
  try {
    const entry = document.querySelector('.mobile-entry'); assert.ok(entry)
    i18n.setLocale('en-US'); await tick()
    assert.match(entry.textContent, /Mobile connection/)
    entry.click(); await tick()
    assert.match(document.querySelector('.page-identity').textContent, /Mobile connection/)
  } finally { context.cleanup() }
})

test('marking mail read from planner detail reloads suggestions and closes detail', async () => {
  const context = await mountWorkspace()
  try {
    context.vm.navigate('mail')
    context.vm.selectMailView('PLAN')
    await tick()
    const before = document.querySelector('.child-panel')
    await context.vm.openMailDetail(mail(1))
    await context.vm.markMailRead(mail(1))
    await tick()
    assert.equal(context.vm.selectedMail, null)
    assert.equal(context.vm.mailPlanRevision, 1)
    assert.notEqual(document.querySelector('.child-panel'), before)
    assert.deepEqual(context.calls.filter(call => call.method === 'patch'), [{ method: 'patch', url: '/api/mails/1/read', body: { value: true } }])
    assert.ok(!context.calls.some(call => call.url.startsWith('/api/tasks')))
  } finally { context.cleanup() }
})

test('failed local read keeps planner and detail unchanged', async () => {
  const context = await mountWorkspace({ patch: () => Promise.reject(new Error('Synthetic failed save')) })
  try {
    await context.vm.openMailDetail(mail(1))
    await context.vm.markMailRead(mail(1))
    assert.equal(context.vm.mailPlanRevision, 0)
    assert.equal(context.vm.selectedMail.id, 1)
    assert.ok(context.messages.some(message => message.type === 'error'))
  } finally { context.cleanup() }
})

test('eight dashboard shortcuts precede More without eager loading or a quick task field', async () => {
  const context = await mountWorkspace()
  try {
    const grid = document.querySelector('.widget-grid')
    assert.equal(grid.querySelectorAll('.widget').length, 8)
    assert.equal(document.querySelector('.quick-task'), null)
    for (const cls of ['career-entry', 'stocks-entry', 'hotspot-widget', 'calendar-entry', 'watch-widget']) {
      assert.ok(grid.querySelector('.' + cls))
      assert.equal(document.querySelectorAll('.' + cls).length, 1)
    }
    for (const key of ['mail', 'weather', 'task']) assert.ok(grid.querySelector('.' + key + '-widget'))
    assert.equal(grid.querySelector('.mail-widget strong').textContent, '25')
    assert.equal(grid.querySelector('.task-widget strong').textContent, '12')
    assert.equal(grid.querySelector('.today-strip b').textContent, '2')
    assert.match(grid.querySelector('.overdue').textContent, /4/)
    const more = document.querySelector('.more-menu')
    assert.equal(more.open, false)
    const before = context.calls.length
    // jsdom lacks the native dialog methods.
    more.showModal = () => { more.open = true }
    more.close = () => { more.open = false }
    assert.equal(grid.children.length, 8)
    assert.equal(grid.querySelector('.hub-button'), null)
    document.querySelector('.dashboard-controls .hub-button').click(); await tick()
    assert.equal(more.open, true)
    assert.equal(more.querySelectorAll('nav button').length, 3)
    assert.equal(context.calls.length, before)
    more.querySelector('.dismiss').click(); await tick()
    assert.equal(more.open, false)
    grid.querySelector('.today-strip').click(); await tick()
    assert.match(document.querySelector('.page-identity').textContent, /今日安排/)
  } finally { context.cleanup() }
})

function generatedBrief() {
  return { state: 'READY', completed: 4, total: 4, report: {
    date: new Date().toISOString().slice(0, 10), zone: 'UTC', weatherAvailable: true,
    generatedAt: new Date().toISOString(), scanned: 10, lines: [
      { group: 'TODAY', text: '今天提交项目草稿。', taskId: 'b', mailId: 15, title: 'Draft' },
      { group: 'MAIL', text: '课程有调整，周三到 308 教室上课。', mailId: 14, title: 'Room change' },
      { group: 'WEATHER', text: '傍晚降温，出门带外套。' },
      { group: 'REVIEW', text: '最新的学术周报发布，无需回复。', mailId: 16, title: 'News' }
    ]
  } }
}

test('brief opens the precomputed report on mobile with exact task and email links, without starting AI', async () => {
  const path = '/api/mails/daily-brief/analysis'
  const context = await mountWorkspace({
    realBrief: true, props: { mobile: true },
    tasks: [{ id: 'a', text: 'Draft', notes: 'Wrong record' }, { id: 'b', text: 'Draft', notes: 'Presentation slides' }],
    post: url => url === path ? { data: generatedBrief() } : undefined
  })
  try {
    document.querySelector('.brief-entry').click(); await tick()
    const brief = document.querySelector('.brief')
    assert.deepEqual(context.calls.filter(c => c.url === path).map(c => c.body), [{}])
    assert.equal(brief.querySelectorAll('li').length, 3)
    assert.match(brief.textContent, /308/)
    assert.match(brief.textContent, /出门带外套/)
    assert.doesNotMatch(brief.textContent, /学术周报/)
    brief.querySelector('.more').click(); await tick()
    assert.match(brief.textContent, /学术周报/)
    brief.querySelector('.task-link').click(); await tick()
    assert.match(brief.textContent, /Presentation slides/)
    assert.doesNotMatch(brief.textContent, /Wrong record/)
    for (const [index, id] of [15, 14, 16].entries()) {
      brief.querySelectorAll('.mail-link')[index].click(); await tick()
      assert.equal(context.vm.selectedMail.id, id)
      context.vm.closeMailDetail(); await tick()
    }
    assert.equal(context.calls.filter(c => c.method === 'patch').length, 0)
    assert.equal(context.calls.filter(c => c.url === path).length, 1)
    i18n.setLocale('en-US'); await tick()
    assert.match(brief.textContent, /Open original email/)
    assert.match(brief.textContent, /课程有调整/)
    brief.querySelector('.refresh').click(); await tick()
    assert.deepEqual(context.calls.filter(c => c.url === path).at(-1).body, { refresh: true })
    brief.querySelector('.WEATHER .links button').click(); await tick()
    assert.equal(document.querySelector('.brief'), null)
  } finally { context.cleanup(); i18n.setLocale('zh-CN') }
})

test('retaining and immediately removing a brief item only changes the current issue', async () => {
  const reply = deferred()
  const initial = generatedBrief()
  const issue = initial.report.issue = '2026-12-12'
  const context = await mountWorkspace({ realBrief: true, post: (url, body) => {
    if (body.action === 'DELETE') return reply.promise
    if (body.action === 'KEEP') initial.report.lines[1].keptOn = issue
    return { data: structuredClone(initial) }
  } })
  try {
    context.vm.navigate('brief'); await tick()
    const brief = document.querySelector('.brief')
    assert.equal(brief.querySelectorAll('.keep').length, 3)
    assert.equal(brief.querySelectorAll('.remove').length, 3)
    brief.querySelector('.MAIL .keep').click(); await tick()
    assert.match(brief.querySelector('.MAIL .kept').textContent, /已保留/)
    brief.querySelector('.MAIL .remove').click(); await tick()
    assert.doesNotMatch(brief.textContent, /308/)
    assert.equal(brief.querySelectorAll('li').length, 2)
    initial.report.lines.splice(1,1)
    reply.resolve({ data: initial }); await tick()
    assert.doesNotMatch(brief.textContent, /308/)
    assert.deepEqual(context.calls.filter(c => c.method === 'post').map(c => c.body),
      [{}, { action: 'KEEP', itemId: 'mail-14', issue }, { action: 'DELETE', itemId: 'mail-14', issue }])
    assert.equal(context.calls.filter(c => ['patch','delete','put'].includes(c.method)).length, 0)
  } finally { context.cleanup() }
})

test('a stale issue cannot remove an item from a newer brief', async () => {
  const data = generatedBrief()
  data.report.issue = '2026-12-12'
  const context = await mountWorkspace({ realBrief: true, post: (url, body) => {
    if (body.action) return Promise.reject({ response: { status: 409 } })
    return { data }
  } })
  try {
    context.vm.navigate('brief'); await tick()
    const brief = document.querySelector('.brief')
    brief.querySelector('.WEATHER .remove').click(); await tick()
    assert.match(brief.textContent, /已换期/)
    assert.match(brief.textContent, /出门带外套/)
  } finally { context.cleanup() }
})

test('brief never substitutes raw task lists for unfinished AI analysis', async () => {
  const context = await mountWorkspace({ realBrief: true, tasks: [{ id: 'a', text: 'Unprocessed' }],
    post: () => ({ data: { state: 'BUILDING', completed: 3, total: 9, report: null } }) })
  try {
    context.vm.navigate('brief'); await tick()
    const brief = document.querySelector('.brief')
    assert.match(brief.textContent, /3 \/ 9/)
    assert.doesNotMatch(brief.textContent, /Unprocessed/)
    assert.equal(brief.querySelector('article'), null)
    assert.ok(brief.querySelector('.refresh').disabled)
  } finally { context.cleanup() }
})

test('an update failure keeps the previous report clearly labelled', async () => {
  const context = await mountWorkspace({ realBrief: true, post: () => ({ data: { ...generatedBrief(), state: 'FAILED' } }) })
  try {
    context.vm.navigate('brief'); await tick()
    const brief = document.querySelector('.brief')
    assert.match(brief.textContent, /上次生成/)
    assert.match(brief.textContent, /308/)
    assert.match(brief.textContent, /自动重试/)
  } finally { context.cleanup() }
})

test('home shortcuts clear old searches, avoid hidden Outlook calls and allow explicit refresh', async () => {
  const context = await mountWorkspace()
  try {
    const poll = async () => { for (const fn of context.timers.values()) fn(); await tick() }
    await poll()
    assert.equal(context.calls.some(c => c.url.startsWith('/api/outlook/')), false)
    for (const [index, view] of ['STARRED','SNOOZED','INBOX'].entries()) {
      const button = index === 2 ? document.querySelector('.mail-widget') : document.querySelectorAll('.mail-overview .card-actions button')[index]
      button.click(); await tick()
      const { params } = context.calls.filter(c => c.url === '/api/mails/summaries').at(-1).config
      assert.equal(params.view, view)
      assert.equal(params.hours, 120)
      assert.equal(params.q, undefined)
      assert.equal(params.starred, undefined)
      assert.equal(params.source, undefined)
      assert.ok(context.calls.some(c => c.url === '/api/outlook/status'))
      assert.ok(!context.calls.some(c => c.method === 'post'))
      if (index === 2) break
      context.vm.selectMailChannel('GMAIL'); await tick()
      const search = document.querySelector('.mail-search input[maxlength="200"]')
      search.value = 'sample'
      search.dispatchEvent(new window.Event('input'))
      const hours = document.querySelector('.mail-search select')
      hours.value = '24'
      hours.dispatchEvent(new window.Event('change')); await tick()
      assert.equal(context.calls.filter(c => c.url === '/api/mails/summaries').at(-1).config.params.hours, 24)
      document.querySelector('.mail-search input[type="checkbox"]').click(); await tick()
      assert.equal(context.calls.filter(c => c.url === '/api/mails/summaries').at(-1).config.params.starred, true)
      const statuses = context.calls.filter(c => c.url === '/api/outlook/status').length
      await poll()
      assert.equal(context.calls.filter(c => c.url === '/api/outlook/status').length, statuses)
      context.vm.navigate('home'); await tick()
    }
    await context.vm.refreshMailbox()
    assert.equal(context.calls.filter(c => c.url.endsWith('/retry')).length, 3)
  } finally { context.cleanup() }
})

test('tasks card still opens the task form, preserves failed drafts and ignores repeated submissions', async () => {
  const pending = deferred()
  let attempt = 0
  const context = await mountWorkspace({ realTasks: true, post: url => url === '/api/tasks' ? (++attempt === 1 ? pending.promise : { data: {} }) : undefined })
  try {
    document.querySelector('.task-widget').click(); await tick()
    const input = document.querySelector('.task-form input')
    input.value = '  Review the example  '
    input.dispatchEvent(new window.Event('input'))
    input.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }))
    await tick()
    const submit = () => document.querySelector('.task-form').dispatchEvent(new window.Event('submit', { cancelable: true }))
    submit(); submit(); await tick()
    assert.equal(attempt, 1)
    assert.ok(!context.calls.some(c => c.url.includes('/focus')))
    assert.deepEqual(context.calls.find(c => c.url === '/api/tasks').body, { text: 'Review the example', priority: 'NORMAL', dueAt: null, notes: '' })
    pending.reject(new Error('offline')); await tick()
    assert.ok(context.messages.some(m => m.type === 'error'))
    assert.match(document.querySelector('.task-form input').value, /Review the example/)
    submit(); await tick()
    assert.equal(attempt, 2)
    assert.equal(document.querySelector('.task-form input').value, '')
  } finally { context.cleanup() }
})

test('weather respects saved city, refreshes on demand and starts local AI only on request', async () => {
  const geo = Object.getOwnPropertyDescriptor(navigator, 'geolocation')
  let locations = 0
  Object.defineProperty(navigator, 'geolocation', { configurable: true, value: { getCurrentPosition() { locations++ } } })
  const context = await mountWorkspace({
    realWeather: true,
    get: url => url === '/api/dashboard/preferences' ? { data: { weatherLocation: 'toronto', mailBlockAd: 'true' } } : undefined,
    post: url => url === '/api/dashboard/weather/analysis' ? { data: { summary: 'sample' } } : undefined
  })
  try {
    assert.equal(locations, 0)
    assert.equal(context.calls.filter(c => c.url === '/api/mails/revision').at(-1).config.params.excludeAd, true)
    assert.equal(context.calls.filter(c => c.method === 'put').length, 0)
    document.querySelector('.weather-widget').click(); await tick()
    assert.equal(document.querySelector('.location-actions select').value, 'toronto')
    assert.equal(context.calls.filter(c => c.method === 'post').length, 0)
    document.querySelector('.rain-action').click(); await tick()
    assert.match(document.querySelector('.analysis-summary').textContent, /sample/)
    document.querySelector('.location-actions button:nth-of-type(2)').click(); await tick()
    assert.equal(context.calls.filter(c => c.url === '/api/dashboard/weather').length, 2)
    assert.equal(context.calls.filter(c => c.method === 'post').length, 1)
    assert.match(document.querySelector('.analysis-summary').textContent, /sample/)
    assert.doesNotMatch(document.querySelector('.current-weather').textContent, /NaN|undefined/)
  } finally {
    context.cleanup()
    if (geo) Object.defineProperty(navigator,'geolocation',geo)
    else delete navigator.geolocation
  }
})

test('an old forecast is marked, a failed city change never presents data from the previous city', async () => {
  let attempts = 0
  const context = await mountWorkspace({
    realWeather: true,
    get(url) {
      if (url !== '/api/dashboard/weather') return
      if (++attempts > 1) return Promise.reject(new Error('offline'))
      return { data: { timezone:'UTC', current:{ time:'2000-01-01T14:00', temperature_2m:21 }, hourly:{ time:[] } } }
    }
  })
  try {
    assert.match(document.querySelector('.weather-widget').textContent, /上次天气/)
    document.querySelector('.weather-widget').click(); await tick()
    assert.match(document.querySelector('.weather-hero').textContent, /上次天气/)
    const city = document.querySelector('.location-actions select')
    city.value = 'beijing'
    city.dispatchEvent(new window.Event('change')); await tick()
    assert.match(document.querySelector('.weather-hero').textContent, /天气数据暂不可用/)
    assert.equal(document.querySelector('.current-temp'), null)
    assert.equal(document.querySelector('.rain-action'), null)
  } finally { context.cleanup() }
})

test('a delayed preference response never starts weather on an unrelated page', async () => {
  const prefs = deferred()
  const context = await mountWorkspace({ get: url => url === '/api/dashboard/preferences' ? prefs.promise : undefined })
  try {
    context.vm.navigate('news-brief'); await tick()
    prefs.resolve({data:{}}); await tick()
    for (const fn of context.timers.values()) fn()
    await tick()
    assert.ok(!context.calls.some(c => c.url === '/api/dashboard/weather'))
    context.vm.navigate('home'); await tick()
    assert.equal(context.calls.filter(c => c.url === '/api/dashboard/weather').length, 1)
  } finally { context.cleanup() }
})

test('home loads lightweight counts/weather without full news/watch lists or weather AI', async () => {
  const context = await mountWorkspace()
  try {
    assert.ok(document.querySelector('.dashboard-shell'))
    assert.ok(context.calls.some(call => call.url === '/api/mails/revision'))
    assert.ok(context.calls.some(call => call.url === '/api/dashboard/weather'))
    for (const path of ['/api/mails/summaries', '/api/dashboard/us-news', '/api/dashboard/trends', '/api/dashboard/watch', '/api/dashboard/weather/analysis'])
      assert.equal(context.calls.some(call => call.url === path), false, 'home must defer ' + path)
  } finally { context.cleanup() }
})

test('home keeps the mail center and a single credentials shortcut without the retired video workspace', async () => {
  const context = await mountWorkspace()
  try {
    assert.equal(document.querySelectorAll('.dashboard-footer .credentials-shortcut').length, 1)
    assert.equal(document.querySelector('.app-dock'), null)
    assert.ok(document.querySelector('.mail-widget'))
    document.querySelector('.credentials-shortcut').click()
    await tick()
    assert.equal(document.querySelector('.page-identity strong').textContent, '密钥管理')
    assert.ok(document.querySelector('.credentials-workspace'))
    document.querySelector('.home-button').click()
    await tick()
    document.querySelector('.mail-widget').click()
    await tick()
    assert.equal(document.querySelectorAll('.mail-card').length, 20)
    assert.ok(context.calls.filter(call => call.url === '/api/mails/summaries').every(call => call.config.params.tab === 'EMAIL'))
    assert.ok(!context.calls.some(call => /youtube|oauth/i.test(call.url)))
  } finally { context.cleanup() }
})

test('calendar home entry opens its own workspace and returns using main menu', async () => {
  const context = await mountWorkspace()
  try {
    document.querySelector('.calendar-entry').click(); await tick()
    assert.equal(document.querySelector('.page-identity strong').textContent, '日历与课程中心')
    assert.ok(document.querySelector('.child-panel'))
    document.querySelector('.home-button').click(); await tick()
    assert.ok(document.querySelector('.calendar-entry'))
    assert.equal(document.querySelector('.workspace-header'), null)
  } finally { context.cleanup() }
})

test('career home entry opens the job application workspace and returns using main menu', async () => {
  const context = await mountWorkspace()
  try {
    document.querySelector('.career-entry').click(); await tick()
    assert.equal(document.querySelector('.page-identity strong').textContent, '求职与申请中心')
    assert.ok(document.querySelector('.child-panel'))
    document.querySelector('.home-button').click(); await tick()
    assert.ok(document.querySelector('.career-entry'))
    assert.equal(document.querySelector('.workspace-header'), null)
  } finally { context.cleanup() }
})

test('home news button shows separate precomputed editions with body text and safe links', async () => {
  const path = '/api/dashboard/news-brief'
  const generated = '2026-12-12T14:00:00Z'
  const item = { source: 'Source', url: 'https://example.org/story', ai: true, published:generated }
  const data = { updating:false, zh:{ generated,items:[{ ...item,title:'中文标题',summary:'明日上午七点从北岸开船。' }] },
    en:{generated,items:[{ ...item,title:'Ferry service',summary:'Boats depart at seven.',url:'javascript:alert(1)' }]} }
  const context=await mountWorkspace({ realNews:true, get:url=>url===path ? {data} : undefined })
  try {
    assert.equal(document.querySelector('.focus-entry,.practice-entry'),null)
    assert.equal(document.querySelector('.news-entry').closest('details'),null)
    document.querySelector('.news-entry').click(); await tick()
    assert.match(document.querySelector('.digest article').textContent,/北岸/)
    assert.equal(document.querySelector('.digest a').href,item.url)
    document.querySelector('.digest nav button:last-child').click(); await tick()
    assert.match(document.querySelector('.digest article').textContent,/Boats depart/)
    assert.doesNotMatch(document.querySelector('.digest').textContent,/北岸/)
    assert.equal(document.querySelector('.digest a'),null)
    assert.equal(context.calls.filter(c=>c.url===path).length,1)
  } finally { context.cleanup() }
})

function enter(target = window, options = {}) { return target.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true, ...options })) }

test('Enter no longer starts focus and still opens a mail card', async () => {
  const context = await mountWorkspace()
  const holder = document.createElement('div'); document.body.append(holder)
  try {
    for (const markup of ['<input>', '<textarea></textarea>', '<select></select>', '<button>Action</button>', '<a href="#">Link</a>', '<div contenteditable="true"><span>Text</span></div>', '<div role="combobox">Choose</div>', '<article tabindex="0">Open</article>', '<details><summary>Expand</summary></details>']) {
      holder.innerHTML = markup
      enter(holder.querySelector('span, summary') || holder.firstChild)
    }
    holder.innerHTML = ''
    for (const options of [{ repeat: true }, { isComposing: true }, { keyCode: 229 }, { ctrlKey: true }, { altKey: true }, { shiftKey: true }, { metaKey: true }]) enter(window, options)
    const prevented = new window.KeyboardEvent('keydown', { key: 'Enter', cancelable: true }); prevented.preventDefault(); window.dispatchEvent(prevented)
    document.querySelector('#root').setAttribute('inert', ''); enter(); document.querySelector('#root').removeAttribute('inert')
    holder.innerHTML = '<section role="dialog" aria-modal="true">Visible dialog</section>'; enter(); holder.innerHTML = ''
    context.vm.navigate('mail'); await tick()
    enter(document.querySelector('.mail-card')); await tick()
    assert.ok(document.querySelector('.mail-detail-sheet'), 'Mail-card Enter keeps its original action')
    enter(); await tick()
    assert.equal(context.calls.some(call => call.url.startsWith('/api/focus')), false)
    context.vm.closeMailDetail(); await tick()
    holder.innerHTML = '<div style="display:none"><section role="dialog">Hidden dialog</section></div>'
    enter(); await tick(); assert.equal(context.calls.some(c=>c.url.startsWith('/api/focus')),false)
  } finally { holder.remove(); document.querySelector('#root').removeAttribute('inert'); context.cleanup() }
})

test('mail load-more requests page 1 and appends without discarding the first page', async () => {
  const context = await mountWorkspace()
  try {
    document.querySelector('.mail-widget').click(); await tick()
    assert.equal(document.querySelectorAll('.mail-card').length, 20)
    const button = [...document.querySelectorAll('button')].find(node => node.textContent.includes('加载更多'))
    assert.ok(button); button.click(); await tick()
    const requests = context.calls.filter(call => call.url === '/api/mails/summaries')
    assert.equal(requests.at(-1).config.params.page, 1)
    assert.equal(document.querySelectorAll('.mail-card').length, 25)
    assert.equal(new Set([...document.querySelectorAll('.mail-title h3')].map(node => node.textContent)).size, 25)
  } finally { context.cleanup() }
})

test('a background revision poll cannot cancel a pending explicit load-more', async () => {
  const pending = deferred()
  const context = await mountWorkspace({ get: (url, config) => url === '/api/mails/summaries' && config.params.page === 1 ? pending.promise : undefined })
  try {
    context.vm.navigate('mail'); await tick()
    context.vm.loadMoreMail(); await tick()
    await context.vm.fetchSummaries(true)
    pending.resolve({ data: { content: Array.from({ length: 5 }, (_, n) => mail(n + 21)), totalElements: 25 } })
    await tick()
    assert.equal(document.querySelectorAll('.mail-card').length, 25)
  } finally { context.cleanup() }
})

test('returning home during a mail request cancels its loading state and refreshes the home count', async () => {
  const pending = deferred()
  const context = await mountWorkspace({ get: url => url === '/api/mails/summaries' ? pending.promise : undefined })
  try {
    context.vm.navigate('mail'); await tick()
    const before = context.calls.filter(call => call.url === '/api/mails/revision').length
    context.vm.navigate('home'); await tick()
    assert.equal(context.calls.filter(call => call.url === '/api/mails/revision').length, before + 1)
    pending.resolve({ data: { content: [mail(99)], totalElements: 1 } }); await tick()
    await context.vm.fetchSummaries(true); await tick()
    assert.equal(context.calls.filter(call => call.url === '/api/mails/revision').length, before + 2)
    assert.equal(document.querySelector('.mail-detail-sheet'), null)
    assert.ok(document.querySelector('.dashboard-shell'))
  } finally { context.cleanup() }
})

test('late detail response cannot overwrite a newer selected mail or a closed dialog', async () => {
  const first = deferred(), second = deferred(), third = deferred()
  const responses = { '/api/mails/1': first, '/api/mails/2': second, '/api/mails/3': third }
  const context = await mountWorkspace({ get: url => responses[url]?.promise })
  try {
    const one = context.vm.openMailDetail(mail(1)); const two = context.vm.openMailDetail(mail(2))
    second.resolve({ data: { ...mail(2), content: 'Latest body' } }); await two; await tick()
    first.resolve({ data: { ...mail(1), content: 'Stale body' } }); await one; await tick()
    assert.equal(context.vm.selectedMail.id, 2)
    assert.match(document.querySelector('.mail-detail-header h2').textContent, /subject 2/)
    const three = context.vm.openMailDetail(mail(3)); context.vm.closeMailDetail()
    third.resolve({ data: { ...mail(3), content: 'Closed body' } }); await three; await tick()
    assert.equal(context.vm.selectedMail, null)
    assert.equal(document.querySelector('.mail-detail-sheet'), null)
    assert.equal(context.vm.mailDetailLoading, false)
  } finally { context.cleanup() }
})

test('mail detail generates a Chinese analysis only when requested', async () => {
  const pending = deferred()
  const context = await mountWorkspace({ post: url => url === '/api/mails/1/analysis' ? pending.promise : undefined })
  try {
    await context.vm.openMailDetail(mail(1)); await tick()
    assert.ok(!context.calls.some(call => call.url.endsWith('/analysis')))
    assert.equal(document.querySelector('.mail-insight-card h3').textContent, 'AI 分析')
    document.querySelector('.mail-insight-heading button').click(); await tick()
    assert.equal(context.vm.mailInsightLoading, true)
    assert.equal(context.calls.filter(call => call.url === '/api/mails/1/analysis').length, 1)
    pending.resolve({ data: { purpose: '学校介绍移民信息说明会。', keyPoints: ['可了解毕业工签和学签延期。'], actionStatus: 'OPTIONAL', actionExplanation: '如有兴趣，可以参加。', importantTimes: ['9月25日下午2点。'], notes: [], scopeNote: '' } })
    await tick()
    assert.match(document.querySelector('.mail-insight-report').textContent, /学校介绍移民信息说明会/)
    assert.match(document.querySelector('.mail-insight-report').textContent, /可自愿选择/)
    assert.equal(context.vm.mailInsightLoading, false)
  } finally { context.cleanup() }
})

test('a closed detail never displays a late analysis for another mail', async () => {
  const pending = deferred()
  const context = await mountWorkspace({ post: url => url === '/api/mails/1/analysis' ? pending.promise : undefined })
  try {
    await context.vm.openMailDetail(mail(1)); await tick()
    const analyzing = context.vm.analyzeSelectedMail(); await tick()
    context.vm.closeMailDetail()
    await context.vm.openMailDetail(mail(2)); await tick()
    pending.resolve({ data: { purpose: '旧邮件分析', keyPoints: [], actionStatus: 'NONE', actionExplanation: '无需处理。', importantTimes: [], notes: [], scopeNote: '' } })
    await analyzing; await tick()
    assert.equal(context.vm.selectedMail.id, 2)
    assert.equal(context.vm.mailInsightResult, null)
    assert.equal(context.vm.mailInsightLoading, false)
  } finally { context.cleanup() }
})

test('denied desktop notification permission uses in-app reminders and permits disabling', async () => {
  const original = globalThis.Notification, originalWindow = window.Notification
  const notification = { permission: 'denied', requestPermission: async () => 'denied' }
  globalThis.Notification = notification; window.Notification = notification
  const context = await mountWorkspace()
  try {
    context.vm.navigate('mail'); await tick()
    await context.vm.enableNotifications(); await tick()
    assert.equal(context.vm.remindersEnabled, true)
    assert.equal(context.vm.reminderSettingBusy, false)
    assert.ok(context.messages.some(item => item.type === 'success' && item.message.includes('未获得桌面通知权限')))
    assert.ok([...document.querySelectorAll('button')].some(node => node.textContent.includes('关闭邮件提醒')))
    await context.vm.enableNotifications(); await tick()
    assert.equal(context.vm.remindersEnabled, false)
    const settings = context.calls.filter(call => call.method === 'put' && call.url === '/api/dashboard/preferences')
    assert.deepEqual(settings.map(call => call.body.remindersEnabled), ['true', 'false'])
    assert.ok([...document.querySelectorAll('button')].some(node => node.textContent.includes('启用邮件提醒')))
  } finally {
    context.cleanup(); globalThis.Notification = original
    if (originalWindow === undefined) delete window.Notification; else window.Notification = originalWindow
  }
})

test('reminder setting save failure leaves the setting unchanged and allows retry', async () => {
  const context = await mountWorkspace({ put: () => Promise.reject(new Error('Synthetic offline')) })
  try {
    await context.vm.enableNotifications(); await tick()
    assert.equal(context.vm.remindersEnabled, false)
    assert.equal(context.vm.reminderSettingBusy, false)
    assert.ok(context.messages.some(item => item.type === 'error' && item.message.includes('保存失败')))
    assert.equal(context.messages.some(item => item.type === 'success'), false)
  } finally { context.cleanup() }
})

async function mountOperations(overrides = {}) {
  const calls = [], messages = []
  const originalInterval = globalThis.setInterval, originalClear = globalThis.clearInterval
  globalThis.setInterval = () => 1; globalThis.clearInterval = () => {}
  const axios = {
    async get(url) { calls.push({ method: 'get', url }); return { data: url.endsWith('/sources') ? { channels: [] } : {} } },
    async post(url, body) {
      calls.push({ method: 'post', url, body })
      const override = overrides.post?.(url, body)
      return override === undefined ? { data: { tasks: 1, watchlist: 0, mailStates: 0, matchedMails: 0, missingMails: 0 } } : override
    }
  }
  const modules = { '../i18n/index.js': i18n, vue: Vue, axios, 'element-plus': {
    ElMessage: { error(message) { messages.push({ type: 'error', message }) }, success(message) { messages.push({ type: 'success', message }) } },
    ElMessageBox: { confirm: overrides.confirm || (async () => {}) }
  } }
  const component = compile(await readFile(new URL('./components/OperationsPanel.vue', import.meta.url), 'utf8'), modules,
    'selectBackup, restoreBackup, cancelBackup, backup, preview, busy')
  const app = Vue.createApp(component), vm = app.mount('#root')
  await tick()
  return { vm, calls, messages, cleanup() {
    app.unmount(); document.querySelector('#root').innerHTML = ''
    globalThis.setInterval = originalInterval; globalThis.clearInterval = originalClear
  } }
}
function backupEvent(id) { return { target: { files: [{ size: 20, text: async () => JSON.stringify({ id }) }], value: id } } }

test('late backup validation cannot replace the latest file or restore a cancelled preview', async () => {
  const first = deferred(), second = deferred(), third = deferred()
  const validations = { first, second, third }
  const context = await mountOperations({ post: (url, body) => url.endsWith('/validate') ? validations[body.id].promise : undefined })
  try {
    const a = context.vm.selectBackup(backupEvent('first')); await tick()
    const b = context.vm.selectBackup(backupEvent('second')); await tick()
    second.resolve({ data: { tasks: 2 } }); await b
    first.resolve({ data: { tasks: 1 } }); await a; await tick()
    assert.equal(context.vm.backup.id, 'second')
    assert.equal(context.vm.preview.tasks, 2)
    assert.equal(context.vm.busy.validation, false)
    const c = context.vm.selectBackup(backupEvent('third')); await tick()
    context.vm.cancelBackup()
    third.resolve({ data: { tasks: 3 } }); await c; await tick()
    assert.equal(context.vm.backup, null)
    assert.equal(context.vm.preview, null)
  } finally { context.cleanup() }
})

test('backup restore waits for confirmation and submits the locked validated payload', async () => {
  const confirmation = deferred()
  const context = await mountOperations({ confirm: () => confirmation.promise })
  try {
    await context.vm.selectBackup(backupEvent('approved'))
    const restoring = context.vm.restoreBackup(); await tick()
    assert.equal(context.vm.busy.restore, true)
    assert.equal(context.calls.some(call => call.url.endsWith('/restore')), false)
    await context.vm.selectBackup(backupEvent('replacement')); context.vm.cancelBackup()
    assert.equal(context.vm.backup.id, 'approved')
    confirmation.resolve(); await restoring; await tick()
    const requests = context.calls.filter(call => call.url.endsWith('/restore'))
    assert.equal(requests.length, 1)
    assert.equal(requests[0].body.id, 'approved')
    assert.equal(context.vm.busy.restore, false)
    assert.equal(context.vm.preview, null)
  } finally { context.cleanup() }
})

for (const channel of ['ALL','GMAIL','QQMAIL','OUTLOOK']) {
  test('clear inbox snapshots every page for ' + channel, async () => {
    const context = await mountWorkspace({
      confirm: async message => { assert.match(message, /101/) },
      get(url, {params}) {
        if (url === '/api/mails/revision') return { data: {totalElements:101,version:'stable'} }
        if (url === '/api/mails/summaries' && params.size === 100) {
          assert.equal(params.source,channel === 'ALL' ? undefined : channel)
          assert.equal(params.view,'INBOX')
          return {data:{ content:Array.from({length:params.page ? 1 : 100},(_,i)=>mail(params.page*100+i+1)) }}
        }
      },
      post: () => ({data:{connected:true}})
    })
    try {
      context.vm.navigate('mail'); await tick()
      context.vm.selectMailChannel(channel); await tick()
      await context.vm.refreshMailbox()
      const retries=context.calls.filter(c=>c.url.endsWith('/retry'))
      assert.deepEqual(retries.map(c=>c.url.split('/')[4]),channel==='ALL'?['GMAIL','QQMAIL','OUTLOOK']:[channel])
      await context.vm.clearInbox()
      const writes=context.calls.filter(c=>c.method==='patch')
      assert.equal(new Set(writes.map(c=>c.url)).size,101)
      assert.ok(writes.every(c=>c.body.value===true && c.url.endsWith('/read')))
    } finally { context.cleanup() }
  })
}
test('cancel bulk removal leaves every page intact', async () => {
  let prompted=false
  const context=await mountWorkspace({confirm:async()=>{prompted=true;throw 'cancel'},get:(url,{params})=>url==='/api/mails/summaries' && params.size===100 ? {data:{content:Array.from({length:25},(_,n)=>mail(n+1))}} : undefined})
  try {
    context.vm.navigate('mail');await tick()
    await context.vm.clearInbox()
    assert.ok(prompted)
    assert.equal(context.calls.some(c=>c.method==='patch'),false)
  } finally { context.cleanup() }
})
