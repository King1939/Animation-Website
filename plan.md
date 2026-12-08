# 「猜你喜欢」侧边栏入口 + 个性化推荐页 实施计划

> 目标：在左侧导航新增「猜你喜欢」入口，点击后在右侧内容区打开独立页面；以**用户收藏**与**播放历史**为数据源，用标签画像 + 协同过滤 + 质量先验的混合模型推出候选番剧，页面提供「换一批」按钮。前端版式、配色、动效与「我的追番 / 播放记录」保持一致。

---

## 1. 范围

**做**

- 侧边栏新增第导航项「猜你喜欢」（`✨`），路由 `/recommend`
- 新增推荐页：页头画像摘要 + 推荐理由角标 + 番剧卡片网格 + 「换一批」
- 新增推荐接口 `GET /api/recommend/list`，按登录用户实时计算
- 混合推荐：收藏状态加权 + 播放进度/近度加权 + 同好共现（item-CF）+ 评分热度先验 + 标签多样性
- 冷启动兜底：无任何信号时返回全库热门高分，标注「近期高分」
- 结果按用户缓存 5 分钟；收藏变更时立即失效

**不做**

- 不新增数据库表 / 不改任何 DDL（现表已够用）
- 不做离线训练、不做向量库、不引入 ML 依赖
- 不改动首页、目录页、详情页的现有逻辑（仅复用其组件与样式）
- 不做「不感兴趣」反馈按钮（可作为后续迭代）

---

## 2. 现状盘点（已核对代码）

| 事项 | 现状 |
| --- | --- |
| 侧边栏 | `frontend/src/components/SideBar.vue`，`items` 数组驱动，`isActive(key)` 按 `route.name` 高亮；宽度 208px，样式在 `styles/layout.css` 的 `.side-bar` |
| 布局 | `layout/MainLayout.vue` 仅挂一次 `<SideBar active="home"/>`，全站共用 |
| 路由 | `router/index.js` 子路由挂在 `/`（MainLayout）下，组件统一 `vfs('/src/views/X.vue', X)` 包装，`meta.vfsView` 供 AI 助手识别 |
| 后端放行 | `config/WebConfig.java` 需在 `excludePathPatterns` 与 `addViewControllers` 各加一条 `/recommend`，否则刷新页面 404 / 被拦截器拦成 401 |
| 收藏表 | `user_collection(username, subject_id, status enum('wish','doing','collect','hold','dropped'), update_time)`，唯一键 `(username, subject_id)` |
| 历史表 | `user_play_history(username, subject_id, position_seconds, duration_seconds, update_time)`，唯一键 `(username, subject_id)` |
| 番剧库 | `bgm_anime` 约 2.9 万部，含 `tags`（中文标签，逗号分隔，最多 8 个）、`rating_score`、`rating_total` |
| 标签索引 | `bgm_anime_tag(tag, anime_id)` 主键 `(tag, anime_id)`，另有 `idx_anime`；按标签查番走覆盖索引 |
| 现有标签噪声 | 标签里混有 `TV`、`剧场版`、`2008`、`SUNRISE`、`漫画改`、角色名/作品名等。`AnimeService.isGenreTag()` 已有过滤规则，但为 `private static` |
| 缓存 | `service/RedisCacheSupport`（包级可见）：30 秒故障熔断 + 互斥回源锁，Redis 不可用时静默降级 |
| 返回体 | `Result<T>`，`code=0` 成功；控制器统一用 `@RequestAttribute("currentUser")` 取用户名 |
| 前端请求 | `api/request.js` 返回原始 `Response`，401 自动 refresh 重放；各页面自行判 `res.status === 401` |

---

## 3. 产品设计

### 3.1 入口与导航

`SideBar.vue` 的 `items` 数组改为：

```js
{key: 'home',       icon: '🏠', label: '首页',     routeName: 'home'},
{key: 'anime',      icon: '📺', label: '番剧目录', routeName: 'catalog'},
{key: 'collection', icon: '⭐', label: '我的追番', routeName: 'collection'},
{key: 'history',    icon: '🕘', label: '播放记录', routeName: 'history'}
{key: 'recommend',  icon: '✨', label: '猜你喜欢', routeName: 'recommend'},  // 新增
```

`isActive()` 增加 `if (key === 'recommend') return route.name === 'recommend'`。滑入动画沿用 `--d: i*60ms`，新增项自动生效。

