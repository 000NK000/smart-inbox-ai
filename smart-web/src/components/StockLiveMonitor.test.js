import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { JSDOM } from 'jsdom'
import { parse, compileScript } from '@vue/compiler-sfc'
const dom = new JSDOM('<div id="monitor-test"></div>', { url: 'http://localhost/', pretendToBeVisual: true })
for (const key of ['window', 'document', 'Element', 'SVGElement']) globalThis[key] = dom.window[key]
const Vue = await import('vue'), i18n = await import('../i18n/index.js')
const source = await readFile(new URL('./StockLiveMonitor.vue', import.meta.url), 'utf8')
const { descriptor } = parse(source.replace('</script>', '\ndefineExpose({ monitor, buyBelow, sellAbove, loading, working, loaded, error, validThresholds, thresholdsChanged, load, save, check, chart })\n</script>'))
const script = compileScript(descriptor, { id: 'monitor-test', inlineTemplate: true })
const compiled = script.content.replace(/^import\s+(.+?)\s+from\s+['"]([^'"]+)['"];?\s*$/gm, (_, binding, path) => 'const ' + (binding.startsWith('{') ? binding.replace(/\bas\b/g, ':') : binding) + ' = modules[' + JSON.stringify(path) + '];').replace('export default', 'return')
const component = new Function('modules', compiled)({ vue: Vue, '../i18n/index.js': i18n })
const tick = async () => { for (let i = 0; i < 30; i++) { await Promise.resolve(); await Vue.nextTick() } }
const fixture = extra => ({ enabled: false, symbol: 'MSFT', exchange: 'NASDAQ', currency: 'USD', contractId: 101, name: 'Fictional test security', buyBelow: 200, sellAbove: 210, state: 'DISABLED', quote: { last: 202, bid: 201.99, ask: 202.02, quoteTime: '2026-10-09T14:00:00Z', receivedAt: '2026-10-09T14:00:01Z', quality: 'REALTIME', ageSeconds: 1 }, events: [], samples: [], ...extra })
async function mount(options = {}) {
  i18n.setLocale(options.locale || 'zh-CN')
  Object.defineProperty(document, 'hidden', { value: false, configurable: true }); Object.defineProperty(window.navigator, 'onLine', { value: true, configurable: true })
  const calls = [], state = Vue.reactive({ connected: true, disabled: false, refreshKey: 0, ...options.props })
  let data = fixture(options.data)
  const request = async (method, path, body) => { calls.push({ method, path, body }); if (options.request) { const result = await options.request(method, path, body); if (result !== undefined) return result }; if (method === 'put') data = { ...data, ...body, state: body.enabled ? 'STARTING' : 'DISABLED' }; return structuredClone(data) }
  const app = Vue.createApp({ render: () => Vue.h(component, { ...state, request, ref: 'child' }) }), root = app.mount('#monitor-test'); await tick()
  return { vm: root.$refs.child, calls, state, cleanup() { app.unmount(); i18n.setLocale('zh-CN') } }
}
function visibility(hidden) { Object.defineProperty(document, 'hidden', { value: hidden, configurable: true }); document.dispatchEvent(new window.Event('visibilitychange')) }

