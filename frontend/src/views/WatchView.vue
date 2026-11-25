<template>
  <div class="watch-page">
    <!-- 氛围光：封面虚化铺满背景 -->
    <div class="ambient" :style="cover ? { backgroundImage: `url(${cover})` } : null"></div>
    <div class="ambient-mask"></div>

    <header class="watch-head">
      <div class="wh-left">
        <router-link class="wh-back" :to="'/anime/' + id" title="返回番剧详情">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M15 5l-7 7 7 7" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/></svg>
        </router-link>
        <div class="wh-title">
          <h1>{{ animeName || '观看' }}</h1>
          <div v-if="activeResult" class="wh-meta">
            <span v-if="activeResult.ruleName" class="wh-src">{{ activeResult.ruleName }}</span>
            <span v-if="currentEpName" class="wh-ep">{{ currentEpName }}</span>
            <span class="wh-name" :title="currentLabel">{{ activeResult.name }}</span>
          </div>
        </div>
      </div>
      <form class="wh-search" @submit.prevent="doSearch(false)">
        <svg class="wh-search-ico" viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="6.5" fill="none" stroke="currentColor" stroke-width="2"/><path d="M16 16l4 4" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>
        <input v-model="keyword" placeholder="换个名字重新搜索片源" />
        <button type="submit" :disabled="searching">{{ searching ? '搜索中…' : '搜索' }}</button>
      </form>
    </header>

    <div class="watch-main">
      <div class="stage">
        <div ref="playerShell" class="player-shell" :class="{'controls-hidden': !controlsVisible, paused: !playing}"
             tabindex="0" @keydown="onKeydown" @mousemove="showControls" @mouseleave="onLeavePlayer">
          <video ref="videoEl" class="player" playsinline preload="none"
                 @error="onPlayError" @loadedmetadata="onLoadedMeta" @durationchange="onDurationChange"
                 @timeupdate="onTimeUpdate" @progress="onProgress" @waiting="onWaiting"
                 @playing="onPlaying" @play="onPlay" @pause="onPause" @ended="onEnded"
                 @click="togglePlay"></video>

          <!-- 顶部标题条：跟控制条一起显隐，全屏时也知道在看什么 -->
          <div class="cp-top">
            <span class="cp-top-title">{{ animeName }}</span>
            <span v-if="currentEpName" class="cp-top-ep">{{ currentEpName }}</span>
          </div>

          <!-- 暂停时画面中央的大播放键 -->
          <Transition name="zoom">
            <button v-if="showBigPlay" class="big-play" aria-label="播放" @click="togglePlay">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5 19 12 8.5 18.5z" fill="currentColor"/></svg>
            </button>
          </Transition>

          <div v-if="buffering" class="buffering"><span class="spinner"></span></div>
          <Transition name="fade">
            <div v-if="playerHint" class="player-hint">
              <span class="hint-dot"></span>{{ playerHint }}
            </div>
          </Transition>
          <!-- 续播提示：进来已自动跳到上次进度，左下角留一个「从头播放」的出口，5 秒后自动消失 -->
          <Transition name="fade">
            <div v-if="resumeTipOpen" class="resume-tip">
              <span class="tip-text">⏱ 上次看到 <b>{{ fmtTime(resumeTipSeconds) }}</b>，已为你续播</span>
              <button class="tip-btn" @click="replayFromStart">从头播放</button>
            </div>
          </Transition>

          <!-- 自绘控制条：进度条 + 播放/暂停 + 下一集 + 时间 + 音量 + 倍速 + 全屏 -->
          <div class="cp-bar">
            <div ref="progressEl" class="cp-progress" :class="{dragging: dragging}"
                 @pointerdown="onSeekDown" @pointermove="onSeekMove"
                 @pointerup="onSeekUp" @pointercancel="onSeekUp">
              <div class="cp-track">
                <div class="cp-buffered" :style="{width: bufferedPct + '%'}"></div>
                <div class="cp-played" :style="{width: playedPct + '%'}"></div>
              </div>
              <div class="cp-thumb" :style="{left: playedPct + '%'}"></div>
            </div>
            <div class="cp-row">
              <button class="cp-btn primary" :title="playing ? '暂停 (空格)' : '播放 (空格)'" @click="togglePlay">
                <svg v-if="!playing" viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M8 5.2 19 12 8 18.8z" fill="currentColor"/>
                </svg>
                <svg v-else viewBox="0 0 24 24" aria-hidden="true">
                  <rect x="7" y="5" width="3.4" height="14" rx="1.1" fill="currentColor"/>
                  <rect x="13.6" y="5" width="3.4" height="14" rx="1.1" fill="currentColor"/>
                </svg>
              </button>
              <!-- 下一集：紧挨播放键右侧，实心三角 + 竖线 -->
              <button v-if="hasNextEpisode" class="cp-btn" :disabled="playingIndex >= 0"
                      aria-label="下一集" :title="'播放 ' + currentRoad.names[epIndex + 1]"
                      @click="playEpisode(epIndex + 1)">
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M6.4 5.1 17 12 6.4 18.9z" fill="currentColor"/>
                  <rect x="18" y="5.1" width="2.6" height="13.8" rx="1.2" fill="currentColor"/>
                </svg>
              </button>
              <span class="cp-time"><b>{{ fmtTime(currentTime) }}</b> / {{ fmtTime(duration) }}</span>
              <span class="cp-spacer"></span>
              <div class="cp-vol">
                <button class="cp-btn" :title="muted ? '取消静音 (M)' : '静音 (M)'" @click="toggleMute">
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M4 9.5h3.2L12 5.6v12.8L7.2 14.5H4z" fill="currentColor"/>
                    <path v-if="!muted && volume > 0" d="M15.2 9.2a4 4 0 0 1 0 5.6M17.8 6.6a7.6 7.6 0 0 1 0 10.8"
                          fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/>
                    <path v-else d="M15.4 9.6l4.4 4.8M19.8 9.6l-4.4 4.8"
                          fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/>
                  </svg>
                </button>
                <input class="cp-volume" type="range" min="0" max="1" step="0.01"
                       :value="muted ? 0 : volume" aria-label="音量" @input="onVolumeInput"
                       :style="{'--vol': (muted ? 0 : volume) * 100 + '%'}"/>
              </div>
              <button class="cp-rate" :class="{on: rate !== 1}" :title="'播放速度 ' + rate + '×'" @click="cycleRate">{{ rate }}×</button>
              <!-- 下载本集：走后端 download（m3u8 由服务端合并），响应带 attachment 所以不跳页 -->
              <button class="cp-btn" :disabled="!downloadTarget" title="下载本集"
                      aria-label="下载本集" @click="downloadEpisode">
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M12 4.6v9.6M8 10.4l4 4 4-4" fill="none" stroke="currentColor"
                        stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                  <path d="M5 18.4h14" fill="none" stroke="currentColor"
                        stroke-width="2" stroke-linecap="round"/>
                </svg>
              </button>
              <button class="cp-btn" :title="fullscreenActive ? '退出全屏 (Esc)' : '全屏 (F)'"
                      :aria-label="fullscreenActive ? '退出全屏' : '全屏'" @click="toggleFullscreen">
                <svg v-if="!fullscreenActive" viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M4.5 9.5v-5h5M19.5 9.5v-5h-5M4.5 14.5v5h5M19.5 14.5v5h-5"
                        fill="none" stroke="currentColor" stroke-width="2"
                        stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <svg v-else viewBox="0 0 24 24" aria-hidden="true">
                  <path d="M9.5 4.5v5h-5M14.5 4.5v5h5M9.5 19.5v-5h-5M14.5 19.5v-5h5"
                        fill="none" stroke="currentColor" stroke-width="2"
                        stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
              </button>
            </div>
          </div>
        </div>

        <p v-if="errorMsg" class="state error">⚠️ {{ errorMsg }}</p>

        <!-- 快捷键小贴士 -->
        <div class="kbd-tips">
          <span><kbd>Space</kbd> 播放/暂停</span>
          <span><kbd>←</kbd><kbd>→</kbd> 快退/快进 5 秒</span>
          <span><kbd>F</kbd> 全屏</span>
          <span><kbd>M</kbd> 静音</span>
        </div>

        <section class="panel sources">
          <div class="panel-head">
            <h2>片源 <span class="cnt">{{ loadedCount }}</span></h2>
            <span v-if="activeKeyword" class="kw">关键词：{{ activeKeyword }}</span>
          </div>
          <template v-if="tabs.length">
            <div class="src-tabs">
              <button v-for="(t, i) in tabs" :key="t.ruleId"
                      class="src-tab" :class="{active: i === tabIndex}"
                      @click="switchTab(i)">
                {{ t.ruleName }}
                <span class="tab-cnt">
                  <span v-if="t.loading" class="mini-spin"></span>
                  <template v-else>{{ t.loaded ? t.items.length : '·' }}</template>
                </span>
              </button>
            </div>
            <p v-if="currentTab && currentTab.loading" class="state">
              <span class="mini-spin"></span> 正在搜索 {{ currentTab.ruleName }}…
            </p>
            <p v-else-if="currentTab && currentTab.error" class="state error">
              {{ currentTab.error }}
              <button class="retry" @click="loadTab(tabIndex, true)">重试</button>
            </p>
            <div v-else-if="tabItems.length" class="src-list">
              <button v-for="r in tabItems" :key="r.ruleId + '|' + r.url"
                      class="src" :class="{active: activeResult && activeResult.url === r.url}"
                      :title="r.name"
                      @click="pickResult(r, false)">
                <span class="src-ico">
                  <svg v-if="activeResult && activeResult.url === r.url" viewBox="0 0 24 24"><path d="M8 5.5 19 12 8 18.5z" fill="currentColor"/></svg>
                  <svg v-else viewBox="0 0 24 24"><rect x="4" y="6" width="16" height="12" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.8"/><path d="M10.5 9.8v4.4l3.6-2.2z" fill="currentColor"/></svg>
                </span>
                <span class="src-name">{{ r.name }}</span>
              </button>
            </div>
            <p v-else class="state">这个源没搜到，点上面的其它源看看</p>
          </template>
          <p v-else class="state">
            {{ searching ? '正在搜索…' : '没有搜到结果，换个名字再试——资源站的番剧名常和本站不一样' }}
          </p>
        </section>
      </div>

      <!-- 右侧：线路 + 选集 -->
      <aside class="panel ep-panel">
        <div class="panel-head">
          <h2>选集</h2>
          <span v-if="currentRoad" class="cnt-pill">共 {{ currentRoad.names.length }} 集</span>
        </div>

        <template v-if="roads.length">
          <div v-if="roads.length > 1" class="road-tabs">
            <button v-for="(r, i) in roads" :key="'r' + i"
                    class="road-tab" :class="{active: i === roadIndex}"
                    @click="switchRoad(i)">{{ r.name }}</button>
          </div>
          <div v-if="currentRoad" class="ep-list">
            <button v-for="(n, i) in currentRoad.names" :key="'e' + i"
                    class="ep" :class="{active: i === epIndex, busy: playingIndex === i}"
                    :title="n"
                    @click="playEpisode(i)">
              <span v-if="i === epIndex" class="eq" :class="{run: playing}"><i></i><i></i><i></i></span>
              <span v-else-if="playingIndex === i" class="mini-spin"></span>
              <span class="ep-name">{{ n }}</span>
            </button>
          </div>
        </template>
        <div v-else class="ep-empty">
          <div class="ep-empty-ico">{{ searching ? '🔍' : '🎞️' }}</div>
          <p>{{ searching ? '正在寻找片源…' : '选择一个片源后这里会列出分集' }}</p>
        </div>
      </aside>
    </div>
  </div>
