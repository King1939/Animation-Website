<script setup>
import {computed} from 'vue'
import {
  listArchivedComponents,
  resetToDefault,
  toggleAllOverrides,
  toggleOverride,
  vfsState,
  vfsVersion
} from '../vfs'

const emit = defineEmits(['go-chat'])

/** 响应式获取所有已存档的自定义组件 */
const components = computed(() => {
  vfsVersion.value
  return listArchivedComponents()
})

const totalCount = computed(() => components.value.length)
const activeCount = computed(() => components.value.filter(c => c.enabled).length)

function notify(msg) {
  window.dispatchEvent(new CustomEvent('ai-vfs-toast', {detail: msg}))
}

/** 切换单个组件的生效状态 */
function handleToggle(item) {
  const next = toggleOverride(item.path)
  if (next) {
    notify(`已启用【${item.label}】的自定义版本`)
  } else {
    notify(`已切回【${item.label}】的官方原生版本`)
  }
}

/** 批量切换 */
function handleToggleAll(enable) {
  toggleAllOverrides(enable)
  notify(enable ? '已全部启用自定义组件' : '已全部切回官方原生组件')
}

/** 还原并删除单个组件存档 */
function handleRevert(item) {
  const actionText = item.isOfficial ? '彻底恢复为官方默认版本' : '删除该自定义组件'
  if (window.confirm(`确定要移除【${item.label}】的自定义代码并${actionText}吗？`)) {
    const res = resetToDefault([item.path])
    if (res.ok) {
      notify(item.isOfficial ? `已恢复【${item.label}】为官方版本` : `已移除【${item.label}】`)
    }
  }
}