> 位置默认放在「番剧目录」之后（发现类功能相邻）。如需调整，只改数组顺序即可。

### 3.2 推荐页布局（`RecommendView.vue`）

```
┌────────────────────────────────────────────────────────────┐
│ ✨ 猜你喜欢                                                  │  ← .page-header，标题用 fx-gradient-text
│ 根据你的 12 部追番与 8 部观看记录，为你挑了 72 部             │  ← .sub
├────────────────────────────────────────────────────────────┤
│ ( 奇幻 3.1 ) ( 战斗 2.4 ) ( 科幻 1.8 )       [ 🔄 换一批 ]   │  ← 毛玻璃胶囊条，同 .tab-bar 观感
├────────────────────────────────────────────────────────────┤
│  ┌────┐ ┌────┐ ┌────┐ ┌────┐ ┌────┐ ┌────┐                │
│  │卡片│ │卡片│ │卡片│ │卡片│ │卡片│ │卡片│  24 张/批        │  ← AnimeCard，网格 172px 起
│  └────┘ └────┘ └────┘ └────┘ └────┘ └────┘                │
│  第 1 / 3 批 · 同标签不超过 3 部                             │
└────────────────────────────────────────────────────────────┘
```

- **卡片**：直接复用 `components/AnimeCard.vue`，点击进 `/anime/:id`。
  - 右上角角标（`#badge` 插槽）显示推荐理由，按类型配色：`tag` 紫、`cf` 粉、`hot` 橙。
  - 底部 `#meta` 插槽显示命中的主标签，如 `<span class="ac-chip">科幻</span>`。
- **换一批**：不重新计算，只切到已算好的下一批（池 72 条 ÷ 24 = 3 批，第 3 批后回到第 1 批），切换后平滑滚回顶部。
- **状态**：骨架屏（12 张，复用 `.sk-*` + `fx-shimmer`）／错误提示（`.state.error`）／空态（「先去番剧目录逛逛」）。
- **一致性**：页头、胶囊条、网格间距、骨架、渐变流动都沿用 `MyCollectionView.vue` / `HomeView.vue` 的类名与变量（`#667eea → #764ba2 → #ff5f6d`），并遵守 `prefers-reduced-motion`。

---

## 4. 推荐算法设计

### 4.1 信号采集

从两张表取用户信号（各限 200 条，防异常数据拖慢）：

```sql
-- 收藏
SELECT subject_id, status, update_time FROM user_collection WHERE username = #{u} ORDER BY update_time DESC LIMIT 200
-- 历史
SELECT subject_id, position_seconds, duration_seconds, update_time
FROM user_play_history WHERE username = #{u} ORDER BY update_time DESC LIMIT 200
```

再按 id 批量取标签（`bgm_anime` 优先，缺失回退 `bgm_subject`，两者都缺则该条信号跳过）。

### 4.2 信号权重

| 来源 | 基础权重 |
| --- | --- |
| 收藏 `collect`（看过） | 3.0 |
| 收藏 `doing`（在看） | 2.6 |
| 收藏 `wish`（想看） | 1.6 |
| 收藏 `hold`（搁置） | 1.0 |
| 收藏 `dropped`（丢弃） | −2.5（负信号，压分且该番不进推荐） |
| 播放历史 | `2.0 × 进度系数 × 近度系数` |

- 进度系数：`duration > 0 ? clamp(position/duration, 0.1, 1.0) : 0.35`；若 `position < 60` 且 `duration > 300`（点开即走），再 `× 0.25`。
- 近度系数：`0.5 ^ (天数 / 半衰期)`，收藏半衰期 120 天（下限 0.55），历史半衰期 60 天（下限 0.4）。
- 同一部番同时出现在收藏与历史时：`w = max(a,b) + 0.5 × min(a,b)`（叠加但不重复放大）。
- `dropped` 的 `subject_id` 额外加入「不推荐集合」，连同已收藏/已观看的一起排除。

### 4.3 标签画像

1. 对每条信号番剧取 `tags`，用**题材标签过滤器**剔除 `TV`/`剧场版`/年份/纯英文/厂牌/`漫画改` 等噪声（规则与 `AnimeService.isGenreTag()` 完全一致）。
2. 每条番的有效标签权重按 `1 / √(标签数)` 分摊，避免标签多的番虚高：

   `v[t] += s_i × (1 / √n_i)`
