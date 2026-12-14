import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { JSDOM } from 'jsdom'
import { parse, compileScript } from '@vue/compiler-sfc'
import { strategyFixture } from './stockPortfolioStrategy.fixture.js'

const dom = new JSDOM('<!doctype html><div id="strategy-test"></div>', { url: 'http://localhost/' })
for (const name of ['window', 'document', 'HTMLElement', 'SVGElement', 'Element', 'Node', 'Event']) globalThis[name] = dom.window[name]
globalThis.localStorage = dom.window.localStorage
const Vue = await import('vue'), i18n = await import('../i18n/index.js')
const source = await readFile(new URL('./StockPortfolioStrategy.vue', import.meta.url), 'utf8')
const expose = 'plan, selectedKey, selectedRecommendation, riskProfile, reservePercent, horizonMonths, windowSize, loading, calculating, explaining, error, settingsChanged, canExplain, load, calculate, explain, setHorizonWindow'
const { descriptor } = parse(source.replace('</script>', `\ndefineExpose({ ${expose} })\n</script>`))
const script = compileScript(descriptor, { id: 'strategy-test', inlineTemplate: true })
const compiled = script.content.replace(/^import\s+(.+?)\s+from\s+['"]([^'"]+)['"];?\s*$/gm, (_statement, binding, path) => 'const ' + (binding.startsWith('{') ? binding.replace(/\bas\b/g, ':') : binding) + ' = modules[' + JSON.stringify(path) + '];').replace('export default', 'return')
const component = new Function('modules', compiled)({ vue: Vue, '../i18n/index.js': i18n })
const tick = async () => { for (let i = 0; i < 30; i++) { await Promise.resolve(); await Vue.nextTick() } }
const deferred = () => { let resolve, reject; const promise = new Promise((yes, no) => { resolve = yes; reject = no }); return { promise, resolve, reject } }
const base = '/api/stocks/strategy'
async function mount(options = {}) {
  i18n.setLocale(options.locale || 'zh-CN')
  const calls = []
  const request = async (method, path, body) => {
    calls.push({ method, path, body })
    if (options.request) { const result = await options.request(method, path, body); if (result !== undefined) return result }
    if (method === 'get') return { plan: options.plan ?? null }
    if (path.endsWith('/explanation')) return { id: 'strategy-report', title: '中文持仓策略解读', body: '虚构中文报告 <img src=x onerror=alert(1)>', model: body.model, scope: 'PORTFOLIO_STRATEGY', createdAt: '2026-10-08T12:10:00Z' }
    return strategyFixture({ settings: { ...body, concentrationCapPercent: 25, bandMultiplier: 1 } })
  }
  const app = Vue.createApp(component, { request, connected: true, canAnalyze: true, model: 'selected-account-model', ...options.props })
  const vm = app.mount('#strategy-test'); await tick()
  return { vm, calls, cleanup() { app.unmount(); document.querySelector('#strategy-test').innerHTML = ''; i18n.setLocale('zh-CN') } }
}
async function click(selector) { const element = document.querySelector(selector); assert.ok(element, selector); element.click(); await tick() }

test('strategy starts with user defaults, reads only, and never calculates on settings changes', async () => {
  const app = await mount()
  try {
    assert.deepEqual(app.calls, [{ method: 'get', path: base, body: undefined }])
    assert.equal(app.vm.riskProfile, 'BALANCED'); assert.equal(app.vm.reservePercent, 20)
    assert.equal(app.vm.horizonMonths, 3); assert.equal(app.vm.windowSize, 60)
    app.vm.riskProfile = 'BALANCED'; app.vm.reservePercent = 25; app.vm.horizonMonths = 6; app.vm.setHorizonWindow(); await tick()
    assert.equal(app.vm.windowSize, 120)
    assert.equal(app.calls.length, 1)
    assert.match(document.querySelector('.strategy-empty').textContent, /先生成一份/)
    assert.doesNotMatch(source, /localStorage|sessionStorage|v-html/)
  } finally { app.cleanup() }
})