function formatTime(timestamp) {
  if (!timestamp) return '未知时间'
  const d = new Date(timestamp)
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function askAiMerge(item) {
  emit('go-chat', {
    prompt: `请帮我查看官方原生【${item.label}】(${item.path}) 的最新代码，与我当前的自定义修改进行对比，把官方新增的改动安全合并到我的组件中，同时保留我的个性化样式和改动！`
  })
}
</script>

<template>
  <div class="components-panel">
    <div class="scroll">
      <!-- 提示条 -->
      <div class="banner">
        <span class="banner-dot"></span>
        <div class="banner-text">
          <b>组件开关中心</b>：勾选使用您的专属定制组件，取消勾选即刻切回官方原生版本。
        </div>
      </div>

      <!-- 操作栏（有存档时展示） -->
      <div v-if="totalCount > 0" class="toolbar">
        <div class="summary">
          已归档 <b>{{ totalCount }}</b> 个组件（生效中 <b>{{ activeCount }}</b> / {{ totalCount }}）
        </div>
        <div class="btn-group">
          <button
              class="aiv-btn sm"
              :disabled="activeCount === totalCount"
              title="全部启用自定义组件"
              @click="handleToggleAll(true)"
          >
            全部启用
          </button>
          <button
              class="aiv-btn sm"
              :disabled="activeCount === 0"
              title="全部切回官方原生组件"
              @click="handleToggleAll(false)"
          >
            全部切回官方
          </button>
        </div>
      </div>

      <!-- 组件卡片列表 -->
      <div v-if="totalCount > 0" class="comp-list">
        <div
            v-for="item in components"
            :key="item.path"
            class="comp-card"
            :class="{ active: item.enabled }"
        >
          <div class="card-top">
            <div class="comp-main">
              <span class="comp-icon">{{ item.enabled ? '🧩' : '📦' }}</span>
              <div class="comp-meta">
                <div class="comp-title-row">
                  <span class="comp-label">{{ item.label }}</span>
                  <span class="comp-tag" :title="`文件路径：${item.path}`">
                    {{ item.isOfficial ? '官方组件' : '自定义挂件' }}
                  </span>
                  <span v-if="item.hasUpdate" class="badge-update" title="检测到官方代码自您修改后已有升级发布">
                    🟡 官方已更新
                  </span>
                </div>
                <!-- 功能用途简述（取代原有的底层技术路径） -->
                <p class="comp-desc" :title="`底层文件路径：${item.path}`">
                  {{ item.description }}
                </p>
              </div>
            </div>

            <!-- 开关滑块 Switch -->
            <label class="toggle-switch" :title="item.enabled ? '点击切回官方原生版本' : '点击启用此自定义版本'">
              <input
                  type="checkbox"
                  :checked="item.enabled"
                  @change="handleToggle(item)"
              />
              <span class="slider"></span>
            </label>
          </div>

          <!-- 官方更新提示条 -->
          <div v-if="item.hasUpdate" class="update-banner">
            <div class="update-info">
              <span class="update-ico">💡</span>
              <span class="update-text">
                官方发布了新版。您可以<b>取消勾选</b>体验官方新版，或让 AI 为您对比合并。
              </span>
            </div>
            <button
                class="aiv-btn sm ghost merge-btn"
                title="唤起 AI 助手帮助对比并合并官方新功能"
                @click="askAiMerge(item)"
            >
              🤖 对比合并
            </button>
          </div>

          <div class="card-bottom">
            <div class="status-wrap">
              <span class="status-indicator" :class="{ on: item.enabled }"></span>
              <span class="status-desc">
                {{ item.isOfficial 
                    ? (item.enabled ? '当前生效：我的自定义版本' : '当前生效：官方原生版本') 
                    : (item.enabled ? '当前生效：已开启挂件' : '当前状态：已关闭停用') }}
              </span>
            </div>

            <div class="card-actions">
              <span class="time-stamp">{{ formatTime(item.savedAt) }}</span>
              <button
                  class="aiv-btn sm danger ghost revert-btn"
                  :title="item.isOfficial ? '删除此存档并彻底还原为官方原生组件' : '删除此自定义组件存档'"
                  @click="handleRevert(item)"
              >
                {{ item.isOfficial ? '还原官方' : '删除存档' }}
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- 空状态 -->
      <div v-else class="empty-state">
        <div class="empty-icon">🧩</div>
        <div class="empty-title">暂无已存档的组件</div>
        <div class="empty-desc">
          在 AI 对话中让助手调整或新增页面组件，保存后将自动归档在此处。<br>
          您可以随时在这里一键切回官方或启用定制！
        </div>
        <button class="aiv-btn primary empty-btn" @click="emit('go-chat')">
          去与 AI 对话改页面
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.components-panel {
  height: 100%;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 14px 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

/* 顶部提示 */
.banner {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 11px 14px;
  border-radius: 12px;
  background: rgba(120, 150, 255, .08);
  border: 1px solid rgba(130, 160, 255, .2);
  color: var(--aiv-muted);
  font-size: var(--aiv-fs-xs);
  line-height: 1.6;
}

.banner-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--aiv-accent);
  box-shadow: 0 0 10px var(--aiv-accent);
  margin-top: 5px;
  flex-shrink: 0;
}

.banner-text b {
  color: var(--aiv-ink);
}

/* 工具栏 */
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 4px 2px;
  flex-wrap: wrap;
}

.summary {
  font-size: var(--aiv-fs-xs);
  color: var(--aiv-muted);
}

.summary b {
  color: var(--aiv-ink);
}

.btn-group {
  display: flex;
  gap: 8px;
}

/* 卡片列表 */
.comp-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.comp-card {
  padding: 14px 15px;
  background: rgba(255, 255, 255, .03);
  border: 1px solid var(--aiv-line);
  border-radius: 13px;
  transition: all .2s ease;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.comp-card:hover {
  background: rgba(255, 255, 255, .045);
  border-color: rgba(140, 170, 255, .28);
}

.comp-card.active {
  border-color: rgba(126, 157, 255, .38);
  background: linear-gradient(135deg, rgba(126, 157, 255, .07), rgba(180, 124, 255, .04));
  box-shadow: 0 4px 18px rgba(20, 30, 80, .2);
}

.card-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.comp-main {
  display: flex;
  gap: 11px;
  align-items: flex-start;
  min-width: 0;
}

.comp-icon {
  font-size: 20px;
  line-height: 1.2;
  flex-shrink: 0;
  margin-top: 2px;
}

.comp-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.comp-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.comp-label {
  font-size: var(--aiv-fs-md);
  font-weight: 600;
  color: var(--aiv-ink);
}

.comp-tag {
  font-size: 11px;
  color: var(--aiv-accent);
  background: rgba(126, 157, 255, .1);
  border: 1px solid rgba(126, 157, 255, .2);
  padding: 1px 6px;
  border-radius: 5px;
  font-weight: 500;
  cursor: help;
}

.badge-update {
  font-size: 11px;
  color: #ffd79a;
  background: rgba(255, 190, 90, .14);
  border: 1px solid rgba(255, 190, 90, .36);
  padding: 1px 7px;
  border-radius: 6px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-weight: 500;
  animation: aiv-badge-breathe 2.4s ease infinite;
}

@keyframes aiv-badge-breathe {
  0%, 100% { opacity: .9; }
  50% { opacity: 1; box-shadow: 0 0 10px rgba(255, 190, 90, .3); }
}

.update-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  background: rgba(255, 190, 90, .08);
  border: 1px dashed rgba(255, 190, 90, .35);
  border-radius: 9px;
  padding: 8px 11px;
  margin-top: 2px;
}

