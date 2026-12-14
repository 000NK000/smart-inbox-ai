<template>
  <section class="career-center" :aria-label="t('求职与申请中心')">
    <header class="career-intro">
      <div><span class="eyebrow">YOUR NEXT OPPORTUNITY</span><h2>{{ t("求职与申请中心") }}</h2><p>{{ t("新申请确认邮件会自动入表并关联原信。未注明投递时间时使用收信时间，后续进展由你确认。") }}</p></div>
      <div class="header-actions">
        <button type="button" class="export-xlsx" :disabled="loading || saving || !!error || !applications.length"
          :title="t('导出所有阶段，忽略筛选。不包含备注、邮件或链接。')" @click="exportAll">
          <svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M12 3v12m-5-5 5 5 5-5M4 15v5h16v-5"/></svg>
          {{ t('导出全部 XLSX') }} ({{ applications.length }})
        </button>
        <button class="analyze" :disabled="analysis.status === 'RUNNING'" @click="startAnalysis">{{ analysis.status === 'RUNNING' ? t("分析中 {v0}/{v1}", { v0: analysis.processed, v1: analysis.total }) : t("分析招聘邮件") }}</button><button class="primary" @click="openEditor()">{{ t("＋ 新增申请") }}</button></div>
    </header>

    <div class="stage-strip" role="group" :aria-label="t('申请阶段')">
      <button v-for="stage in stages" :key="stage.key" :class="{ active: filter === stage.key }" :aria-pressed="filter === stage.key" @click="chooseStage(stage.key)"><span>{{ stage.icon }}</span><b>{{ t(stage.label) }}</b><small>{{ stageCounts[stage.key] || 0 }}</small></button>
      <button :class="{ active: filter === 'ALL' }" :aria-pressed="filter === 'ALL'" @click="chooseStage('ALL')"><span>◎</span><b>{{ t("全部") }}</b><small>{{ applications.length }}</small></button>
    </div>

    <p v-if="error" class="notice" role="alert">{{ t(error) }} <button @click="load">{{ t("重试") }}</button></p>
    <section v-if="suggestions.length" class="mail-suggestions" :aria-label="t('招聘邮件建议')">
      <div class="section-heading"><div><span class="eyebrow">AI MAIL SIGNALS</span><h3>{{ t("招聘邮件建议") }}</h3><p>{{ t("确认后才会更新阶段、关联原邮件，并把勾选项加入任务中心。") }}</p></div><span class="suggestion-count">{{ suggestions.length }}</span></div>
      <article v-for="suggestion in suggestions" :key="suggestion.mailId" class="suggestion-card">
        <div class="suggestion-main"><span class="mail-badge">✉</span><div><small>{{ formatDate(suggestion.receivedAt) }} · {{ suggestion.sender }}</small><h4>{{ suggestion.mailSubject }}</h4><p>{{ suggestion.summary }}</p><blockquote>{{ suggestion.evidence }}</blockquote></div></div>
        <div class="suggestion-decision">
          <div class="proposed"><span>{{ t("建议阶段") }}</span><b>{{ stageLabel(suggestion.suggestedStage) }}<template v-if="suggestion.suggestedResult"> · {{ resultLabel(suggestion.suggestedResult) }}</template></b><small>{{ suggestion.company || t("公司待确认") }} · {{ suggestion.role || t("岗位待确认") }}</small></div>
          <label>{{ t("关联到申请") }}<select :value="choices[suggestion.mailId]" @change="chooseApplication(suggestion, $event.target.value)"><option value="">{{ t("请手动选择公司与岗位") }}</option><option v-for="item in applications" :key="item.id" :value="item.id">{{ item.company }} · {{ item.role }} · {{ stageLabel(item.stage) }}</option></select></label>
          <p v-if="!suggestedApplicationId(suggestion)" class="match-hint">{{ t("请手动选择公司与岗位") }}</p>
          <fieldset v-if="suggestion.preparations.length"><legend>{{ t("同时加入准备事项") }}</legend><label v-for="(item,index) in suggestion.preparations" :key="index"><input v-model="preparations[suggestion.mailId]" type="checkbox" :value="index"><span><b>{{ item.title }}</b><small>{{ item.details }}</small></span></label></fieldset>
          <div class="suggestion-actions"><button @click="$emit('open-mail',{ id:suggestion.mailId })">{{ t("查看原邮件") }}</button><button @click="dismiss(suggestion)">{{ t("忽略建议") }}</button><button class="confirm" :disabled="!choices[suggestion.mailId] || saving" @click="apply(suggestion)">{{ t("确认更新并添加事项") }}</button></div>
        </div>
      </article>
    </section>

    <section class="pipeline" :aria-label="t('全部申请')">
      <div class="table-tools">
        <label class="job-search">
          <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/></svg>
          <input v-model="filters.query" type="search" :placeholder="t('搜索公司、岗位、地点、备注或邮件')" :aria-label="t('搜索申请')">
        </label>
        <select v-model="filters.location" class="place-filter" :aria-label="t('地点')">
          <option value="">{{ t('全部地点') }}</option>
          <option v-for="[key, name] in locations" :key="key" :value="key">{{ name }}</option>
        </select>
        <select v-model="filters.mail" class="mail-filter" :aria-label="t('关联邮件')">
          <option value="">{{ t('邮件不限') }}</option>
          <option value="linked">{{ t('有关联邮件') }}</option>
          <option value="none">{{ t('无关联邮件') }}</option>
        </select>
        <button class="more-filters" :class="{ selected: more || extraCount }" :aria-expanded="more" @click="more = !more">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 7h4m4 0h10M3 17h10m4 0h4"/><circle cx="9" cy="7" r="2"/><circle cx="15" cy="17" r="2"/></svg>
          {{ t('更多筛选') }}<span v-if="extraCount">{{ extraCount }}</span>
        </button>
        <button class="reset-view" @click="resetView">{{ t('重置') }}</button>
      </div>
      <div v-if="more" class="extra-filters">
        <label>{{ t('起始日期') }}<input v-model="filters.from" class="from" type="date" :max="filters.to || undefined"></label>
        <label>{{ t('结束日期') }}<input v-model="filters.to" class="to" type="date" :min="filters.from || undefined"></label>
        <label>{{ t('最终结果') }}
          <select v-model="filters.outcome" class="outcome-filter" @change="chooseStage(filters.outcome ? 'RESULT' : 'ALL')">
            <option value="">{{ t('全部结果') }}</option>
            <option v-for="result in results" :key="result.key" :value="result.key">{{ t(result.label) }}</option>
          </select>
        </label>
        <label class="missing-date"><input v-model="filters.missing" type="checkbox">{{ t('仅看未填投递日期') }}</label>
      </div>
      <div class="table-meta">
        <span aria-live="polite">{{ t('显示 {count} / {total} 条申请', { count: filtered.length, total: applications.length }) }}</span>
        <span v-if="hasFallback" class="date-note">{{ t('未填投递日期的已投记录按录入时间排序和筛选。') }}</span>
        <div class="order-tools">
          <select :value="sort.key" :aria-label="t('排序依据')" @change="chooseSort($event.target.value)">
            <option v-for="column in sortOptions" :key="column.key" :value="column.key">{{ t(column.label) }}</option>
          </select>
          <button class="direction" @click="toggleSort(sort.key)" :aria-label="t(sort.direction === 'asc' ? '切换为降序' : '切换为升序')">
            {{ sort.direction === 'asc' ? '↑' : '↓' }} {{ t(sort.direction === 'asc' ? '升序' : '降序') }}
          </button>
        </div>
      </div>
      <div v-if="loading" class="empty">{{ t('正在同步申请记录…') }}</div>
      <div v-else-if="!applications.length" class="empty">
        <h3>{{ t('还没有申请记录') }}</h3><button @click="openEditor()">{{ t('记录第一份申请') }}</button>
      </div>
      <div v-else-if="!filtered.length" class="empty">
        <h3>{{ t(invalidRange ? '起始日期不能晚于结束日期' : '没有符合条件的申请') }}</h3>
        <button @click="resetView">{{ t('清除筛选') }}</button>
      </div>
      <div v-else class="table-scroll" tabindex="0" role="region" :aria-label="t('申请列表')">
        <table class="applications" :aria-label="t('申请列表')">
          <thead>
            <tr>
              <th v-for="column in columns" :key="column.key" scope="col" :class="column.key"
                :aria-sort="sort.key !== column.key ? undefined : sort.direction === 'asc' ? 'ascending' : 'descending'">
                <button @click="toggleSort(column.key)">
                  {{ t(column.label) }}
                  <span aria-hidden="true">{{ sort.key === column.key ? (sort.direction === 'asc' ? '↑' : '↓') : '↕' }}</span>
                </button>
              </th>
              <th scope="col" class="actions-col">{{ t('操作') }}</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="item in filtered" :key="item.id">
              <tr class="application-row" :class="{ expanded: expandedId === item.id }">
                <th scope="row" class="company">
                  <button class="row-toggle" :aria-expanded="expandedId === item.id" @click="toggleRow(item)">
                    <svg viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3 5 5-5 5"/></svg>
                    <span>{{ item.company }}</span>
                  </button>
                </th>
                <td class="role"><div>{{ item.role }}
                  <a v-if="item.jobUrl" :href="item.jobUrl" target="_blank" rel="noopener noreferrer" :aria-label="t('岗位页面 ↗')" :title="t('岗位页面 ↗')">↗</a>
                </div></td>
                <td><span class="stage-tag" :class="item.result || item.stage">{{ reviewedProgress(item, dateLocale === 'en-US') || (item.result ? resultLabel(item.result) : stageLabel(item.stage)) }}</span></td>
                <td class="date-cell">
                  <button v-if="submission(item) != null" class="date-edit" :title="t('编辑申请')" @click="openEditor(item)">
                    {{ inputDate(submission(item)) }}
                    <small v-if="item.appliedAt == null">{{ t('录入') }}</small>
                  </button>
                  <span v-else class="dash">—</span>
                </td>
                <td class="location">{{ item.location || '—' }}</td>
                <td class="date-cell">{{ inputDate(item.nextActionAt) || '—' }}</td>
                <td class="mail-cell">
                  <button v-if="item.linkedMails.length" :aria-expanded="expandedId === item.id" :aria-label="item.linkedMails.length + ' ' + t('封关联邮件')" @click="toggleRow(item)">
                    <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="5" width="18" height="14" rx="2"/><path d="m4 6 8 7 8-7"/></svg>
                    {{ item.linkedMails.length }}
                  </button>
                  <span v-else class="dash">0</span>
                </td>
                <td class="actions-col">
                  <button class="edit-app" @click="openEditor(item)" :aria-label="t('编辑申请')" :title="t('编辑申请')">
                    <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m15 5 4 4m-15 11 5-1L21 7a2.8 2.8 0 0 0-4-4L5 15Z"/></svg>
                  </button>
                </td>
              </tr>
              <tr v-if="expandedId === item.id" class="detail-row">
                <td :colspan="columns.length + 1">
                  <div class="row-details">
                    <div class="detail-head">
                      <strong>{{ item.company }} · {{ item.role }}</strong>
                      <button class="advance" @click="advance(item)">{{ nextStage(item.stage) ? t('推进到') + stageLabel(nextStage(item.stage)) : t('编辑结果') }} →</button>
                    </div>
                    <p v-if="item.notes" class="notes">{{ item.notes }}</p>
                    <div class="record-times">
                      <span v-if="item.appliedAt != null">{{ t('投递时间') }} {{ submissionTime(item.appliedAt) }}</span>
                      <span v-if="item.createdAt">{{ t('录入时间') }} {{ formatDate(item.createdAt) }}</span>
                      <span v-if="item.updatedAt">{{ t('上次更新') }} {{ formatDate(item.updatedAt) }}</span>
                      <a v-if="item.jobUrl" :href="item.jobUrl" target="_blank" rel="noopener noreferrer">{{ t('岗位页面 ↗') }}</a>
                    </div>
                    <div v-if="item.linkedMails.length" class="linked-mails">
                      <button v-for="mail in item.linkedMails" :key="mail.id" @click="$emit('open-mail',{ id: mail.id })">
                        <span>✉　{{ mail.subject || t('无主题') }}</span><small>{{ formatDate(mail.receivedAt) }} ↗</small>
                      </button>
                    </div>
                  </div>
                </td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </section>

    <Teleport to="body"><div v-if="editor" class="modal-backdrop" @mousedown.self="closeEditor"><section class="editor" role="dialog" aria-modal="true" aria-labelledby="career-editor-title"><header><div><span class="eyebrow">APPLICATION RECORD</span><h3 id="career-editor-title">{{ editing ? t("编辑申请") : t("新增申请") }}</h3></div><button :aria-label="t('关闭')" @click="closeEditor">×</button></header>
      <form @submit.prevent="save">
        <label>{{ t("公司") }}<input v-model="draft.company" maxlength="200" required :placeholder="t('例如：OpenAI')"></label>
        <label>{{ t("岗位") }}<input v-model="draft.role" maxlength="300" required :placeholder="t('例如：Software Engineer Intern')"></label>
        <label>{{ t("申请阶段") }}<select v-model="draft.stage"><option v-for="stage in stages" :key="stage.key" :value="stage.key">{{ t(stage.label) }}</option></select></label>
        <label v-if="draft.stage === 'RESULT'">{{ t("最终结果") }}<select v-model="draft.result" required><option value="">{{ t("请选择") }}</option><option v-for="item in results" :key="item.key" :value="item.key">{{ t(item.label) }}</option></select></label>
        <label>{{ t("地点") }}<input v-model="draft.location" maxlength="300" :placeholder="t('城市 / Remote（可选）')"></label>
        <label>{{ t("申请日期") }}<input v-model="draft.appliedDate" type="date"></label><label>{{ t("下一步日期") }}<input v-model="draft.nextDate" type="date"></label>
        <label class="wide">{{ t("岗位链接") }}<input v-model="draft.jobUrl" type="url" maxlength="2048" placeholder="https://..."></label>
        <label class="wide">{{ t("备注") }}<textarea v-model="draft.notes" rows="4" maxlength="4000" :placeholder="t('联系人、准备重点、进展说明…')"></textarea></label>
        <section v-if="editing?.linkedMails.length" class="editor-linked-mails wide" :aria-label="t('关联邮件')">
          <h4>{{ t("关联邮件") }} <small>{{ editing.linkedMails.length }}</small></h4>
          <p>{{ t("更改或解除关联只调整邮件归属，不会更改申请阶段或已有准备任务。") }}</p>
          <article v-for="mail in editing.linkedMails" :key="mail.id" class="editor-mail">
            <button type="button" class="editor-mail-subject" @click="$emit('open-mail', { id: mail.id })"><b>{{ mail.subject }}</b><small>{{ formatDate(mail.receivedAt) }}</small></button>
            <div class="mail-link-actions"><button type="button" :disabled="saving || editorStale" @click="openMailLink(mail)">{{ t("更改关联") }}</button><button type="button" :disabled="saving || editorStale" @click="unlinkMail(mail)">{{ t("解除关联") }}</button></div>
            <div v-if="linkMailId === mail.id" class="mail-link-editor">
              <label>{{ t("关联到申请") }}<select v-model="linkTargetId" :disabled="saving || editorStale"><option value="">{{ t("请手动选择公司与岗位") }}</option><option v-for="item in linkTargets" :key="item.id" :value="item.id">{{ item.company }} · {{ item.role }} · {{ stageLabel(item.stage) }}</option></select></label>
              <div class="mail-link-actions"><button type="button" :disabled="saving" @click="closeMailLink">{{ t("取消") }}</button><button type="button" class="primary" :disabled="!linkTargetId || saving || editorStale" @click="moveMail(mail)">{{ t("确认更改关联") }}</button></div>
            </div>
          </article>
        </section>
        <p v-if="linkError" class="modal-error" role="alert">{{ t(linkError) }}</p>
        <p v-if="editorStale" class="modal-error" role="alert">{{ t("申请记录已变化，草稿已保留。请关闭并重新打开申请后重试。") }}</p>
        <p v-if="modalError" class="modal-error" role="alert">{{ t(modalError) }}</p>
        <div class="form-actions wide"><button v-if="editing" type="button" class="delete" :disabled="saving || editorStale" @click="remove">{{ t("删除记录") }}</button><button type="button" @click="closeEditor">{{ t("取消") }}</button><button class="primary" :disabled="saving || editorStale" type="submit">{{ saving ? t("保存中…") : t("保存申请") }}</button></div>
      </form>
    </section></div></Teleport>
  </section>
