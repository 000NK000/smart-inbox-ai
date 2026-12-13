<template>
  <main class="dashboard-shell">
    <section class="ipad-surface">
      <header class="dashboard-header">
        <div class="quote-block">
          <p class="eyebrow">
            <svg viewBox="0 0 32 26" aria-hidden="true">
              <circle cx="16" cy="13" r="9"/>
              <ellipse cx="16" cy="13" rx="16" ry="4" transform="rotate(-30 16 13)"/>
              <circle cx="24" cy="5" r="2" fill="currentColor"/>
            </svg>
            SMART INBOX
          </p>
          <h1>“{{ philosophyQuote.text }}”</h1>
          <p class="quote-author" :title="philosophyQuote.work">— {{ philosophyQuote.author }}</p>
        </div>
        <div class="clock-block">
          <strong>{{ clock }}</strong>
          <span>{{ dateLabel }}</span>
          <div class="brief-links">
            <button class="brief-entry" type="button" @click="$emit('navigate', 'today')">
              <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="4" y="3" width="16" height="18" rx="3"/><path d="M8 8h8M8 12h8M8 16h4"/></svg>
              {{ t('今日安排') }} <span aria-hidden="true">›</span>
            </button>
            <button class="brief-entry news-entry" type="button" @click="$emit('navigate', 'world-news')">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 5h14v14a2 2 0 0 0 2 2H5a2 2 0 0 1-2-2z M17 9h4v10a2 2 0 0 1-2 2 M7 9h6M7 13h6M7 17h3"/></svg>
              {{ t('美国媒体热榜') }} <span aria-hidden="true">›</span>
            </button>
          </div>
        </div>
      </header>

      <section class="widget-grid">
        <section class="widget mail-overview">
          <button class="shortcut-widget mail-widget" type="button" @click="$emit('navigate', 'mail')">
            <span class="widget-heading">
              <span class="app-icon mail-icon">
                <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="5" width="18" height="14" rx="2"/><path d="m4 7 8 6 8-6"/></svg>
              </span>
              {{ t('邮件中心') }}<span class="corner-arrow" aria-hidden="true">↗</span>
            </span>
            <strong>{{ mailError ? '—' : mailCount ?? '…' }}</strong>
            <span class="caption">{{ mailError ? t('邮件数量暂不可用') : t('收件箱 · 最近 5 天及到期提醒') }}</span>
          </button>
          <div class="card-actions">
            <button type="button" @click="$emit('navigate', 'mail', 'STARRED')">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m12 3 2.9 5.8 6.4.9-4.7 4.6 1.1 6.4-5.7-3-5.7 3 1.1-6.4-4.7-4.6 6.4-.9Z"/></svg>
              {{ t('星标邮件') }}
            </button>
            <button type="button" @click="$emit('navigate', 'mail', 'SNOOZED')">
              <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 6v6l4 2"/></svg>
              {{ t('稍后提醒邮件') }}
            </button>
          </div>
        </section>

        <button class="widget weather-widget" type="button" @click="$emit('navigate', 'weather')">
          <span class="widget-heading">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 10q0 5-8 12Q4 15 4 10a8 8 0 0 1 16 0Z"/><circle cx="12" cy="10" r="2.8"/></svg>
            {{ weather.location }}<span class="corner-arrow" aria-hidden="true">↗</span>
          </span>
          <span v-if="weather.temperature == null" class="weather-message">
            {{ weather.loading ? t('正在读取天气…') : t('天气数据暂不可用') }}
          </span>
          <template v-else>
            <span class="weather-main">
              <span class="weather-glyph" aria-hidden="true">{{ weather.icon }}</span>
              <strong>{{ weather.temperature }}°</strong>
            </span>
            <span class="weather-summary">{{ weather.label }} <span v-if="weather.feelsLike != null">{{ t('· 体感') }} {{ weather.feelsLike }}°</span></span>
            <span v-if="weather.stale" class="weather-note">{{ t('当前显示上次天气') }}</span>
            <span v-else-if="weather.hourly?.length" class="mini-weather-chart">
              <svg viewBox="0 0 420 64" preserveAspectRatio="none" aria-hidden="true">
                <defs>
                  <linearGradient id="temperature-fill" x2="0" y2="1">
                    <stop stop-color="currentColor" stop-opacity=".28"/>
                    <stop offset="1" stop-color="currentColor" stop-opacity="0"/>
                  </linearGradient>
                </defs>
                <path d="M8 12h404M8 33h404M8 54h404" stroke-dasharray="3 6" opacity=".22"/>
                <polygon v-if="weather.hourly.length > 1" :points="'8,64 ' + miniChartPoints + ' 412,64'" fill="url(#temperature-fill)" stroke="none"/>
                <polyline :points="miniChartPoints" fill="none" stroke="currentColor" stroke-width="2.5" vector-effect="non-scaling-stroke" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <span><span>{{ t('现在') }}</span><b>{{ t('最高降雨') }} {{ maxRain }}%</b><span>{{ weather.hourly.at(-1).time }}</span></span>
            </span>
            <span v-else class="weather-note">{{ t('查看全天 ›') }}</span>
          </template>
        </button>

        <section class="widget task-card">
          <button class="shortcut-widget task-widget" type="button" @click="$emit('navigate', 'tasks')">
            <span class="widget-heading">
              <span class="app-icon task-icon">
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m4 13 5 5L20 6"/></svg>
              </span>
              {{ t('任务') }}<span class="corner-arrow" aria-hidden="true">↗</span>
            </span>
            <strong>{{ taskError ? '—' : summary.open }}</strong>
            <span class="caption">{{ taskError ? t('任务数量暂不可用') : t('未完成任务') }}</span>
          </button>
          <button class="card-actions today-strip" type="button" @click="$emit('navigate', 'today')">
            <template v-if="!taskError">
              <span>{{ t('今日待办') }} <b>{{ dueToday }}</b></span>
              <span :class="{ overdue: summary.overdue > 0 }">{{ t('已逾期') }} <b>{{ summary.overdue ?? 0 }}</b></span>
            </template>
            <span v-else>{{ t('今日安排') }}</span>
            <span aria-hidden="true">›</span>
          </button>
        </section>

        <button v-for="entry in shortcuts" :key="entry.route" class="widget destination" :class="entry.style"
          type="button" @click="$emit('navigate', entry.route)">
          <span class="widget-heading">
            <span class="app-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path :d="entry.path"/></svg></span>
            {{ t(entry.label) }}
          </span>
          <span class="destination-copy">{{ t(entry.description) }}</span>
        </button>
      </section>

      <footer class="dashboard-footer">
        <dialog class="more-menu" id="more-tools" ref="menu" aria-labelledby="tools-title" @click.self="menu.close()">
          <div class="tool-panel">
            <header><h2 id="tools-title">{{ t('更多') }}</h2>
              <button type="button" class="dismiss" :aria-label="t('关闭')" @click="menu.close()">×</button>
            </header>
            <nav class="more-grid" :aria-label="t('更多')">
              <button v-for="entry in availableTools" :key="entry.style" type="button"
                :class="entry.style" @click="$emit('navigate', entry.route, entry.view)">
                <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="entry.path"/></svg>
                {{ t(entry.label) }}
              </button>
            </nav>
          </div>
        </dialog>
        <div class="dashboard-controls">
          <div v-if="!mobile" class="dashboard-power"><slot name="standby" /></div>
          <button type="button" class="hub-button" aria-haspopup="dialog" aria-controls="more-tools" @click="menu.showModal()">
            <svg viewBox="0 0 24 24" aria-hidden="true"><rect v-for="(pos,i) in [[3,3],[14,3],[3,14],[14,14]]" :key="i" :x="pos[0]" :y="pos[1]" width="7" height="7" rx="1.6"/></svg>
            {{ t('更多') }}
          </button>
          <div class="dashboard-language" role="group" :aria-label="t('界面语言')">
            <button type="button" lang="zh-CN" :aria-pressed="locale === 'zh-CN'" :title="t('切换为中文')" @click="setLocale('zh-CN')">中文</button>
            <button type="button" lang="en" :aria-pressed="locale === 'en-US'" :title="t('切换为英文')" @click="setLocale('en-US')">English</button>
          </div>
        </div>
      </footer>
    </section>
  </main>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useI18n } from '../i18n/index.js'
