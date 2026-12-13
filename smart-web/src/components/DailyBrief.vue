<template>
  <section class="brief">
    <header class="mast">
      <div>
        <div class="date">{{ today }}</div>
        <h1>{{ t('今日简报') }}</h1>
        <p class="schedule">{{ t('每天上午 9 点更新，错过后在启动时补更。') }}</p>
      </div>
      <button type="button" class="refresh" :disabled="saving || pending || (building && !offline)" @click="update">
        <svg width="17" height="17" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" viewBox="0 0 24 24" aria-hidden="true"><path d="M20 11a8 8 0 0 0-14-5L3 9m0-6v6h6m-5 4a8 8 0 0 0 14 5l3-3m0 6v-6h-6"/></svg>
        {{ building && !offline ? t('后台整理中') : t('更新简报') }}
      </button>
    </header>
    <p v-if="choiceError" class="notice warn" role="alert">{{ t(choiceError) }}</p>
    <div role="status" aria-live="polite">
      <p v-if="offline" class="notice warn">{{ t('暂时无法读取简报，正在重新连接电脑端。') }}</p>
      <p v-else-if="status?.state === 'FAILED'" class="notice warn">{{ t('本轮简报未生成完整，电脑端将自动重试。') }}</p>
      <div v-else-if="building" class="notice">
        {{ status?.state === 'REVIEWING' ? t('重点内容已就绪，正在核对其余邮件。') : t('本机 AI 正在后台整理，离开页面也会继续。') }}
        <span v-if="status?.total">{{ status.completed }} / {{ status.total }}</span>
        <progress v-if="status?.total" :value="status.completed" :max="status.total" :aria-label="t('分析进度')" />
      </div>
      <p v-else-if="!report" class="notice">{{ t('正在读取今日简报…') }}</p>
    </div>
    <article v-if="report" class="paper">
      <div class="byline">
        <b>✦ {{ t('本机 AI 简报') }}</b>
        <span>{{ t('{time} 生成', { time: generated }) }}</span>
        <span>{{ t('已扫描近 5 天邮件及到期提醒，共 {count} 封', { count: report.scanned }) }}</span>
        <span v-if="offline || ['BUILDING', 'FAILED'].includes(status.state)">{{ t('以下为上次生成的内容') }}</span>
      </div>
      <p v-if="older" class="previous">{{ t('这是上一期简报，天气和相对日期以生成日为准。') }}</p>
      <nav v-if="shortcuts.length" :aria-label="t('跳到简报内容')">
        <button v-for="item in shortcuts" :key="item.id" type="button" @click="jump(item.id)">
          {{ t(item.label) }} <span>{{ item.count }}</span>
        </button>
      </nav>
      <p v-if="!report.weatherAvailable" class="missing">{{ t('天气数据暂不可用，本次未列入。') }}</p>
      <template v-for="section in sections" :key="section.key">
        <button v-if="section.key === 'extra'" type="button" class="more" :aria-expanded="showMore" @click="showMore = !showMore">
          {{ showMore ? t('收起其他邮件') : t('其他邮件摘要 · {count} 条', { count: section.rows.length }) }}
          <span aria-hidden="true">{{ showMore ? '−' : '+' }}</span>
        </button>
        <ol v-if="section.key !== 'extra' || showMore">
        <li v-for="(row, index) in section.rows" :key="row.id" :id="'brief-' + row.id" tabindex="-1" :class="row.group">
          <span class="number" aria-hidden="true">{{ String(section.start + index).padStart(2, '0') }}</span>
          <div class="entry">
            <div class="context">
              <b>{{ t(row.label) }}</b>
              <span v-if="row.priority === 'HIGH'">{{ t('高优先级') }}</span>
              <time v-if="row.dueAt != null">{{ dateTime(row.dueAt) }}</time>
              <time v-else-if="row.receivedAt">{{ t('{time} 收到', { time: dateTime(row.receivedAt) }) }}</time>
              <div class="actions">
                <span v-if="row.keptOn" class="kept">✓ {{ t('已保留') }} · {{ row.keptOn }}</span>
                <button v-else type="button" class="keep" :disabled="saving || !report.issue" :title="t('跨期保留，直到手动删除')"
                  @click="change(row, 'KEEP')">
                  <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v17l-6-4-6 4z"/></svg>
                  {{ t('保留') }}
                </button>
                <button type="button" class="remove" :disabled="saving || !report.issue" :title="row.mailId != null && row.taskId == null ? t('这封邮件将不再出现在简报中，原邮件不变') : t('仅从本期简报移除，不影响原邮件或任务')"
                  @click="change(row, 'DELETE')">
                  <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 6h18M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7m4-7v7"/></svg>
                  {{ t('删除') }}
                </button>
              </div>
            </div>
            <p class="summary">{{ row.text }}</p>
            <div class="links">
              <button v-if="row.taskId != null" type="button" class="task-link" :aria-expanded="expanded === row.id"
                @click="expanded = expanded === row.id ? null : row.id">
                {{ expanded === row.id ? t('收起任务') : t('查看任务') }} {{ expanded === row.id ? '↑' : '↓' }}
              </button>
              <button v-if="row.mailId != null" type="button" class="mail-link"
                @click="emit('open-mail', { id: row.mailId, subject: row.taskId ? '' : row.title })">{{ t('查看原邮件') }} ↗</button>
              <button v-if="row.group === 'WEATHER'" type="button" @click="emit('navigate', 'weather')">{{ t('逐小时天气') }} ↗</button>
              <span v-if="!row.taskId && row.mailId != null" class="subject">{{ row.title }}</span>
            </div>
            <div v-if="expanded === row.id" class="details">
              <p v-if="taskError">{{ t('任务读取失败，请刷新重试') }}</p>
              <template v-else-if="row.task">
                <strong>{{ row.task.text }}</strong>
                <p>{{ row.task.dueAt == null ? t('未设期限') : dateTime(row.task.dueAt) }} · {{ t(row.task.status === 'COMPLETED' ? '已完成' : '未完成') }}</p>
                <p v-if="row.task.notes" class="notes">{{ row.task.notes }}</p>
              </template>
              <p v-else>{{ loading ? t('正在读取任务…') : t('此任务已移除，请更新简报。') }}</p>
            </div>
          </div>
        </li>
        </ol>
      </template>
      <p v-if="!rows.length && !building" class="missing">{{ t('今天暂无需要列出的事项。') }}</p>
      <footer>{{ t('保留的条目会跨期显示。移除的邮件不再出现在简报中，任务和天气仅从本期移除。原邮件和任务不受影响。') }}</footer>
    </article>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import axios from 'axios'
