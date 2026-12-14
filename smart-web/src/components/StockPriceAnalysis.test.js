import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { JSDOM } from 'jsdom'
import { parse, compileScript } from '@vue/compiler-sfc'

const dom = new JSDOM('<!doctype html><div id="price-test"></div>', { url: 'http://localhost/' })
for (const name of ['window', 'document', 'HTMLElement', 'SVGElement', 'Element', 'Node', 'Event']) globalThis[name] = dom.window[name]
globalThis.localStorage = dom.window.localStorage
const Vue = await import('vue'), i18n = await import('../i18n/index.js')
const source = await readFile(new URL('./StockPriceAnalysis.vue', import.meta.url), 'utf8')
const { descriptor } = parse(source.replace('</script>', '\ndefineExpose({ selectedKey, selectedResult, windowSize, bandMultiplier, targets, analyses, errorsByKey, calculating, loading, progress, stopRequested, load, calculateSelected, calculateAll, explain, explanations })\n</script>'))
const script = compileScript(descriptor, { id: 'price-test', inlineTemplate: true })
const compiled = script.content.replace(/^import\s+(.+?)\s+from\s+['"]([^'"]+)['"];?\s*$/gm, (_statement, binding, path) => 'const ' + (binding.startsWith('{') ? binding.replace(/\bas\b/g, ':') : binding) + ' = modules[' + JSON.stringify(path) + '];').replace('export default', 'return')
const component = new Function('modules', compiled)({ vue: Vue, '../i18n/index.js': i18n })
const tick = async () => { for (let i = 0; i < 30; i++) { await Promise.resolve(); await Vue.nextTick() } }
const deferred = () => { let resolve, reject; const promise = new Promise((yes, no) => { resolve = yes; reject = no }); return { promise, resolve, reject } }
const base = '/api/stocks/price-analysis'
const targetA = { key: 'PORTFOLIO:101', scope: 'PORTFOLIO', contractId: 101, watchId: null, symbol: 'DEMO', name: 'Fictional Holding', currency: 'USD', averageCost: 115 }
const targetB = { key: 'WATCHLIST:w1', scope: 'WATCHLIST', contractId: null, watchId: 'w1', symbol: 'EXAMPLE', name: 'Fictional Watch', exchange: 'NASDAQ', watchVersion: 1, currency: null, averageCost: null }
const targetC = { ...targetB, key: 'WATCHLIST:w2', watchId: 'w2', symbol: 'SAMPLE' }
function analysis(target = targetA, fields = {}) {
  return { ...target, id: `a-${target.key}`, window: 60, bandMultiplier: 1, status: 'READY', message: '', generatedAt: '2026-10-08T12:00:00Z', source: 'IBKR', asOf: '2026-10-08T11:59:00Z', stale: false, delayed: null, adjustment: 'UNKNOWN', sampleSize: 60, firstDate: '2026-07-15', lastDate: '2026-10-07', lastClose: 103, mean: 100, standardDeviation: 5, lowerBand: 95, upperBand: 105, deviationPercent: 3, distanceToLowerPercent: -7.76699, distanceToUpperPercent: 1.941748, costReturnPercent: -10.434783, zone: 'WITHIN_BAND', warnings: ['数据源未提供延迟标记，不能确认行情实时性。'], points: [{ date: '2026-07-15', close: 95 }, { date: '2026-08-12', close: 105 }, { date: '2026-10-07', close: 103 }], ...fields }
}
async function mount(options = {}) {
  i18n.setLocale(options.locale || 'zh-CN')
  const calls = []
  const request = async (method, path, body) => {
    calls.push({ method, path, body })
    if (options.request) { const result = await options.request(method, path, body); if (result !== undefined) return result }
    if (path === `${base}/targets`) return { targets: options.targets || [targetA, targetB] }
    if (method === 'get' && path === base) return { analyses: options.analyses || [] }
    if (path.endsWith('/explanation')) return { id: 'report-1', title: '中文区间解读', body: '中文正文 <img src=x onerror=alert(1)>', model: body.model, scope: 'PRICE_ANALYSIS', createdAt: '2026-10-08T12:00:00Z' }
    return analysis([targetA, targetB, targetC].find(target => target.scope === body.scope && (body.contractId ? target.contractId === body.contractId : target.watchId === body.watchId)), { window: body.window, bandMultiplier: body.bandMultiplier })
  }
  const app = Vue.createApp(component, { request, connected: true, canAnalyze: true, model: 'account-model', ...options.props })
  const vm = app.mount('#price-test')
  await tick()
  return { vm, calls, cleanup() { app.unmount(); document.querySelector('#price-test').innerHTML = ''; i18n.setLocale('zh-CN') } }
}
async function click(selector) { const element = document.querySelector(selector); assert.ok(element, selector); element.click(); await tick() }

