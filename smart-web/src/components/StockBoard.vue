<template>
  <section class="board">
    <header>
      <div><h2>{{ t('行情与盈亏') }}</h2>
        <p>Yahoo Finance · USD · {{ t('常规交易时段，报价可能延迟') }}</p>
      </div>
      <div class="refresh"><small>{{ t('页面可见时每分钟更新') }}</small>
        <button type="button" :disabled="loading" @click="refresh">{{ loading ? t('更新中…') : t('刷新行情') }}</button>
      </div>
    </header>
    <div class="totals">
      <div><span>{{ t('手填持仓市值') }}</span><strong>{{ money(total('value')) }}</strong></div>
      <div><span>{{ t('持仓总成本') }}</span><strong>{{ money(total('basis')) }}</strong></div>
      <div v-for="key in ['daily','unrealized']" :key="key">
        <span>{{ t(key === 'daily' ? '当日盈亏' : '未实现盈亏') }}</span>
        <strong :class="tone(total(key))">{{ money(total(key), true) }}</strong>
      </div>
    </div>
    <div class="toolbar">
      <div class="filters">
        <button type="button" v-for="filter in [false,true]" :key="String(filter)" :aria-pressed="onlyHeld === filter" @click="onlyHeld = filter">
          {{ t(filter ? '仅持仓' : '全部股票') }} <b>{{ filter ? held.length : rows.length }}</b>
        </button>
      </div>
      <small>{{ t('填写股数和每股成本后逐行保存，股数填 0 可清空。仅在本机保存，与 IBKR 分开。') }}</small>
    </div>
    <p v-if="error" class="alert" role="alert">{{ t('更新失败，请重试。已有行情仅供参考。') }}</p>
    <p v-if="rows.some(r => !r.quote?.previous || r.quote.cached) || mixedDays" class="alert">
      {{ t('部分报价缺失、来自缓存或交易日不同。请核对时间，不完整的合计显示为横线。') }}
    </p>
    <div class="sheet">
      <table>
        <thead><tr>
          <th>{{ t('股票') }}</th><th>{{ t('分时走势') }}</th><th>{{ t('股价') }} · ET</th>
          <th>{{ t('当日涨跌') }}</th><th>{{ t('股数') }}</th><th>{{ t('平均成本') }}</th>
          <th>{{ t('市值') }}</th><th>{{ t('当日盈亏') }}</th><th>{{ t('未实现盈亏') }}</th><th>{{ t('仓位') }}</th>
        </tr></thead>
        <tbody v-for="r in visible" :key="r.symbol">
          <tr :class="{ edited: drafts[r.symbol] }">
            <th scope="row"><a :href="'https://finance.yahoo.com/quote/' + r.symbol + '/'" target="_blank" rel="noopener noreferrer" :title="r.symbol + ' · Yahoo Finance ↗'">
              <i :style="{ background: colors[r.symbol] }">{{ r.name.slice(0,1) }}</i>
              <span>{{ r.symbol }} <small>{{ r.name }}</small></span>
            </a></th>
            <td class="trend">
              <svg v-if="r.path" viewBox="0 0 108 36" :class="tone(r.change)" aria-hidden="true">
                <path d="M2 18H106" stroke="var(--space-line)" stroke-dasharray="2 4"/>
                <polyline :points="r.path" stroke="currentColor" fill="none" stroke-width="2" stroke-linejoin="round"/>
              </svg><span v-else>—</span>
            </td>
            <td class="quote">{{ priceLabel(r.price) }}<small>{{ r.quote ? stamp(r.quote.asOf) : t('暂无行情') }}</small>
              <small v-if="r.quote?.cached || (error && r.quote)" class="warning">{{ t('缓存行情') }}</small>
            </td>
            <td :class="['change',tone(r.change)]">{{ percent(r.change,r.previous) }}<small>{{ format(r.change,scale,'$',true) }}</small></td>
            <td v-for="key in ['shares','cost']" :key="key" class="field">
              <label><span>{{ t(key === 'shares' ? '股数' : '平均成本') }}</span>
                <input inputmode="decimal" autocomplete="off" maxlength="18" :disabled="saving[r.symbol]"
                  :aria-label="r.symbol + ' ' + t(key === 'shares' ? '股数' : '平均成本')" placeholder="—"
                  :value="(drafts[r.symbol] || r.position)[key]" @input="edit(r,key,$event.target.value)"
                  @keydown.enter.stop.prevent="save(r)" @keydown.esc.stop.prevent="cancel(r)" />
              </label>
            </td>
            <td class="metric"><span>{{ t('市值') }}</span>{{ money(r.value) }}</td>
            <td class="metric"><span>{{ t('当日盈亏') }}</span><b :class="tone(r.daily)">{{ money(r.daily,true) }}</b></td>
            <td class="metric"><span>{{ t('未实现盈亏') }}</span><b :class="tone(r.unrealized)">{{ money(r.unrealized,true) }}</b><small v-if="r.basis" :class="tone(r.unrealized)">{{ percent(r.unrealized,r.basis) }}</small></td>
            <td class="actions">
              <button type="button" class="save" :disabled="!drafts[r.symbol] || saving[r.symbol]" @click="save(r)">
                {{ t(saving[r.symbol] ? '保存中…' : drafts[r.symbol] ? '保存' : r.basis ? '已保存' : '保存') }}
              </button>
              <button v-if="drafts[r.symbol]" type="button" :disabled="saving[r.symbol]" @click="cancel(r)">{{ t('取消') }}</button>
            </td>
          </tr>
          <tr v-if="messages[r.symbol]" class="message"><td colspan="10" role="alert">{{ t(messages[r.symbol]) }}</td></tr>
        </tbody>
      </table>
      <p v-if="!visible.length" class="empty-board">{{ t(loading ? '正在读取行情…' : onlyHeld ? '暂无手填仓位，请在全部股票中填写。' : '暂无行情') }}</p>
    </div>
    <footer>
      <p>{{ t('当日盈亏按已保存股数 ×（最新常规价 − 前收）估算，休市时显示最近交易日。未实现盈亏 = 股数 ×（最新常规价 − 平均成本）。') }}</p>
      <p>{{ t('仅计算持仓，未计入日内交易、股息或费用。点击股票代码可核对 Yahoo 报价，时间为美东时间。') }}</p>
    </footer>
  </section>