import { useTaskStore } from '../stores/taskStore'
import { useI18n } from '../i18n/index.js'
import { currentReport, reportRows, splitReport } from '../utils/dailyBrief.js'

const props = defineProps({ now: { type: Date, required: true } })
const emit = defineEmits(['open-mail', 'navigate'])
const { t, locale } = useI18n()
const { tasks, loading, error: taskError, refresh } = useTaskStore()
const status = ref(null), offline = ref(false), pending = ref(false), expanded = ref(null)
const report = computed(() => currentReport(status.value?.report))
const saving = ref(false), choiceError = ref(''), deleting = ref(null)
const rows = computed(() => reportRows(report.value, tasks.value).filter(row => row.id !== deleting.value))
const showMore = ref(false)
const sections = computed(() => {
  const { main, appendix } = splitReport(rows.value)
  const list = [{ key: 'main', rows: main, start: 1 }]
  if (appendix.length) list.push({ key: 'extra', rows: appendix, start: main.length + 1 })
  return list
})
const shortcuts = computed(() => {
  const main = sections.value[0].rows
  if (main.length < 7) return []
  const groups = new Map()
  for (const row of main) {
    const label = row.archived ? '历史简报' : row.taskId != null ? row.label : row.group === 'WEATHER' ? '今日天气' : '重点邮件'
    if (!groups.has(label)) groups.set(label, { id: row.id, label, count: 0 })
    groups.get(label).count++
  }
  return [...groups.values()]
})
function jump(id) {
  const item = document.getElementById('brief-' + id)
  item?.focus({ preventScroll: true })
  item?.scrollIntoView({ block: 'start' })
}
const building = computed(() => ['BUILDING', 'REVIEWING'].includes(status.value?.state))
const today = computed(() => props.now.toLocaleDateString(locale.value, {
  weekday: 'long', month: 'long', day: 'numeric', timeZone: report.value?.zone
}))
const older = computed(() => report.value && report.value.date !== new Intl.DateTimeFormat('sv-SE',
  { timeZone: report.value.zone }).format(props.now))
