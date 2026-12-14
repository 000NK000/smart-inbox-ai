<template>
  <section class="stock-monitor" :aria-label="t('价格监控')">
    <header class="monitor-heading"><div><span class="monitor-eyebrow">MSFT · PRICE WATCH</span><h3>{{ t('你的价位，持续关注') }}</h3><p>{{ t('按你设定的价格提醒，不自动交易，也不调用 GPT。') }}</p></div><span :class="['monitor-status', { live: displayState === 'LIVE' }]" role="status">{{ stateLabel(displayState) }}</span></header>
    <form class="monitor-settings" @submit.prevent="save(true)">
      <div class="monitor-security"><strong>{{ monitor.symbol || 'MSFT' }}</strong><span>{{ monitor.name || t('等待 IBKR 确认证券名称') }}</span><small>{{ monitor.exchange || 'NASDAQ' }} · {{ monitor.currency || 'USD' }}<template v-if="monitor.contractId"> · {{ t('合约') }} {{ monitor.contractId }}</template></small></div>
      <label>{{ t('买入关注价（不高于）') }}<div class="monitor-price-input"><span>USD</span><input v-model.number="buyBelow" name="monitor-buy" type="number" min="0.01" step="0.01" required inputmode="decimal" :disabled="!!working" /></div></label>
      <label>{{ t('卖出关注价（不低于）') }}<div class="monitor-price-input"><span>USD</span><input v-model.number="sellAbove" name="monitor-sell" type="number" min="0.01" step="0.01" required inputmode="decimal" :disabled="!!working" /></div></label>
      <div class="monitor-actions"><button type="submit" :disabled="working || loading || disabled || !connected || !validThresholds">{{ working === 'save' ? t('正在保存…') : monitor.enabled ? t('保存监控价位') : t('保存并启用监控') }}</button><button v-if="monitor.enabled" type="button" class="quiet" :disabled="!!working || disabled || loading" @click="save(false)">{{ t('暂停监控') }}</button></div>
    </form>
    <p v-if="!validThresholds" class="monitor-notice warning">{{ t('请输入大于 0 的价格，买入关注价必须低于卖出关注价。') }}</p>
    <p v-else-if="thresholdsChanged" class="monitor-notice">{{ t('价位已修改；保存前仍使用原来的监控价位。') }}</p>
    <p class="monitor-help">{{ t('后台每 15 秒在上次检查完成后再取一次报价，不是逐笔推送。软件运行时切到其他页面仍继续；待机或退出后停止。') }}</p>
    <p v-if="!connected" class="monitor-notice warning">{{ t('IBKR 未连接。请先在电脑恢复连接，再启用价格监控。') }}</p>
    <p v-if="error" class="monitor-notice warning" role="alert">{{ error }}</p>
    <p v-if="monitor.message" class="monitor-notice" :class="{ warning: !['LIVE', 'DISABLED', 'STARTING'].includes(displayState) }">{{ t(monitor.message) }}</p>
    <p v-if="loading && !loaded" class="monitor-notice" role="status">{{ t('正在读取价格监控…') }}</p>
    <div class="monitor-quote-grid">
      <article class="monitor-last" :class="{ uncertain: displayState !== 'LIVE' }"><span>{{ t('最近成交价') }} · {{ qualityLabel(monitor.quote?.quality) }}</span><strong>{{ price(monitor.quote?.last) }}</strong><small>{{ t('报价时间') }} {{ formatTime(monitor.quote?.quoteTime) }}</small><small>{{ t('系统读取时间') }} {{ formatTime(monitor.quote?.receivedAt) }}</small></article>
      <article><span>{{ t('买一价 / 卖一价') }}</span><strong>{{ price(monitor.quote?.bid) }} / {{ price(monitor.quote?.ask) }}</strong><small>{{ t('实际成交还受买卖价差和手续费影响。') }}</small></article>
      <article><span>{{ t('距买入关注价') }}</span><strong>{{ distance(monitor.buyBelow) }}</strong><small>{{ t('已保存价位') }} {{ price(monitor.buyBelow) }}</small></article>
      <article><span>{{ t('距卖出关注价') }}</span><strong>{{ distance(monitor.sellAbove) }}</strong><small>{{ t('已保存价位') }} {{ price(monitor.sellAbove) }}</small></article>
    </div>
    <p class="monitor-data-note">{{ t('只有已验证的新鲜实时行情才触发提醒。延迟、时间未知、停牌或收盘报价仅展示，不触发提醒。') }}</p>
    <section class="monitor-chart-section">
      <div class="monitor-section-heading"><div><h4>{{ t('最近监控报价') }}</h4><p>{{ t('折线连接实际采样点；空白时段没有补造行情。虚线为已保存价位。') }}</p></div><button type="button" class="quiet" :disabled="working || loading || disabled || !connected || !monitor.enabled" @click="check">{{ working === 'check' ? t('正在检查…') : t('检查一次报价') }}</button></div>
      <div v-if="chart" class="monitor-chart"><svg viewBox="0 0 800 230" role="img" :aria-label="t('MSFT 报价与关注价位折线图')"><line v-for="threshold in chart.thresholds" :key="threshold.side" x1="14" x2="786" :y1="threshold.y" :y2="threshold.y" :class="['threshold-line', threshold.side]"/><polyline :points="chart.points" class="quote-line"/><circle v-for="point in chart.dots" :key="point.time" :cx="point.x" :cy="point.y" r="3" class="quote-dot"><title>{{ formatTime(point.time) }} · {{ price(point.price) }}</title></circle></svg><div class="monitor-chart-times"><span>{{ formatTime(chart.firstTime) }}</span><span>{{ formatTime(chart.lastTime) }}</span></div><div class="monitor-chart-legend"><span class="buy">{{ t('买入关注价') }} {{ price(monitor.buyBelow) }}</span><span class="sell">{{ t('卖出关注价') }} {{ price(monitor.sellAbove) }}</span></div></div>
      <p v-else class="monitor-empty">{{ t('暂无可展示的监控采样。启用后会积累真实报价。') }}</p>
    </section>
    <section class="monitor-events"><div class="monitor-section-heading"><h4>{{ t('到价提醒记录') }}</h4><span>{{ t('阈值提醒，不是成交记录') }}</span></div><p v-if="!events.length" class="monitor-empty">{{ t('还没有触发提醒。达到已保存价位且行情有效时，会在这里记录。') }}</p><ol v-else><li v-for="event in events" :key="event.id"><span :class="['event-side', event.side === 'BUY_WATCH' ? 'buy' : 'sell']">{{ event.side === 'BUY_WATCH' ? t('进入买入关注区') : t('进入卖出关注区') }}</span><strong>{{ price(event.price) }}</strong><span>{{ t('触发价位') }} {{ price(event.threshold) }}</span><time>{{ formatTime(event.quoteTime || event.detectedAt) }}</time></li></ol></section>
    <footer class="monitor-footer"><span>{{ t('最近检查') }}: {{ formatTime(monitor.checkedAt) }}</span><span>{{ t('下次检查') }}: {{ monitor.enabled ? formatTime(monitor.nextCheckAt) : '—' }}</span><p>{{ t('网页关闭后不会向手机推送。观察价位由你设定，仅用于提醒。') }}</p></footer>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from '../i18n/index.js'
