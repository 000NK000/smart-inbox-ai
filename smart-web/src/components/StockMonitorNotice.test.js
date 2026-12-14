import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { JSDOM } from 'jsdom'
import { parse, compileScript } from '@vue/compiler-sfc'

const dom = new JSDOM('<!doctype html><div id="notice-test"></div>', { url: 'http://localhost/' })
for (const name of ['window', 'document', 'HTMLElement', 'SVGElement', 'Element', 'Node', 'Event']) globalThis[name] = dom.window[name]
globalThis.localStorage = dom.window.localStorage
const Vue = await import('vue'), i18n = await import('../i18n/index.js')
const mobile = await import('../utils/mobileAccess.js')
const source = await readFile(new URL('./StockMonitorNotice.vue', import.meta.url), 'utf8')
const { descriptor } = parse(source.replace('</script>', '\ndefineExpose({ poll, receive, dismiss, notices })\n</script>'))
const script = compileScript(descriptor, { id: 'notice-test', inlineTemplate: true })
const compiled = script.content.replace(/^import\s+(.+?)\s+from\s+['"]([^'"]+)['"];?\s*$/gm, (_statement, binding, path) => 'const ' + (binding.startsWith('{') ? binding.replace(/\bas\b/g, ':') : binding) + ' = modules[' + JSON.stringify(path) + '];').replace('export default', 'return')
const component = new Function('modules', compiled)({ vue: Vue, '../i18n/index.js': i18n, '../utils/mobileAccess.js': mobile })
const tick = async () => { for (let i = 0; i < 25; i++) { await Promise.resolve(); await Vue.nextTick() } }
const event = (overrides = {}) => ({ id: 'event-1', symbol: 'MSFT', currency: 'USD', side: 'BUY_WATCH', price: 199.98, threshold: 200, quoteTime: new Date().toISOString(), detectedAt: new Date().toISOString(), ...overrides })
const response = (data, status = 200) => ({ ok: status >= 200 && status < 300, status, async json() { return data } })

async function mount(options = {}) {
  const saved = { fetch: globalThis.fetch, setTimeout: globalThis.setTimeout, clearTimeout: globalThis.clearTimeout }
  const jobs = new Map(), calls = []; let id = 0
  globalThis.setTimeout = (callback, delay) => { jobs.set(++id, { callback, delay }); return id }
  globalThis.clearTimeout = value => jobs.delete(value)
  Object.defineProperty(document, 'hidden', { configurable: true, value: options.hidden ?? false })
  i18n.setLocale(options.locale || 'zh-CN')
  globalThis.fetch = async (url, config) => {
    calls.push({ url, config })
    const custom = options.fetch?.(url, config, calls)
    if (custom !== undefined) return custom
    return response(url.endsWith('/session') ? { token: 'memory-only-token' } : options.data || { enabled: true, events: [] })
  }
  const paused = Vue.ref(options.paused ?? false), instance = Vue.ref()
  const app = Vue.createApp({ setup: () => () => Vue.h(component, { ref: instance, paused: paused.value }) })
  app.mount('#notice-test'); await tick()
  return {
    vm: instance.value, paused, calls, jobs,
    async runDelay(delay) { const job = [...jobs].find(([, value]) => value.delay === delay); assert.ok(job, `missing scheduled ${delay}ms`); jobs.delete(job[0]); await job[1].callback(); await tick() },
    cleanup() { app.unmount(); globalThis.fetch = saved.fetch; globalThis.setTimeout = saved.setTimeout; globalThis.clearTimeout = saved.clearTimeout; i18n.setLocale('zh-CN') }
  }
}

test('reads cached monitor only, with memory-only session and five-second enabled polling', async () => {
  const app = await mount()
  try {
    assert.deepEqual(app.calls.map(call => call.url), ['/api/stocks/session', '/api/stocks/monitor'])
    assert.ok(app.calls.every(call => call.config.method === 'GET' && call.config.credentials === 'same-origin' && call.config.cache === 'no-store'))
    assert.equal(app.calls[1].config.headers['X-Stock-Session'], 'memory-only-token')
    await app.runDelay(5000)
    assert.equal(app.calls.filter(call => call.url.endsWith('/session')).length, 1)
    assert.doesNotMatch(source, /localStorage|sessionStorage|Notification|\/orders|\/portfolio|\/quote/)
  } finally { app.cleanup() }
})

test('historical, old-quote, unknown-contract and invalid events never create notices', async () => {
  const old = new Date(Date.now() - 121000).toISOString()
  const app = await mount({ data: { enabled: true, events: [event({ detectedAt: old }), event({ id: 'old-quote', quoteTime: old }), event({ id: 'other', symbol: 'OTHER' }), event({ id: 'cad', currency: 'CAD' }), event({ id: 'bad-price', price: null }), event({ id: 'future', detectedAt: new Date(Date.now() + 30000).toISOString() })] } })
  try { assert.equal(app.vm.notices.length, 0); assert.equal(document.querySelector('.stock-monitor-notice'), null) }
  finally { app.cleanup() }
})