</template>

<script setup>
import { computed, onMounted, onBeforeUnmount, ref, reactive } from 'vue'
import { useI18n } from '../i18n/index.js'
const props = defineProps({ request: { type: Function, required: true } })
const { t } = useI18n()
const colors = { AMZN:'#ee931a', MSFT:'#3475dd', AAPL:'#202934' }
const rows = ref([]), loading = ref(false), error = ref(false), onlyHeld = ref(false)
const drafts = reactive({}), saving = reactive({}), messages = reactive({})
const eastern = new Intl.DateTimeFormat('en-US', { timeZone:'America/New_York', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit', hourCycle:'h23' })
const stamp = time => eastern.format(new Date(time))
// Keep 8 decimal places for shares and prices and 16 for products. Round once, at display.
const scale = 100000000n
const product = scale * scale
const whole = new Intl.NumberFormat('en-US')
function fixed(raw) {
  if (raw == null || raw === '') return null
  const [units, fraction = ''] = String(raw).split('.')
  return BigInt(units) * scale + BigInt(fraction.padEnd(8,'0').slice(0,8))
}
const tone = n => n > 0 ? 'gain' : n < 0 ? 'loss' : ''
function format(n, divisor, prefix, signed) {
  if (n == null) return '—'
  const magnitude = n < 0n ? -n : n
  const cents = (magnitude * 100n + divisor / 2n) / divisor
  const sign = !signed || cents === 0n ? '' : n < 0n ? '−' : '+'
  return sign + prefix + whole.format(cents / 100n) + '.' + String(cents % 100n).padStart(2,'0')
}
const money = (n,signed=false) => format(n, product, '$', signed)
const percent = (n,base) => n == null || !base ? '—' : format(n * 100n, base, '', true) + '%'
function priceLabel(price) {
  if (price == null) return '—'
  const fraction = String(price % scale).padStart(8,'0').replace(/0+$/,'').padEnd(2,'0')
  return '$' + whole.format(price / scale) + '.' + fraction
}
function spark(values) {
  if (!values || values.length < 2) return ''
  const min = Math.min(...values), span = Math.max(...values) - min
  return values.map((v,i) => (2+104*i/(values.length-1)).toFixed(1) + ',' + (span ? 32-28*(v-min)/span : 18).toFixed(1)).join(' ')
}
const calculated = computed(() => rows.value.map(r => {
  const price = fixed(r.quote?.price), previous = fixed(r.quote?.previous)
  const qty = fixed(r.position.shares), cost = fixed(r.position.cost)
  const change = price && previous ? price - previous : null
  return { ...r, price, previous, change, path:spark(r.quote?.trend),
    value: qty && price ? qty * price : null, basis: qty ? qty * cost : null,
    daily: qty && change != null ? qty * change : null,
    unrealized: qty && price ? qty * (price - cost) : null }
}))
const held = computed(() => calculated.value.filter(r => r.basis))
const visible = computed(() => onlyHeld.value ? held.value : calculated.value)
const mixedDays = computed(() => new Set(held.value.filter(r=>r.quote).map(r=>stamp(r.quote.asOf).slice(0,5))).size > 1)
function total(key) {
  if (!held.value.length || (key === 'daily' && mixedDays.value) || held.value.some(r => r[key] == null)) return null
  return held.value.reduce((sum,r) => sum + r[key],0n)
}

let timer, disposed = false
async function refresh() {
  if (loading.value || document.hidden === true || disposed) return
  clearTimeout(timer)
  loading.value = true
  try {
    const data = await props.request()
    if (!Array.isArray(data) || !data.length) throw Error()
    // A concurrent save may have completed while the quotes were in flight.
    for (const row of data) {
      const local = rows.value.find(r => r.symbol === row.symbol)?.position
      if (local && local.version > row.position.version) row.position = local
    }
    rows.value = data
    error.value = false
  } catch { error.value = true }
  finally {
    loading.value = false
    if (!disposed) timer = setTimeout(refresh,60000)
  }
}
function edit(r,key,value) {
  const id = r.symbol
  drafts[id] ||= { ...r.position }
  drafts[id][key] = value.trim()
  messages[id] = ''
}
function cancel(r) {
  delete drafts[r.symbol]
  delete messages[r.symbol]
}
async function save(r) {
  const id = r.symbol, draft = drafts[id]
  if (!draft || saving[id]) return
  const valid = value => /^[0-9]{1,9}(\.[0-9]{1,8})?$/.test(value)
  if (!valid(draft.shares) || (+draft.shares && (!valid(draft.cost) || !+draft.cost))) {
    messages[id] = '请填写正数股数和平均成本，最多 8 位小数。清空仓位请填 0 股。'
    return
  }
  saving[id] = true
  try {
    const saved = await props.request({ symbol:id, ...draft })
    rows.value.find(row => row.symbol === id).position = saved
    cancel(r)
  } catch (e) {
    if (e.response?.status === 409) {
      messages[id] = '仓位已在别处更改。请取消编辑，核对最新仓位后再修改。'
      await refresh()
    } else messages[id] = '保存失败，输入已保留，请重试。'
  } finally { saving[id] = false }
}
onMounted(() => {
  refresh()
  document.addEventListener('visibilitychange',refresh)
  window.addEventListener('online',refresh)
  window.addEventListener('smart-inbox:mobile-resume',refresh)
})
onBeforeUnmount(() => {
  disposed = true
  clearTimeout(timer)
  document.removeEventListener('visibilitychange',refresh)
  window.removeEventListener('online',refresh)
  window.removeEventListener('smart-inbox:mobile-resume',refresh)
})
</script>

<style scoped>
.board{color:var(--space-text);font-variant-numeric:tabular-nums}
header,.toolbar,.refresh,.filters,a{display:flex;align-items:center;gap:12px}
header,.toolbar{justify-content:space-between;flex-wrap:wrap}
h2{font-size:clamp(26px,3vw,36px);line-height:1.2;letter-spacing:-.04em;margin:0 0 6px}
p,small,footer,.totals span,.metric span,.field span{font-size:13px;color:var(--space-muted);line-height:1.55;margin:0}
.totals{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px;margin:24px 0}
.totals div,.sheet{background:var(--space-panel);border-radius:20px;border:1px solid var(--space-line);box-shadow:0 6px 22px #01071640}
.totals div{padding:20px 22px;overflow-wrap:anywhere}
.totals span{font-weight:600}
.totals strong{display:block;font-size:clamp(21px,2vw,30px);letter-spacing:-.035em;margin-top:6px}
.totals div:first-child{background:linear-gradient(125deg,#194f4d,#2f776b);color:var(--space-text)}
.totals div:first-child span{color:var(--space-text)}
.toolbar{margin-bottom:14px}
.filters{gap:3px;background:var(--space-soft);border-radius:13px;padding:4px}
.board button{font:inherit;font-weight:650;color:var(--space-text);background:#216d62;border:0;border-radius:11px;cursor:pointer;transition:background .15s}
.board button:hover:not(:disabled){background:#175449}
.board button:disabled{cursor:default}
.board button:focus-visible{outline:3px solid var(--space-link);outline-offset:2px}
.board .filters button,.board .actions button,.board .refresh button{font-size:13px;padding:10px 14px;white-space:nowrap}
.board .filters button:hover:not(:disabled),.board .actions button:not(.save):hover{background:var(--space-hover);color:var(--space-green)}
.board .filters button,.board .actions button:not(.save){color:var(--space-text);background:transparent;border:0;border-radius:10px}
.board .filters button[aria-pressed=true]{background:var(--space-selected);color:var(--space-green);box-shadow:0 2px 6px #01071640}
.filters b{margin-left:4px}
.alert,.message td,.warning{color:var(--space-amber)}
.alert{padding:10px 16px;background:var(--space-amber-bg);border-radius:12px;margin-bottom:12px}
.sheet{overflow:auto}
table{width:100%;border-collapse:collapse;white-space:nowrap;text-align:right;font-size:14px}
td,th{padding:13px 11px;border-bottom:1px solid var(--space-line);vertical-align:middle}
thead th{background:var(--space-raised);color:var(--space-muted);font-size:13px;font-weight:600}
th:first-child{text-align:left;padding-left:22px}
tr>:last-child{padding-right:22px}
tbody:last-child tr:last-child>*{border:0}
tbody:hover,.edited{background:var(--space-hover)}
a{color:inherit;text-decoration:none;line-height:1.35}
a:hover{color:var(--space-green);text-decoration:underline}
a i{width:32px;height:32px;display:grid;place-items:center;border-radius:10px;font:700 17px system-ui;color:var(--space-text)}
table small{display:block;font-weight:400;font-size:12px;margin-top:2px}
.trend,thead th:nth-child(2){text-align:center}
svg{width:100px;display:block;margin:auto}
.quote,.change{font-weight:650}
.change small{color:inherit}
.gain{color:var(--space-green)}.loss{color:var(--space-red)}
.field span,.metric span{display:none}
.board input{box-sizing:border-box;border:1px solid var(--space-line);border-radius:9px;font:inherit;font-size:14px;background:var(--space-field);color:inherit;width:105px;padding:9px 8px;text-align:right}
.board input:focus{outline:2px solid var(--space-green);outline-offset:1px;background:var(--space-field)}
.board .actions button{font-size:12px;border-radius:8px;padding:8px 10px}
.board .actions .save:disabled{opacity:1;background:var(--space-soft);color:var(--space-muted);border-color:transparent;cursor:default}
.message td{white-space:normal}
footer{margin:16px 3px}
.empty-board{text-align:center;padding:36px}
@media(min-width:901px) and (max-width:1300px){
  td,th{padding:12px 7px}svg{width:74px}.board input{width:90px}th:first-child{padding-left:14px}
  th[scope=row]{position:sticky;left:0;background:var(--space-panel)}
}
@media(max-width:900px){
  .totals{grid-template-columns:repeat(2,minmax(0,1fr));gap:9px;margin:16px 0}
  .totals div{padding:13px;border-radius:15px}
  .totals strong{font-size:clamp(17px,4.6vw,23px)}
  .refresh{width:100%;justify-content:space-between}
  .sheet{background:none;border:0;border-radius:0;box-shadow:none;overflow:visible}
  table,tbody{display:block}
  thead{display:none}
  tbody{border-radius:17px;background:var(--space-panel);border:1px solid var(--space-line);margin-bottom:12px;padding:14px}
  tr{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));align-items:center;gap:12px 8px}
  tr>*,tr>:last-child,th:first-child{padding:0;grid-column:span 2;border:none;white-space:normal;overflow-wrap:anywhere;text-align:left}
  th:first-child,.trend{grid-column:span 3}
  svg{margin-right:0;max-width:100%}
  .quote,.change{grid-column:span 3;border-top:1px solid var(--space-line);padding-top:9px;font-size:16px}
  .change{text-align:right}
  .metric span,.field span{display:block;font-size:12px;margin-bottom:4px}
  .field{grid-column:span 3}
  .board input{width:100%;font-size:16px;text-align:left}
  .metric{align-self:start;font-size:13px}
  .actions,.message td{grid-column:1/-1}
  .actions{display:flex;gap:5px}
  .board .actions button{flex:1;padding:10px;font-size:14px}
  .message td{margin-top:8px}
}
</style>