3. 对 `v` 做 L2 归一化，取贡献最高的 **12 个标签**作为画像（页面顶部展示前 3~6 个）。

### 4.4 候选召回

一条 SQL 用倒排索引召回，按命中标签数 + 热度排序，取前 800 条进内存精算：

```sql
SELECT a.id, a.name, a.name_cn, a.cover, a.rating_score, a.rating_total, a.tags,
       COUNT(*) AS matched
FROM bgm_anime_tag t
JOIN bgm_anime a ON a.id = t.anime_id
WHERE t.tag IN (画像标签)
  AND a.rating_total >= 30
  AND a.id NOT IN (已收藏 / 已观看 / dropped 的 id)
GROUP BY a.id
ORDER BY matched DESC, a.rating_total DESC
LIMIT 800
```

### 4.5 排序打分

| 分量 | 计算 |
| --- | --- |
| 内容分 `content` | `Σ_{t∈候选标签} v[t] × idf(t) / √(候选有效标签数)`，再对候选集 min-max 归一化；`idf(t) = log(1 + 29000 / df(t))`，`df` 由 `bgm_anime_tag` 一次 `GROUP BY tag` 得到 |
| 协同分 `cf` | 同好共现，见 4.6，归一化到 0~1 |
| 质量先验 `q` | `0.7 × clamp((rating_score − 5) / 5, 0, 1) + 0.3 × clamp(log10(rating_total + 1) / 5, 0, 1)` |

最终：

```
有协同信号： score = 0.55 × content + 0.30 × cf + 0.15 × q
无协同信号： score = 0.70 × content + 0.30 × q     （权重重归一化，CF 缺席不拖低分）
冷启动：     score = q（全库热门池）
```

### 4.6 协同过滤（item-based 共现）

以用户自己的信号番为种子，找「同好还收藏/还看了什么」：

```sql
-- 收藏共现
SELECT c2.subject_id AS subjectId, COUNT(*) AS co
FROM user_collection c1
JOIN user_collection c2 ON c2.username = c1.username AND c2.subject_id <> c1.subject_id
WHERE c1.username <> #{u} AND c1.subject_id IN (种子 id)
GROUP BY c2.subject_id ORDER BY co DESC LIMIT 300

-- 历史共现：同结构，表换成 user_play_history，系数 ×0.6
```

`cf = (收藏共现 + 0.6 × 历史共现) / max`，并记录每个候选的**最强共现种子番名**用于生成理由。

### 4.7 多样性与理由

- 每条候选的「主标签」= 内容分贡献最大的标签；按主标签分组轮询出池，**同一标签最多 3 条**，凑满 72 条（3 批 × 24）。
- 理由生成：
  - `cf` 贡献 > `content` 贡献 → `看过《X》的人也看了`（X = 最强共现种子），`reasonType = cf`
  - 否则 → `你常看「主标签」`，`reasonType = tag`
  - 冷启动 → `近期高分热门`，`reasonType = hot`

### 4.8 冷启动

无收藏也无历史（或信号番全部缺失标签）时，直接返回全库热门池，按 `rating_score × log10(rating_total + 10)` 倒序，条件 `rating_total >= 500 AND rating_score >= 7.5`，取 72 条；该池全局共享缓存 30 分钟，不按用户缓存。

---

## 5. 后端设计

### 5.1 新增文件

```
Animation Website/src/main/java/com/animation/aaa/
├── controller/RecommendController.java     GET /api/recommend/list
├── service/RecommendService.java           编排：取信号 → 召回 → 打分 → 多样性 → 缓存
├── service/RecommendScorer.java            纯函数打分器（无 Spring 依赖，可单测）
├── service/RecommendCache.java             缓存读写 + 失效（用 RedisCacheSupport）
├── service/GenreTags.java                  题材标签过滤器（从 AnimeService 抽出的公共规则）
├── mapper/RecommendMapper.java             信号/召回/IDF/共现/热门 全部 @Select
└── model/
    ├── RecommendPage.java                  record：batch/totalBatches/coldStart/basis/list
    ├── RecommendItem.java                  record：卡片字段 + tags + reason + reasonType
    └── RecommendBasis.java                 record：collected/played/tags
```

