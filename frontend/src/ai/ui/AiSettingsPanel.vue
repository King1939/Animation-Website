<script setup>
import {computed, ref} from 'vue'
import {
    BASE_URL_PRESETS,
    MODEL_PRESETS,
    isConfigured,
    modelConfig,
    saveModelConfig,
    testConnection
} from '../llmClient'
import {effectiveOverrideCount, exportBundle, importBundle, vfsState, vfsVersion} from '../vfs'

/**
 * 模型配置 + 我的定制备份。
 * Key 只写 localStorage，永远不进后端、不进 VFS 源码。
 */

const showKey = ref(false)
const testing = ref(false)
const testResult = ref(null)
const savedHint = ref('')
const fileInput = ref(null)

const configured = computed(() => isConfigured())
const applied = computed(() => {
    vfsVersion.value
    return effectiveOverrideCount()
})

function notify(msg) {
    window.dispatchEvent(new CustomEvent('ai-vfs-toast', {detail: msg}))
}

function useBase(url) {
    modelConfig.baseUrl = url
    persist(true)
}

function useModel(name) {
    modelConfig.modelName = name
    persist(true)
}

function persist(silent) {
    const ok = saveModelConfig()
    if (!ok) {
        notify('配置保存失败：浏览器存储不可用')
        return
    }
    if (!silent) notify('模型配置已保存在本机浏览器')
    savedHint.value = '已保存'
    setTimeout(() => {
        savedHint.value = ''
    }, 2000)
}

async function doTest() {
    if (testing.value) return
    testing.value = true
    testResult.value = null
    persist(true)
    try {
        testResult.value = await testConnection()
    } finally {
        testing.value = false
    }
}

function exportJson() {
    const blob = new Blob([exportBundle()], {type: 'application/json'})
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    const stamp = new Date().toISOString().slice(0, 19).replace(/[:T]/g, '-')
    a.href = url
    a.download = `ai-page-${vfsState.scope}-${stamp}.json`
    document.body.appendChild(a)
    a.click()
    a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
    notify('备份已导出，请妥善保存这个文件')
}

function pickImport() {
    if (fileInput.value) fileInput.value.click()
}

async function onImport(e) {
    const file = e.target.files && e.target.files[0]
    e.target.value = ''
    if (!file) return
    const text = await file.text()
    const r = importBundle(text)
    if (r.ok) {
        notify(`已导入 ${r.imported} 处改动${r.skipped.length ? `，跳过 ${r.skipped.length} 处` : ''}`)
    } else {
        notify(r.skipped[0] ? r.skipped[0].reason : '导入失败')
    }
}
</script>

<template>
  <div class="settings">
    <div class="scroll">
      <div class="banner" :class="{ok: configured}">
        <span class="banner-dot"></span>
        <span v-if="configured">接口已就绪，回到对话就能开始改页面</span>
        <span v-else>填写下面三项即可使用，兼容所有 OpenAI 规范接口</span>
      </div>

      <label class="field">
        <span class="label">Base URL</span>
        <input v-model.trim="modelConfig.baseUrl" data-testid="base-url" type="text" spellcheck="false"
               placeholder="https://api.deepseek.com/v1" @blur="persist(true)">
        <span class="hint">只填到 /v1 即可，请求时自动补 <code>/chat/completions</code></span>
      </label>
      <div class="presets">
        <button v-for="p in BASE_URL_PRESETS" :key="p.url" class="preset"
                :class="{on: modelConfig.baseUrl === p.url}" @click="useBase(p.url)">{{ p.label }}
        </button>
      </div>

      <label class="field">
        <span class="label">API Key</span>
        <div class="key-wrap">
          <input v-model.trim="modelConfig.apiKey" data-testid="api-key"
                 :type="showKey ? 'text' : 'password'" spellcheck="false" placeholder="sk-..." autocomplete="off"
                 @blur="persist(true)">
          <button class="eye" type="button" :title="showKey ? '隐藏' : '显示'" @click="showKey = !showKey">
            {{ showKey ? '🙈' : '👁' }}
          </button>
        </div>
        <span class="hint">只保存在本机浏览器，不会上传到服务器，也不会写进页面代码</span>
      </label>

      <label class="field">
        <span class="label">模型名称</span>
        <input v-model.trim="modelConfig.modelName" data-testid="model-name" type="text" spellcheck="false"
               placeholder="deepseek-chat" @blur="persist(true)">
      </label>
      <div class="presets">
        <button v-for="p in MODEL_PRESETS" :key="p.name" class="preset"
                :class="{on: modelConfig.modelName === p.name}" @click="useModel(p.name)">
          {{ p.name }}
        </button>
      </div>

      <div class="actions">
        <button class="aiv-btn primary grow" data-testid="test-btn" :disabled="testing" @click="doTest">
          {{ testing ? '测试中…' : '🔌 测试连接' }}
        </button>
        <button class="aiv-btn" @click="persist(false)">{{ savedHint || '保存配置' }}</button>
      </div>

      <div v-if="testResult" class="result" :class="{ok: testResult.ok}">
        <b>{{ testResult.ok ? '✓ 连接成功' : '✕ 连接失败' }}</b>
        <span>{{ testResult.message }}</span>
      </div>

      <div class="backup">
        <div class="backup-head">
          <span>我的定制备份</span>
          <span class="backup-count">{{ applied }} 处已生效</span>
        </div>
        <p class="backup-tip">换电脑或清理浏览器前导出一份备份，之后可以再导回来。</p>
        <div class="actions">
          <button class="aiv-btn grow" @click="exportJson">⬇ 导出备份</button>
          <button class="aiv-btn grow" @click="pickImport">⬆ 导入备份</button>
          <input ref="fileInput" data-testid="import-input" type="file" accept="application/json,.json" hidden
                 @change="onImport">
        </div>
      </div>

      <details class="faq">
        <summary>常见问题</summary>
        <ul>
          <li>浏览器直连第三方接口需要对方允许跨域（CORS）。DeepSeek / OpenAI / 通义 都支持；本地 Ollama 需设置
            <code>OLLAMA_ORIGINS=*</code>。
          </li>
          <li>Ollama 的 Base URL 填 <code>http://localhost:11434/v1</code>，模型名填本地已 pull 的模型。</li>
          <li>返回 401 先检查 Key 是否过期；返回 404 多半是 Base URL 多了或少了 <code>/v1</code>。</li>
        </ul>
      </details>
    </div>
  </div>