test('opening reads targets and saved results only; mean and holding cost are visible by default', async () => {
  const app = await mount({ analyses: [analysis()] })
  try {
    assert.deepEqual(app.calls.map(call => [call.method, call.path]), [['get', `${base}/targets`], ['get', base]])
    assert.equal(app.vm.windowSize, 60); assert.equal(app.vm.bandMultiplier, 1)
    assert.match(document.querySelector('.price-stats').textContent, /历史收盘均值USD 100/)
    assert.match(document.querySelector('.price-stats').textContent, /持仓平均成本USD 115/)
    assert.match(document.querySelector('.price-detail').textContent, /参考卖出价仍低于你的成本/)
    assert.match(document.querySelector('.price-provenance').textContent, /读取时间/)
    assert.equal(document.querySelector('.price-data-notes').open, false)
    assert.doesNotMatch(source, /localStorage|sessionStorage|v-html/)
  } finally { app.cleanup() }
})

test('selected calculations send exact identity and settings; changing controls does not reuse other-window results', async () => {
  const app = await mount({ analyses: [analysis()] })
  try {
    app.vm.windowSize = 20; app.vm.bandMultiplier = 2; await tick()
    assert.equal(app.vm.selectedResult, undefined)
    assert.equal(app.calls.filter(call => call.method === 'post').length, 0)
    await app.vm.calculateSelected(); await tick()
    assert.deepEqual(app.calls.at(-1).body, { scope: 'PORTFOLIO', contractId: 101, window: 20, bandMultiplier: 2 })
    app.vm.selectedKey = targetB.key; await tick()
    await app.vm.calculateSelected(); await tick()
    assert.deepEqual(app.calls.at(-1).body, { scope: 'WATCHLIST', watchId: 'w1', window: 20, bandMultiplier: 2 })
    assert.match(document.querySelector('.price-stat.cost').textContent, /没有可比较的持仓成本/)
    assert.match(document.querySelector('.price-stat.latest').textContent, /币种未知/)
    assert.equal(app.calls.some(call => call.path.endsWith('/explanation')), false)
  } finally { app.cleanup() }
})

test('batch is sequential, selection races preserve identity, and one failure does not stop later stocks', async () => {
  const first = deferred()
  const app = await mount({ targets: [targetA, targetB, targetC], request(method, path, body) {
    if (method === 'post' && body.contractId === 101) return first.promise
    if (method === 'post' && body.watchId === 'w1') throw new Error('行情暂不可用')
  } })
  try {
    const run = app.vm.calculateAll(); await tick()
    assert.equal(app.calls.filter(call => call.method === 'post').length, 1)
    app.vm.selectedKey = targetB.key; await tick()
    first.resolve(analysis()); await run; await tick()
    assert.equal(app.vm.selectedResult, undefined)
    assert.equal(app.vm.progress.done, 3); assert.equal(app.vm.progress.failed, 1)
    assert.deepEqual(app.calls.filter(call => call.method === 'post').map(call => call.body.contractId || call.body.watchId), [101, 'w1', 'w2'])
    assert.match(app.vm.errorsByKey[targetB.key], /行情暂不可用/)
    app.vm.selectedKey = targetC.key; await tick()
    assert.equal(app.vm.selectedResult.symbol, 'SAMPLE')
  } finally { app.cleanup() }
})

test('stop remaining finishes the in-flight stock and sends no later request', async () => {
  const first = deferred()
  const app = await mount({ request(method) { if (method === 'post') return first.promise } })
  try {
    const run = app.vm.calculateAll(); await tick()
    await click('.price-progress button')
    first.resolve(analysis()); await run; await tick()
    assert.equal(app.calls.filter(call => call.method === 'post').length, 1)
    assert.equal(app.vm.progress.done, 1); assert.equal(app.vm.progress.stopped, true)
    assert.equal(app.vm.calculating, false)
  } finally { app.cleanup() }
})

test('a response for the wrong target or settings cannot populate the selected result', async () => {
  const app = await mount({ request(method) { if (method === 'post') return analysis(targetB) } })
  try {
    await app.vm.calculateSelected(); await tick()
    assert.equal(app.vm.analyses.length, 0)
    assert.match(document.querySelector('.price-detail [role=alert]').textContent, /响应与请求不匹配/)
  } finally { app.cleanup() }
})