</template>

<script setup>
import {computed, onBeforeUnmount, onMounted, ref} from 'vue'
import {useRoute} from 'vue-router'
import {request} from '../api/request'

const props = defineProps({id: {type: [String, Number], required: true}})
const route = useRoute()

const animeName = ref(route.query.title || '')
const keyword = ref('')
const activeResult = ref(null)
const roads = ref([])
const roadIndex = ref(0)
const epIndex = ref(-1)
const playingIndex = ref(-1)
const searching = ref(false)
const errorMsg = ref('')
const playerHint = ref('选择一集开始播放')
// 「已就绪」这类一次性提示挂个定时器自己退场，不然用户点了播放它还一直挂在画面上
let hintTimer = null

const videoEl = ref(null)
const playerShell = ref(null)
// 容器是否正处在全屏（自绘全屏键的图标靠它切换）
const fullscreenActive = ref(false)

/* ===== 自绘控制条的状态：原生 controls 拿不到这些，只能自己跟事件同步 ===== */
const progressEl = ref(null)
const controlsVisible = ref(true)
const dragging = ref(false)
const playing = ref(false)
const buffering = ref(false)
const currentTime = ref(0)
const duration = ref(0)
const bufferedEnd = ref(0)
const volume = ref(1)
const muted = ref(false)
const rate = ref(1)
const RATES = [0.75, 1, 1.25, 1.5, 2]
// 本集下载地址（没解析出直链时为空，下载按钮置灰）
const downloadTarget = ref('')
// 播放中鼠标不动一会儿就把控制条收起来，和原生播放器一致
let hideControlsTimer = null
let hls = null
// 是否已经主动停过分片下载（暂停/播完时停，恢复播放时再开）
let hlsStopped = false
// hls.js 按需加载：只有碰到 m3u8 才下载，不拖慢首屏
let hlsLib = null
let attachSeq = 0
// attach 会先清空 src 再 load()，这一步浏览器可能报一次空地址错误，不能当成播放失败
let mediaErrorMuted = false
let mediaErrorMuteTimer = null
let playInfo = null
let triedRaw = false
// 缓存里的直链失效时，只允许向后端要求强制回源一次，否则会反复重试
let retried = false

/* ===== 播放记录：进入时读续播点，播放中每 5 秒上报一次 ===== */
const cover = ref('')
const resumeTipOpen = ref(false)
const resumeTipSeconds = ref(0)
let resumeTipTimer = null
// 待跳转的秒数：等播放器拿到时长（loadedmetadata）再 seek，太早设置会被丢掉
let pendingSeek = null
// 上次已上报的整秒：timeupdate 约 4Hz，靠它把上报压到每 5 秒一次
let lastReportedAt = -1
// 切集时 attach 会先 pause，这一下不能当成「用户暂停」把上一集的进度写坏
let suppressReport = false
let suppressTimer = null

const currentRoad = computed(() => roads.value[roadIndex.value] || null)
// 当前线路还有没有下一集（换线路/换源时 epIndex 归 -1，按钮自然不出现）
const hasNextEpisode = computed(() =>
    !!currentRoad.value && epIndex.value >= 0 && epIndex.value < currentRoad.value.names.length - 1)
