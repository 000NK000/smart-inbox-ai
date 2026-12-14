<template>
  <aside v-if="notices.length && !paused" class="stock-monitor-notices" aria-live="polite" aria-atomic="false" :aria-label="copy.region">
    <article v-for="event in notices" :key="event.id" class="stock-monitor-notice" :class="event.side === 'SELL_WATCH' ? 'sell' : 'buy'">
      <div class="notice-heading"><strong>MSFT · {{ event.side === 'SELL_WATCH' ? copy.sell : copy.buy }}</strong><button type="button" :aria-label="copy.dismiss" @click="dismiss(event.id)">×</button></div>
      <p>{{ copy.recent }} {{ formatTime(event.detectedAt) }}</p>
      <div class="notice-price"><b>{{ price(event.price) }}</b><span>{{ copy.threshold }} {{ event.side === 'SELL_WATCH' ? '≥' : '≤' }} {{ price(event.threshold) }}</span></div>
      <p class="notice-note">{{ copy.manual }}</p>
    </article>
  </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from '../i18n/index.js'
import { MOBILE_AUTH_REQUIRED } from '../utils/mobileAccess.js'

const props = defineProps({ paused: { type: Boolean, default: false } })
const { locale } = useI18n()
const notices = ref([])
const copy = computed(() => locale.value === 'en-US'
  ? { region: 'Recent MSFT price alerts', buy: 'Buy watch level reached', sell: 'Sell watch level reached', recent: 'Recently triggered at', threshold: 'Your alert level', manual: 'This is a past price alert. Check the current quote and decide manually; no order was placed.', dismiss: 'Dismiss price alert' }
  : { region: 'MSFT 最近价格提醒', buy: '触及买入观察价', sell: '触及卖出观察价', recent: '最近触发于', threshold: '你的提醒价', manual: '这是已发生的价格提醒，请核对当前报价后自行决定；未提交任何订单。', dismiss: '关闭价格提醒' })