const generated = computed(() => new Date(report.value.generatedAt).toLocaleString(locale.value, {
  timeZone: report.value.zone, month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23'
}))
const dateTime = value => new Date(value).toLocaleString(locale.value, {
  month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23'
})

const endpoint = '/api/mails/daily-brief/analysis'
let timer, request, disposed = false
async function change(row, action) {
  if (saving.value || !report.value?.issue) return
  saving.value = true
  choiceError.value = ''
  clearTimeout(timer)
  request?.abort()
  pending.value = false
  if (action === 'DELETE') deleting.value = row.id
  try {
    // User writes must finish even if the reader leaves the page.
    const { data } = await axios.post(endpoint, { action, itemId: row.id, issue: report.value.issue }, { timeout: 10000 })
    if (!data?.report?.issue) throw new Error('No confirmation')
    status.value = data
    offline.value = false
    if (action === 'DELETE' && expanded.value === row.id) expanded.value = null
  } catch (error) {
    choiceError.value = error.response?.status === 409 ? '简报已换期或条目已变化，请重新选择。' : '未能确认保存，正在重新读取简报。'
  } finally {
    deleting.value = null
    saving.value = false
    if (!disposed) {
      if (choiceError.value) read()
      else timer = setTimeout(visibleRead, building.value ? 4000 : 30000)
    }
  }
}
async function read(force = false) {
  if (saving.value || disposed) return
  clearTimeout(timer)
  request?.abort()
  const controller = request = new AbortController()
  pending.value = true
  try {
    const { data } = await axios.post(endpoint, force ? { refresh: true } : {},
      { timeout: 10000, signal: controller.signal })
    if (controller.signal.aborted) return
    if (!['READY', 'REVIEWING', 'BUILDING', 'FAILED'].includes(data?.state)) throw new Error('Missing report status')
    status.value = data
    offline.value = false
  } catch {
    if (!controller.signal.aborted) offline.value = true
  } finally {
    if (!controller.signal.aborted) {
      pending.value = false
      timer = setTimeout(visibleRead, offline.value ? 15000 : building.value ? 4000 : 30000)
    }
  }
}
function visibleRead() { if (!document.hidden) read() }
function update() { refresh({ force: true }); read(true) }
onMounted(() => { read(); document.addEventListener('visibilitychange', visibleRead) })
onBeforeUnmount(() => {
  disposed = true
  request?.abort()
  clearTimeout(timer)
  document.removeEventListener('visibilitychange', visibleRead)
})
</script>