const playedPct = computed(() => duration.value > 0
    ? Math.min(100, Math.max(0, (currentTime.value / duration.value) * 100)) : 0)
const bufferedPct = computed(() => duration.value > 0
    ? Math.min(100, Math.max(0, (bufferedEnd.value / duration.value) * 100)) : 0)
const currentLabel = computed(() => {
    if (!activeResult.value || !currentRoad.value) return ''
    const ep = currentRoad.value.names[epIndex.value] || ''
    // 带上源名：切页时播放器不中断，得让人知道现在放的是哪一家
    const src = activeResult.value.ruleName ? activeResult.value.ruleName + ' · ' : ''
    return `${src}${activeResult.value.name}${ep ? ' · ' + ep : ''}`
})
// 页面展示用：当前集名、源名，以及画面中央的大播放键
const currentEpName = computed(() => currentRoad.value && epIndex.value >= 0 ? currentRoad.value.names[epIndex.value] : '')
const showBigPlay = computed(() => !playing.value && epIndex.value >= 0 && !buffering.value && !playerHint.value)

/* ===== 按源分页：每个规则一页，上方按钮横向滑动切换 =====
   只分组不筛选。资源站的标题千奇百怪（同一部番有剧场版、国语版、粤语版，
   换个站连译名都不同），任何自动过滤都会误伤，交给用户自己看更靠谱。
   搜索也是逐页懒加载：进来只问排头的那个源，切到哪页才去问哪个站。 */
const tabs = ref([])
const tabIndex = ref(0)
// 冻结本次搜索的关键词：翻页时用它，用户改了输入框也不会影响已经发出的搜索
const activeKeyword = ref('')
const currentTab = computed(() => tabs.value[tabIndex.value] || null)
const tabItems = computed(() => currentTab.value?.items || [])
const loadedCount = computed(() => tabs.value.reduce((n, t) => n + (t.loaded ? t.items.length : 0), 0))

// 先用启用中的规则把按钮画出来，这样不用等任何站点就能切页
async function loadRules() {
    try {
        const list = await api('/api/source/rules/enabled')
        tabs.value = list.map(r => ({
            ruleId: r.id, ruleName: r.name, items: [], loaded: false, loading: false, error: ''
        }))
    } catch (e) {
        tabs.value = []
        errorMsg.value = e.message
    }
}

// 只拉当前这一页，拉过就不再拉（force=true 用于失败后重试）
async function loadTab(i, force = false) {
    const tab = tabs.value[i]
    if (!tab || tab.loading || (tab.loaded && !force)) {
        return tab ? tab.items : []
    }
    tab.loading = true
    tab.error = ''
    try {
        tab.items = await api(`/api/source/search?ruleId=${tab.ruleId}`
            + `&keyword=${encodeURIComponent(activeKeyword.value)}`)
        return tab.items
    } catch (e) {
        tab.items = []
        tab.error = e.message
        return []
    } finally {
        tab.loaded = true
        tab.loading = false
    }
}

// 切页只换列表，不动播放器：用户可能正是在看着一集时想看看另一侧有什么
function switchTab(i) {
    tabIndex.value = i
    loadTab(i)
}

/* ===== 接口调用：统一带 token，401 回登录页 ===== */
async function api(path) {
    const res = await request(path)
    if (res.status === 401) {
        throw new Error('登录已失效，请重新登录') // request 已经清凭证并跳登录
    }
    const data = await res.json()
    if (data.code !== 0) throw new Error(data.msg || '请求失败')
    return data.data || []
}

/* ===== 首次进入：拿番剧名/封面 → 有播放记录就续播，没有就搜索并播第一集 ===== */
// 拉本站详情：标题（地址栏没带 title 时兜底）+ 封面（播放记录卡片要用）
async function loadDetail() {
    try {
        const res = await request(`/api/anime/detail?id=${Number(props.id)}`)
        const data = await res.json()
        if (data.code === 0 && data.data) {
            if (!animeName.value) animeName.value = data.data.nameCn || data.data.name || ''
            cover.value = data.data.cover || ''
        }
    } catch (e) { /* 拿不到标题就让用户手输 */ }
}

async function doSearch(autoPlay) {
    const kw = (keyword.value || animeName.value || '').trim()
    if (!kw || searching.value) return
    searching.value = true
    errorMsg.value = ''
    activeKeyword.value = kw
    tabIndex.value = 0
    // 换了关键词，所有页的旧结果都作废，重新按页懒加载
    for (const t of tabs.value) {
        t.items = []
        t.loaded = false
        t.error = ''
    }
    try {
        if (!tabs.value.length) await loadRules()
        if (!tabs.value.length) return
        if (autoPlay) {
            // 进来就要开播：从排头的源往后逐个试，第一个有结果的页就停下（始终只问一个站）
            for (let i = 0; i < tabs.value.length; i++) {
                tabIndex.value = i
                const items = await loadTab(i)
                if (items.length) {
                    await pickResult(items[0], true)
                    return
                }
            }
        } else {
            await loadTab(0)
        }
    } finally {
        searching.value = false
    }
}

/* ===== 选中一个源 → 取分集 → 按需播第一集 ===== */
async function pickResult(item, autoPlay) {
    activeResult.value = item
    roads.value = []
    roadIndex.value = 0
    epIndex.value = -1
    errorMsg.value = ''
    try {
        const list = await api(`/api/source/chapters?ruleId=${item.ruleId}&url=${encodeURIComponent(item.url)}`)
        roads.value = list
        if (!list.length) {
            errorMsg.value = '这个源没解析到分集，换一个源试试'
            return
        }
        if (autoPlay) await playEpisode(0)
    } catch (e) {
        errorMsg.value = e.message
    }
}

function switchRoad(i) {
    roadIndex.value = i
    epIndex.value = -1
}

/* ===== 播放某一集：后端解析直链（refresh 跳过缓存）→ 走代理播放 ===== */
async function playEpisode(i, refresh = false) {
    const road = currentRoad.value
    if (!road || !activeResult.value) return
    const url = road.urls[i]
    if (!url) return
    // 切集前先把当前这集的实际进度落一次（此时 epIndex 还指向上集）
    if (epIndex.value >= 0 && epIndex.value !== i) await reportProgress(true)
    playingIndex.value = i
    // 新一集还没解析出直链，先把旧的下载地址收掉，免得下错集
    downloadTarget.value = ''
    playerHint.value = refresh ? '播放地址可能已过期，正在重新解析…' : '正在解析播放地址…'
    errorMsg.value = ''
    try {
        playInfo = await api(
            `/api/source/play?ruleId=${activeResult.value.ruleId}`
            + `&url=${encodeURIComponent(url)}${refresh ? '&refresh=1' : ''}`)
        epIndex.value = i
        lastReportedAt = -1
        triedRaw = false
        // 只有用户主动点集才重置重试标记；刷新回来的这一轮播失败就直接走预案
        if (!refresh) retried = false
        setDownloadTarget(playInfo)
        attach(playInfo.proxyUrl, playInfo.format)
    } catch (e) {
        clearHint()
        errorMsg.value = e.message
    } finally {
        playingIndex.value = -1
    }
}

/* ===== 下载：换成本服务的 download 路径（同一套签名，多带个文件名） ===== */
function setDownloadTarget(info) {
    if (!info || !info.proxyUrl) {
        downloadTarget.value = ''
        return
    }
    const ep = currentRoad.value && epIndex.value >= 0 ? currentRoad.value.names[epIndex.value] : ''
    const name = `${animeName.value || '动画'} ${ep || ''}`.trim()
    downloadTarget.value = info.proxyUrl.replace('/api/source/proxy?', '/api/source/download?')
        + '&name=' + encodeURIComponent(name)
}

