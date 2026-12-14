<template>
  <section class="price-analysis" :aria-label="t('价格区间')">
    <header class="price-heading">
      <div><span class="price-eyebrow">PRICE CONTEXT</span><h3>{{ t('给价格一个参照') }}</h3><p>{{ t('用过去的日收盘均值与持仓成本，观察数周到数月的价格位置。') }}</p></div>
      <button type="button" class="quiet" :disabled="working || loading || disabled" @click="load">{{ loading ? t('正在刷新…') : t('刷新分析记录') }}</button>
    </header>
    <div class="price-controls">
      <label>{{ t('历史窗口') }}<select v-model.number="windowSize" :disabled="working" name="price-window"><option v-for="size in [20, 60, 120]" :key="size" :value="size">{{ t('{count} 个交易日', { count: size }) }}</option></select></label>
      <label>{{ t('区间宽度') }}<select v-model.number="bandMultiplier" :disabled="working" name="price-band"><option v-for="width in [0.5, 1, 1.5, 2, 3]" :key="width" :value="width">{{ t('{count} 倍标准差', { count: width }) }}</option></select></label>
      <div class="price-batch"><button type="button" :disabled="working || loading || disabled || !connected || !targets.length" @click="calculateAll">{{ t('计算全部股票') }}</button><small>{{ t('逐只读取行情，不调用 GPT。') }}</small></div>
    </div>
    <p class="price-method">{{ t('区间 = 历史收盘均值 ± 所选倍数 × 标准差。它描述过去的波动，不预测未来价格。持仓成本单独对照，不参与区间计算。') }}</p>
    <p v-if="!connected" class="price-notice">{{ t('连接 IBKR 后可计算价格区间；已保存的分析仍可查看。') }}</p>
    <p v-if="error" class="price-notice error" role="alert">{{ error }}</p>
    <p v-if="targetMessage" class="price-notice">{{ t(targetMessage) }}</p>
    <div v-if="progress" class="price-progress" role="status" aria-live="polite"><div><strong>{{ t('已处理 {done} / {total}', { done: progress.done, total: progress.total }) }}</strong><span>{{ progress.current || (progress.stopped ? t('已停止剩余计算') : t('本次计算结束')) }}<template v-if="progress.failed"> · {{ t('{count} 只未能完成', { count: progress.failed }) }}</template></span></div><button v-if="calculating && progress.total > 1" type="button" class="quiet" :disabled="stopRequested" @click="stopRequested = true">{{ stopRequested ? t('正在完成当前股票…') : t('停止剩余') }}</button></div>
    <div v-if="loading && !targets.length" class="price-empty" role="status">{{ t('正在读取分析记录…') }}</div>
    <div v-else-if="!targets.length" class="price-empty"><h4>{{ t('暂无可分析股票') }}</h4><p>{{ t('连接 IBKR 读取持仓，或先添加自选股票。') }}</p></div>
    <div v-else class="price-layout">
      <aside class="price-targets" :aria-label="t('选择分析股票')">
        <button v-for="target in targets" :key="target.key" type="button" class="price-target" :aria-pressed="selectedKey === target.key" @click="selectedKey = target.key">
          <span class="target-heading"><strong>{{ target.symbol || target.name }}</strong><small>{{ t(target.scope === 'PORTFOLIO' ? '持仓' : '自选') }}</small></span>
          <span class="target-name">{{ target.name || target.symbol }} · {{ target.currency || t('币种未知') }}</span>
          <span :class="['target-state', { warning: resultFor(target)?.status !== 'READY' }]">{{ errorsByKey[target.key] || statusLabel(resultFor(target)) }}</span>
          <span v-if="resultFor(target)" class="target-price">{{ t('最近收盘') }} {{ money(resultFor(target).lastClose, resultFor(target).currency) }}</span>
        </button>
      </aside>
      <article v-if="selectedTarget" class="price-detail">
        <header class="price-detail-heading"><div><h4>{{ selectedTarget.symbol || selectedTarget.name }}</h4><p>{{ selectedTarget.name }}<span v-if="selectedResult"> · {{ selectedResult.currency || t('币种未知') }}</span></p></div><button type="button" :disabled="working || loading || disabled || !connected" @click="calculateSelected">{{ calculating ? t('正在计算…') : t('计算这只股票') }}</button></header>
        <p v-if="errorsByKey[selectedKey]" class="price-notice error" role="alert">{{ errorsByKey[selectedKey] }}</p>
        <div v-if="!selectedResult" class="price-empty"><h4>{{ t('这个窗口还没有分析') }}</h4><p>{{ t('点击计算，读取历史日收盘价并保存结果。调整参数不会自动发起计算。') }}</p><p v-if="selectedTarget.averageCost != null">{{ t('持仓平均成本') }}: {{ money(selectedTarget.averageCost, selectedTarget.currency) }}</p></div>
        <template v-else>
          <div class="price-metadata"><span :class="['price-status', { warning: selectedResult.status !== 'READY' }]">{{ statusLabel(selectedResult) }}</span><span>{{ t('来源') }}: {{ selectedResult.source || 'IBKR' }}</span><span>{{ t('样本') }}: {{ selectedResult.sampleSize ?? '—' }} / {{ selectedResult.window }}</span><span v-if="selectedResult.delayed === true">{{ t('延迟行情') }}</span><span v-else-if="selectedResult.delayed == null">{{ t('延迟状态未知') }}</span></div>
          <p v-if="selectedResult.message" class="price-notice">{{ priceMessage(selectedResult.message) }}</p>
          <div class="price-stats">
            <div class="price-stat latest"><span>{{ t('最近日收盘价') }}</span><strong>{{ money(selectedResult.lastClose, selectedResult.currency) }}</strong><small>{{ formatDate(selectedResult.lastDate) }} · {{ zoneLabel(selectedResult) }}</small></div>
            <div class="price-stat"><span>{{ t('历史收盘均值') }}</span><strong>{{ money(selectedResult.mean, selectedResult.currency) }}</strong><small>{{ t('相对均值') }} {{ percent(selectedResult.deviationPercent) }}</small></div>
            <div class="price-stat cost"><span>{{ t('持仓平均成本') }}</span><strong>{{ money(selectedResult.averageCost, selectedResult.currency) }}</strong><small>{{ finite(selectedResult.averageCost) ? `${t('相对成本')} ${percent(selectedResult.costReturnPercent)}` : t('没有可比较的持仓成本') }}</small></div>
          </div>
          <figure v-if="chart" class="price-chart">
            <svg viewBox="0 0 640 230" role="img" :aria-label="t('日收盘价、历史均值、价格区间与持仓成本对照图')">
              <title>{{ t('日收盘价、历史均值、价格区间与持仓成本对照图') }}</title>
              <g v-for="tick in chart.ticks" :key="tick.y"><line x1="68" x2="624" :y1="tick.y" :y2="tick.y" class="chart-grid"/><text x="60" :y="tick.y + 4" text-anchor="end">{{ axisNumber(tick.value) }}</text></g>
              <rect v-if="chart.band" x="68" :y="chart.band.y" width="556" :height="chart.band.height" class="chart-band" />
              <line v-if="chart.mean != null" x1="68" x2="624" :y1="chart.mean" :y2="chart.mean" class="chart-mean" />
              <line v-if="chart.cost != null" x1="68" x2="624" :y1="chart.cost" :y2="chart.cost" class="chart-cost" />
              <polyline :points="chart.line" class="chart-close" />
              <circle :cx="chart.last.x" :cy="chart.last.y" r="4" class="chart-last" />
              <text x="68" y="223">{{ formatDate(chart.firstDate) }}</text><text x="624" y="223" text-anchor="end">{{ formatDate(chart.lastDate) }}</text>
            </svg>
            <figcaption><span><i class="legend-close"></i>{{ t('日收盘价') }}</span><span><i class="legend-mean"></i>{{ t('历史收盘均值') }}</span><span><i class="legend-band"></i>{{ t('价格区间') }}</span><span v-if="chart.cost != null"><i class="legend-cost"></i>{{ t('持仓平均成本') }}</span></figcaption>
          </figure>
          <dl class="price-distances"><div><dt>{{ t('买入关注价 · 区间下沿') }}</dt><dd>{{ money(selectedResult.lowerBand, selectedResult.currency) }}</dd><small>{{ t('到下沿所需变动') }} {{ percent(selectedResult.distanceToLowerPercent) }}</small></div><div><dt>{{ t('卖出关注价 · 区间上沿') }}</dt><dd>{{ money(selectedResult.upperBand, selectedResult.currency) }}</dd><small>{{ t('到上沿所需变动') }} {{ percent(selectedResult.distanceToUpperPercent) }}</small></div><div><dt>{{ t('历史标准差') }}</dt><dd>{{ money(selectedResult.standardDeviation, selectedResult.currency) }}</dd><small>{{ t('历史统计参考，不是交易指令') }}</small></div></dl>
          <p v-if="finite(selectedResult.upperBand) && finite(selectedResult.averageCost) && Number(selectedResult.upperBand) < Number(selectedResult.averageCost)" class="price-notice">{{ t('参考卖出价仍低于你的成本。') }}</p>
          <div class="price-provenance"><span>{{ t('读取时间') }}: {{ formatTime(selectedResult.asOf) }}</span><span>{{ t('计算时间') }}: {{ formatTime(selectedResult.generatedAt) }}</span><span>{{ t('样本日期') }}: {{ formatDate(selectedResult.firstDate) }} — {{ formatDate(selectedResult.lastDate) }}</span></div>
          <details v-if="selectedResult.warnings?.length || selectedResult.adjustment === 'UNKNOWN'" class="price-data-notes"><summary>{{ t('数据说明与局限') }}</summary><ul class="price-warnings"><li v-if="selectedResult.adjustment === 'UNKNOWN'">{{ t('复权状态未知：拆股、分红可能影响历史均值和区间。') }}</li><li v-for="(warning, index) in selectedResult.warnings || []" :key="index">{{ priceMessage(warning) }}</li></ul></details>
          <section class="price-explain"><div><h4>{{ t('用 GPT 解读这个区间') }}</h4><p>{{ t('点击后会将这份股票历史价格分析与可用的平均成本发送给 OpenAI，使用当前 ChatGPT 套餐额度。解读会保存在研究报告。') }}</p><small>{{ t('将使用的快照') }}: {{ formatTime(selectedResult.generatedAt) }} · {{ model || t('请选择报告模型') }}</small></div><button type="button" :disabled="working || disabled || !canAnalyze || !model || !explainable" @click="explain">{{ explaining ? t('正在生成报告…') : t('生成中文区间解读') }}</button></section>
          <p v-if="!canAnalyze" class="price-help">{{ t('在页面上方连接 ChatGPT 并选择报告模型后，可手动生成解读。') }}</p>
          <article v-if="selectedExplanation" class="price-explanation"><h4>{{ selectedExplanation.title }}</h4><small>{{ selectedExplanation.model }} · {{ formatTime(selectedExplanation.createdAt) }}</small><div>{{ selectedExplanation.body }}</div></article>
        </template>
      </article>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from '../i18n/index.js'

