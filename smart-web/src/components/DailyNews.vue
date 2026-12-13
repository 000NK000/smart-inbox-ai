<template>
  <section class="digest">
    <header>
      <div><div class="kicker">SMART INBOX &nbsp; / &nbsp; DAILY NEWS</div>
        <h2>{{ t('新闻简报') }}</h2>
        <p>{{ t('每天上午 9 点汇总过去 24 小时的报道，错过时在启动后补更。') }}</p>
      </div>
      <div class="actions">
        <button type="button" @click="$emit('navigate','hotspot-center')">{{ t('热点中心') }} ↗</button>
        <button type="button" class="primary" :disabled="loading || report.updating || cooldown" @click="load(!mobile)">
          {{ t(report.updating || loading ? '更新中…' : mobile ? '重新读取' : cooldown ? '近期已刷新' : '更新新闻') }}
        </button>
      </div>
    </header>
    <div class="paper">
      <div class="controls">
        <nav :aria-label="t('新闻语言')">
          <button v-for="key in ['zh','en']" :key="key" type="button" :aria-pressed="edition === key" @click="edition = key">
            {{ key === 'zh' ? '中文简报' : 'English' }} <b>{{ report[key]?.items.length ?? '—' }}</b>
          </button>
        </nav>
        <span v-if="current">{{ t('生成时间') }} · {{ time(current.generated) }}</span>
      </div>
      <p v-if="failed || error" class="warning" role="alert">{{ t(current ? '更新未完成，正在显示上次成功生成的简报。' : '暂时无法获取这一版新闻，请稍后重试。') }}</p>
      <p v-else-if="report.updating || (!current && loading)" class="progress" role="status">{{ t('正在整理两版新闻，完成后会自动显示。') }}</p>
      <ol v-if="current" :lang="edition === 'zh' ? 'zh-CN' : 'en'">
        <li v-for="(item,i) in current.items" :key="item.url">
          <span class="num">{{ String(i+1).padStart(2,'0') }}</span>
          <article>
            <div class="meta"><strong>{{ item.source }}</strong><time :datetime="item.published">{{ time(item.published) }}</time>
              <small>{{ edition === 'zh' ? (item.ai ? '本机 AI 选摘' : '原文摘录') : (item.ai ? 'AI-selected highlights' : 'Source excerpt') }}</small>
            </div>
            <h3>{{ item.title }}</h3>
            <p>{{ item.summary }}</p>
            <a v-if="safeLink(item.url)" :href="item.url" target="_blank" rel="noopener noreferrer">{{ edition === 'zh' ? '阅读原文' : 'Read full story' }} ↗</a>
          </article>
        </li>
      </ol>
      <p v-else-if="!loading && !failed && !error && !report.updating" class="progress">{{ t('等待本期新闻发布…') }}</p>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import axios from 'axios'
import { useI18n } from '../i18n/index.js'
defineProps({ mobile: Boolean })
defineEmits(['navigate'])
const { t, dateLocale } = useI18n()
const report = ref({}), edition = ref(dateLocale.value === 'en-US' ? 'en' : 'zh')
const current = computed(() => report.value[edition.value])
const failed = computed(() => edition.value === 'zh' ? report.value.failedZh : report.value.failedEn)
const loading = ref(false), error = ref(false), cooldown = ref(false)
const api = '/api/dashboard/news-brief', controller = new AbortController()
let timer, reset
function safeLink(url) {
  try { return new URL(url).protocol === 'https:' } catch { return false }
}
function time(value) {
  return new Date(value).toLocaleString(edition.value === 'zh' ? 'zh-CN' : 'en-US',
    { month:'short',day:'numeric',hour:'2-digit',minute:'2-digit' })
}
async function load(refresh = false) {
  if (loading.value || controller.signal.aborted) return
  loading.value = true
  clearTimeout(timer)
  try {
    const config = { timeout: 12000, signal: controller.signal }
    const { data } = refresh ? await axios.post(api, {}, config) : await axios.get(api, config)
    if (!data || typeof data.updating !== 'boolean') throw Error()
    if (refresh) {
      cooldown.value = true
      reset = setTimeout(() => { cooldown.value = false }, 60000)
    }
    report.value = data
    error.value = false
  } catch { error.value = true }
  finally {
    loading.value = false
    const pending = report.value.updating || (!current.value && !error.value && !failed.value)
    if (!controller.signal.aborted) timer = setTimeout(() => load(), pending ? 4000 : 60000)
  }
}
function resume() { if (!document.hidden) load() }
onMounted(() => {
  load()
  document.addEventListener('visibilitychange',resume)
  window.addEventListener('smart-inbox:mobile-resume',resume)
})
onBeforeUnmount(() => {
  controller.abort()
  clearTimeout(timer)
  clearTimeout(reset)
  document.removeEventListener('visibilitychange',resume)
  window.removeEventListener('smart-inbox:mobile-resume',resume)
})
</script>