import { usePhilosophyQuote } from '../utils/philosophyQuotes.js'

const props = defineProps({
  mobile: Boolean,
  paused: Boolean,
  weather: { type: Object, required: true },
  mailCount: Number,
  mailError: Boolean,
  todaySummary: { type: Object, required: true },
  taskError: Boolean,
  clock: String,
  dateLabel: String
})
defineEmits(['navigate'])

const { t, locale, setLocale } = useI18n()
const philosophyQuote = usePhilosophyQuote(locale)
const summary = computed(() => props.todaySummary)

// The API's dueToday includes already overdue items. Use the same disjoint groups as Today.
const dueToday = computed(() => {
  const { open = 0, overdue = 0, upcoming = 0, noDeadline = 0 } = summary.value
  return Math.max(0, open - overdue - upcoming - noDeadline)
})

const menu = ref(null)
// A modal left open would prevent interaction with the pairing or standby screen.
watch(() => props.paused, paused => {
  if (paused && menu.value?.open) menu.value.close()
})

const shortcuts = [
  { route: 'calendar', description: '课表与日程', label: '日历与课程中心', style: 'calendar-entry', path: 'M3 5h18v16H3z M3 10h18 M8 3v4 M16 3v4 M8 15h2 M14 15h2' },
  { route: 'applications', description: '投递进度与面试', label: '求职与申请中心', style: 'career-entry', path: 'M2 7h20v13H2z M8 7V4h8v3 M2 12q10 4 20 0 M12 13v3' },
  { route: 'stocks', description: '行情、持仓与盈亏', label: '股票中心', style: 'stocks-entry', path: 'M3 4v16h18 M6 15l5-6 4 4 6-8 M16 5h5v5' },
  { route: 'hotspot-center', description: '平台热榜与美国媒体', label: '热点中心', style: 'hotspot-widget', path: 'M3 5h15v15H5a2 2 0 0 1-2-2z M18 9h3v9a2 2 0 0 1-2 2h-1 M7 9h7 M7 13h7 M7 16h4' },
  { route: 'watch-center', description: '电影与剧集榜单', label: '追剧中心', style: 'watch-widget', path: 'M2 4h20v14H2z M8 21h8 M10 8l5 3-5 3Z' },
]
const mobileTools = [
  { route: 'mail', view: 'STARRED', label: '星标邮件', style: 'starred-entry', path: 'm12 3 2.9 5.8 6.4.9-4.7 4.6 1.1 6.4-5.7-3-5.7 3 1.1-6.4-4.7-4.6 6.4-.9Z' },
  { route: 'mail', view: 'SNOOZED', label: '稍后提醒邮件', style: 'snoozed-entry', path: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 6v6l4 2' },
  { route: 'today', label: '今日安排', style: 'today-entry', path: 'M3 5h18v16H3z M3 10h18 M8 3v4 M16 3v4 M9 15l2 2 4-4' }
]
const desktopTools = [
  { route: 'mobile-connection', label: '手机连接', style: 'mobile-entry', path: 'M6 2h12v20H6z M11 18h2' },
  { route: 'credentials', label: '密钥管理', style: 'credentials-shortcut', path: 'M14 13a6 6 0 1 0-3-3L2 19v3h4l2-2v-2h2Z M17 7h.1' },
  { route: 'operations', label: '运行与备份', style: 'operations-entry', path: 'M3 4h18v7H3z M3 14h18v7H3z M7 7.5h2 M7 17.5h2' }
]
const sharedTools = [
  { route: 'focus', label: '专注与每周复盘', style: 'focus-entry', path: 'M21 13a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 7v6l3 2 M9 1h6' },
  { route: 'practice', label: '刷题进度与熟练度', style: 'practice-entry', path: 'M7 6l-6 6 6 6 M17 6l6 6-6 6 M14 3l-4 18' }
]
const availableTools = computed(() => [...sharedTools, ...(props.mobile ? mobileTools : desktopTools)])

const miniChartPoints = computed(() => {
  const hours = props.weather.hourly || []
  if (!hours.length) return ''
  const values = hours.map(item => Number(item.temperature))
  const min = Math.min(...values), max = Math.max(...values), range = Math.max(1, max - min)
  return values.map((value, index) => `${8 + index * 404 / Math.max(1, values.length - 1)},${54 - (value - min) / range * 42}`).join(' ')
})
const maxRain = computed(() => Math.max(0, ...(props.weather.hourly || []).map(item => Number(item.rain))))
</script>

<style scoped>
.dashboard-shell {
  --edge: #82aff336;
  --muted: #adbfdd;
  --cyan: #81e5ff;
  --stars: url('../assets/dashboard/stars.svg');
  color-scheme: dark;
  min-height: 100vh;
  min-height: 100dvh;
  display: grid;
  align-items: center;
  padding: clamp(18px, 3vw, 48px);
  background: var(--stars) 0 0 / 560px 360px, radial-gradient(ellipse at 2% 10%, #103568, transparent 52%),
    radial-gradient(ellipse at 95% 93%, #241d55, transparent 48%), #040914;
}
.ipad-surface {
  width: min(1180px, 100%);
  min-width: 0;
  margin: auto;
  padding: 24px clamp(24px, 3.4vw, 48px) 30px;
  border: 1px solid #80b6ff4f;
  border-radius: 30px;
  background: linear-gradient(#0611264d, #09132dc9), var(--stars) center top / 560px 360px, radial-gradient(ellipse 47% 46% at 59% 0%, #2049899c, transparent),
    linear-gradient(145deg, #0d1f39f7, #081229f7 57%, #10152ef7);
  box-shadow: inset 0 1px 1px #b6e9ff26, 0 28px 80px #01040e7a;
  overflow: hidden;
  color: #f4f8ff;
}
button { color: inherit; background: none; padding: 0; border: 0; text-align: left; }
button { transition: background-color .18s, color .18s, border-color .18s; }
button:focus-visible { outline: 2px solid var(--cyan); outline-offset: 3px; }
svg { width: 18px; height: 18px; flex: none; fill: none; stroke: currentColor; stroke-width: 1.7; stroke-linecap: round; stroke-linejoin: round; }
.dashboard-header {
  position: relative;
  isolation: isolate;
  display: flex;
  justify-content: space-between;
  align-items: center;
  min-height: clamp(155px, 14vw, 184px);
  margin-bottom: 20px;
}
.dashboard-header::before {
  content: "";
  position: absolute;
  pointer-events: none;
  z-index: -1;
  left: 59%;
  top: 50%;
  width: 39%;
  aspect-ratio: 1.8;
  transform: translate(-50%, -50%);
  background: url('../assets/dashboard/orbit.svg') center / contain no-repeat;
}
.quote-block { width: 45%; text-shadow: 0 2px 10px #051025; }
.eyebrow { margin: 0; display: flex; align-items: center; gap: 10px; font-size: 13px; font-weight: 750; letter-spacing: .2em; color: var(--cyan); }
.eyebrow svg { width: 32px; height: 26px; filter: drop-shadow(0 0 6px #00bdff80); }
h1 { font-size: clamp(21px, 2.1vw, 29px); line-height: 1.25; text-wrap: balance; margin: 12px 0 10px; letter-spacing: -.02em; }
.quote-author { margin: 0; font-size: 14px; color: var(--muted); }
.clock-block { display: grid; justify-items: end; gap: 5px; color: #c2d8f2; font-size: 14px; }
.clock-block strong { font: 600 clamp(38px, 4vw, 54px)/1 ui-monospace, Consolas, monospace; letter-spacing: .03em; color: #ecfbff; text-shadow: 0 0 22px #64c5ff7d; }
.brief-links { display: flex; gap: 10px; margin-top: 12px; }
.brief-entry {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 0 13px;
  min-height: 42px;
  font-weight: 650;
  border-radius: 12px;
  border: 1px solid #6bacffab;
  background: linear-gradient(125deg, #397ff946, transparent), #122f60;
  box-shadow: inset 0 0 12px #85dcff12, 0 3px 16px #02061638;
  color: #e6f4ff;
}
.news-entry { border-color: #5aebdf80; color: #c5fff3; background: linear-gradient(125deg, #22d5cc25, transparent), #0b323f; }
.brief-entry span, .today-strip > span:last-child { font-size: 20px; line-height: 1; }
.brief-entry:hover { border-color: currentColor; background-color: #23519a; }
.news-entry:hover { background-color: #0e5058; }


.widget {
  --accent: #73caff;
  --pad: clamp(16px, 1.8vw, 24px);
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  position: relative;
  isolation: isolate;
  overflow: hidden;
  border: 1px solid #4d92e78c;
  border-radius: 21px;
  background: radial-gradient(ellipse at right 37%, #1d60bc6b, transparent 65%), linear-gradient(135deg, #142f55, #0a172f 84%);
  box-shadow: 0 12px 28px #02051340, inset 0 1px 0 #d9efff15;
  transition: box-shadow .2s, border-color .2s;
}
.widget::after {
  content: "";
  pointer-events: none;
  position: absolute;
  inset: 0 17% auto;
  height: 1px;
  background: linear-gradient(90deg, transparent, var(--accent), transparent);
  filter: drop-shadow(0 1px 5px var(--accent));
}
.task-card {
  --accent: #c3a3ff;
  border-color: #9d82eb80;
  background: radial-gradient(ellipse at right 37%, #6432b966, transparent 65%), linear-gradient(135deg, #27244d, #14162e 84%);
}
.shortcut-widget { position: relative; width: 100%; display: flex; flex: 1; flex-direction: column; align-items: start; padding: var(--pad); }
.shortcut-widget::before {
  content: "";
  position: absolute;
  z-index: -1;
  width: 39%;
  aspect-ratio: 200 / 210;
  top: 50%;
  right: 4%;
  transform: translateY(-50%);
  background: url('../assets/dashboard/signals.svg') left / 200% 100% no-repeat;
}
.task-widget::before { background-position: right; filter: hue-rotate(48deg); }
.widget-heading { display: flex; gap: 10px; width: 100%; align-items: center; min-height: 34px; font-size: 18px; font-weight: 670; }
.app-icon { display: grid; place-items: center; width: 34px; height: 34px; border-radius: 10px; background: #70aeff1a; color: var(--accent); }
.task-icon { background: #bc86ff22; }
.widget-heading svg { width: 21px; height: 21px; }
.corner-arrow { margin-left: auto; font-size: 19px; color: var(--accent); }
.widget strong { line-height: 1.1; font-size: clamp(46px, 4.8vw, 66px); letter-spacing: -.04em; font-variant-numeric: tabular-nums; }
.shortcut-widget strong { margin: clamp(18px, 2.2vw, 30px) 0 8px; text-shadow: 0 2px 8px #0c1637; }
.caption, .weather-summary, .weather-note { font-size: 14px; color: #c2d0e8; text-shadow: 0 1px 4px #09162f; }
.card-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 var(--pad);
  gap: 6px;
  min-height: 64px;
  border-top: 1px solid var(--edge);
  color: #d4e4fe;
  font-size: 14px;
  font-weight: 550;
}
.card-actions button { display: flex; align-items: center; gap: 6px; min-height: 44px; }
.card-actions svg, .today-strip b { color: var(--accent); }
.card-actions button:hover, .today-strip:hover { color: white; }
.today-strip b { margin-left: 4px; font-size: 16px; }
.today-strip .overdue, .today-strip .overdue b { color: #ffa8af; }
.widget .shortcut-widget:focus-visible { outline-offset: -5px; border-radius: 20px; }
@media (hover: hover) {
  .widget:hover { border-color: var(--accent); box-shadow: 0 0 22px color-mix(in srgb, var(--accent) 18%, transparent), inset 0 1px 0 #d9efff24; }
}

.weather-widget {
  --accent: #64fbe3;
  border-color: #43cccc91;
  padding: var(--pad) var(--pad) 18px;
  background: linear-gradient(90deg, #092635eb, transparent 83%), linear-gradient(0deg, #081f31 25%, transparent 57%),
    url('../assets/dashboard/aurora.svg') center top / 100% 74% no-repeat, var(--stars), #0a3546;
}
.weather-widget .widget-heading > svg { color: var(--accent); }
.weather-message { margin: auto 0; color: #dbfbff; }
.weather-main { display: flex; align-items: center; gap: 12px; margin: auto 0 4px; }
.weather-glyph { font-size: 35px; filter: drop-shadow(0 0 10px #93e8ff55); }
.weather-summary { color: #ddf9ff; }
.weather-note { margin-top: auto; }
.mini-weather-chart { width: 100%; margin-top: auto; color: var(--accent); }
.mini-weather-chart svg { display: block; width: 100%; height: 39px; overflow: visible; }
.mini-weather-chart polyline { filter: drop-shadow(0 0 4px #43ffdc78); }
.mini-weather-chart > span { display: flex; align-items: center; justify-content: space-between; gap: 3px; margin-top: 6px; color: #b6d5df; font-size: 12px; }
.mini-weather-chart b { color: #8df5e7; font-weight: 600; }

.more-grid button {
  display: flex;
  gap: 12px;
  align-items: center;
  min-height: 54px;
  padding: 10px 16px;
  background: #132542c4;
  border: 1px solid var(--edge);
  border-radius: 12px;
  color: #dfebff;
  font-size: 14px;
  font-weight: 550;
}
.more-grid button:hover { background: #1a345e; border-color: #68bfffaa; }
.more-grid svg { width: 20px; height: 20px; color: #87caff; }
.dashboard-controls { align-items: center; gap: 12px; }
.dashboard-power :deep(.power-controls) { gap: 12px; }
.dashboard-power :deep(.standby-switch), .dashboard-language { border: 1px solid var(--edge); color: #c2d4ea; background: #101f38; border-radius: 11px; }
.dashboard-power :deep(.standby-switch:hover) { border-color: #85b9ff91; }
.dashboard-power :deep(.toggle-track:not(.on)) { background: #405471; }
.dashboard-power :deep(.desktop-exit) { color: #ffafb9; background: #351d31; border-color: #ff9fbb42; border-radius: 11px; }
.dashboard-power :deep(.desktop-exit:hover) { background: #502239; border-color: #ff829c; }
.dashboard-language { margin-left: auto; display: flex; gap: 3px; padding: 3px; }
.dashboard-language button { padding: 7px 14px; font-size: 13px; font-weight: 600; border-radius: 8px; }
.dashboard-language button[aria-pressed="true"] { color: #bdeeff; background: #204274; box-shadow: inset 0 0 0 1px #5898eb66; }

@media (max-width: 1000px) {
  .dashboard-shell { padding: 16px; }
  .ipad-surface { padding: 20px; }
  .brief-entry { padding: 0 9px; font-size: 13px; gap: 4px; }
  .brief-links { gap: 6px; }
  .dashboard-header::before { left: 56%; width: 34%; }
  .quote-block { width: 43%; }
  .card-actions button { gap: 4px; }
  .more-grid button { font-size: 13px; gap: 8px; padding: 9px; }
}
@media (max-width: 820px) {
  .dashboard-header { display: grid; grid-template-columns: 1fr; gap: 8px; }
  .clock-block, .quote-block { display: contents; }
  .eyebrow, .clock-block strong, .clock-block > span { grid-area: 1 / 1; }
  .eyebrow { min-height: 62px; }
  .clock-block strong, .clock-block > span { justify-self: end; align-self: start; }
  .clock-block > span { margin-top: 41px; }
  .dashboard-header::before { top: 30px; width: 185px; left: 50%; }
  h1 { margin: 4px 0 0; }
  .brief-links { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-top: 6px; }
}
@media (max-width: 620px) {
  .dashboard-shell { padding: 10px; }
  .ipad-surface { border-radius: 22px; padding: 16px 12px; }
  .dashboard-header { margin-bottom: 12px; }
  .dashboard-header::before { top: 25px; width: min(38%, 156px); }
  .eyebrow { min-height: 50px; font-size: 10px; letter-spacing: .1em; gap: 4px; }
  .eyebrow svg { width: 22px; }
  .clock-block strong { font-size: 26px; }
  .clock-block > span { font-size: 11px; margin-top: 30px; }
  h1 { font-size: 18px; }
  .quote-author { font-size: 12px; }
  .brief-entry { min-height: 44px; gap: 6px; }
  .widget { border-radius: 16px; }
  .widget-heading { min-height: 26px; }
  .app-icon { width: 25px; height: 25px; border-radius: 7px; }
  .widget-heading svg { width: 17px; height: 17px; }
  .corner-arrow { display: none; }
  .shortcut-widget::before { right: 2%; }
  .card-actions { flex-direction: column; align-items: stretch; padding: 4px 0; gap: 0; font-size: 13px; }
  .card-actions button, .today-strip > span { min-height: 40px; display: flex; align-items: center; }
  .card-actions svg { width: 16px; height: 16px; }
  .today-strip b { margin-left: auto; }
  .today-strip > :last-child { display: none; }
  .more-grid { gap: 8px; }
  .more-grid button { padding: 8px; gap: 6px; overflow-wrap: anywhere; }
  .dashboard-power :deep(.power-controls) { gap: 10px; justify-content: center; }
}
@media (max-width: 380px) {
  .eyebrow svg, .brief-entry span { display: none; }
  .dashboard-header::before { left: 47%; width: 32%; }
  .clock-block > span { font-size: 10px; }

  .more-grid svg { width: 16px; }
}

/* Match every card to the tallest one, including across rows. */
.widget-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  grid-auto-rows: 1fr;
  gap: clamp(12px, 1.4vw, 18px);
}
.widget { --pad: clamp(12px, 1.25vw, 17px); min-height: clamp(202px, 24vh, 238px); }
.widget-heading { font-size: 16px; gap: 8px; }
.app-icon { flex: none; }
.shortcut-widget { padding-bottom: 10px; }
.shortcut-widget strong { margin: auto 0 5px; font-size: clamp(40px, 4vw, 50px); }
.shortcut-widget::before { width: 34%; max-width: 92px; top: 52%; }
.caption { font-size: 13px; text-wrap: balance; min-height: 2.6em; line-height: 1.3; }
.mail-widget .caption { max-width: 78%; }
:lang(zh-CN) .mail-widget .caption { max-width: 100%; }
.card-actions { min-height: 46px; font-size: 13px; }
.weather-widget { padding: var(--pad) var(--pad) 12px; }
.weather-widget .widget-heading { overflow-wrap: anywhere; }
.weather-widget .corner-arrow { display: none; }
.weather-main strong { font-size: 40px; }
.weather-summary { margin-bottom: 4px; font-size: 13px; }
.weather-glyph { font-size: 30px; }
.mini-weather-chart svg { height: 26px; }
.mini-weather-chart > span { font-size: 11px; }

.destination {
  padding: var(--pad) var(--pad) 0;
  background: radial-gradient(ellipse at 50% 58%, color-mix(in srgb, var(--accent) 16%, transparent), transparent 62%),
    linear-gradient(130deg, var(--card-tint), #0b172d);
  border-color: color-mix(in srgb, var(--accent) 40%, transparent);
}
.destination::before {
  content: "";
  order: 1;
  width: 100%;
  flex: 1 0 84px;
  background: var(--illustration) center / contain no-repeat;
}
.destination .app-icon { color: var(--accent); background: color-mix(in srgb, var(--accent) 12%, transparent); }
.destination-copy {
  order: 2;
  display: flex;
  align-items: center;
  width: 100%;
  min-height: 46px;
  padding-block: 5px;
  border-top: 1px solid var(--edge);
  font-size: 13px;
  color: #c2d6ef;
  line-height: 1.4;
}
.calendar-entry { --accent: #89ddff; --card-tint: #113651; --illustration: url('../assets/dashboard/calendar.svg'); }
.watch-widget { --accent: #ff9986; --card-tint: #402338; --illustration: url('../assets/dashboard/cinema.svg'); }
.career-entry { --accent: #ffc27d; --card-tint: #362439; --illustration: url('../assets/dashboard/briefcase.svg'); }
.stocks-entry { --accent: #63f5bd; --card-tint: #0d3039; --illustration: url('../assets/dashboard/markets.svg'); }
.hotspot-widget { --accent: #ff91b7; --card-tint: #351d40; --illustration: url('../assets/dashboard/globe.svg'); }
.hub-button {
  position: relative;
  display: grid;
  justify-items: center;
  align-content: center;
  gap: 3px;
  height: 76px;
  aspect-ratio: 1;
  background: radial-gradient(circle at 45% 8%, #24679c, #112f61 60%, #112349);
  color: #e1fbff;
  border: 1px solid #7de5ff;
  box-shadow: 0 0 24px #329fff70, inset 0 0 14px #5dcfff55;
  font-weight: 700;
  border-radius: 50%;
  font-size: 14px;
}
.hub-button svg { width: 21px; height: 21px; color: var(--cyan); }
.hub-button::before, .hub-button::after {
  content: "";
  position: absolute;
  inset: -7px;
  border-radius: inherit;
  border: 1px solid #58b4ff60;
}
.hub-button::after { inset: -12px; border: 2px solid #88eeff; border-color: #88eeff transparent; transform: rotate(38deg); }
.hub-button:hover { box-shadow: 0 0 30px #42caff99, inset 0 0 22px #72ebff8f; }
.more-menu {
  padding: 0;
  width: min(520px, 92vw);
  border-radius: 22px;
  border: 1px solid #6cbefe88;
  color: #eef8ff;
  background: radial-gradient(ellipse at 50% 0, #183d6e, transparent 66%), #09162d;
  box-shadow: 0 14px 90px #010612db, inset 0 1px #98e1ff40;
}
.more-menu::backdrop { background: #010816bd; backdrop-filter: blur(6px); }
.tool-panel { padding: 20px; }
.tool-panel header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px; }
.tool-panel h2 { font-size: 20px; margin: 0; }
.dismiss { width: 40px; height: 40px; text-align: center; border-radius: 50%; color: var(--cyan); font-size: 25px; background: #7cc5ff14; }
.more-grid { display: grid; grid-template-columns: repeat(2, minmax(0,1fr)); gap: 10px; }
.more-grid button:last-child:nth-child(odd) { grid-column: 1 / -1; }
.dashboard-controls {
  display: grid;
  grid-template-columns: minmax(0,1fr) auto minmax(0,1fr);
  margin-top: 24px;
  padding-bottom: 10px;
}
.dashboard-power { justify-self: start; }
.hub-button { grid-column: 2; justify-self: center; }
.dashboard-language { grid-column: 3; justify-self: end; }
@media (min-width: 821px) {
  .dashboard-header { min-height: clamp(130px, 16vh, 165px); margin-bottom: 18px; }
  .dashboard-header::before { width: 32%; left: 57%; }
  h1 { font-size: clamp(20px, 1.9vw, 26px); }
  .ipad-surface { padding-block: clamp(14px, 2.4vh, 28px); }
  .dashboard-shell { padding-block: 12px; }
}
@media (min-width: 821px) and (max-height: 920px) {
  .dashboard-header::before { width: min(30%, 288px); }
  h1 { font-size: clamp(19px, 1.8vw, 23px); margin: 7px 0; }
}
@media (min-width: 821px) and (max-height: 810px) {
  .dashboard-shell { padding-block: 8px; }
  .ipad-surface { padding-block: 12px; }
  .dashboard-header { min-height: 124px; margin-bottom: 12px; }
  .dashboard-header::before { width: min(31%, 276px); }
  .widget { --pad: 13px; min-height: 192px; }
  .shortcut-widget::before { max-width: 72px; top: 48%; }
  .shortcut-widget { padding-bottom: 6px; }
  .shortcut-widget strong { font-size: 42px; }
  .caption { font-size: 12px; }
  .mini-weather-chart svg { height: 20px; }
}
@media (min-width: 821px) and (max-width: 1199px) {
  .widget-heading { font-size: 15px; gap: 6px; }
  .corner-arrow { display: none; }
  .card-actions, .caption, .weather-summary, .destination-copy { font-size: 12px; }
  .mini-weather-chart > span span { display: none; }
}
@media (min-width: 821px) and (max-width: 1040px) {
  .ipad-surface { padding-inline: 14px; }
  .dashboard-shell { padding-inline: 10px; }
  .card-actions button { gap: 3px; }
  .card-actions svg, .today-strip > :last-child { display: none; }
  .widget { --pad: 10px; }
  .app-icon { width: 26px; height: 26px; }
  .widget-heading { font-size: 14px; }
}
@media (max-width: 820px) {
  .widget-grid { grid-template-columns: repeat(2, minmax(0,1fr)); gap: 12px; }
  .widget { min-height: 198px; }
  .dashboard-controls {
    grid-template-columns: minmax(0, 1fr);
    justify-items: center;
    row-gap: 20px;
    padding-bottom: 0;
  }
  .dashboard-power { grid-column: 1; justify-self: center; order: 1; }
  .dashboard-language { grid-column: 1; justify-self: center; order: 2; margin: 0; }
  .hub-button { grid-column: 1; height: 68px; gap: 2px; font-size: 13px; }
  .hub-button svg { width: 20px; height: 20px; }
}
@media (max-width: 620px) {
  .widget-grid { gap: 10px; }
  .widget { --pad: 11px; }
  .widget-heading { font-size: 14px; gap: 5px; }
  .shortcut-widget strong { font-size: 34px; margin: 6px 0; }
  .shortcut-widget::before { top: 61px; }
  .weather-main strong { font-size: 30px; }
  .weather-main { gap: 5px; }
  .weather-widget .widget-heading { font-size: 12px; }
  .weather-summary { font-size: 11.5px; }
  .weather-glyph { font-size: 22px; }
  .mini-weather-chart svg { height: 27px; }
  .weather-widget { background-size: auto,auto,100% 100%,auto,auto; }
  .mini-weather-chart > span { font-size: 10px; }
  .mini-weather-chart > span span { display: none; }
  .mini-weather-chart b { margin: auto; }
  .destination .app-icon { display: none; }
  .destination::before { background-size: min(82%, 108px) auto; }
  .caption, .destination-copy { font-size: 12px; text-wrap: balance; }
  .mail-widget .caption { max-width: 100%; }
  .tool-panel { padding: 14px; }
  .more-grid button { min-height: 52px; }
}
@media (max-width: 365px) {
  .widget { --pad: 8px; }
  .widget-heading { font-size: 13px; }
  .shortcut-widget strong { font-size: 29px; }
  .card-actions { font-size: 12px; }
  .card-actions button { gap: 4px; }
  .more-grid { grid-template-columns: 1fr; }
}
</style>