test('manual calculation sends only validated settings and no GPT request', async () => {
  const app = await mount()
  try {
    app.vm.riskProfile = 'CONSERVATIVE'; app.vm.reservePercent = 15; app.vm.horizonMonths = 1; app.vm.setHorizonWindow(); await tick()
    await app.vm.calculate(); await tick()
    assert.deepEqual(app.calls.at(-1), { method: 'post', path: base, body: { riskProfile: 'CONSERVATIVE', reservePercent: 15, horizonMonths: 1, window: 20 } })
    assert.equal(app.vm.settingsChanged, false); assert.equal(app.vm.calculating, false)
    assert.equal(app.calls.some(call => call.path.endsWith('/explanation')), false)
    assert.equal(document.querySelectorAll('.strategy-row:not(.strategy-table-head)').length, 3)
  } finally { app.cleanup() }
})

test('budgets stay separate by currency; null cash remains unknown and zero allocation stays zero', async () => {
  const app = await mount({ plan: strategyFixture() })
  try {
    const cards = document.querySelectorAll('.strategy-budget')
    assert.equal(cards.length, 2)
    assert.match(cards[0].textContent, /USD 10,000/)
    assert.match(cards[0].textContent, /USD 2,000/)
    assert.match(cards[0].textContent, /USD 5,445/)
    assert.match(cards[0].textContent, /USD 1,900/)
    assert.match(cards[0].textContent, /USD 3,545/)
    assert.equal(cards[1].querySelector('.strategy-cash').textContent, '—')
    assert.match(cards[1].textContent, /预算未知/); assert.match(cards[1].textContent, /CAD 0/)
    assert.doesNotMatch(cards[1].textContent, /USD/)
    assert.match(document.querySelector('.strategy-status').textContent, /部分方案可用/)
  } finally { app.cleanup() }
})

test('historical scenario labels stay neutral even when all levels are above the latest close', async () => {
  const fixture = strategyFixture()
  fixture.recommendations[0].trailing20ReturnPercent = -3.25
  fixture.recommendations[0].maxDrawdownPercent = 8.5
  const app = await mount({ plan: fixture })
  try {
    const scenarioText = document.querySelector('.strategy-scenarios').textContent
    assert.match(scenarioText, /历史下沿情景USD 95相对最近收盘 \+5\.56%/)
    assert.match(scenarioText, /均值情景USD 100/)
    assert.match(scenarioText, /历史上沿情景USD 105/)
    assert.doesNotMatch(scenarioText, /熊市|牛市|偏弱|偏强/)
    assert.match(document.querySelector('.strategy-reason-meta').textContent, /-3\.25%/)
    assert.match(document.querySelector('.strategy-reason-meta').textContent, /8\.5%/)
    await click('[aria-label="查看 CHECK 的依据与情景"]')
    assert.equal(app.vm.selectedRecommendation.symbol, 'CHECK')
    assert.equal(document.querySelectorAll('.strategy-scenarios strong')[0].textContent, '—')
  } finally { app.cleanup() }
})

test('changing settings keeps saved plan visible with its own parameters and disables explanation until recalculated', async () => {
  const app = await mount({ plan: strategyFixture() })
  try {
    app.vm.reservePercent = 30; await tick()
    assert.equal(app.vm.settingsChanged, true)
    assert.match(document.querySelector('.strategy-plan-header').textContent, /保留 20% 现金/)
    assert.match(document.querySelector('.strategy-notice.changed').textContent, /参数已修改/)
    assert.equal(document.querySelector('.strategy-explain button').disabled, true)
    await app.vm.explain(); await tick(); assert.equal(app.calls.length, 1)
    await app.vm.calculate(); await tick()
    assert.equal(app.vm.settingsChanged, false)
    assert.match(document.querySelector('.strategy-plan-header').textContent, /保留 30% 现金/)
  } finally { app.cleanup() }
})

test('partial plan can be manually explained with exact immutable id and model; response text stays escaped', async () => {
  const app = await mount({ plan: strategyFixture() })
  try {
    assert.equal(app.vm.canExplain, true)
    await click('.strategy-explain button')
    assert.deepEqual(app.calls.at(-1), { method: 'post', path: `${base}/fictional-strategy-1/explanation`, body: { model: 'selected-account-model' } })
    assert.match(document.querySelector('.strategy-report').textContent, /<img/)
    assert.equal(document.querySelector('.strategy-report img'), null)
    assert.equal(app.vm.plan.report.scope, 'PORTFOLIO_STRATEGY')
    i18n.setLocale('en-US'); await tick()
    assert.match(document.querySelector('.strategy-report').textContent, /虚构中文报告/)
  } finally { app.cleanup() }
})