test('manual explanation uses the snapshot id and selected model, escapes report text, and stays with its original stock', async () => {
  const reply = deferred()
  const app = await mount({ analyses: [analysis(), analysis(targetB)], request(method, path) { if (path.endsWith('/explanation')) return reply.promise } })
  try {
    assert.equal(app.calls.filter(call => call.method === 'post').length, 0)
    const run = app.vm.explain(); await tick()
    assert.deepEqual(app.calls.at(-1), { method: 'post', path: `${base}/a-PORTFOLIO%3A101/explanation`, body: { model: 'account-model' } })
    app.vm.selectedKey = targetB.key; await tick()
    reply.resolve({ id: 'report', title: '中文报告', body: '<img src=x onerror=alert(1)>', model: 'account-model' }); await run; await tick()
    assert.equal(document.querySelector('.price-explanation'), null)
    app.vm.selectedKey = targetA.key; await tick()
    assert.match(document.querySelector('.price-explanation').textContent, /<img/)
    assert.equal(document.querySelector('.price-explanation img'), null)
  } finally { app.cleanup() }
})

test('stale, insufficient, and unsupported snapshots keep provenance but cannot invoke GPT', async () => {
  for (const state of ['STALE', 'INSUFFICIENT_DATA', 'UNSUPPORTED']) {
    const app = await mount({ analyses: [analysis(targetA, { status: state, stale: state === 'STALE', zone: 'UNAVAILABLE', sampleSize: state === 'INSUFFICIENT_DATA' ? 8 : 60 })] })
    try {
      assert.equal(document.querySelector('.price-explain button').disabled, true)
      await app.vm.explain(); await tick()
      assert.equal(app.calls.some(call => call.method === 'post'), false)
      assert.match(document.querySelector('.price-stats').textContent, /当前区间位置不可用/)
      assert.match(document.querySelector('.price-provenance').textContent, /2026/)
    } finally { app.cleanup() }
  }
})

test('partial GET failure keeps saved history accessible and stops the loading state', async () => {
  const app = await mount({ analyses: [analysis(targetB, { mean: null, lowerBand: null, upperBand: null, averageCost: null, status: 'INSUFFICIENT_DATA', sampleSize: 8, message: '需要 60 个有效日收盘价，目前只有 8 个；可缩短窗口' })], locale: 'en-US', request(_method, path) { if (path.endsWith('/targets')) throw new Error('持仓暂不可用；仍可查看自选股。请检查 IBKR 连接后重试。') } })
  try {
    assert.equal(app.vm.loading, false); assert.equal(app.vm.targets.length, 1)
    assert.match(document.querySelector('[role=alert]').textContent, /Holdings are unavailable/)
    assert.match(document.querySelector('.price-detail').textContent, /only 8 are available/)
    assert.equal(document.querySelector('.price-stat:not(.latest):not(.cost) strong').textContent, '—')
    assert.doesNotMatch(document.querySelector('.price-analysis').textContent, /[\u4e00-\u9fff]/)
  } finally { app.cleanup() }
})

test('editing a watchlist symbol, exchange, or version invalidates an old saved analysis', async () => {
  for (const changed of [{ symbol: 'CHANGED' }, { exchange: 'NYSE' }, { watchVersion: 2 }]) {
    const app = await mount({ targets: [{ ...targetB, ...changed }], analyses: [analysis(targetB)] })
    try { assert.equal(app.vm.selectedResult, undefined); assert.equal(document.querySelector('.price-stats'), null) }
    finally { app.cleanup() }
  }
})

test('older GET completion cannot overwrite a newer refresh', async () => {
  const oldTargets = deferred(), oldSaved = deferred(); let reads = 0
  const app = await mount({ request(method, path) { if (method !== 'get') return; reads++; if (reads <= 2) return path.endsWith('/targets') ? oldTargets.promise : oldSaved.promise } })
  try {
    const fresh = app.vm.load(); await fresh; await tick()
    oldTargets.resolve({ targets: [targetC] }); oldSaved.resolve({ analyses: [analysis(targetC)] }); await tick()
    assert.equal(app.vm.targets[0].key, targetA.key)
    assert.equal(app.vm.analyses.length, 0); assert.equal(app.vm.loading, false)
  } finally { app.cleanup() }
})

test('unmounting stops future batch requests without replaying a pending operation', async () => {
  const pending = deferred()
  const app = await mount({ request(method) { if (method === 'post') return pending.promise } })
  const run = app.vm.calculateAll(); await tick(); app.cleanup()
  pending.resolve(analysis()); await run; await tick()
  assert.equal(app.calls.filter(call => call.method === 'post').length, 1)
})

test('small prices retain six decimal precision and unknown currency is never replaced with USD', async () => {
  const app = await mount({ targets: [targetB], analyses: [analysis(targetB, { lastClose: .00123, mean: .00121, lowerBand: .0012, upperBand: .00122 })] })
  try {
    assert.match(document.querySelector('.price-stat.latest strong').textContent, /0\.00123/)
    assert.match(document.querySelector('.price-stat.latest strong').textContent, /币种未知/)
    assert.doesNotMatch(document.querySelector('.price-detail').textContent, /USD/)
  } finally { app.cleanup() }
})