.update-info {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}

.update-ico {
  font-size: 14px;
  flex-shrink: 0;
}

.update-text {
  font-size: 12px;
  color: #ffd79a;
  line-height: 1.5;
}

.update-text b {
  color: #fff;
}

.merge-btn {
  padding: 4px 10px;
  font-size: 12px;
  border-color: rgba(255, 190, 90, .35);
  color: #ffe0a3;
  flex-shrink: 0;
}

.merge-btn:hover {
  background: rgba(255, 190, 90, .18);
  color: #fff;
  border-color: rgba(255, 190, 90, .6);
}

.comp-desc {
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--aiv-muted);
  margin: 4px 0 0 0;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  text-overflow: ellipsis;
  word-break: break-word;
}

/* 开关 Switch */
.toggle-switch {
  position: relative;
  display: inline-block;
  width: 44px;
  height: 24px;
  flex-shrink: 0;
  cursor: pointer;
  margin-top: 2px;
}

.toggle-switch input {
  opacity: 0;
  width: 0;
  height: 0;
}

.slider {
  position: absolute;
  inset: 0;
  background-color: rgba(255, 255, 255, .12);
  border: 1px solid rgba(255, 255, 255, .2);
  border-radius: 24px;
  transition: all .22s ease;
}

.slider:before {
  position: absolute;
  content: "";
  height: 18px;
  width: 18px;
  left: 2px;
  bottom: 2px;
  background-color: #ccd6f8;
  border-radius: 50%;
  transition: all .22s ease;
  box-shadow: 0 2px 5px rgba(0, 0, 0, .4);
}

.toggle-switch input:checked + .slider {
  background: linear-gradient(135deg, #5b7cff, #9b5cff);
  border-color: rgba(160, 185, 255, .5);
  box-shadow: 0 0 12px rgba(100, 140, 255, .4);
}

.toggle-switch input:checked + .slider:before {
  transform: translateX(20px);
  background-color: #ffffff;
}

/* 卡片下半部 */
.card-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 8px;
  border-top: 1px solid rgba(255, 255, 255, .05);
  gap: 10px;
}

.status-wrap {
  display: flex;
  align-items: center;
  gap: 7px;
}

.status-indicator {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--aiv-faint);
  transition: all .2s ease;
}

.status-indicator.on {
  background: var(--aiv-ok);
  box-shadow: 0 0 8px var(--aiv-ok);
}

.status-desc {
  font-size: var(--aiv-fs-xs);
  color: var(--aiv-muted);
}

.card-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.time-stamp {
  font-size: 11px;
  color: var(--aiv-faint);
}

.revert-btn {
  padding: 4px 8px;
  font-size: 11.5px;
}

/* 空状态 */
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  padding: 40px 20px;
  border: 1px dashed var(--aiv-line);
  border-radius: 16px;
  background: rgba(255, 255, 255, .015);
  margin-top: 10px;
}

.empty-icon {
  font-size: 40px;
  margin-bottom: 12px;
  opacity: .8;
}

.empty-title {
  font-size: var(--aiv-fs-lg);
  font-weight: 600;
  color: var(--aiv-ink);
  margin-bottom: 8px;
}

.empty-desc {
  font-size: var(--aiv-fs-sm);
  color: var(--aiv-muted);
  line-height: 1.7;
  max-width: 320px;
  margin-bottom: 20px;
}

.empty-btn {
  padding: 9px 20px;
}
</style>