test('stale plans, empty holdings, missing account model, and invalid reserves cannot submit', async () => {
  for (const options of [{ plan: strategyFixture({ status: 'STALE' }) }, { plan: strategyFixture({ recommendations: [] }) }, { plan: strategyFixture(), props: { model: '' } }]) {
    const app = await mount(options)
    try { await app.vm.explain(); await tick(); assert.equal(app.calls.some(call => call.method === 'post'), false); assert.equal(document.querySelector('.strategy-explain button').disabled, true) }
    finally { app.cleanup() }
  }
  const app = await mount()
  try {
    for (const value of [-1, 101, '', 'invalid']) { app.vm.reservePercent = value; await tick(); await app.vm.calculate() }
    assert.equal(app.calls.some(call => call.method === 'post'), false)
  } finally { app.cleanup() }
})

test('GET races retain the newer plan and failed refresh stops loading while preserving the saved plan', async () => {
  const first = deferred(); let reads = 0
  const app = await mount({ request(method) { if (method === 'get') { reads++; return reads === 1 ? first.promise : reads === 2 ? { plan: strategyFixture({ id: 'new-plan' }) } : Promise.reject(new Error('持仓策略暂不可用，请重试。')) } } })
  try {
    await app.vm.load(); await tick()
    first.resolve({ plan: strategyFixture({ id: 'old-plan' }) }); await tick()
    assert.equal(app.vm.plan.id, 'new-plan')
    await app.vm.load(); await tick()
    assert.equal(app.vm.loading, false); assert.equal(app.vm.plan.id, 'new-plan')
    assert.match(document.querySelector('[role=alert]').textContent, /持仓策略暂不可用/)
  } finally { app.cleanup() }
})

test('mismatched calculation settings cannot replace a saved plan', async () => {
  const app = await mount({ plan: strategyFixture(), request(method) { if (method === 'post') return strategyFixture({ id: 'wrong', settings: { riskProfile: 'BALANCED', reservePercent: 80, horizonMonths: 6, window: 120 } }) } })
  try {
    await app.vm.calculate(); await tick()
    assert.equal(app.vm.plan.id, 'fictional-strategy-1')
    assert.match(document.querySelector('[role=alert]').textContent, /方案响应与请求参数不匹配/)
    assert.equal(app.vm.calculating, false)
  } finally { app.cleanup() }
})

test('late explanation stays attached to its original plan and does not overwrite a newer plan', async () => {
  const pending = deferred()
  const app = await mount({ plan: strategyFixture(), request(_method, path) { if (path.endsWith('/explanation')) return pending.promise } })
  try {
    const run = app.vm.explain(); await tick()
    app.vm.plan = strategyFixture({ id: 'replacement' }); await tick()
    pending.resolve({ id: 'old-report', body: 'stale result', scope: 'PORTFOLIO_STRATEGY' }); await run; await tick()
    assert.equal(app.vm.plan.id, 'replacement'); assert.equal(app.vm.plan.report, null)
    assert.equal(document.querySelector('.strategy-report'), null)
  } finally { app.cleanup() }
})

test('English controls and dynamic backend data notes are translated without translating report contents', async () => {
  const fixture = strategyFixture()
  fixture.recommendations[0].warnings = ['已排除 2 条尚未确认结束日期、缺失或无效价格，未插值。', '需要 60 个有效日收盘价，目前只有 8 个；可缩短窗口']
  const app = await mount({ plan: fixture, locale: 'en-US' })
  try {
    const text = document.querySelector('.portfolio-strategy').textContent
    assert.match(text, /Excluded 2 observations/); assert.match(text, /only 8 are available/)
    assert.match(text, /Partial plan available/)
    assert.equal(document.querySelector('select[name=strategy-horizon] option').textContent, '1 month')
    assert.match(document.querySelector('.strategy-budget').textContent, /Available funds in this currency/)
    assert.doesNotMatch(text, /[\u4e00-\u9fff]/)
  } finally { app.cleanup() }
})

test('unmounting ignores a pending result and does not send any automatic follow-up', async () => {
  const pending = deferred()
  const app = await mount({ request(method) { if (method === 'post') return pending.promise } })
  const run = app.vm.calculate(); await tick(); app.cleanup()
  pending.resolve(strategyFixture()); await run; await tick()
  assert.equal(app.calls.length, 2)
})