const props = defineProps({ request: { type: Function, required: true }, connected: Boolean, canAnalyze: Boolean, model: { type: String, default: '' }, disabled: Boolean, refreshKey: { type: Number, default: 0 } })
const { t, dateLocale } = useI18n()
const targets = ref([]), analyses = ref([]), selectedKey = ref(''), windowSize = ref(60), bandMultiplier = ref(1)
const loading = ref(false), calculating = ref(false), explaining = ref(false), error = ref(''), targetMessage = ref('')
const errorsByKey = ref({}), explanations = ref({}), progress = ref(null), stopRequested = ref(false)
let disposed = false, loadSequence = 0
const working = computed(() => calculating.value || explaining.value)
const selectedTarget = computed(() => targets.value.find(target => target.key === selectedKey.value))
const selectedResult = computed(() => selectedTarget.value ? resultFor(selectedTarget.value) : null)
const selectedExplanation = computed(() => explanations.value[selectedResult.value?.id])
const explainable = computed(() => !!selectedResult.value?.id && selectedResult.value.status === 'READY' && !selectedResult.value.stale && [selectedResult.value.mean, selectedResult.value.lowerBand, selectedResult.value.upperBand].every(finite) && selectedResult.value.sampleSize >= selectedResult.value.window)

function finite(value) { return value != null && value !== '' && Number.isFinite(Number(value)) }
function number(value) { return finite(value) ? new Intl.NumberFormat(dateLocale.value, { maximumFractionDigits: 6 }).format(Number(value)) : '—' }
function axisNumber(value) { return new Intl.NumberFormat(dateLocale.value, { maximumSignificantDigits: 4, notation: Math.abs(value) >= 100000 ? 'compact' : 'standard' }).format(value) }
function money(value, currency) { return finite(value) ? `${currency || t('币种未知')} ${number(value)}` : '—' }
function percent(value) { return finite(value) ? `${Number(value) > 0 ? '+' : ''}${new Intl.NumberFormat(dateLocale.value, { maximumFractionDigits: 2 }).format(Number(value))}%` : '—' }
function formatDate(value) { if (!value) return '—'; const date = new Date(`${String(value).slice(0, 10)}T12:00:00Z`); return Number.isNaN(date.getTime()) ? '—' : new Intl.DateTimeFormat(dateLocale.value, { year: 'numeric', month: 'short', day: 'numeric', timeZone: 'UTC' }).format(date) }
function formatTime(value) { if (!value) return '—'; const date = new Date(value); return Number.isNaN(date.getTime()) ? '—' : new Intl.DateTimeFormat(dateLocale.value, { dateStyle: 'medium', timeStyle: 'short' }).format(date) }
function identity(item) { return item?.scope === 'PORTFOLIO' ? `PORTFOLIO:${item.contractId}` : `WATCHLIST:${item?.watchId}` }
function sameTarget(result, target) { return identity(result) === target.key && (target.scope !== 'WATCHLIST' || (result.symbol === target.symbol && (result.exchange || '') === (target.exchange || '') && (result.watchVersion ?? null) === (target.watchVersion ?? null))) }
function resultFor(target) { return analyses.value.find(item => sameTarget(item, target) && Number(item.window) === windowSize.value && Number(item.bandMultiplier) === bandMultiplier.value) }
function statusLabel(result) { return t(({ READY: '分析已就绪', INSUFFICIENT_DATA: '历史样本不足', UNAVAILABLE: '行情暂不可用', STALE: '历史数据已过期', UNSUPPORTED: '暂不支持此分析' })[result?.status] || '尚未计算') }
function zoneLabel(result) { return t(({ BELOW_LOWER: '低于历史区间', WITHIN_BAND: '位于历史区间', ABOVE_UPPER: '高于历史区间' })[result?.zone] || '当前区间位置不可用') }
function message(reason) { return t(reason?.response?.data?.message || (reason?.code === 'ECONNABORTED' ? '请求超时，请稍后重试。' : reason?.message) || '价格分析暂不可用，请重试。') }
function priceMessage(value) {
  const patterns = [
    [/^已排除 (\d+) 条尚未确认结束日期、缺失或无效价格，未插值。$/, '已排除 {count} 条尚未确认结束日期、缺失或无效价格，未插值。', match => ({ count: match[1] })],
    [/^已去除 (\d+) 条日期和收盘价完全相同的重复记录。$/, '已去除 {count} 条日期和收盘价完全相同的重复记录。', match => ({ count: match[1] })],
    [/^需要 (\d+) 个有效日收盘价，目前只有 (\d+) 个；可缩短窗口$/, '需要 {window} 个有效日收盘价，目前只有 {count} 个；可缩短窗口', match => ({ window: match[1], count: match[2] })]
  ]
  for (const [pattern, key, params] of patterns) { const match = String(value).match(pattern); if (match) return t(key, params(match)) }
  return t(value)
}
function ordered(items) { return [...items].sort((a, b) => String(b.generatedAt || '').localeCompare(String(a.generatedAt || ''))) }
async function load() {
  if (working.value || disposed) return
  const sequence = ++loadSequence
  loading.value = true; error.value = ''
  const results = await Promise.allSettled([props.request('get', '/api/stocks/price-analysis/targets'), props.request('get', '/api/stocks/price-analysis')])
  if (disposed || sequence !== loadSequence) return
  const [targetResponse, savedResponse] = results
  if (savedResponse.status === 'fulfilled') analyses.value = ordered(Array.isArray(savedResponse.value?.analyses) ? savedResponse.value.analyses : [])
  if (targetResponse.status === 'fulfilled') {
    targets.value = Array.isArray(targetResponse.value?.targets) ? targetResponse.value.targets : []
    targetMessage.value = targetResponse.value?.message || ''
  }
  // Saved snapshots remain accessible if current holdings cannot be read.
  if (!targets.value.length) {
    const savedTargets = new Map()
    for (const item of analyses.value) { const key = identity(item); if (!savedTargets.has(key)) savedTargets.set(key, { ...item, key }) }
    targets.value = [...savedTargets.values()]
  }
  if (!targets.value.some(target => target.key === selectedKey.value)) selectedKey.value = targets.value[0]?.key || ''
  error.value = results.filter(result => result.status === 'rejected').map(result => message(result.reason)).join(' ')
  loading.value = false
}
function bodyFor(target, settings) { return { scope: target.scope, ...(target.scope === 'PORTFOLIO' ? { contractId: target.contractId } : { watchId: target.watchId }), ...settings } }
async function calculate(items) {
  if (working.value || loading.value || props.disabled || !props.connected || !items.length) return
  ++loadSequence
  const settings = { window: windowSize.value, bandMultiplier: bandMultiplier.value }
  const queue = items.map(item => ({ ...item }))
  calculating.value = true; stopRequested.value = false; error.value = ''
  progress.value = { total: queue.length, done: 0, failed: 0, current: '', stopped: false }
  try {
    for (const target of queue) {
      if (disposed || stopRequested.value) break
      progress.value.current = target.symbol || target.name
      const nextErrors = { ...errorsByKey.value }; delete nextErrors[target.key]; errorsByKey.value = nextErrors
      try {
        const result = await props.request('post', '/api/stocks/price-analysis', bodyFor(target, settings))
        if (disposed) break
        // Bind each response to its original target and settings, even after selection changes.
        if (!result?.id || !sameTarget(result, target) || Number(result.window) !== settings.window || Number(result.bandMultiplier) !== settings.bandMultiplier) throw new Error(t('分析响应与请求不匹配，请重新计算。'))
        analyses.value = ordered([result, ...analyses.value.filter(item => item.id !== result.id)])
        if (!['READY', 'STALE'].includes(result.status)) progress.value.failed++
      } catch (reason) {
        if (disposed) break
        errorsByKey.value = { ...errorsByKey.value, [target.key]: message(reason) }
        progress.value.failed++
      }
      progress.value.done++
    }
  } finally {
    if (!disposed) { progress.value.current = ''; progress.value.stopped = stopRequested.value && progress.value.done < progress.value.total; calculating.value = false }
  }
}
function calculateSelected() { return calculate(selectedTarget.value ? [selectedTarget.value] : []) }
function calculateAll() { return calculate(targets.value) }
async function explain() {
  if (working.value || props.disabled || !props.canAnalyze || !props.model || !explainable.value) return
  const resultId = selectedResult.value.id, model = props.model
  explaining.value = true; error.value = ''
  try {
    const report = await props.request('post', `/api/stocks/price-analysis/${encodeURIComponent(resultId)}/explanation`, { model })
    if (!disposed) explanations.value = { ...explanations.value, [resultId]: report }
  } catch (reason) { if (!disposed) error.value = message(reason) }
  finally { if (!disposed) explaining.value = false }
}
// Only chart coordinates are calculated here. All financial metrics come from the backend.
const chart = computed(() => {
  const result = selectedResult.value
  const points = (result?.points || []).filter(point => finite(point.close) && /^\d{4}-\d{2}-\d{2}$/.test(point.date)).slice().sort((a, b) => a.date.localeCompare(b.date))
  if (points.length < 2) return null
  const values = [...points.map(point => Number(point.close)), ...[result.mean, result.lowerBand, result.upperBand, result.averageCost].filter(finite).map(Number)]
  const low = Math.min(...values), high = Math.max(...values), pad = Math.max((high - low) * .12, Math.abs(high) * .01, .01)
  const min = low - pad, max = high + pad, y = value => 195 - (Number(value) - min) / (max - min) * 175
  const plotted = points.map((point, index) => ({ x: 68 + index / (points.length - 1) * 556, y: y(point.close) }))
  return { line: plotted.map(point => `${point.x},${point.y}`).join(' '), last: plotted.at(-1), firstDate: points[0].date, lastDate: points.at(-1).date, mean: finite(result.mean) ? y(result.mean) : null, cost: finite(result.averageCost) ? y(result.averageCost) : null, band: finite(result.lowerBand) && finite(result.upperBand) && Number(result.upperBand) >= Number(result.lowerBand) ? { y: y(result.upperBand), height: y(result.lowerBand) - y(result.upperBand) } : null, ticks: [min, (min + max) / 2, max].map(value => ({ value, y: y(value) })) }
})
watch(() => props.refreshKey, () => load())
onMounted(load)
onBeforeUnmount(() => { disposed = true; stopRequested.value = true; ++loadSequence })
</script>