// 用临时 <a> 触发下载：响应是 attachment，页面不会跳走，交给浏览器下载管理器
function downloadEpisode() {
    if (!downloadTarget.value) return
    const a = document.createElement('a')
    a.href = downloadTarget.value
    a.rel = 'noopener'
    document.body.appendChild(a)
    a.click()
    a.remove()
    flashHint('开始下载，保存到浏览器默认下载目录', 6000)
    showControls()
}

/* ===== 挂载播放器：m3u8 走 hls.js（按需加载），mp4 用原生 video ===== */
async function attach(src, format) {
    const video = videoEl.value
    if (!video) return
    const seq = ++attachSeq
    // 清空播放源时浏览器会派发一次 error，先压住，否则会连开一轮没必要的“重新解析直链”
    mediaErrorMuted = true
    if (mediaErrorMuteTimer) clearTimeout(mediaErrorMuteTimer)
    mediaErrorMuteTimer = setTimeout(() => { mediaErrorMuted = false }, 800)
    // 这一步的 pause 是切集引起的事件，不能当用户暂停上报
    suppressReport = true
    if (suppressTimer) clearTimeout(suppressTimer)
    suppressTimer = setTimeout(() => { suppressReport = false }, 4000)
    destroyHls()
    video.pause()
    video.removeAttribute('src')
    video.load()
    clearHint()
    buffering.value = false

    if (format === 'm3u8') {
        try {
            if (!hlsLib) hlsLib = (await import('hls.js')).default
        } catch (e) {
            hlsLib = null
        }
        // 用户可能在下载 hls.js 期间又点了别的集，这里丢掉过期请求
        if (seq !== attachSeq) return
        if (hlsLib && hlsLib.isSupported()) {
            hls = new hlsLib({
                enableWorker: true,
                lowLatencyMode: false,
                // 缓冲别铺太远：留着默认的 30 秒已经够抗抖动，再多只是提前占带宽
                maxBufferLength: 20,
                maxMaxBufferLength: 60,
                maxBufferSize: 30 * 1024 * 1024,
                // 已播过的分片只留 20 秒给回拖，否则整集都堆在内存里
                backBufferLength: 20
            })
            hlsStopped = false
            hls.loadSource(src)
            hls.attachMedia(video)
            hls.on(hlsLib.Events.ERROR, (_e, data) => {
                if (data && data.fatal) onPlayError()
            })
        }
    }
    if (!hls) {
        video.src = src
    }
    video.play().catch(() => {
        // 浏览器可能拦截自动播放，保留控制条让用户手动点（提示自己会退场，不挡画面）
        flashHint('已就绪，点播放按钮开始', 4000)
    })
}

function onPlayError() {
    // 切集/清空 src 时自己弄出来的 error，不当作播放失败
    if (mediaErrorMuted) return
    // 出错就别一直转圈了
    buffering.value = false
    // 直链命中的是缓存，可能已被上游时效签名作废：先让后端跳过缓存重新解析一次
    if (!retried && epIndex.value >= 0) {
        retried = true
        playEpisode(epIndex.value, true)
        return
    }
    // 再退一步直连试试，代理转发失败但上游其实允许直连的情况确实存在
    if (!triedRaw && playInfo && playInfo.url) {
        triedRaw = true
        playerHint.value = '代理播放失败，改用直连重试…'
        attach(playInfo.url, playInfo.format)
        return
    }
    playerHint.value = '播放失败：这个源可能已失效，换一个源试试'
}

/* ===== 播放器文字提示 ===== */
function flashHint(text, ms = 4000) {
    playerHint.value = text
    if (hintTimer) clearTimeout(hintTimer)
    hintTimer = setTimeout(() => {
        playerHint.value = ''
        hintTimer = null
    }, ms)
}

function clearHint() {
    if (hintTimer) {
        clearTimeout(hintTimer)
        hintTimer = null
    }
    playerHint.value = ''
}

/* ===== 续播：读历史 → 用当时的源重取分集 → 定位集号并跳进度 ===== */
async function fetchResume() {
    try {
        const res = await request(`/api/play-history/one?subjectId=${Number(props.id)}`)
        if (!res.ok) return null
        const data = await res.json()
        return data.code === 0 ? (data.data || null) : null
    } catch (e) {
        return null
    }
}

// 上次那集能从历史里直接定位：拿 detailUrl 重取分集，按 episodeUrl 找集号（找不到再退而按集名）
async function resumePlay(r) {
    const rule = tabs.value.find(t => t.ruleId === r.ruleId)
    if (!rule) {
        // 规则已停用/删除，退回普通搜索，至少还能看
        await doSearch(true)
        return
    }
    tabIndex.value = tabs.value.indexOf(rule)
    // 续播不靠搜索结果，但下面列表空着不好看：当前源的结果后台补上，不阻塞播放
    activeKeyword.value = keyword.value
    loadTab(tabIndex.value)
    activeResult.value = {
        ruleId: r.ruleId,
        ruleName: r.ruleName || rule.ruleName,
        name: r.animeName || animeName.value,
        url: r.detailUrl
    }
    roads.value = []
    roadIndex.value = 0
    epIndex.value = -1
    errorMsg.value = ''
    try {
        const list = await api(`/api/source/chapters?ruleId=${r.ruleId}&url=${encodeURIComponent(r.detailUrl)}`)
        roads.value = list
        const hit = findEpisode(list, r)
        if (!hit) {
            // 源站重排过集数：直接从头播第一集，别把人卡在空页面上
            await playEpisode(0)
            return
        }
        roadIndex.value = hit.road
        const target = Math.max(0, Number(r.positionSeconds) || 0)
        if (target > 1) pendingSeek = target
        await playEpisode(hit.episode)
    } catch (e) {
        // 该源已失效：清掉待跳转，退回普通搜索
        pendingSeek = null
        await doSearch(true)
    }
}

function findEpisode(list, r) {
    for (let ri = 0; ri < list.length; ri++) {
        const idx = (list[ri].urls || []).indexOf(r.episodeUrl)
        if (idx >= 0) return {road: ri, episode: idx}
    }
    for (let ri = 0; ri < list.length; ri++) {
        const idx = (list[ri].names || []).indexOf(r.episodeName)
        if (idx >= 0) return {road: ri, episode: idx}
    }
    return null
}

// 拿到时长后才能 seek：太早设置 currentTime 会被媒体元素丢弃
function onLoadedMeta() {
    suppressReport = false
    const video = videoEl.value
    if (!video) return
    duration.value = Number.isFinite(video.duration) ? video.duration : 0
    if (pendingSeek == null) return
    const total = duration.value
    // 离结尾只剩三秒就直接从头，免得一进来就播完
    const target = total > 5 ? Math.min(pendingSeek, total - 3) : pendingSeek
    pendingSeek = null
    if (target <= 1) return
    video.currentTime = target
    showResumeTip(target)
}

function onDurationChange() {
    const video = videoEl.value
    if (video) duration.value = Number.isFinite(video.duration) ? video.duration : 0
}

function onTimeUpdate() {
    const video = videoEl.value
    if (video) {
        // 拖动中进度条显示预览位置，不受播放器当前时间回拖
        if (!dragging.value) currentTime.value = video.currentTime
        if (video.buffered.length) bufferedEnd.value = video.buffered.end(video.buffered.length - 1)
    }
    if (suppressReport) return
    reportProgress(false)
}