**改动文件**

- `config/WebConfig.java`：`excludePathPatterns` + `addViewControllers` 各加 `/recommend`
- `service/AnimeService.java`：`isGenreTag()` 改为委托 `GenreTags.isGenre(tag)`，删除本地 `META_TAGS`（避免两份规则漂移）
- `service/UserCollectionService.java`：`setStatus` / `remove` 成功后调 `RecommendCache.evict(username)`（收藏变更立即生效）

### 5.2 接口契约

`GET /api/recommend/list?batch=1&size=24`

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "batch": 1,
    "totalBatches": 3,
    "size": 24,
    "coldStart": false,
    "basis": {
      "collected": 12,
      "played": 8,
      "tags": ["奇幻", "战斗", "科幻"]
    },
    "list": [
      {
        "id": 513878,
        "name": "サイバーパンク エッジランナーズ 2",
        "nameCn": "赛博朋克：边缘行者 2",
        "cover": "https://lain.bgm.tv/pic/cover/l/db/94/513878_5f77g.jpg",
        "ratingScore": 8.6,
        "ratingTotal": 12345,
        "tags": ["科幻", "赛博朋克"],
        "reason": "你常看「科幻」",
        "reasonType": "tag"
      }
    ]
  }
}
```

- `batch` 从 1 起，超出 `totalBatches` 时取模回绕；`size` 限制 1~48，默认 24。
- 未登录 → 拦截器 401；无任何数据且热门池也为空（极端情况）→ `list: []`，前端走空态。

### 5.3 缓存

| Key | 内容 | TTL | 失效 |
| --- | --- | --- | --- |
| `anime:rec:pool:{username}` | 排好序的 72 条候选（JSON） | 5 分钟 | 收藏增删改立即 `DEL`；播放历史靠 TTL（每 5 秒上报，不能每次都清） |
| `anime:rec:hot` | 全库热门池 72 条 | 30 分钟 | 自然过期 |

- 读写全部走 `RedisCacheSupport`：Redis 挂掉时熔断 30 秒并直接实时计算，接口不报错、只是变慢。
- 池子不足 72 条时按实际条数算 `totalBatches`（至少 1）。

### 5.4 性能预期

| 场景 | 查询 | 预期耗时 |
| --- | --- | --- |
| 缓存命中 | 0 | < 5 ms |
| 缓存未命中（有画像） | 信号 2 次 + 标签 1 次 + IDF 1 次 + 召回 1 次 + 共现 2 次 | 60~120 ms |
| 冷启动 | 热门 1 次（通常命中全局缓存） | < 10 ms |

候选集固定上限 800 条进内存打分，标签画像最多 12 个标签，均为常量级开销。

---

## 6. 前端设计

### 6.1 改动文件

| 文件 | 改动 |
| --- | --- |
| `src/components/SideBar.vue` | `items` 加一项；`isActive` 加 `recommend` 分支 |
| `src/router/index.js` | 新增 `/recommend` 子路由，`vfs()` 包装 + `meta.vfsView` |
| `src/views/RecommendView.vue` | **新增**：页头 + 画像胶囊条 + 换一批 + 卡片网格 + 三态 |
| `src/styles/layout.css` | 仅在需要时补 `.side-bar` 相关窄屏规则（预计不动） |

### 6.2 页面逻辑

```js
const batch = ref(1)
const size = 24
const data = ref({coldStart: false, basis: {}, list: [], totalBatches: 1})
const loading = ref(true)
const switching = ref(false)   // 换一批专用，避免整页骨架闪烁