</template>

<script setup>
import { downloadApplications, reviewedProgress } from '../utils/applicationExport.js'
import { applicationRows, initialFilters, initialSort, inputDate, submission } from '../utils/applicationRows.js'
import { useI18n } from '../i18n/index.js'

import axios from 'axios'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
const { t, dateLocale } = useI18n()
defineEmits(['open-mail'])
const stages=[{key:'PREPARING',label:'准备',icon:'◌'},{key:'APPLIED',label:'已投',icon:'↗'},{key:'ASSESSMENT',label:'笔试',icon:'⌨'},{key:'INTERVIEW',label:'面试',icon:'◉'},{key:'RESULT',label:'结果',icon:'✓'}]
const results=[{key:'OFFER',label:'Offer'},{key:'REJECTED',label:'未通过'},{key:'WITHDRAWN',label:'已撤回'},{key:'OTHER',label:'其他结果'}]
const applications=ref([]),suggestions=ref([]),stageCounts=ref({}),analysis=ref({status:'IDLE',total:0,processed:0,failed:0}),loading=ref(true),saving=ref(false),error=ref(''),filter=ref('ALL'),editor=ref(false),editing=ref(null),modalError=ref('')
const explicitChoices=reactive({}),preparations=reactive({}),draft=reactive({company:'',role:'',stage:'PREPARING',result:'',location:'',jobUrl:'',notes:'',appliedDate:'',nextDate:''})
const linkMailId=ref(null),linkTargetId=ref(''),linkError=ref(''),editorStale=ref(false)
let timer,refreshTimer,mounted=false,loadSequence=0
const columns = [
  { key: 'company', label: '公司' }, { key: 'role', label: '岗位' },
  { key: 'stage', label: '阶段' }, { key: 'appliedAt', label: '投递日期', desc: true },
  { key: 'location', label: '地点' }, { key: 'nextActionAt', label: '下一步' },
  { key: 'linkedMails', label: '邮件', desc: true }
]
const sortOptions = [...columns, { key: 'createdAt', label: '录入时间', desc: true }, { key: 'updatedAt', label: '上次更新', desc: true }]
const stageKeys = stages.map(stage => stage.key)
const filters = reactive(initialFilters())
const sort = reactive(initialSort())
const expandedId = ref(null), more = ref(false)
const extraCount = computed(() => [filters.outcome, filters.from, filters.to, filters.missing].filter(Boolean).length)
const invalidRange = computed(() => filters.from && filters.to && filters.from > filters.to)
const locations = computed(() => {
  const names = new Map()
  for (const item of applications.value) {
    const name = item.location?.trim()
    if (name) names.set(name.toLowerCase(), name)
  }
  if (filters.location && !names.has(filters.location)) names.set(filters.location,filters.location)
  return [...names].sort((a,b) => a[1].localeCompare(b[1], dateLocale.value))
})
const filtered = computed(() => applicationRows(applications.value, filter.value, filters, sort, dateLocale.value, stageKeys))
const hasFallback = computed(() => filtered.value.some(item => item.appliedAt == null && submission(item) != null))
function chooseStage(key) {
  filter.value = key
  if (key !== 'RESULT') filters.outcome = ''
}
function chooseSort(key) {
  sort.key = key
  sort.direction = sortOptions.find(option => option.key === key)?.desc ? 'desc' : 'asc'
}
function toggleSort(key) {
  if (key !== sort.key) chooseSort(key)
  else sort.direction = sort.direction === 'asc' ? 'desc' : 'asc'
}
function toggleRow(item) {
  expandedId.value = expandedId.value === item.id ? null : item.id
}
function resetView() {
  filter.value = 'ALL'
  Object.assign(filters, initialFilters())
  Object.assign(sort, initialSort())
  more.value = false
  expandedId.value = null
}
const linkTargets=computed(()=>applications.value.filter(item=>item.id!==editing.value?.id))
const choices=computed(()=>Object.fromEntries(suggestions.value.map(item=>[item.mailId,validExplicitChoice(item)?explicitChoices[item.mailId].applicationId:suggestedApplicationId(item)])))
function applicationIdentity(item){return JSON.stringify([item.company.trim().toLowerCase(),item.role.trim().toLowerCase()])}
function suggestionCompany(item){return (item.company||'').trim().toLowerCase()}
function suggestedApplicationId(item){return applications.value.some(app=>app.id===item.matchedApplicationId)?item.matchedApplicationId:''}
function validExplicitChoice(item){
  const choice=explicitChoices[item.mailId]
  if(!choice||choice.company!==suggestionCompany(item))return false
  if(!choice.applicationId)return true
  const app=applications.value.find(app=>app.id===choice.applicationId)
  return !!app&&choice.identity===applicationIdentity(app)
}
function chooseApplication(item,applicationId){
  const app=applications.value.find(app=>app.id===applicationId)
  explicitChoices[item.mailId]={applicationId:app?.id||'',identity:app?applicationIdentity(app):'',company:suggestionCompany(item)}
}
function exportAll() {
  if (loading.value || saving.value || error.value || !applications.value.length) return
  try {
    downloadApplications(applications.value, dateLocale.value === 'en-US')
  } catch {
    ElMessage.error(t('导出失败，请重试。'))
  }
}
function stageLabel(key){return t(stages.find(item=>item.key===key)?.label||key)} function resultLabel(key){return t(results.find(item=>item.key===key)?.label||key)}
function nextStage(key){const index=stages.findIndex(item=>item.key===key);return index>=0&&index<stages.length-1?stages[index+1].key:null}
function message(error){return t(error.response?.data?.message||error.message||'请求失败')}
async function load(){
  const sequence=++loadSequence
  try{
    const {data}=await axios.get('/api/job-applications',{timeout:15000})
    if(!mounted||sequence!==loadSequence)return
    applications.value=data.applications||[];suggestions.value=data.suggestions||[];stageCounts.value=data.stageCounts||{};analysis.value=data.analysis||analysis.value;error.value=''
    const activeIds=new Set(suggestions.value.map(item=>String(item.mailId)))
    for(const id of Object.keys(explicitChoices))if(!activeIds.has(id))delete explicitChoices[id]
    for(const id of Object.keys(preparations))if(!activeIds.has(id))delete preparations[id]
    for(const item of suggestions.value){
      if(!validExplicitChoice(item))delete explicitChoices[item.mailId]
      if(!(item.mailId in preparations))preparations[item.mailId]=item.preparations.map((_,i)=>i)
    }
  }catch(e){if(mounted&&sequence===loadSequence)error.value=message(e)}
  finally{if(mounted&&sequence===loadSequence)loading.value=false}
}
async function startAnalysis(){try{analysis.value=(await axios.post('/api/job-applications/analysis',null,{timeout:15000})).data;if(mounted && analysis.value.status==='RUNNING')poll()}catch(e){ElMessage.error(message(e))}}
function poll(){clearInterval(timer);timer=setInterval(async()=>{await load();if(analysis.value.status!=='RUNNING'){clearInterval(timer);timer=null;if(analysis.value.failed)ElMessage.warning(t("{v0} 封邮件暂未完成分析", { v0: analysis.value.failed }))}},1800)}
function openEditor(item=null){editing.value=item;Object.assign(draft,{company:item?.company||'',role:item?.role||'',stage:item?.stage||'PREPARING',result:item?.result||'',location:item?.location||'',jobUrl:item?.jobUrl||'',notes:item?.notes||'',appliedDate:inputDate(item?.appliedAt),nextDate:inputDate(item?.nextActionAt)});modalError.value='';linkError.value='';editorStale.value=false;closeMailLink();editor.value=true}
function closeEditor(){if(!saving.value)editor.value=false} function dateValue(v){return v?new Date(v+'T12:00:00').getTime():null}
async function save(){if(saving.value||editorStale.value)return;saving.value=true;modalError.value='';const payload={company:draft.company.trim(),role:draft.role.trim(),stage:draft.stage,result:draft.stage==='RESULT'?draft.result:null,location:draft.location.trim(),jobUrl:draft.jobUrl.trim(),notes:draft.notes.trim(),appliedAt:editing.value && draft.appliedDate===inputDate(editing.value.appliedAt) ? editing.value.appliedAt : dateValue(draft.appliedDate),nextActionAt:dateValue(draft.nextDate),version:editing.value?.version??null};try{if(editing.value)await axios.put('/api/job-applications/'+editing.value.id,payload,{timeout:15000});else await axios.post('/api/job-applications',payload,{timeout:15000});editor.value=false;ElMessage.success(t("申请记录已保存"));await load()}catch(e){modalError.value=message(e);if(e.response?.status===409){editorStale.value=true;await load()}}finally{saving.value=false}}
async function remove(){if(saving.value||editorStale.value)return;try{await ElMessageBox.confirm(t("删除这条申请记录？已创建的准备任务会保留。"),t("删除申请"),{type:'warning',confirmButtonText:t('确认删除'),cancelButtonText:t('取消')});saving.value=true;await axios.delete('/api/job-applications/'+editing.value.id,{params:{version:editing.value.version}});editor.value=false;ElMessage.success(t("申请记录已删除"));await load()}catch(e){if(e!=='cancel'&&e!=='close')modalError.value=message(e)}finally{saving.value=false}}
function openMailLink(mail){linkMailId.value=mail.id;linkTargetId.value='';linkError.value=''}
function closeMailLink(){linkMailId.value=null;linkTargetId.value=''}
function acceptLinkChange(source,target){
  applications.value=applications.value.map(item=>item.id===source.id?source:item.id===target?.id?target:item)
  editing.value=source
}
async function handleLinkError(e){
  linkError.value=e.response?.data?.message||e.message||'请求失败'
  if(e.response?.status===409){editorStale.value=true;await load()}
}
async function moveMail(mail){
  const target=linkTargets.value.find(item=>item.id===linkTargetId.value)
  if(!target||saving.value||editorStale.value)return
  saving.value=true;linkError.value=''
  try{
    const {data}=await axios.put(`/api/job-applications/${editing.value.id}/mails/${mail.id}`,{targetApplicationId:target.id,applicationVersion:editing.value.version,targetApplicationVersion:target.version},{timeout:15000})
    acceptLinkChange(data.source,data.target);closeMailLink();ElMessage.success(t('邮件关联已更改'));await load()
  }catch(e){await handleLinkError(e)}finally{saving.value=false}
}
async function unlinkMail(mail){
  if(saving.value||editorStale.value)return
  saving.value=true;linkError.value=''
  try{
    await ElMessageBox.confirm(t('解除这封邮件与当前申请的关联？申请阶段和已有准备任务会保留。'),t('解除邮件关联'),{type:'warning',confirmButtonText:t('确认解除'),cancelButtonText:t('取消')})
    const {data}=await axios.delete(`/api/job-applications/${editing.value.id}/mails/${mail.id}`,{params:{version:editing.value.version},timeout:15000})
    acceptLinkChange(data);if(linkMailId.value===mail.id)closeMailLink();ElMessage.success(t('邮件关联已解除'));await load()
  }catch(e){if(e!=='cancel'&&e!=='close')await handleLinkError(e)}finally{saving.value=false}
}
function advance(item) {
  openEditor(item)
  if (nextStage(item.stage)) {
    draft.stage = nextStage(item.stage)
    draft.result = ''
  }
}
async function apply(suggestion){const app=applications.value.find(item=>item.id===choices.value[suggestion.mailId]);if(!app||saving.value)return;saving.value=true;try{const {data}=await axios.post(`/api/job-applications/suggestions/${suggestion.mailId}/apply`,{applicationId:app.id,applicationVersion:app.version,suggestionVersion:suggestion.version,preparationIndexes:preparations[suggestion.mailId]||[]},{timeout:20000});ElMessage.success(t("阶段已更新，并新增 {v0} 项准备任务", { v0: data.tasksCreated }));await load()}catch(e){ElMessage.error(message(e));await load()}finally{saving.value=false}}
async function dismiss(suggestion){try{await axios.post(`/api/job-applications/suggestions/${suggestion.mailId}/dismiss`,null,{params:{version:suggestion.version},timeout:15000});await load()}catch(e){ElMessage.error(message(e))}}
function submissionTime(value) {
  // The date-only editor uses local noon as a placeholder.
  return dateValue(inputDate(value)) === value ? inputDate(value) : formatDate(value)
}
function formatDate(v){return v?new Date(v).toLocaleString(dateLocale.value,{year:'numeric',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit'}):t("时间未知")}
function refreshApplications() {
  if (document.hidden || !mounted || editor.value || saving.value || loading.value || timer != null) return
  return load()
}
onMounted(async()=>{
  mounted=true
  refreshTimer=setInterval(refreshApplications,30000)
  document.addEventListener('visibilitychange',refreshApplications)
  await load()
  if(mounted) await startAnalysis()
})
onBeforeUnmount(()=>{
  mounted=false
  clearInterval(timer)
  clearInterval(refreshTimer)
  document.removeEventListener('visibilitychange',refreshApplications)
})
</script>

<style scoped>
.match-hint{margin:0;color:var(--space-amber);font-size:12px}.editor-linked-mails{min-width:0;margin-top:4px;padding-top:16px;border-top:1px solid var(--space-line)}.editor-linked-mails h4{margin:0 0 6px;font-size:16px}.editor-linked-mails h4 small{color:var(--space-muted)}.editor-linked-mails>p{margin:0 0 14px;color:var(--space-muted);font-size:12px;line-height:1.6}.editor-mail{padding:12px 0;border-top:1px solid var(--space-line)}.editor button{border:0;cursor:pointer;font:inherit}.editor button:disabled{opacity:.5;cursor:not-allowed}.editor-mail-subject{display:grid;gap:4px;width:100%;padding:0;color:var(--space-link);background:transparent;text-align:left;overflow-wrap:anywhere}.editor-mail-subject small{color:var(--space-muted);font-size:11px}.mail-link-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;gap:8px;margin-top:10px}.mail-link-actions button{padding:8px 11px;border-radius:9px;color:var(--space-link);background:var(--space-control);font-size:12px}.mail-link-actions .primary{color:var(--space-text);background:#2870df}.mail-link-editor{margin-top:12px;padding:12px;border-radius:12px;background:var(--space-panel)}
.career-center{max-width:1460px;margin:0 auto;padding:38px 54px 90px;color:var(--space-text)}.career-intro,.section-heading{display:flex;justify-content:space-between;align-items:flex-end;gap:24px}.career-intro h2{margin:5px 0 4px;font-size:42px;letter-spacing:-.055em}.career-intro p,.section-heading p{margin:0;color:var(--space-muted)}.eyebrow{color:var(--space-link);font-size:11px;font-weight:900;letter-spacing:.18em}.header-actions{display:flex;gap:10px}.career-center button,.career-center select,.career-center input,.career-center textarea{font:inherit}.career-center button{border:0;cursor:pointer}.primary,.analyze{padding:13px 20px;border-radius:15px;font-weight:800}.primary{color:var(--space-text);background:linear-gradient(135deg,#2c75ff,#194dc2);box-shadow:0 12px 28px #01071640}.analyze{color:var(--space-link);background:var(--space-control);box-shadow:inset 0 0 0 1px #9bd4ff21}.stage-strip{display:grid;grid-template-columns:repeat(6,1fr);gap:8px;margin:30px 0;padding:8px;border-radius:24px;background:var(--space-soft)}.stage-strip button{display:flex;align-items:center;justify-content:center;gap:9px;padding:13px 8px;border-radius:17px;color:var(--space-muted);background:transparent}.stage-strip button.active{color:var(--space-link);background:var(--space-selected);box-shadow:0 8px 24px #01071640}.stage-strip small{display:grid;place-items:center;min-width:22px;height:22px;border-radius:99px;background:var(--space-soft);font-weight:800}.mail-suggestions{margin:0 0 34px;padding:26px;border:1px solid var(--space-line);border-radius:30px;background:linear-gradient(140deg,var(--space-raised),var(--space-soft));box-shadow:0 18px 48px #01071640}.section-heading h3{margin:3px 0 0;font-size:26px}.suggestion-count{display:grid;place-items:center;width:45px;height:45px;border-radius:50%;color:var(--space-text);background:#3279ec;font-size:20px;font-weight:900}.suggestion-card{display:grid;grid-template-columns:1.2fr .9fr;gap:22px;margin-top:18px;padding:22px;border-radius:24px;background:var(--space-panel);box-shadow:0 10px 25px #01071640}.suggestion-main{display:flex;gap:15px}.mail-badge{display:grid;place-items:center;flex:0 0 48px;height:48px;border-radius:15px;color:var(--space-text);background:#397ce8}.suggestion-main small{color:var(--space-muted)}.suggestion-main h4{margin:4px 0 10px;font-size:18px}.suggestion-main p{margin:0;color:var(--space-text);line-height:1.6}.suggestion-main blockquote{margin:14px 0 0;padding:10px 13px;border-left:3px solid #8db4f3;color:var(--space-muted);background:var(--space-raised);font-size:12px}.suggestion-decision{display:grid;gap:12px;padding-left:22px;border-left:1px solid var(--space-line)}.proposed{display:grid;gap:2px}.proposed span,.suggestion-decision>label{color:var(--space-muted);font-size:11px;font-weight:800}.proposed b{font-size:20px}.proposed small{color:var(--space-muted)}.suggestion-decision select{width:100%;margin-top:5px;padding:10px;border:1px solid var(--space-line);border-radius:11px;background:var(--space-field)}.suggestion-decision fieldset{display:grid;gap:7px;padding:0;border:0}.suggestion-decision legend{margin-bottom:7px;color:var(--space-muted);font-size:11px;font-weight:800}.suggestion-decision fieldset label{display:flex;align-items:flex-start;gap:8px}.suggestion-decision fieldset span{display:grid}.suggestion-decision fieldset small{color:var(--space-muted)}.suggestion-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;gap:8px}.suggestion-actions button{padding:9px 12px;border-radius:10px;color:var(--space-muted);background:var(--space-control)}.suggestion-actions .confirm{color:var(--space-text);background:#2870df}.empty{display:grid;place-items:center;min-height:300px;padding:30px;border:1px solid var(--space-line);border-radius:28px;color:var(--space-muted);background:var(--space-panel);text-align:center}.empty>span{font-size:42px}.empty h3{margin:8px}.empty p{margin:0 0 15px}.empty button,.notice button{color:var(--space-link);background:transparent;font-weight:800}.notice{padding:13px;border-radius:14px;color:var(--space-red);background:var(--space-red-bg)}.modal-backdrop{position:fixed;inset:0;z-index:2000;display:grid;place-items:center;padding:20px;background:#010815bf;backdrop-filter:blur(9px)}.editor{width:min(720px,100%);max-height:92vh;overflow:auto;padding:28px;border-radius:28px;background:var(--space-panel);box-shadow:0 35px 90px #01071640}.editor>header{display:flex;justify-content:space-between;align-items:flex-start}.editor h3{margin:4px 0 22px;font-size:29px}.editor>header button{font-size:28px;background:transparent}.editor form{display:grid;grid-template-columns:1fr 1fr;gap:15px}.editor label{display:grid;gap:6px;color:var(--space-muted);font-size:12px;font-weight:800}.editor input,.editor select,.editor textarea{width:100%;box-sizing:border-box;padding:12px;border:1px solid var(--space-line);border-radius:12px;background:var(--space-field);color:var(--space-text)}.wide{grid-column:1/-1}.form-actions{display:flex;justify-content:flex-end;gap:9px}.form-actions button{padding:11px 16px;border-radius:11px}.form-actions .delete{margin-right:auto;color:var(--space-red);background:var(--space-red-bg)}.modal-error{grid-column:1/-1;margin:0;color:var(--space-red)}.career-center button:disabled{opacity:.5;cursor:wait}@media(max-width:1000px){.suggestion-card{grid-template-columns:1fr}.suggestion-decision{padding:14px 0 0;border-left:0;border-top:1px solid var(--space-line)}}@media(max-width:700px){.career-center{padding:24px 15px 80px}.career-intro{align-items:flex-start;flex-direction:column}.career-intro h2{font-size:32px}.stage-strip{grid-template-columns:repeat(3,1fr)}.editor form{grid-template-columns:1fr}.wide{grid-column:1}.header-actions{width:100%}.header-actions button{flex:1}}

.career-center { padding: 20px 0 60px; }
.header-actions { flex-shrink: 0; }
.stage-strip { margin: 24px 0 20px; }
.pipeline {
  --ink: var(--space-text); --subtle: var(--space-muted); --rule: var(--space-line); --accent: var(--space-link);
  border-radius: 22px; background: var(--space-panel); color: var(--ink);
  box-shadow: 0 10px 38px #01071640; border: 1px solid var(--space-line);
  font-size: 14px; min-width: 0;
}
.pipeline svg { width: 17px; height: 17px; fill: none; stroke: currentColor; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; flex: none; }
.pipeline button { padding: 0; color: var(--accent); background: transparent; font-weight: 650; }
.pipeline button:focus-visible, .table-scroll:focus-visible { outline: 2px solid var(--space-link); outline-offset: -2px; }
.pipeline a { color: var(--accent); text-decoration: none; font-weight: 700; }
.pipeline a:hover, .pipeline .reset-view:hover, .advance:hover { text-decoration: underline; }
.table-tools, .extra-filters, .table-meta, .order-tools, .detail-head, .record-times { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.table-tools { padding: 18px 20px 0; }
.pipeline select, .pipeline input:not([type=checkbox]), .pipeline .more-filters {
  height: 40px; min-width: 0; border-radius: 11px; padding: 0 11px;
  border: 1px solid var(--space-line); background: var(--space-field); color: var(--space-text); outline-offset: 1px;
}
.pipeline select { cursor: pointer; max-width: 200px; text-overflow: ellipsis; }
.pipeline input:focus, .pipeline select:focus { outline: 2px solid var(--space-link); }
.job-search { flex: 1 1 280px; position: relative; min-width: 0; }
.pipeline .job-search input[type=search] { width: 100%; padding-left: 38px; background: var(--space-field); }
.job-search input::placeholder { color: var(--space-muted); }
.job-search svg { position: absolute; top: 11px; left: 13px; color: var(--space-muted); }
.pipeline .more-filters { display: inline-flex; align-items: center; justify-content: center; gap: 7px; }
.pipeline .more-filters.selected, .pipeline .more-filters:hover { color: var(--accent); background: var(--space-selected); border-color: var(--space-line); }
.pipeline .reset-view { min-height: 38px; padding: 0 6px; }
.extra-filters { margin: 14px 20px 0; padding: 14px; gap: 14px; border-radius: 12px; background: var(--space-raised); align-items: end; }
.extra-filters label { display: grid; gap: 6px; font-size: 13px; color: var(--subtle); }
.extra-filters .missing-date { display: flex; align-items: center; height: 40px; cursor: pointer; }
.missing-date input { margin: 0; width: 16px; height: 16px; accent-color: var(--accent); }
.table-meta { padding: 12px 20px; font-size: 13px; color: var(--subtle); }
.table-meta > span:first-child { font-weight: 700; color: var(--space-text); }
.date-note { flex: 1 1 250px; line-height: 1.45; }
.order-tools { margin-left: auto; flex-wrap: nowrap; gap: 6px; }
.order-tools select, .order-tools .direction { border: 0; border-radius: 8px; padding: 0 6px; height: 32px; background: var(--space-field); color: var(--space-link); }
.order-tools .direction { padding: 0 10px; }
.table-scroll { container-type: inline-size; width: 100%; overflow: auto; max-height: max(420px, 66vh); border-radius: 0 0 22px 22px; }
.applications { border-spacing: 0; width: 100%; min-width: 965px; table-layout: fixed; text-align: left; }
.applications th, .applications td { text-align: left; padding: 12px 10px; border-bottom: 1px solid var(--rule); overflow-wrap: anywhere; }
.applications thead th { background: var(--space-raised); position: sticky; z-index: 2; top: 0; border-top: 1px solid var(--rule); font-size: 13px; color: var(--space-muted); padding-block: 0; }
.applications thead button { white-space: nowrap; display: flex; gap: 6px; width: 100%; align-items: center; min-height: 44px; color: inherit; }
.applications thead button span { color: var(--space-muted); }
.applications thead [aria-sort] button, .applications thead [aria-sort] span, .applications thead button:hover { color: var(--accent); }
.applications .company { width: 19%; padding-left: 18px; position: sticky; left: 0; }
.applications thead .company { z-index: 3; }
.applications .stage { width: 140px; }
.applications .appliedAt, .applications .nextActionAt { width: 116px; }
.applications .location { width: 13%; }
.applications .linkedMails { width: 88px; }
.applications .actions-col { text-align: center; width: 78px; padding-inline: 4px; }
.application-row { background: var(--space-panel); line-height: 1.45; }
.application-row:hover, .application-row.expanded { background: var(--space-hover); }
.application-row .company { z-index: 1; background: inherit; }
.applications .row-toggle { width: 100%; display: flex; gap: 8px; align-items: center; color: var(--ink); font-weight: 750; text-align: left; min-height: 32px; }
.row-toggle span { min-width: 0; }
.row-toggle svg { width: 14px; height: 14px; color: var(--space-muted); }
.row-toggle:hover span, .row-toggle[aria-expanded=true] span { color: var(--accent); }
.row-toggle[aria-expanded=true] svg { transform: rotate(90deg); color: var(--accent); }
.applications .role a { padding: 3px; }
.applications .location, .date-cell { color: var(--space-muted); }
.date-cell { font-variant-numeric: tabular-nums; font-size: 13px; }
.applications .date-edit { text-align: left; color: inherit; font-weight: 500; min-height: 32px; }
.date-edit:hover { color: var(--accent); }
.date-edit small { display: block; font-size: 11px; color: var(--space-muted); }
.stage-tag { display: inline-block; font-size: 12px; line-height: 1.5; font-weight: 700; padding: 4px 10px; border-radius: 9px; background: var(--space-soft); color: var(--space-muted); }
.APPLIED { color: var(--space-link); background: var(--space-soft); }
.ASSESSMENT { color: var(--space-amber); background: var(--space-amber-bg); }
.INTERVIEW { color: var(--space-violet); background: var(--space-violet-bg); }
.OFFER { color: var(--space-green); background: var(--space-green-bg); }
.REJECTED { color: var(--space-red); background: var(--space-red-bg); }
.applications .edit-app, .mail-cell button { display: inline-flex; justify-content: center; align-items: center; gap: 6px; padding: 8px; border-radius: 9px; }
.applications .edit-app { color: var(--space-link); }
.applications .edit-app:hover, .mail-cell button:hover { background: var(--space-hover); color: var(--accent); }
.dash { color: var(--space-muted); padding-left: 8px; }
.applications .detail-row td { padding: 0; background: var(--space-raised); }
.row-details { position: sticky; left: 0; width: 100%; max-width: 100cqw; box-sizing: border-box; padding: 16px 24px 20px; }
.detail-head, .linked-mails button { justify-content: space-between; }
.record-times { font-size: 12px; color: var(--subtle); margin-top: 8px; }
.notes { white-space: pre-wrap; margin: 12px 0; line-height: 1.55; }
.linked-mails { display: grid; gap: 5px; margin-top: 12px; }
.linked-mails button { display: flex; gap: 8px; padding: 10px 12px; text-align: left; border-radius: 10px; background: var(--space-control); }
.linked-mails button:hover { box-shadow: inset 0 0 0 1px #01071640; }
.linked-mails small { color: var(--subtle); white-space: nowrap; }
.pipeline .empty { min-height: 180px; }
@media(max-width: 1020px) {
  .career-intro { flex-wrap: wrap; gap: 14px; }
  .stage-strip { grid-template-columns: repeat(3,minmax(0,1fr)); }
  .stage-strip button { gap: 5px; font-size: 13px; }
  .applications .company { width: 154px; box-shadow: 3px 0 6px #01071640; padding-left: 10px; }
  .row-details { padding-inline: 14px; }
}
@media(max-width: 760px) {
  .career-center { padding-top: 6px; }
  .stage-strip { padding: 5px; gap: 3px; margin: 16px 0; }
  .stage-strip button { padding: 10px 3px; flex-wrap: wrap; }
  .stage-strip button span { display: none; }
  .header-actions button { font-size: 14px; padding: 10px; }
  .table-tools { padding: 14px 12px 0; display: grid; grid-template-columns: 1fr 1fr; }
  .job-search { grid-column: 1 / -1; }
  .table-tools select { max-width: 100%; width: 100%; }
  .table-meta { padding: 10px 12px; gap: 6px; }
  .date-note { order: 3; flex-basis: 100%; }
  .extra-filters { margin: 8px 12px; }
  .extra-filters label { min-width: 0; width: 100%; }
  .extra-filters select, .extra-filters input[type=date] { max-width: 100%; width: 100%; }
  .row-details { padding: 12px 14px; }
  .applications { width: 100%; min-width: 0; }
  .applications .location { width: 116px; }
  .linked-mails button { flex-direction: column; }
  .applications .company { width: 108px; padding-inline: 6px; }
  .applications .row-toggle { gap: 3px; }
  .applications .role { width: max(140px, calc(100cqw - 208px)); padding-inline: 8px; }
  .applications .stage, .applications td:nth-child(3) { width: 100px; padding-inline: 6px; }
  .stage-tag { padding: 4px 7px; font-size: 11px; }
  .applications th, .applications td { padding-block: 9px; }
  .applications thead th { padding-block: 0; }
  .mail-suggestions { padding: 14px; }
  .suggestion-card { padding: 12px; grid-template-columns: minmax(0,1fr); }
  .suggestion-main { overflow-wrap: anywhere; }
}
.career-intro { flex-wrap: wrap; }
.career-intro > :first-child { flex: 1 1 340px; }
.career-intro .header-actions { flex-wrap: wrap; max-width: 100%; }
.header-actions .export-xlsx {
  display: inline-flex; align-items: center; justify-content: center; gap: 6px;
  border: 1px solid #39867b; border-radius: 14px; background: var(--space-green-bg);
  color: var(--space-green); padding: 10px 14px; font-weight: 700; white-space: nowrap;
}
.export-xlsx:enabled:hover { border-color: currentColor; }
.export-xlsx:disabled { opacity: .55; cursor: not-allowed; }
@media (max-width: 1000px) {
  .career-intro > :first-child { flex: auto; }
  .career-intro .header-actions { width: 100%; }
}
@media (max-width: 600px) { .header-actions .export-xlsx { flex-basis: 100%; } }
</style>