const props = defineProps({ request: { type: Function, required: true }, connected: Boolean, disabled: Boolean, refreshKey: { type: Number, default: 0 } })
const { t, dateLocale } = useI18n()
const monitor = ref({ enabled: false, symbol: 'MSFT', currency: 'USD', buyBelow: 200, sellAbove: 210, state: 'DISABLED', events: [], samples: [] })
const buyBelow = ref(200), sellAbove = ref(210), loading = ref(false), loaded = ref(false), working = ref(''), error = ref('')
let timer, disposed = false, failures = 0, inFlight = false
const finite = value => value !== null && value !== undefined && value !== '' && Number.isFinite(Number(value))
const validThresholds = computed(() => finite(buyBelow.value) && finite(sellAbove.value) && buyBelow.value > 0 && sellAbove.value > buyBelow.value)
const thresholdsChanged = computed(() => loaded.value && (Number(buyBelow.value) !== Number(monitor.value.buyBelow) || Number(sellAbove.value) !== Number(monitor.value.sellAbove)))
const displayState = computed(() => error.value ? 'ERROR' : monitor.value.state || 'DISABLED')
const events = computed(() => [...(Array.isArray(monitor.value.events) ? monitor.value.events : [])].sort((a, b) => String(b.detectedAt).localeCompare(String(a.detectedAt))).slice(0, 30))
const stateLabels = { DISABLED: '监控已暂停', STARTING: '正在连接行情', LIVE: '已验证实时行情', DELAYED: '延迟行情 · 不触发提醒', STALE: '行情已过期 · 不触发提醒', UNVERIFIED: '行情未验证 · 不触发提醒', ERROR: '检查失败 · 等待重试', DISCONNECTED: 'IBKR 已断开' }
function stateLabel(state) { return t(stateLabels[state] || stateLabels.UNVERIFIED) }
function qualityLabel(value) { return t(({ REALTIME: '实时来源', DELAYED: '延迟来源' })[value] || '来源时效未知') }
function price(value) { return finite(value) ? `USD ${new Intl.NumberFormat(dateLocale.value, { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Number(value))}` : '—' }
function distance(threshold) { if (!finite(threshold) || !finite(monitor.value.quote?.last)) return '—'; const delta = Number(monitor.value.quote.last) - Number(threshold); return `${delta > 0 ? '+' : delta < 0 ? '−' : ''}${price(Math.abs(delta))}` }
function formatTime(value) { if (!value) return '—'; const date = new Date(value); return Number.isNaN(date.getTime()) ? '—' : new Intl.DateTimeFormat(dateLocale.value, { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit' }).format(date) }
const chart = computed(() => {
  const samples = (Array.isArray(monitor.value.samples) ? monitor.value.samples : []).filter(point => finite(point.price) && Number(point.price) > 0 && Number.isFinite(Date.parse(point.time))).map(point => ({ ...point, stamp: Date.parse(point.time), price: Number(point.price) })).sort((a, b) => a.stamp - b.stamp).slice(-120)
  if (!samples.length) return null
  const values = samples.map(point => point.price), thresholds = [{ side: 'buy', value: monitor.value.buyBelow }, { side: 'sell', value: monitor.value.sellAbove }].filter(item => finite(item.value))
  values.push(...thresholds.map(item => Number(item.value)))
  const min = Math.min(...values), max = Math.max(...values), pad = Math.max((max - min) * .12, .1), bottom = min - pad, span = Math.max(max - min + pad * 2, .2)
  const y = value => 214 - (value - bottom) / span * 198, first = samples[0].stamp, last = samples.at(-1).stamp
  const dots = samples.map(point => ({ ...point, x: first === last ? 400 : 14 + (point.stamp - first) / (last - first) * 772, y: y(point.price) }))
  return { points: dots.map(point => `${point.x},${point.y}`).join(' '), dots, thresholds: thresholds.map(item => ({ ...item, y: y(item.value) })), firstTime: samples[0].time, lastTime: samples.at(-1).time }
})
function available() { return !disposed && !document.hidden && window.navigator.onLine !== false && !props.disabled }
function schedule() { clearTimeout(timer); if (available() && !inFlight && !working.value) timer = setTimeout(load, Math.min(60000, 5000 * 2 ** Math.min(failures, 4))) }
function accept(data, reset = false) { if (!data || typeof data !== 'object') throw new Error(t('暂时无法读取价格监控，请稍后重试。')); monitor.value = data; if (!loaded.value || reset) { buyBelow.value = data.buyBelow ?? 200; sellAbove.value = data.sellAbove ?? 210 }; loaded.value = true; error.value = ''; failures = 0 }
function failure(reason) { error.value = t(reason?.response?.data?.message || reason?.message || '暂时无法读取价格监控，请稍后重试。'); failures++ }
async function load() {
  clearTimeout(timer)
  if (!available() || inFlight || working.value) return
  inFlight = true; loading.value = true
  try { const data = await props.request('get', '/api/stocks/monitor'); if (!disposed) accept(data) }
  catch (reason) { if (!disposed) failure(reason) }
  finally { inFlight = false; loading.value = false; schedule() }
}
async function save(enabled) {
  if (disposed || working.value || inFlight || props.disabled || (enabled && (!props.connected || !validThresholds.value))) return
  clearTimeout(timer); working.value = 'save'; error.value = ''
  try { const body = { enabled, buyBelow: Number(enabled ? buyBelow.value : monitor.value.buyBelow), sellAbove: Number(enabled ? sellAbove.value : monitor.value.sellAbove) }; const data = await props.request('put', '/api/stocks/monitor', body); if (!disposed) { accept(data, true); window.dispatchEvent(new window.CustomEvent('smart-inbox:stock-monitor-updated')) } }
  catch (reason) { if (!disposed) failure(reason) }
  finally { working.value = ''; schedule() }
}
async function check() {
  if (disposed || working.value || inFlight || props.disabled || !props.connected || !monitor.value.enabled) return
  clearTimeout(timer); working.value = 'check'; error.value = ''
  try { const data = await props.request('post', '/api/stocks/monitor/check', {}); if (!disposed) accept(data) }
  catch (reason) { if (!disposed) failure(reason) }
  finally { working.value = ''; schedule() }
}
function resume() { clearTimeout(timer); if (available()) load() }
watch(() => props.refreshKey, resume)
watch(() => props.disabled, value => { if (value) clearTimeout(timer); else schedule() })
onMounted(() => { load(); document.addEventListener('visibilitychange', resume); window.addEventListener('online', resume); window.addEventListener('offline', resume) })
onBeforeUnmount(() => { disposed = true; clearTimeout(timer); document.removeEventListener('visibilitychange', resume); window.removeEventListener('online', resume); window.removeEventListener('offline', resume) })
</script>

<style scoped>
.stock-monitor button,.stock-monitor input{font:inherit}.stock-monitor button{cursor:pointer;border:1px solid #286e68;border-radius:11px;padding:11px 15px;font-size:13px;font-weight:700;color:var(--space-text);background:#286e68}.stock-monitor button:hover:not(:disabled){background:#1c5851}.stock-monitor button.quiet{background:var(--space-control);color:var(--space-text);border-color:var(--space-line)}.stock-monitor button.quiet:hover:not(:disabled){background:var(--space-hover)}.stock-monitor button:disabled{opacity:.5;cursor:not-allowed}.stock-monitor button:focus-visible,.stock-monitor input:focus-visible{outline:3px solid var(--space-link);outline-offset:3px}
.stock-monitor{background:var(--space-panel);border:1px solid var(--space-line);border-radius:24px;padding:28px;color:var(--space-text);min-width:0}.monitor-heading,.monitor-section-heading{display:flex;align-items:center;justify-content:space-between;gap:18px}.monitor-eyebrow{font-size:10px;font-weight:800;letter-spacing:.17em;color:var(--space-muted)}.monitor-heading h3{font-size:26px;margin:10px 0}.monitor-heading p,.monitor-section-heading p{font-size:13px;color:var(--space-muted);line-height:1.7;margin:7px 0}.monitor-status{flex-shrink:0;border:1px solid var(--space-line);border-radius:20px;padding:9px 13px;color:var(--space-amber);background:var(--space-amber-bg);font-size:12px;font-weight:700}.monitor-status.live{color:var(--space-green);background:var(--space-green-bg);border-color:var(--space-line)}.monitor-settings{display:grid;grid-template-columns:1.1fr 1fr 1fr auto;align-items:end;gap:19px;margin:25px 0 13px;padding:22px;border:1px solid var(--space-line);border-radius:18px;background:var(--space-raised)}.monitor-security{display:grid;gap:6px;min-width:0}.monitor-security strong{font-size:24px;letter-spacing:.03em}.monitor-security span,.monitor-security small{color:var(--space-muted);font-size:11px;overflow-wrap:anywhere}.monitor-settings label{display:grid;gap:10px;font-size:12px;font-weight:700;color:var(--space-text)}.monitor-price-input{display:flex;align-items:center;border:1px solid var(--space-line);border-radius:11px;overflow:hidden;background:var(--space-field)}.monitor-price-input span{font-size:11px;padding-left:12px;color:var(--space-muted)}.monitor-price-input input{min-width:0;width:100%;border:0!important;padding:12px 9px!important;background:transparent!important;font-size:16px!important;color:var(--space-text)}.monitor-actions{display:flex;flex-wrap:wrap;gap:8px}.monitor-actions button,.monitor-section-heading button{white-space:nowrap}.monitor-help,.monitor-data-note{font-size:12px;line-height:1.8;color:var(--space-muted)}.monitor-notice{padding:12px 15px;border-radius:12px;background:var(--space-soft);border:1px solid var(--space-line);color:var(--space-text);font-size:13px;line-height:1.7;overflow-wrap:anywhere}.monitor-notice.warning{background:var(--space-amber-bg);color:var(--space-amber);border-color:var(--space-line)}.monitor-quote-grid{display:grid;grid-template-columns:1.3fr 1.1fr 1fr 1fr;gap:13px;margin-top:24px}.monitor-quote-grid article{background:var(--space-raised);border:1px solid var(--space-line);border-radius:16px;padding:19px;min-width:0}.monitor-quote-grid article>span{font-size:11px;color:var(--space-muted)}.monitor-quote-grid article>strong{display:block;font-size:20px;margin:13px 0;color:var(--space-text);font-variant-numeric:tabular-nums;overflow-wrap:anywhere}.monitor-quote-grid article>small{display:block;line-height:1.8;font-size:10px;color:var(--space-muted)}.monitor-quote-grid article.monitor-last{background:#28685a;border-color:#28685a}.monitor-last>span,.monitor-last>small{color:var(--space-text)!important}.monitor-last>strong{font-size:30px!important;color:var(--space-text)!important}.monitor-quote-grid article.monitor-last.uncertain{background:var(--space-soft);border-color:var(--space-line)}.monitor-last.uncertain>strong{color:var(--space-amber)!important}.monitor-last.uncertain>span,.monitor-last.uncertain>small{color:var(--space-muted)!important}.monitor-chart-section,.monitor-events{margin-top:30px;border-top:1px solid var(--space-line);padding-top:22px}.monitor-section-heading h4{font-size:16px;margin:0}.monitor-section-heading>span{font-size:11px;color:var(--space-muted)}.monitor-chart{margin-top:20px;padding:15px;border:1px solid var(--space-line);border-radius:15px;background:var(--space-panel)}.monitor-chart svg{display:block;width:100%;height:auto;max-height:275px}.quote-line{fill:none;stroke:#286e68;stroke-width:2.5;stroke-linejoin:round;stroke-linecap:round;vector-effect:non-scaling-stroke}.quote-dot{fill:#286e68}.threshold-line{stroke-width:1.4;stroke-dasharray:6 5;vector-effect:non-scaling-stroke}.threshold-line.buy{stroke:#537cca}.threshold-line.sell{stroke:#c77b55}.monitor-chart-times,.monitor-chart-legend{display:flex;justify-content:space-between;gap:12px;flex-wrap:wrap;font-size:10px;color:var(--space-muted);margin-top:8px}.monitor-chart-legend{justify-content:center;font-size:12px;margin:16px 0 4px}.monitor-chart-legend .buy{color:var(--space-link)}.monitor-chart-legend .sell{color:var(--space-amber)}.monitor-empty{padding:27px 16px;text-align:center;color:var(--space-muted);font-size:13px;line-height:1.8}.monitor-events ol{padding:0;margin:17px 0 0;list-style:none}.monitor-events li{display:flex;align-items:center;gap:17px;flex-wrap:wrap;padding:14px 0;border-bottom:1px solid var(--space-line);font-size:12px}.monitor-events li>strong{font-variant-numeric:tabular-nums}.monitor-events li>span:not(.event-side),.monitor-events time{color:var(--space-muted);font-size:11px}.monitor-events time{margin-left:auto}.event-side{border-radius:7px;padding:6px 9px;font-size:11px;font-weight:700}.event-side.buy{color:var(--space-link);background:var(--space-soft)}.event-side.sell{color:var(--space-amber);background:var(--space-red-bg)}.monitor-footer{margin-top:25px;display:flex;gap:7px 20px;flex-wrap:wrap;color:var(--space-muted);font-size:11px;line-height:1.8}.monitor-footer p{flex-basis:100%;margin:3px 0 0}@media(max-width:1100px){.monitor-settings{grid-template-columns:1fr 1fr}.monitor-security{grid-column:1/-1}.monitor-actions{grid-column:1/-1}.monitor-quote-grid{grid-template-columns:1fr 1fr}}@media(max-width:620px){.stock-monitor{padding:18px;border-radius:19px}.monitor-heading{align-items:flex-start;flex-direction:column;gap:10px}.monitor-heading h3{font-size:23px}.monitor-settings{padding:15px;gap:15px}.monitor-quote-grid{gap:9px}.monitor-quote-grid article{padding:14px}.monitor-quote-grid article>strong{font-size:16px}.monitor-quote-grid article.monitor-last{grid-column:1/-1}.monitor-quote-grid article:nth-child(2){grid-column:1/-1}.monitor-section-heading{align-items:flex-start;flex-direction:column;gap:8px}.monitor-events li{gap:10px}.monitor-events time{margin-left:0;flex-basis:100%}.monitor-chart{padding:9px}.monitor-actions button{padding:10px 12px}}@media(prefers-reduced-motion:reduce){*{transition:none!important}}
</style>