</template>

<style scoped>
.settings {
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
    gap: 11px;
}

.banner {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 10px 12px;
    border-radius: 11px;
    background: rgba(255, 190, 90, .09);
    border: 1px solid rgba(255, 190, 90, .26);
    color: #ffd79a;
    font-size: var(--aiv-fs-xs);
    line-height: 1.55;
}

.banner.ok {
    background: rgba(69, 224, 164, .08);
    border-color: rgba(69, 224, 164, .26);
    color: #8cf0c8;
}

.banner-dot {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: currentColor;
    box-shadow: 0 0 8px currentColor;
    flex-shrink: 0;
}

.field {
    display: flex;
    flex-direction: column;
    gap: 6px;
}

.label {
    font-size: var(--aiv-fs-sm);
    font-weight: 600;
    color: #dbe4ff;
}

.field input {
    width: 100%;
    border: 1px solid var(--aiv-line);
    border-radius: 11px;
    padding: 10px 12px;
    font-size: var(--aiv-fs-sm);
    outline: none;
    background: rgba(3, 6, 16, .6);
    color: var(--aiv-ink);
    font-family: ui-monospace, Consolas, monospace;
    transition: border-color .18s, box-shadow .18s, background .18s;
}

.field input::placeholder {
    color: #67729b;
}

.field input:focus {
    border-color: rgba(140, 180, 255, .55);
    background: rgba(6, 10, 26, .85);
    box-shadow: 0 0 0 4px rgba(126, 157, 255, .1);
}

.hint {
    font-size: 12.5px;
    color: var(--aiv-faint);
    line-height: 1.6;
}

.hint code,
.faq code {
    background: rgba(126, 157, 255, .12);
    border: 1px solid rgba(126, 157, 255, .14);
    color: #b9c8f5;
    padding: 1px 5px;
    border-radius: 5px;
    font-family: ui-monospace, Consolas, monospace;
    font-size: 11px;
}

.key-wrap {
    position: relative;
}

.key-wrap input {
    padding-right: 40px;
}

.eye {
    position: absolute;
    right: 7px;
    top: 50%;
    transform: translateY(-50%);
    border: none;
    background: transparent;
    cursor: pointer;
    font-size: 14px;
    padding: 5px;
    line-height: 1;
    opacity: .7;
}

.eye:hover {
    opacity: 1;
}

.presets {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin-top: -4px;
}

.preset {
    border: 1px solid var(--aiv-line);
    background: rgba(255, 255, 255, .035);
    color: #aab5da;
    font-size: 12.5px;
    padding: 5px 10px;
    border-radius: 999px;
    cursor: pointer;
    transition: all .16s;
}

.preset:hover {
    border-color: rgba(140, 180, 255, .45);
    color: #fff;
}

.preset.on {
    background: rgba(126, 157, 255, .18);
    border-color: rgba(140, 180, 255, .5);
    color: #e3ebff;
}

.actions {
    display: flex;
    gap: 8px;
    margin-top: 2px;
}

.grow {
    flex: 1;
}

.result {
    display: flex;
    flex-direction: column;
    gap: 3px;
    padding: 10px 12px;
    border-radius: 10px;
    font-size: var(--aiv-fs-xs);
    line-height: 1.6;
    background: rgba(255, 107, 129, .09);
    border: 1px solid rgba(255, 107, 129, .26);
    color: #ffa8b5;
    word-break: break-word;
}

.result.ok {
    background: rgba(69, 224, 164, .08);
    border-color: rgba(69, 224, 164, .24);
    color: #8cf0c8;
}

/* 备份区 */
.backup {
    margin-top: 4px;
    padding: 12px;
    border-radius: 12px;
    background: rgba(120, 90, 240, .1);
    border: 1px solid rgba(180, 124, 255, .26);
    display: flex;
    flex-direction: column;
    gap: 8px;
}

.backup-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    font-size: var(--aiv-fs-sm);
    font-weight: 600;
    color: #e2d6ff;
}

.backup-count {
    font-weight: 400;
    font-size: 12.5px;
    color: #b9a6ff;
}

.backup-tip {
    margin: 0;
    font-size: 12.5px;
    line-height: 1.6;
    color: var(--aiv-muted);
}

/* 常见问题 */
.faq {
    border-top: 1px solid rgba(126, 152, 255, .12);
    padding-top: 10px;
}

.faq summary {
    cursor: pointer;
    font-size: var(--aiv-fs-sm);
    color: #b9c4e8;
    list-style: none;
    user-select: none;
}

.faq summary::-webkit-details-marker {
    display: none;
}

.faq summary::before {
    content: "▸ ";
    color: var(--aiv-cyan);
}

.faq[open] summary::before {
    content: "▾ ";
}

.faq ul {
    margin: 8px 0 0;
    padding-left: 17px;
    font-size: 12.5px;
    line-height: 1.75;
    color: var(--aiv-faint);
}

.faq li + li {
    margin-top: 5px;
}
</style>