<style scoped>
.digest { max-width: 974px; margin: 0 auto; color: var(--space-text); }
header,.controls,.actions,nav,.meta { display:flex; flex-wrap:wrap; align-items:center; gap:10px; }
header,.controls { justify-content:space-between; gap:18px; }
header { margin:4px 0 26px; align-items:end; }
.kicker { color:var(--space-green); letter-spacing:.16em; font-weight:750; font-size:11px; }
h2 { margin:8px 0; font-size:clamp(30px,4vw,42px); line-height:1.2; letter-spacing:-.04em; }
header p,.controls span,.meta { font-size:13px; color:var(--space-muted); margin:0; }
button { font:inherit; font-size:14px; font-weight:650; color:var(--space-link); background:var(--space-control); border:0; border-radius:12px; padding:12px 16px; cursor:pointer; min-height:44px; }
button.primary,nav button[aria-pressed=true] { background:#126760; color:var(--space-text); }
button:hover:not(:disabled) { box-shadow:0 2px 9px #01071640; }
button:disabled { opacity:.65; cursor:wait; }
.paper { background:var(--space-panel); border-radius:24px; padding:24px clamp(22px,4vw,52px); box-shadow:0 10px 40px #01071640; }
.controls { padding-bottom:22px; border-bottom:2px solid var(--space-line); }
nav { gap:4px; border-radius:14px; background:var(--space-soft); padding:4px; }
nav button { background:transparent; padding:9px 16px; }
b { font-size:12px; margin-left:4px; opacity:.85; }
ol { margin:0; padding:0; }
li { list-style:none; display:grid; grid-template-columns:46px minmax(0,1fr); gap:14px; padding:28px 0; border-bottom:1px solid var(--space-line); }
li:last-child { border:0; padding-bottom:12px; }
.num { font-weight:750; color:var(--space-green); font-size:24px; letter-spacing:-.04em; line-height:1; }
.meta strong { color:var(--space-link); }
.meta small { font-size:11px; color:var(--space-text); background:var(--space-green-bg); padding:3px 7px; border-radius:6px; }
h3 { margin:10px 0; font-size:clamp(19px,2vw,23px); line-height:1.42; letter-spacing:-.02em; }
article { overflow-wrap:anywhere; }
article p { color:var(--space-text); font-size:16px; line-height:1.85; margin:0 0 10px; }
a { font-size:14px; font-weight:650; text-decoration:none; color:var(--space-green); }
a:hover { text-decoration:underline; }
.warning,.progress { padding:14px; border-radius:10px; background:var(--space-amber-bg); color:var(--space-amber); font-size:14px; }
.progress { background:var(--space-green-bg); color:var(--space-green); }
@media(max-width:650px) {
  header { margin-bottom:16px; }
  .paper { padding:16px; border-radius:18px; }
  .actions,nav { width:100%; }
  button { flex:1; padding:10px 8px; font-size:13px; }
  .controls { gap:12px; padding-bottom:12px; }
  li { display:block; position:relative; padding:22px 0; }
  .num { position:absolute; top:25px; font-size:17px; }
  .meta { margin-left:30px; font-size:12px; min-height:22px; gap:6px; }
  article p { font-size:15px; }
}
</style>