<style scoped>
.price-data-notes{margin-top:16px;font-size:11px;color:var(--space-muted)}.price-data-notes summary{cursor:pointer;padding:7px 0}.price-data-notes summary:focus-visible{outline:3px solid var(--space-link);outline-offset:3px}
.price-analysis{padding:26px;border:1px solid var(--space-line);border-radius:24px;background:var(--space-panel);color:var(--space-text);min-width:0}.price-analysis button,.price-analysis select{font:inherit}.price-analysis button{border:1px solid #286e68;background:#286e68;border-radius:11px;padding:11px 15px;font-size:13px;color:var(--space-text);font-weight:700;cursor:pointer}.price-analysis button.quiet{background:var(--space-control);color:var(--space-text);border-color:var(--space-line)}.price-analysis button:disabled{opacity:.5;cursor:not-allowed}.price-analysis button:focus-visible,.price-analysis select:focus-visible{outline:3px solid var(--space-link);outline-offset:3px}.price-heading,.price-detail-heading{display:flex;justify-content:space-between;align-items:center;gap:18px}.price-heading h3{font-size:25px;letter-spacing:-.035em;margin:8px 0}.price-eyebrow{font-size:10px;font-weight:800;letter-spacing:.17em;color:var(--space-muted)}.price-heading p,.price-detail-heading p{font-size:13px;color:var(--space-muted);line-height:1.7;margin:0}.price-heading>button,.price-detail-heading>button{flex-shrink:0}.price-controls{display:flex;align-items:end;gap:16px;flex-wrap:wrap;margin:25px 0 14px;padding:19px;background:var(--space-raised);border-radius:16px;border:1px solid var(--space-line)}.price-controls label{display:grid;gap:9px;font-size:12px;font-weight:700;color:var(--space-muted)}.price-controls select{border:1px solid var(--space-line);border-radius:9px;background:var(--space-field);padding:11px 13px;color:var(--space-text);min-width:180px}.price-batch{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-left:auto}.price-batch small,.price-method,.price-help{font-size:11px;color:var(--space-muted);line-height:1.75}.price-method{margin:0 1px 22px}.price-notice{padding:13px 16px;border:1px solid var(--space-line);background:var(--space-raised);color:var(--space-muted);border-radius:12px;font-size:12px;line-height:1.7;overflow-wrap:anywhere}.price-notice.error{border-color:var(--space-line);background:var(--space-red-bg);color:var(--space-amber)}.price-progress{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:14px 17px;border:1px solid var(--space-line);background:var(--space-raised);border-radius:13px;margin:17px 0}.price-progress>div{display:grid;gap:6px}.price-progress strong{font-size:12px}.price-progress span{font-size:11px;color:var(--space-muted)}.price-layout{display:grid;grid-template-columns:minmax(170px,225px) minmax(0,1fr);gap:22px;margin-top:24px}.price-targets{display:flex;flex-direction:column;gap:9px;max-height:800px;overflow:auto;align-self:start;padding:3px}.price-analysis .price-target{display:grid;gap:8px;background:var(--space-raised);border:1px solid var(--space-line);border-radius:14px;color:var(--space-text);text-align:left;padding:16px;min-width:0}.price-analysis .price-target[aria-pressed=true]{background:var(--space-selected);border-color:var(--space-line);box-shadow:0 0 0 1px #01071640}.target-heading{display:flex;align-items:center;justify-content:space-between;gap:8px}.target-heading strong{font-size:16px;overflow-wrap:anywhere}.target-heading small{font-size:10px;font-weight:400;color:var(--space-muted);white-space:nowrap}.target-name{font-size:10px;font-weight:400;color:var(--space-muted);overflow-wrap:anywhere}.target-state{font-size:10px;color:var(--space-green);line-height:1.6;overflow-wrap:anywhere}.target-state.warning{color:var(--space-amber)}.target-price{font-size:11px;font-weight:500;color:var(--space-text);line-height:1.5}.price-detail{min-width:0}.price-detail-heading{margin:3px 0 19px}.price-detail-heading h4{font-size:26px;letter-spacing:-.04em;margin:0 0 5px}.price-detail-heading p{font-size:11px}.price-empty{padding:40px 15px;text-align:center;color:var(--space-muted);font-size:13px;line-height:1.85}.price-empty h4{font-size:17px;color:var(--space-text)}.price-metadata{display:flex;gap:9px 14px;flex-wrap:wrap;align-items:center;color:var(--space-muted);font-size:10px;margin:15px 0}.price-status{padding:5px 8px;background:var(--space-green-bg);color:var(--space-green);border-radius:7px}.price-status.warning{background:var(--space-amber-bg);color:var(--space-amber)}.price-stats{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:20px 0 16px}.price-stat{padding:17px 14px;background:var(--space-raised);border:1px solid var(--space-line);border-radius:13px;min-width:0}.price-stat.latest{background:var(--space-green-bg);border-color:var(--space-line)}.price-stat.cost{background:var(--space-red-bg);border-color:var(--space-line)}.price-stat>span{display:block;font-size:11px;color:var(--space-muted)}.price-stat>strong{display:block;font-size:clamp(17px,1.7vw,25px);letter-spacing:-.04em;color:var(--space-text);margin:13px 0;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}.price-stat>small{font-size:10px;color:var(--space-muted);line-height:1.7}.price-chart{margin:18px 0;border:1px solid var(--space-line);border-radius:15px;padding:17px 11px 15px;background:linear-gradient(var(--space-panel),var(--space-raised))}.price-chart svg{display:block;width:100%;height:auto;overflow:visible}.price-chart text{font-family:inherit;fill:var(--space-muted);font-size:10px}.chart-grid{stroke:var(--space-line);stroke-width:1}.chart-band{fill:#73ac941e}.chart-mean{stroke:var(--space-link);stroke-width:1.5;stroke-dasharray:5 4}.chart-cost{stroke:var(--space-amber);stroke-width:1.5;stroke-dasharray:3 4}.chart-close{fill:none;stroke:var(--space-green);stroke-width:2;stroke-linejoin:round;stroke-linecap:round}.chart-last{fill:var(--space-green);stroke:var(--space-line);stroke-width:2}.price-chart figcaption{display:flex;gap:11px 17px;flex-wrap:wrap;justify-content:center;margin-top:11px;color:var(--space-muted);font-size:10px}.price-chart figcaption>span{display:flex;align-items:center;gap:6px}.price-chart i{display:inline-block;width:17px;height:0;border-top:2px solid var(--space-green)}.price-chart i.legend-mean{border-top:2px dashed var(--space-line)}.price-chart i.legend-cost{border-top:2px dashed var(--space-amber)}.price-chart i.legend-band{height:8px;background:var(--space-soft);border:1px solid var(--space-line)}.price-distances{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:13px;margin:20px 0;padding:16px 0;border-bottom:1px solid var(--space-line);border-top:1px solid var(--space-line)}.price-distances dt{font-size:11px;color:var(--space-muted)}.price-distances dd{margin:9px 0;color:var(--space-text);font-size:15px;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}.price-distances small{font-size:10px;color:var(--space-muted);line-height:1.6}.price-provenance{display:flex;flex-wrap:wrap;gap:8px 18px;font-size:10px;color:var(--space-muted);line-height:1.7}.price-warnings{padding:12px 14px 12px 29px;margin:15px 0;border:1px solid var(--space-line);border-radius:11px;background:var(--space-red-bg);font-size:11px;line-height:1.85;color:var(--space-amber);overflow-wrap:anywhere}.price-explain{margin:25px 0 0;border:1px solid var(--space-line);background:var(--space-raised);padding:20px;border-radius:15px;display:flex;align-items:center;gap:17px}.price-explain h4{font-size:14px;margin:0 0 9px}.price-explain p{font-size:11px;line-height:1.8;color:var(--space-muted);margin:0 0 7px}.price-explain small{font-size:10px;color:var(--space-muted);overflow-wrap:anywhere}.price-explain>button{flex-shrink:0}.price-explanation{padding:20px;margin-top:18px;border:1px solid var(--space-line);border-radius:15px}.price-explanation h4{font-size:16px;margin:0 0 10px}.price-explanation small{font-size:10px;color:var(--space-muted)}.price-explanation>div{white-space:pre-wrap;overflow-wrap:anywhere;font-size:13px;line-height:1.9;color:var(--space-text);margin-top:17px}@media(max-width:1050px){.price-layout{grid-template-columns:minmax(150px,180px) minmax(0,1fr);gap:16px}.price-stats{grid-template-columns:1fr 1fr}.price-stat.latest{grid-column:1/-1}.price-explain{align-items:start;flex-direction:column}.price-batch{margin-left:0}}@media(max-width:700px){.price-analysis{padding:17px;border-radius:19px}.price-heading{align-items:start;flex-direction:column;gap:13px}.price-heading h3{font-size:23px}.price-controls{gap:13px;padding:14px;display:grid;grid-template-columns:1fr 1fr}.price-controls select{min-width:0;width:100%;padding:10px 7px;font-size:12px}.price-batch{grid-column:1/-1;align-items:start;flex-direction:column;gap:6px}.price-batch button{width:100%}.price-layout{grid-template-columns:1fr;gap:22px}.price-targets{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));max-height:285px}.price-analysis .price-target{padding:13px}.price-detail-heading h4{font-size:23px}.price-detail-heading button{font-size:11px;padding:10px}.price-stats{gap:9px}.price-stat{padding:15px 12px}.price-stat>strong{font-size:20px}.price-distances{gap:12px;grid-template-columns:1fr 1fr}.price-distances>div:last-child{grid-column:1/-1}.price-explain{padding:17px}.price-explain>button{width:100%}.price-progress{align-items:start}.price-progress button{font-size:11px;padding:9px;max-width:130px}.price-chart{padding:15px 4px}.price-chart text{font-size:11px}}@media(prefers-reduced-motion:reduce){*{scroll-behavior:auto}}
</style>