function onProgress() {
    const video = videoEl.value
    if (video && video.buffered.length) {
        bufferedEnd.value = video.buffered.end(video.buffered.length - 1)
    }
}

function onWaiting() {
    buffering.value = true
}

function onPlaying() {
    buffering.value = false
    playing.value = true
    showControls()
}

function onPlay() {
    playing.value = true
    showControls()
    // 暂停时停过加载，重新播放从当前位置继续，不会从头拉
    resumeHlsLoad()
    // 真正播起来就把「已就绪」收掉；播放失败那类提示没挂定时器，不会被误清
    if (hintTimer) {
        clearTimeout(hintTimer)
        hintTimer = null
        playerHint.value = ''
    }
}

function onPause() {
    playing.value = false
    showControls()
    // 暂停就不再向源站要分片：hls.js 会悄悄把缓冲补满，人走了它还在下
    stopHlsLoad()
    if (!suppressReport) reportProgress(true)
}

function onEnded() {
    // 播完把进度归零：下次进来从头播这一集，而不是一进去就结束
    const video = videoEl.value
    if (video) video.currentTime = 0
    playing.value = false
    buffering.value = false
    showControls()
    lastReportedAt = -1
    reportProgress(true)
    // 归零之后停掉分片下载，否则播放器会为了下一轮缓冲把整集默默重拉一遍
    stopHlsLoad()
}

// 上报进度：5 秒一次（timeupdate 约 4Hz，靠 lastReportedAt 限流）；keepalive 让关页时也能发出去
async function reportProgress(force = false) {
    const video = videoEl.value
    const road = currentRoad.value
    if (!video || !road || epIndex.value < 0 || !activeResult.value) return
    const seconds = Math.floor(video.currentTime || 0)
    if (!force && Math.abs(seconds - lastReportedAt) < 5) return
    lastReportedAt = seconds
    const body = {
        subjectId: Number(props.id),
        animeName: animeName.value || activeResult.value.name,
        cover: cover.value,
        ruleId: activeResult.value.ruleId,
        ruleName: activeResult.value.ruleName,
        detailUrl: activeResult.value.url,
        episodeName: road.names[epIndex.value] || '',
        episodeUrl: road.urls[epIndex.value] || '',
        positionSeconds: seconds,
        durationSeconds: Number.isFinite(video.duration) ? Math.floor(video.duration) : 0
    }
    try {
        await request('/api/play-history/report', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify(body),
            keepalive: true
        })
    } catch (e) { /* 记录失败不影响播放 */ }
}

function showResumeTip(sec) {
    resumeTipSeconds.value = Math.floor(sec)
    resumeTipOpen.value = true
    if (resumeTipTimer) clearTimeout(resumeTipTimer)
    resumeTipTimer = setTimeout(() => {
        resumeTipOpen.value = false
        resumeTipTimer = null
    }, 5000)
}

// 从头播放：进度归零并立即落库，免得刷新后又先回原处
function replayFromStart() {
    const video = videoEl.value
    if (video) video.currentTime = 0
    resumeHlsLoad()
    hideResumeTip()
    lastReportedAt = -1
    reportProgress(true)
}

function hideResumeTip() {
    resumeTipOpen.value = false
    if (resumeTipTimer) {
        clearTimeout(resumeTipTimer)
        resumeTipTimer = null
    }
}