load()           // 首次：loading=true → 骨架屏
switchBatch()    // 换一批：switching=true → 卡片轻微淡出，按钮转圈，禁用重复点击
```

- 首次加载与切批都请求同一接口，`batch` 递增；`batch > totalBatches` 时前端回绕到 1。
- 切批后 `window.scrollTo({top: 0, behavior: 'smooth'})`，同批内不重复渲染同一部番。
- 401 直接 `return`（`request()` 已处理跳转）；其他错误落到 `.state.error`。

### 6.3 样式要点

- 页头复用 `.page-header` + `.fx-gradient-text`，副标题 `.sub`。
- 胶囊条复用 `.tab-bar` 的毛玻璃参数（`rgba(255,255,255,.55)` + `blur(16px)` + `1px` 白边 + 内阴影）。
- 「换一批」按钮：渐变底 `linear-gradient(135deg,#667eea,#764ba2 55%,#ff5f6d)` + `fx-gradient-flow` 缓慢流动，hover 上浮 1px，`:active` 缩到 0.96，禁用态降透明度。
- 理由角标：`tag` → 紫底、`cf` → 粉底、`hot` → 橙底，统一 `border-radius: 8px`、`font-size: 11px`、内白描边，与 `MyCollectionView` 的 `.status-tag` 完全同规格。
- 网格 `repeat(auto-fill, minmax(172px, 1fr))`，间距 `22px 18px`，与首页/追番页一致。
- 全部动效在 `prefers-reduced-motion: reduce` 下关闭。

---

## 7. 实施顺序

1. **抽公共标签过滤器** `GenreTags`，`AnimeService` 改为调用它（行为不变，先跑一次目录页回归）。
2. **建数据层**：`RecommendMapper`（5 组 SQL）+ `RecommendItem / RecommendPage / RecommendBasis`。
3. **写打分器** `RecommendScorer` + 单测（纯函数：权重、衰减、负信号、多样性、冷启动、CF 缺席时的重归一化）。
4. **写服务层** `RecommendService`：串联取信号 → 召回 → 打分 → 多样性 → 组装理由 → 写缓存。
5. **写控制器** `RecommendController`，参数校验 + `Result` 包装。
6. **接缓存与失效** `RecommendCache`，挂到 `UserCollectionService` 的写操作上。
7. **前端**：`SideBar.vue` → `router/index.js` → `RecommendView.vue`。
8. **放行路由** `WebConfig`（`/recommend` 免 token + SPA 回退）。
9. **自测与验收**（见第 8 节），补 README 一句话说明。

---

## 8. 测试与验收

### 8.1 单元测试（新增 `RecommendScorerTest`）

- `dropped` 的番既不出现在推荐里，其标签也在画像里压分
- 收藏 > 想看 > 搁置 的权重顺序
- 播放进度 5% 与 95% 的权重差；`position=30s / duration=1400s` 被降权
- 老记录（>1 年）不会归零（半衰期下限生效）
- 无 CF 信号时权重重归一化，不会整体低分
- 同一主标签超过 3 条时被截断，池子仍能凑满
- 冷启动：无信号 → `coldStart=true`、`reasonType=hot`
- 空画像 / 标签全噪声 → 退化为热门，不抛异常

### 8.2 手工验收清单

1. 新用户（无收藏无历史）打开 `/recommend` → 显示热门，角标「近期高分热门」，页头提示为热门推荐。
2. 有 3 部同标签收藏 → 推荐结果中该标签占比明显偏高，角标显示「你常看「奇幻」」。
3. 已收藏/已观看的番**不出现**在推荐列表里。
4. 连点「换一批」3 次 → 三批内容互不重复，第 4 次回到第 1 批；按钮不重复触发请求。
5. 停掉 Redis → 页面仍能出结果（慢一些），控制台出现「Redis 不可用…跳过缓存」告警。
6. 新增一条收藏后刷新 → 推荐结果立刻变化（缓存被清）。
7. 直接访问并刷新 `http://localhost:5173/recommend` → 不 404、不被拦 401。
8. 侧边栏「猜你喜欢」高亮正确；进入详情页后「番剧目录」高亮、其余不高亮。
9. 窄屏（≤900px）卡片正常换行，胶囊条不溢出。
10. 点击任意卡片 → 进入对应番剧详情页。

---

## 9. 风险与取舍

| 风险 | 处理 |
| --- | --- |
| 标签噪声（`TV`/年份/厂牌/角色名）污染画像 | 统一走 `GenreTags` 过滤，与目录页分类口径完全一致 |
| 推荐同质化（24 部全是异世界） | 主标签分组轮询 + 单标签上限 3 条 |
| 播放历史每 5 秒上报导致缓存失效风暴 | 历史写入**不**清缓存，只靠 5 分钟 TTL；收藏写入才清 |
| 新番 `tags` 为空（详情未补全） | 召回阶段自动跳过无标签候选；热门池不依赖标签，仍可用 |
| 接口变慢拖累整页 | 候选上限 800、信号上限 200 条、标签 12 个；Redis 故障直接实时算，不影响可用性 |

---