test('fresh event displays its trigger time; repeated and dismissed events do not notify again', async () => {
  const first = event(), app = await mount({ data: { enabled: true, events: [first] } })
  try {
    assert.equal(document.querySelectorAll('.stock-monitor-notice').length, 1)
    assert.match(document.querySelector('.stock-monitor-notice').textContent, /最近触发于/)
    assert.match(document.querySelector('.stock-monitor-notice').textContent, /USD 199\.98/)
    assert.match(document.querySelector('.stock-monitor-notice').textContent, /未提交任何订单/)
    await app.runDelay(5000); assert.equal(app.vm.notices.length, 1)
    document.querySelector('.notice-heading button').click(); await tick()
    await app.runDelay(5000); assert.equal(app.vm.notices.length, 0)
    app.vm.receive({ enabled: true, events: [first, event({ id: 'next', side: 'SELL_WATCH', price: 210.1, threshold: 210 })] }); await tick()
    assert.equal(app.vm.notices.length, 1); assert.match(document.querySelector('.stock-monitor-notice').textContent, /触及卖出观察价/)
  } finally { app.cleanup() }
})

test('English notices use time-stamped alert wording and at most three cards', async () => {
  const app = await mount({ locale: 'en-US', data: { enabled: true, events: Array.from({ length: 5 }, (_, index) => event({ id: `fresh-${index}` })) } })
  try {
    const text = document.querySelector('.stock-monitor-notices').textContent
    assert.equal(document.querySelectorAll('.stock-monitor-notice').length, 3)
    assert.match(text, /Recently triggered at/); assert.match(text, /no order was placed/); assert.doesNotMatch(text, /[\u4e00-\u9fff]/)
    app.vm.receive({ enabled: false, events: [event()] }); await tick(); assert.equal(app.vm.notices.length, 0)
  } finally { app.cleanup() }
})

test('expired stock token renews once; persistent expiry backs off for a minute', async () => {
  let sessions = 0, monitors = 0
  const app = await mount({ fetch(url) {
    if (url.endsWith('/session')) return response({ token: `token-${++sessions}` })
    monitors++
    return response({ message: '股票页面连接已过期，请重新打开此页面' }, 403)
  } })
  try {
    assert.equal(sessions, 2); assert.equal(monitors, 2)
    assert.equal(app.calls[3].config.headers['X-Stock-Session'], 'token-2')
    assert.deepEqual([...app.jobs.values()].map(job => job.delay), [60000])
  } finally { app.cleanup() }
})

test('one expired token retry can recover without duplicate monitor events', async () => {
  let monitors = 0
  const app = await mount({ fetch(url) {
    if (url.endsWith('/monitor') && monitors++ === 0) return response({ message: '股票页面连接已过期，请重新打开此页面' }, 403)
    if (url.endsWith('/monitor')) return response({ enabled: true, events: [event()] })
  } })
  try { assert.equal(app.calls.length, 4); assert.equal(app.vm.notices.length, 1); assert.ok([...app.jobs.values()].some(job => job.delay === 5000)) }
  finally { app.cleanup() }
})

test('ordinary forbidden response cannot trigger token renewal or a rapid retry loop', async () => {
  const app = await mount({ fetch(url) { if (url.endsWith('/monitor')) return response({ message: 'Forbidden' }, 403) } })
  try { assert.equal(app.calls.length, 2); assert.deepEqual([...app.jobs.values()].map(job => job.delay), [60000]) }
  finally { app.cleanup() }
})

test('mobile session expiry clears content and stops until parent resumes', async () => {
  let expired = 0
  const listener = () => { expired++ }; window.addEventListener(mobile.MOBILE_AUTH_REQUIRED, listener)
  const app = await mount({ fetch(url) { if (url.endsWith('/monitor')) return response({}, 401) } })
  try { assert.equal(expired, 1); assert.equal(app.jobs.size, 0); await app.vm.poll(); assert.equal(app.calls.length, 2) }
  finally { window.removeEventListener(mobile.MOBILE_AUTH_REQUIRED, listener); app.cleanup() }
})

test('pausing aborts in-flight requests and ignores a late response; resume uses a fresh session', async () => {
  let resolve, pending = new Promise(done => { resolve = done }), reads = 0
  const app = await mount({ fetch(url) { if (url.endsWith('/monitor') && reads++ === 0) return pending } })
  try {
    const signal = app.calls[1].config.signal
    app.paused.value = true; await tick()
    assert.equal(signal.aborted, true); assert.equal(app.jobs.size, 0)
    resolve(response({ enabled: true, events: [event()] })); await tick()
    assert.equal(app.vm.notices.length, 0); assert.equal(app.jobs.size, 0)
    app.paused.value = false; await tick()
    assert.equal(app.calls.filter(call => call.url.endsWith('/session')).length, 2)
  } finally { app.cleanup() }
})

test('disabled and hidden monitor poll slowly; visibility resume checks promptly', async () => {
  const app = await mount({ hidden: true })
  try {
    assert.deepEqual([...app.jobs.values()].map(job => job.delay), [30000])
    Object.defineProperty(document, 'hidden', { configurable: true, value: false })
    document.dispatchEvent(new Event('visibilitychange')); await tick()
    assert.equal(app.calls.length, 3); assert.deepEqual([...app.jobs.values()].map(job => job.delay), [5000])
  } finally { app.cleanup() }
  const disabled = await mount({ data: { enabled: false, events: [] } })
  try { assert.deepEqual([...disabled.jobs.values()].map(job => job.delay), [30000]) }
  finally { disabled.cleanup() }
})

test('unmount aborts requests and removes visibility and online listeners', async () => {
  let resolve
  const app = await mount({ fetch(url) { if (url.endsWith('/monitor')) return new Promise(done => { resolve = done }) } })
  const signal = app.calls[1].config.signal
  app.cleanup()
  assert.equal(signal.aborted, true); assert.equal(app.jobs.size, 0)
  resolve(response({ enabled: true, events: [event()] })); await tick()
  document.dispatchEvent(new Event('visibilitychange')); window.dispatchEvent(new Event('online')); await tick()
  assert.equal(app.calls.length, 2)
})