const seen = new Set()
let token = '', timer, requestTimeout, requestController, disposed = false, running = false, enabled = false, authBlocked = false, generation = 0
const expiredMessage = '股票页面连接已过期，请重新打开此页面'
const recent = value => {
  const time = typeof value === 'string' ? Date.parse(value) : NaN
  const age = Date.now() - time
  return Number.isFinite(time) && age >= -5000 && age <= 120000
}
function formatTime(value) { return new Date(value).toLocaleTimeString(locale.value, { hour: '2-digit', minute: '2-digit', second: '2-digit' }) }
function price(value) { return `USD ${Number(value).toLocaleString(locale.value, { minimumFractionDigits: 2, maximumFractionDigits: 4 })}` }
function dismiss(id) { notices.value = notices.value.filter(event => event.id !== id) }
function receive(data) {
  enabled = data?.enabled === true
  if (!enabled) { notices.value = []; return }
  const fresh = (Array.isArray(data.events) ? data.events : []).filter(event => event && event.symbol === 'MSFT' && event.currency === 'USD' && typeof event.id === 'string' && event.id.length > 0 && event.id.length <= 200 && ['BUY_WATCH', 'SELL_WATCH'].includes(event.side) && recent(event.detectedAt) && recent(event.quoteTime) && Number.isFinite(event.price) && event.price > 0 && Number.isFinite(event.threshold) && event.threshold > 0)
  for (const event of fresh.sort((a, b) => Date.parse(a.detectedAt) - Date.parse(b.detectedAt))) {
    if (seen.has(event.id)) continue
    seen.add(event.id)
    notices.value = [...notices.value, event].slice(-3)
  }
}
async function request(url, signal, headers = {}) {
  const response = await fetch(url, { method: 'GET', credentials: 'same-origin', cache: 'no-store', signal, headers })
  let data
  try { data = await response.json() } catch { data = {} }
  if (!response.ok) throw Object.assign(new Error(data.message || 'Price monitor unavailable'), { status: response.status })
  return data
}
async function renew(signal) {
  const session = await request('/api/stocks/session', signal)
  if (!session?.token || typeof session.token !== 'string') throw new Error('Missing stock session')
  if (!signal.aborted) token = session.token
}
function schedule(delay) {
  clearTimeout(timer)
  if (!disposed && !props.paused && !authBlocked) timer = setTimeout(poll, delay)
}
async function poll() {
  if (running || disposed || props.paused || authBlocked) return
  running = true
  const current = generation
  const controller = new AbortController()
  requestController = controller
  const timeout = setTimeout(() => controller.abort(), 15000)
  requestTimeout = timeout
  let failed = false
  try {
    if (!token) await renew(controller.signal)
    let data
    try { data = await request('/api/stocks/monitor', controller.signal, { 'X-Stock-Session': token }) }
    catch (error) {
      if (error.status !== 403 || error.message !== expiredMessage) throw error
      token = ''
      await renew(controller.signal)
      data = await request('/api/stocks/monitor', controller.signal, { 'X-Stock-Session': token })
    }
    if (!disposed && !props.paused && current === generation && !controller.signal.aborted) receive(data)
  } catch (error) {
    failed = true
    if (error.status === 401 && !disposed && current === generation) {
      token = ''; authBlocked = true; notices.value = []
      window.dispatchEvent(new Event(MOBILE_AUTH_REQUIRED))
    }
  } finally {
    clearTimeout(timeout)
    if (current === generation) {
      running = false; requestController = undefined; requestTimeout = undefined
      schedule(failed ? 60000 : document.hidden || !enabled ? 30000 : 5000)
    }
  }
}
function stop() {
  ++generation; clearTimeout(timer); clearTimeout(requestTimeout); requestTimeout = undefined; requestController?.abort(); requestController = undefined
  running = false; token = ''; notices.value = []
}
function foreground() { if (!document.hidden) { clearTimeout(timer); poll() } else if (!running) schedule(30000) }
watch(() => props.paused, paused => {
  if (paused) stop()
  else { authBlocked = false; poll() }
})
onMounted(() => { poll(); document.addEventListener('visibilitychange', foreground); window.addEventListener('online', foreground) })
onBeforeUnmount(() => { disposed = true; stop(); document.removeEventListener('visibilitychange', foreground); window.removeEventListener('online', foreground) })
</script>

<style scoped>
.stock-monitor-notices{position:fixed;right:24px;bottom:calc(26px + env(safe-area-inset-bottom));z-index:2200;display:grid;gap:10px;width:min(390px,calc(100vw - 32px));pointer-events:none}
.stock-monitor-notice{padding:16px 18px;border:1px solid var(--space-line);border-left:5px solid #237d68;border-radius:18px;background:var(--space-green-bg);color:var(--space-text);box-shadow:0 12px 38px #01071640;pointer-events:auto}
.stock-monitor-notice.sell{border-color:var(--space-line);border-left-color:#a97422;background:var(--space-amber-bg);color:var(--space-amber)}
.notice-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;font-size:15px}.notice-heading button{border:0;border-radius:8px;background:transparent;color:inherit;min-width:36px;min-height:36px;font-size:24px;cursor:pointer}.notice-heading button:focus-visible{outline:2px solid currentColor;outline-offset:2px}
.stock-monitor-notice p{margin:4px 0 8px;font-size:12px;line-height:1.6}.notice-price{display:flex;flex-wrap:wrap;align-items:baseline;gap:12px}.notice-price b{font-size:23px}.notice-price span{font-size:12px}.stock-monitor-notice .notice-note{margin:8px 0 0;opacity:.85}
@media(max-width:620px){.stock-monitor-notices{right:16px;bottom:calc(18px + env(safe-area-inset-bottom))}.stock-monitor-notice{padding:12px 14px}}
</style>