<style scoped>
.brief { width: min(100%, 940px); margin: 0 auto; color: var(--space-text); padding: 12px 0 64px; }
.mast, .byline, .links, .context, .refresh { display: flex; align-items: center; }
.mast { justify-content: space-between; gap: 12px; margin: 0 0 22px; }
.date, .number, .byline b { color: var(--space-link); font-weight: 750; }
.date { font-size: 15px; }
h1 { font-size: clamp(30px, 4vw, 42px); line-height: 1.2; margin: 7px 0 0; letter-spacing: -.04em; }
button { color: var(--space-link); background: none; font: inherit; font-weight: 700; border: 0; cursor: pointer; padding: 0; }
button:hover { text-decoration: underline; }
button:focus-visible { outline: 3px solid var(--space-link); outline-offset: 3px; }
.refresh { border-radius: 15px; background: var(--space-control); padding: 13px 16px; font-size: 14px; gap: 8px; }
.refresh:disabled { cursor: default; color: var(--space-muted); }
.notice, .paper { background: var(--space-panel); border-radius: 24px; box-shadow: 0 14px 45px #01071640; }
.notice { padding: 18px 24px; margin: 0 0 16px; color: var(--space-link); line-height: 1.7; }
.notice span { font-variant-numeric: tabular-nums; white-space: nowrap; }
progress { width: 100%; height: 6px; display: block; accent-color: #3473cf; margin-top: 10px; }
.warn, .missing { color: var(--space-amber); }
.paper { padding: 0 clamp(18px, 4vw, 42px); overflow-wrap: anywhere; }
.byline, footer { padding: 20px 0; line-height: 1.6; color: var(--space-muted); font-size: 13px; }
.byline { flex-wrap: wrap; gap: 5px 15px; }
.byline b { font-size: 15px; }
ol { padding: 0; margin: 0; list-style: none; }
nav { display: flex; gap: 8px; flex-wrap: wrap; padding-bottom: 18px; }
nav button { background: var(--space-control); border-radius: 10px; padding: 9px 12px; font-size: 14px; }
nav span { font-variant-numeric: tabular-nums; margin-left: 4px; }
li:focus-visible { outline: 2px solid var(--space-link); border-radius: 8px; }
li { scroll-margin-top: 96px; display: grid; grid-template-columns: 50px minmax(0,1fr); padding: 23px 0 17px; border-top: 1px solid var(--space-line); }
.number { font-size: 20px; font-variant-numeric: tabular-nums; line-height: 1.4; }
.context { flex-wrap: wrap; gap: 5px 12px; font-size: 13px; color: var(--space-muted); }
.schedule, .previous { margin: 8px 0 0; color: var(--space-muted); font-size: 13px; line-height: 1.6; }
.previous { margin: 0 0 16px; color: var(--space-amber); }
.actions, .actions button, .kept { display: inline-flex; align-items: center; gap: 5px; }
.actions { margin-left: auto; flex-wrap: wrap; }
.actions button, .kept { padding: 6px 10px; min-height: 32px; border-radius: 9px; font-size: 13px; line-height: 1.35; }
.actions button:disabled { opacity: .55; cursor: wait; }
.actions svg { width: 15px; height: 15px; stroke: currentColor; fill: none; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
.actions .keep { color: var(--space-link); background: var(--space-soft); }
.kept { color: var(--space-green); background: var(--space-green-bg); font-weight: 700; }
.actions .remove { color: var(--space-red); background: var(--space-red-bg); }
.actions button:hover { text-decoration: none; filter: brightness(.96); }
.context b { padding: 4px 9px; border-radius: 7px; background: var(--space-soft); color: var(--space-link); }
.TODAY b, .UPCOMING b, .UNDATED b { background: var(--space-green-bg); color: var(--space-green); }
.OVERDUE b { background: var(--space-red-bg); color: var(--space-amber); }
.WEATHER b { background: var(--space-soft); color: var(--space-link); }
.summary { font-size: 18px; line-height: 1.8; margin: 9px 0 3px; }
.links { gap: 0 18px; flex-wrap: wrap; font-size: 14px; }
.links button { min-height: 36px; }
.more { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; width: 100%; margin: 10px 0 22px; border-radius: 12px; background: var(--space-soft); }
.subject { color: var(--space-muted); min-width: 0; flex: 1 1 180px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.details { margin: 6px 0 8px; padding: 14px 18px; border-left: 3px solid #86b3fa; background: var(--space-raised); line-height: 1.6; border-radius: 0 10px 10px 0; }
.details p { margin: 5px 0 0; }
.notes { white-space: pre-wrap; }
footer { border-top: 1px solid var(--space-line); }
@media (max-width: 600px) {
  .brief { padding-top: 0; }
  .mast { margin-bottom: 14px; }
  .refresh { flex-shrink: 0; }
  .actions button { min-height: 42px; }
  .actions { gap: 8px; }
  .kept { font-size: 12px; padding: 6px; }
  .byline { padding: 14px 0; }
  .paper { border-radius: 18px; padding: 0 15px; }
  li { grid-template-columns: 30px minmax(0, 1fr); padding: 17px 0 11px; }
  .number { font-size: 16px; }
  .summary { font-size: 16px; }
  .links button { min-height: 44px; }
  .subject { flex-basis: 100%; margin-bottom: 5px; font-size: 12px; }
}
</style>