function fmtTime(sec) {
    const s = Math.max(0, Math.floor(Number(sec) || 0))
    const h = Math.floor(s / 3600)
    const m = Math.floor((s % 3600) / 60)
    const ss = String(s % 60).padStart(2, '0')
    return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`
}

function destroyHls() {
    if (hls) {
        hls.destroy()
        hls = null
    }
    hlsStopped = false
}

/* 分片下载开关：暂停/播完不拉，重新播放再开。带状态位避免重复调用打断正常加载 */
function stopHlsLoad() {
    if (hls && !hlsStopped) {
        hls.stopLoad()
        hlsStopped = true
    }
}

function resumeHlsLoad() {
    if (hls && hlsStopped) {
        hls.startLoad()
        hlsStopped = false
    }
}

onMounted(async () => {
    window.addEventListener('beforeunload', onLeave)
    document.addEventListener('fullscreenchange', onFullscreenChange)
    await loadDetail()
    keyword.value = animeName.value
    await loadRules()
    // 有播放记录就按当时的源与集续播，没有才走普通搜索
    const resume = await fetchResume()
    if (resume && resume.detailUrl && resume.episodeUrl && tabs.value.length) {
        await resumePlay(resume)
    } else {
        await doSearch(true)
    }
})

// 关页面/刷新/切路由时把最后进度落一次
onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', onLeave)
    document.removeEventListener('fullscreenchange', onFullscreenChange)
    reportProgress(true)
    hideResumeTip()
    if (suppressTimer) clearTimeout(suppressTimer)
    if (mediaErrorMuteTimer) clearTimeout(mediaErrorMuteTimer)
    if (hintTimer) clearTimeout(hintTimer)
    if (hideControlsTimer) clearTimeout(hideControlsTimer)
    destroyHls()
})

// 全屏一律用容器全屏：原生 <video> 全屏会把壳里的按钮全盖住。
// 必须由用户点击直接触发 requestFullscreen，一旦退出再重进（无手势）会被浏览器拒绝
async function toggleFullscreen() {
    const shell = playerShell.value
    if (!shell) return
    try {
        if (document.fullscreenElement) await document.exitFullscreen()
        else await shell.requestFullscreen()
    } catch (e) {
        // 浏览器拒绝就维持现状，不影响播放
    }
}

function onFullscreenChange() {
    fullscreenActive.value = document.fullscreenElement === playerShell.value
}

/* ===== 控制条交互：播放/暂停、拖拽进度、音量、倍速、显隐与快捷键 ===== */
function togglePlay() {
    const video = videoEl.value
    if (!video) return
    // 点画面/按钮后把焦点收回来，空格、方向键这些快捷键才能直接用
    playerShell.value?.focus({preventScroll: true})
    if (video.paused) video.play().catch(() => { })
    else video.pause()
    showControls()
}

function ratioAt(clientX) {
    const bar = progressEl.value
    if (!bar || !duration.value) return null
    const rect = bar.getBoundingClientRect()
    return Math.min(1, Math.max(0, (clientX - rect.left) / rect.width))
}

// 拖动中只动进度条显示，不真 seek：每 move 一次就 seek，hls.js 会把上一个分片请求中止再重发，
// 快进时流量暴涨大部分是这么来的
function previewSeek(clientX) {
    const ratio = ratioAt(clientX)
    if (ratio == null) return
    currentTime.value = ratio * duration.value
}

// 松手才落地：整段拖动只产生一次 seek，只拉目标位置所需的缓冲
function commitSeek(clientX) {
    const video = videoEl.value
    const ratio = ratioAt(clientX)
    if (!video || ratio == null) return
    const target = ratio * duration.value
    video.currentTime = target
    currentTime.value = target
}

// 按住进度条拖动：pointer capture 让鼠标拖出进度条也不会断
function onSeekDown(e) {
    if (!duration.value) return
    dragging.value = true
    progressEl.value?.setPointerCapture(e.pointerId)
    previewSeek(e.clientX)
}

function onSeekMove(e) {
    if (dragging.value) previewSeek(e.clientX)
}

function onSeekUp(e) {
    if (!dragging.value) return
    dragging.value = false
    try {
        progressEl.value?.releasePointerCapture(e.pointerId)
    } catch (err) {
        // 指针已经释放过，不影响跳转
    }
    commitSeek(e.clientX)
}

function onVolumeInput(e) {
    const video = videoEl.value
    const val = Number(e.target.value)
    volume.value = val
    muted.value = val === 0
    if (video) {
        video.volume = val
        video.muted = val === 0
    }
}

function toggleMute() {
    const video = videoEl.value
    if (!video) return
    video.muted = !video.muted
    muted.value = video.muted
}

function cycleRate() {
    const video = videoEl.value
    const i = RATES.indexOf(rate.value)
    rate.value = RATES[(i + 1) % RATES.length]
    if (video) video.playbackRate = rate.value
}

function showControls() {
    controlsVisible.value = true
    if (hideControlsTimer) clearTimeout(hideControlsTimer)
    // 暂停时控制条常驻，只有播放中才自动淡出
    if (playing.value) {
        hideControlsTimer = setTimeout(() => { controlsVisible.value = false }, 2600)
    }
}

function onLeavePlayer() {
    if (hideControlsTimer) clearTimeout(hideControlsTimer)
    if (playing.value) controlsVisible.value = false
}

function onKeydown(e) {
    // 只接管播放器自身的按键，不让输入类控件被抢
    if (e.target !== playerShell.value) return
    const video = videoEl.value
    if (!video) return
    if (e.code === 'Space') {
        e.preventDefault()
        togglePlay()
    } else if (e.code === 'ArrowRight') {
        e.preventDefault()
        video.currentTime = Math.min(duration.value || video.currentTime, video.currentTime + 5)
    } else if (e.code === 'ArrowLeft') {
        e.preventDefault()
        video.currentTime = Math.max(0, video.currentTime - 5)
    } else if (e.key === 'f' || e.key === 'F') {
        e.preventDefault()
        toggleFullscreen()
    } else if (e.key === 'm' || e.key === 'M') {
        e.preventDefault()
        toggleMute()
    }
    showControls()
}

function onLeave() {
    reportProgress(true)
}
</script>

<style scoped>
.watch-page {
  --bg: #0a0b13;
  --panel: rgba(255, 255, 255, .045);
  --panel-line: rgba(255, 255, 255, .08);
  --ink: #eceef8;
  --sub: #8d93ad;
  --a1: #ff5f8f;
  --a2: #8b5cf6;
  --a3: #667eea;
  position: relative;
  min-height: 100vh;
  padding: 18px 28px 48px;
  background: var(--bg);
  color: var(--ink);
  box-sizing: border-box;
  overflow-x: hidden;
  isolation: isolate;
}

/* ===== 氛围背景 ===== */
.ambient {
  position: fixed;
  inset: -80px;
  background-size: cover;
  background-position: center;
  filter: blur(80px) saturate(1.6);
  opacity: .38;
  z-index: -2;
  transition: background-image .6s ease;
}
.ambient-mask {
  position: fixed;
  inset: 0;
  background:
    radial-gradient(ellipse at 20% 0%, rgba(139, 92, 246, .18), transparent 55%),
    radial-gradient(ellipse at 90% 100%, rgba(255, 95, 143, .12), transparent 50%),
    linear-gradient(180deg, rgba(10, 11, 19, .55) 0%, rgba(10, 11, 19, .9) 60%, var(--bg) 100%);
  z-index: -1;
}

/* ===== 头部 ===== */
.watch-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
  margin-bottom: 18px;
}
.wh-left {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
  flex: 1 1 400px;
}
.wh-back {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 12px;
  background: var(--panel);
  border: 1px solid var(--panel-line);
  color: var(--ink);
  transition: all .18s ease;
}
.wh-back svg { width: 18px; height: 18px; }
.wh-back:hover {
  background: rgba(255, 255, 255, .1);
  transform: translateX(-2px);
}
.wh-title { min-width: 0; }
.wh-title h1 {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  letter-spacing: .5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.wh-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 5px;
  min-width: 0;
  font-size: 12px;
}
.wh-src {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 6px;
  background: rgba(139, 92, 246, .2);
  color: #c4b5fd;
}
.wh-ep {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 6px;
  background: linear-gradient(135deg, var(--a1), var(--a2));
  color: #fff;
  font-weight: 600;
}
.wh-name {
  color: var(--sub);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  min-width: 0;
}
.wh-search {
  position: relative;
  display: flex;
  align-items: center;
  flex: 0 1 400px;
  height: 42px;
  padding: 4px 4px 4px 40px;
  border-radius: 22px;
  background: var(--panel);
  border: 1px solid var(--panel-line);
  box-sizing: border-box;
  transition: all .18s ease;
}
.wh-search:focus-within {
  border-color: rgba(139, 92, 246, .6);
  background: rgba(255, 255, 255, .07);
  box-shadow: 0 0 0 4px rgba(139, 92, 246, .15);
}
.wh-search-ico {
  position: absolute;
  left: 14px;
  width: 17px;
  height: 17px;
  color: var(--sub);
}
.wh-search input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: none;
  background: transparent;
  color: var(--ink);
  font-size: 13px;
  outline: none;
}
.wh-search input::placeholder { color: #6b7190; }
.wh-search button {
  height: 100%;
  padding: 0 18px;
  border: none;
  border-radius: 18px;
  background: linear-gradient(135deg, var(--a1), var(--a2));
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: filter .15s;
}
.wh-search button:hover:not(:disabled) { filter: brightness(1.1); }
.wh-search button:disabled { opacity: .6; cursor: default; }

/* ===== 主体双栏 ===== */
.watch-main {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 20px;
  align-items: start;
}
.stage { min-width: 0; }

.panel {
  padding: 16px 18px;
  border-radius: 18px;
  background: var(--panel);
  border: 1px solid var(--panel-line);
  backdrop-filter: blur(14px);
}
.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 14px;
}
.panel-head h2 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: 16px;
  font-weight: 700;
}
.panel-head h2::before {
  content: '';
  width: 4px;
  height: 15px;
  border-radius: 2px;
  background: linear-gradient(180deg, var(--a1), var(--a2));
}
.cnt {
  padding: 1px 8px;
  border-radius: 10px;
  background: rgba(255, 255, 255, .08);
  font-size: 12px;
  font-weight: 500;
  color: var(--sub);
}
.cnt-pill, .kw {
  font-size: 12px;
  color: var(--sub);
}

/* ===== 播放器 ===== */
.player-shell {
  position: relative;
  width: 100%;
  aspect-ratio: 16 / 9;
  max-height: calc(100vh - 190px);
  background: #000;
  border-radius: 18px;
  overflow: hidden;
  box-shadow: 0 0 0 1px rgba(255, 255, 255, .06), 0 30px 80px rgba(0, 0, 0, .6), 0 0 120px rgba(139, 92, 246, .12);
}
.player {
  width: 100%;
  height: 100%;
  background: #000;
  display: block;
}
.player-shell:focus { outline: none; }
.player-shell:focus-visible { box-shadow: 0 0 0 2px rgba(139, 92, 246, .7), 0 30px 80px rgba(0, 0, 0, .6); }

.cp-top {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 16px 20px 40px;
  background: linear-gradient(to bottom, rgba(0, 0, 0, .65), transparent);
  font-size: 14px;
  pointer-events: none;
  transition: opacity .25s ease;
}
.cp-top-title { font-weight: 700; }
.cp-top-ep {
  padding: 1px 8px;
  border-radius: 6px;
  background: rgba(255, 255, 255, .16);
  font-size: 12px;
}

.big-play {
  position: absolute;
  left: 50%;
  top: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 78px;
  height: 78px;
  margin: -39px 0 0 -39px;
  border: none;
  border-radius: 50%;
  background: linear-gradient(135deg, rgba(255, 95, 143, .92), rgba(139, 92, 246, .92));
  color: #fff;
  cursor: pointer;
  box-shadow: 0 10px 40px rgba(139, 92, 246, .55), 0 0 0 10px rgba(255, 255, 255, .08);
  transition: transform .18s ease, box-shadow .18s ease;
}
.big-play svg { width: 34px; height: 34px; margin-left: 4px; }
.big-play:hover {
  transform: scale(1.08);
  box-shadow: 0 14px 50px rgba(139, 92, 246, .7), 0 0 0 14px rgba(255, 255, 255, .1);
}
.zoom-enter-active, .zoom-leave-active { transition: all .22s ease; }
.zoom-enter-from, .zoom-leave-to { opacity: 0; transform: scale(.7); }
.fade-enter-active, .fade-leave-active { transition: opacity .2s ease, transform .2s ease; }
.fade-enter-from, .fade-leave-to { opacity: 0; transform: translateY(6px); }

.player-hint {
  position: absolute;
  left: 50%;
  top: 50%;
  transform: translate(-50%, -50%);
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 18px;
  border-radius: 24px;
  background: rgba(18, 18, 30, .72);
  border: 1px solid rgba(255, 255, 255, .1);
  color: #e6e8ef;
  font-size: 13px;
  white-space: nowrap;
  backdrop-filter: blur(10px);
  pointer-events: none;
}
.player-hint.fade-enter-from, .player-hint.fade-leave-to { transform: translate(-50%, -40%); }
.hint-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--a1);
  animation: blink 1.2s ease-in-out infinite;
}
@keyframes blink {
  0%, 100% { opacity: 1; }
  50% { opacity: .25; }
}

/* ===== 自绘控制条：全部用 DOM 画，所以全屏时也好插按钮 ===== */
.cp-bar {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 44px 16px 10px;
  background: linear-gradient(to top, rgba(0, 0, 0, .85), rgba(0, 0, 0, .4) 55%, rgba(0, 0, 0, 0));
  transition: opacity .25s ease;
}

/* 播放中鼠标静止一会儿：控制条淡出，鼠标也一起藏起来 */
.player-shell.controls-hidden { cursor: none; }
.player-shell.controls-hidden .cp-bar,
.player-shell.controls-hidden .cp-top {
  opacity: 0;
  pointer-events: none;
}

.cp-progress {
  position: relative;
  display: flex;
  align-items: center;
  height: 18px;
  cursor: pointer;
  touch-action: none;
}
.cp-track {
  position: relative;
  flex: 1;
  height: 4px;
  border-radius: 3px;
  background: rgba(255, 255, 255, .18);
  transition: height .12s ease;
}
.cp-progress:hover .cp-track,
.cp-progress.dragging .cp-track { height: 7px; }
.cp-buffered {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  border-radius: inherit;
  background: rgba(255, 255, 255, .3);
}
.cp-played {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--a1), var(--a2));
  box-shadow: 0 0 12px rgba(255, 95, 143, .6);
}
.cp-thumb {
  position: absolute;
  top: 50%;
  width: 14px;
  height: 14px;
  margin-left: -7px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 0 0 4px rgba(255, 95, 143, .35), 0 2px 8px rgba(0, 0, 0, .4);
  transform: translateY(-50%) scale(0);
  transition: transform .12s ease;
}
.cp-progress:hover .cp-thumb,
.cp-progress.dragging .cp-thumb { transform: translateY(-50%) scale(1); }

.cp-row {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 6px;
  color: #e6e8ef;
}
.cp-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: #e6e8ef;
  cursor: pointer;
  transition: background .15s ease, color .15s ease, transform .15s ease;
}
.cp-btn svg { width: 19px; height: 19px; }
.cp-btn:hover {
  background: rgba(255, 255, 255, .16);
  color: #fff;
}
.cp-btn.primary svg { width: 22px; height: 22px; }
.cp-btn:active:not(:disabled) { transform: scale(.9); }
.cp-btn:disabled {
  opacity: .4;
  cursor: default;
  background: transparent;
}
.cp-time {
  margin-left: 4px;
  font-size: 12.5px;
  color: #b8bdd2;
  font-variant-numeric: tabular-nums;
}
.cp-time b { color: #fff; font-weight: 600; }
.cp-spacer { flex: 1; }

.cp-vol {
  display: flex;
  align-items: center;
}
.cp-volume {
  -webkit-appearance: none;
  appearance: none;
  width: 0;
  height: 4px;
  margin: 0;
  border-radius: 2px;
  background: linear-gradient(90deg, #fff var(--vol, 100%), rgba(255, 255, 255, .25) var(--vol, 100%));
  cursor: pointer;
  opacity: 0;
  transition: width .2s ease, opacity .2s ease, margin .2s ease;
}
.cp-vol:hover .cp-volume,
.cp-volume:focus {
  width: 76px;
  margin: 0 8px 0 2px;
  opacity: 1;
}
.cp-volume::-webkit-slider-thumb {
  -webkit-appearance: none;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 1px 4px rgba(0, 0, 0, .4);
}
.cp-volume::-moz-range-thumb {
  width: 12px;
  height: 12px;
  border: none;
  border-radius: 50%;
  background: #fff;
}
.cp-rate {
  min-width: 42px;
  height: 26px;
  padding: 0 8px;
  border: 1px solid rgba(255, 255, 255, .2);
  border-radius: 13px;
  background: transparent;
  color: #e6e8ef;
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: all .15s ease;
}
.cp-rate:hover { background: rgba(255, 255, 255, .14); }
.cp-rate.on {
  border-color: transparent;
  background: linear-gradient(135deg, var(--a1), var(--a2));
  color: #fff;
}

/* 缓冲中：画面中央转圈 */
.buffering {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  pointer-events: none;
}
.spinner {
  width: 46px;
  height: 46px;
  border-radius: 50%;
  background: conic-gradient(from 0deg, transparent 0%, var(--a1) 60%, var(--a2) 100%);
  -webkit-mask: radial-gradient(farthest-side, transparent calc(100% - 4px), #000 calc(100% - 4px));
  mask: radial-gradient(farthest-side, transparent calc(100% - 4px), #000 calc(100% - 4px));
  animation: spin .8s linear infinite;
}
@keyframes spin { to { transform: rotate(360deg); } }

/* 容器自己全屏：铺满整屏，控制条跟着放宽 */
.player-shell:fullscreen {
  width: 100vw;
  height: 100vh;
  max-height: none;
  aspect-ratio: auto;
  border-radius: 0;
}
.player-shell:fullscreen .cp-bar { padding: 60px 28px 16px; }
.player-shell:fullscreen .cp-top { padding: 24px 28px 60px; font-size: 17px; }
.player-shell:fullscreen .cp-btn { width: 42px; height: 42px; }
.player-shell:fullscreen .cp-btn svg { width: 23px; height: 23px; }
.player-shell:fullscreen .cp-time { font-size: 14px; }
.player-shell:fullscreen .resume-tip { left: 28px; bottom: 120px; }

/* 续播气泡：左下角，压在控制条上方 */
.resume-tip {
  position: absolute;
  left: 16px;
  bottom: 100px;
  display: flex;
  align-items: center;
  gap: 12px;
  max-width: calc(100% - 32px);
  padding: 8px 8px 8px 16px;
  border-radius: 24px;
  background: rgba(18, 18, 30, .8);
  border: 1px solid rgba(255, 255, 255, .1);
  color: #e6e8ef;
  font-size: 13px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, .35);
  backdrop-filter: blur(10px);
}
.resume-tip .tip-text {
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.resume-tip b { color: #ffb4cb; }
.tip-btn {
  flex-shrink: 0;
  padding: 6px 14px;
  border: none;
  border-radius: 16px;
  background: linear-gradient(135deg, var(--a1), var(--a2));
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: filter .15s ease;
}
.tip-btn:hover { filter: brightness(1.12); }

/* ===== 快捷键提示 ===== */
.kbd-tips {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  margin: 14px 4px 18px;
  font-size: 12px;
  color: #6f7592;
}
.kbd-tips span { display: inline-flex; align-items: center; gap: 4px; }
kbd {
  display: inline-block;
  min-width: 18px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, .07);
  border: 1px solid rgba(255, 255, 255, .1);
  border-bottom-width: 2px;
  color: #c3c7da;
  font-family: inherit;
  font-size: 11px;
  text-align: center;
}

/* ===== 通用状态 ===== */
.state {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin: 12px 2px;
  font-size: 13px;
  color: var(--sub);
}
.state.error { color: #ff8a8a; }
.state .retry {
  padding: 3px 12px;
  border: 1px solid rgba(255, 138, 138, .5);
  border-radius: 12px;
  background: transparent;
  color: #ff8a8a;
  font-size: 12px;
  cursor: pointer;
}
.state .retry:hover { background: rgba(255, 138, 138, .12); }
.mini-spin {
  display: inline-block;
  width: 11px;
  height: 11px;
  border: 2px solid rgba(255, 255, 255, .2);
  border-top-color: var(--a1);
  border-radius: 50%;
  animation: spin .7s linear infinite;
  flex-shrink: 0;
}

/* ===== 选集面板 ===== */
.ep-panel {
  position: sticky;
  top: 18px;
  display: flex;
  flex-direction: column;
  max-height: calc(100vh - 36px);
  box-sizing: border-box;
}
.road-tabs {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  padding: 4px;
  border-radius: 12px;
  background: rgba(0, 0, 0, .25);
}
.road-tab {
  flex: 1 0 auto;
  padding: 6px 12px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--sub);
  font-size: 12.5px;
  cursor: pointer;
  transition: all .15s ease;
}
.road-tab:hover { color: var(--ink); }
.road-tab.active {
  background: rgba(255, 255, 255, .1);
  color: #fff;
  font-weight: 600;
}
.ep-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(88px, 1fr));
  gap: 8px;
  overflow-y: auto;
  padding: 2px 4px 2px 2px;
  margin-right: -6px;
}
.ep-list::-webkit-scrollbar { width: 5px; }
.ep-list::-webkit-scrollbar-thumb { background: rgba(255, 255, 255, .14); border-radius: 3px; }
.ep {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 0;
  height: 40px;
  padding: 0 10px;
  border: 1px solid rgba(255, 255, 255, .07);
  border-radius: 10px;
  background: rgba(255, 255, 255, .04);
  color: #c9cde0;
  font-size: 13px;
  cursor: pointer;
  transition: all .15s ease;
}
.ep-name {
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ep:hover {
  border-color: rgba(139, 92, 246, .5);
  background: rgba(139, 92, 246, .12);
  color: #fff;
  transform: translateY(-1px);
}
.ep.active {
  border-color: transparent;
  background: linear-gradient(135deg, var(--a1), var(--a2));
  color: #fff;
  font-weight: 600;
  box-shadow: 0 6px 18px rgba(255, 95, 143, .35);
}
.ep.busy { cursor: progress; }

/* 正在播放的跳动小柱 */
.eq {
  display: inline-flex;
  align-items: flex-end;
  gap: 2px;
  height: 12px;
  flex-shrink: 0;
}
.eq i {
  width: 3px;
  height: 40%;
  border-radius: 1px;
  background: #fff;
}
.eq.run i { animation: eq .9s ease-in-out infinite; }
.eq.run i:nth-child(2) { animation-delay: -.3s; }
.eq.run i:nth-child(3) { animation-delay: -.6s; }
@keyframes eq {
  0%, 100% { height: 30%; }
  50% { height: 100%; }
}
.ep-empty {
  padding: 40px 10px;
  text-align: center;
  color: var(--sub);
  font-size: 13px;
}
.ep-empty-ico { font-size: 36px; margin-bottom: 8px; opacity: .8; }
.ep-empty p { margin: 0; }

/* ===== 片源 ===== */
.src-tabs {
  display: flex;
  gap: 8px;
  margin-bottom: 14px;
  overflow-x: auto;
  scrollbar-width: none;
}
.src-tabs::-webkit-scrollbar { display: none; }
.src-tab {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 7px 8px 7px 14px;
  border: 1px solid rgba(255, 255, 255, .08);
  border-radius: 20px;
  background: rgba(255, 255, 255, .03);
  color: var(--sub);
  font-size: 13px;
  white-space: nowrap;
  cursor: pointer;
  transition: all .15s ease;
}
.src-tab:hover { color: var(--ink); background: rgba(255, 255, 255, .07); }
.src-tab.active {
  border-color: rgba(139, 92, 246, .55);
  background: rgba(139, 92, 246, .18);
  color: #fff;
}
.tab-cnt {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  border-radius: 10px;
  background: rgba(255, 255, 255, .08);
  font-size: 11px;
  box-sizing: border-box;
}
.src-tab.active .tab-cnt { background: linear-gradient(135deg, var(--a1), var(--a2)); color: #fff; }
.src-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 10px;
}
.src {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid rgba(255, 255, 255, .07);
  border-radius: 12px;
  background: rgba(255, 255, 255, .03);
  color: #d4d7e6;
  text-align: left;
  cursor: pointer;
  transition: all .15s ease;
}
.src:hover {
  border-color: rgba(139, 92, 246, .45);
  background: rgba(139, 92, 246, .1);
  transform: translateY(-1px);
}
.src.active {
  border-color: rgba(255, 95, 143, .6);
  background: linear-gradient(135deg, rgba(255, 95, 143, .16), rgba(139, 92, 246, .16));
  color: #fff;
}
.src-ico {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  border-radius: 9px;
  background: rgba(255, 255, 255, .06);
  color: var(--sub);
}
.src-ico svg { width: 17px; height: 17px; }
.src.active .src-ico {
  background: linear-gradient(135deg, var(--a1), var(--a2));
  color: #fff;
}
.src-name {
  min-width: 0;
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* ===== 响应式 ===== */
@media (max-width: 1100px) {
  /* 窄屏单栏：让选集紧跟在播放器下面，片源放最后 */
  .watch-main { grid-template-columns: 1fr; gap: 16px; }
  .stage { display: contents; }
  .player-shell { order: 1; }
  .stage > .state { order: 2; margin: 0 2px; }
  .kbd-tips { order: 3; margin: 0 4px; }
  .ep-panel { order: 4; position: static; max-height: none; }
  .sources { order: 5; }
  .ep-list { max-height: 260px; }
}
@media (max-width: 640px) {
  .watch-page { padding: 12px 12px 32px; }
  .player-shell { border-radius: 12px; }
  .kbd-tips { display: none; }
  .cp-time { display: none; }
}
</style>