test('initial read and editing prices never enable monitoring or call GPT', async () => {
  const app = await mount()
  try { assert.deepEqual(app.calls, [{ method: 'get', path: '/api/stocks/monitor', body: undefined }]); app.vm.buyBelow = 198; await tick(); assert.equal(app.calls.length, 1); assert.equal(app.vm.thresholdsChanged, true); assert.match(document.querySelector('.monitor-help').textContent, /15 秒/); assert.doesNotMatch(source, /localStorage|sessionStorage|v-html/) } finally { app.cleanup() }
})
test('explicit save validates positive ordered levels and pause keeps saved settings', async () => {
  const app = await mount()
  try {
    app.vm.buyBelow = 211; await app.vm.save(true); assert.equal(app.calls.length, 1)
    app.vm.buyBelow = 200; await app.vm.save(true); await tick(); assert.deepEqual(app.calls.at(-1), { method: 'put', path: '/api/stocks/monitor', body: { enabled: true, buyBelow: 200, sellAbove: 210 } })
    app.vm.buyBelow = 190; await app.vm.save(false); await tick(); assert.deepEqual(app.calls.at(-1).body, { enabled: false, buyBelow: 200, sellAbove: 210 }); assert.equal(app.vm.monitor.enabled, false)
  } finally { app.cleanup() }
})
test('price inputs are enabled by default and edited DOM values save through the form', async () => {
  const app = await mount()
  try {
    const buy = document.querySelector('input[name="monitor-buy"]'), sell = document.querySelector('input[name="monitor-sell"]')
    assert.equal(buy.disabled, false); assert.equal(sell.disabled, false)
    assert.equal(buy.value, '200'); assert.equal(sell.value, '210')
    buy.value = '199.5'; buy.dispatchEvent(new window.Event('input', { bubbles: true }))
    sell.value = '211.5'; sell.dispatchEvent(new window.Event('input', { bubbles: true })); await tick()
    document.querySelector('.monitor-settings').dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true })); await tick()
    assert.deepEqual(app.calls.at(-1), { method: 'put', path: '/api/stocks/monitor', body: { enabled: true, buyBelow: 199.5, sellAbove: 211.5 } })
    assert.equal(buy.disabled, false); assert.equal(sell.disabled, false)
  } finally { app.cleanup() }
})
test('manual check is disabled until enabled and never sends an order', async () => {
  const app = await mount()
  try { await app.vm.check(); assert.equal(app.calls.length, 1); await app.vm.save(true); await app.vm.check(); assert.deepEqual(app.calls.at(-1), { method: 'post', path: '/api/stocks/monitor/check', body: {} }); assert.equal(app.calls.some(call => /orders|reports|explanation/.test(call.path)), false) } finally { app.cleanup() }
})
test('polling is non-overlapping, pauses hidden and offline, resumes and cleans up', async context => {
  context.mock.timers.enable({ apis: ['setTimeout'] })
  let resolve, block = false
  const app = await mount({ request: (method) => { if (method === 'get' && block) return new Promise(done => { resolve = done }) } })
  try {
    block = true; context.mock.timers.tick(5000); await tick(); assert.equal(app.calls.length, 2)
    context.mock.timers.tick(20000); await tick(); assert.equal(app.calls.length, 2)
    resolve(fixture()); await tick(); block = false
    visibility(true); context.mock.timers.tick(30000); await tick(); assert.equal(app.calls.length, 2)
    visibility(false); await tick(); assert.equal(app.calls.length, 3)
    Object.defineProperty(window.navigator, 'onLine', { value: false, configurable: true }); window.dispatchEvent(new window.Event('offline')); context.mock.timers.tick(30000); await tick(); assert.equal(app.calls.length, 3)
    Object.defineProperty(window.navigator, 'onLine', { value: true, configurable: true }); window.dispatchEvent(new window.Event('online')); await tick(); assert.equal(app.calls.length, 4)
    app.cleanup(); context.mock.timers.tick(30000); await tick(); assert.equal(app.calls.length, 4)
  } finally { context.mock.timers.reset() }
})
test('poll failure visibly downgrades live status and backs off before retry', async context => {
  context.mock.timers.enable({ apis: ['setTimeout'] }); let fail = false
  const app = await mount({ data: { enabled: true, state: 'LIVE' }, request: () => { if (fail) throw new Error('temporary failure') } })
  try { fail = true; context.mock.timers.tick(5000); await tick(); assert.equal(app.calls.length, 2); assert.match(document.querySelector('.monitor-status').textContent, /检查失败/); assert.equal(document.querySelector('.monitor-status.live'), null); context.mock.timers.tick(9999); await tick(); assert.equal(app.calls.length, 2); context.mock.timers.tick(1); await tick(); assert.equal(app.calls.length, 3) } finally { app.cleanup(); context.mock.timers.reset() }
})
test('unverified quotes preserve missing values and show no live badge; chart filters invalid data', async () => {
  const app = await mount({ data: { enabled: true, state: 'UNVERIFIED', quote: { last: null, bid: null, ask: 203, quality: 'UNKNOWN' }, samples: [{ time: '2026-10-09T14:00:00Z', price: 203 }, { time: 'bad', price: 210 }, { time: '2026-10-09T14:01:00Z', price: null }] } })
  try { assert.match(document.querySelector('.monitor-status').textContent, /行情未验证/); assert.equal(document.querySelector('.monitor-last strong').textContent, '—'); assert.equal(app.vm.chart.dots.length, 1); assert.equal(app.vm.chart.thresholds.length, 2); assert.doesNotMatch(document.querySelector('svg').innerHTML, /NaN|Infinity/); assert.equal(app.calls.length, 1) } finally { app.cleanup() }
})
test('poll updates keep unsaved user edits and disposal ignores late responses', async () => {
  let resolve, block = false
  const app = await mount({ request: () => { if (block) return new Promise(done => { resolve = done }) } })
  try { app.vm.buyBelow = 199; await app.vm.load(); assert.equal(app.vm.buyBelow, 199); block = true; const pending = app.vm.load(); const vm = app.vm; app.cleanup(); resolve(fixture({ buyBelow: 145 })); await pending; assert.equal(vm.monitor.buyBelow, 200) } catch (error) { app.cleanup(); throw error }
})
test('English monitor translates labels, distinguishes delay, and renders names and events as text', async () => {
  const app = await mount({ locale: 'en-US', data: { state: 'DELAYED', name: '<img src=x onerror=alert(1)>', events: [{ id: 'e1', side: 'BUY_WATCH', price: 199.99, threshold: 200, quoteTime: '2026-10-09T14:00:00Z', detectedAt: '2026-10-09T14:00:01Z' }] } })
  try { assert.match(document.querySelector('.monitor-status').textContent, /Delayed quote/); assert.match(document.querySelector('.monitor-events').textContent, /Entered buy-watch zone/); assert.match(document.querySelector('.monitor-security').textContent, /<img/); assert.equal(document.querySelector('img'), null); assert.doesNotMatch(document.querySelector('.stock-monitor').textContent, /[\u3400-\u9fff]/) } finally { app.cleanup() }
})
