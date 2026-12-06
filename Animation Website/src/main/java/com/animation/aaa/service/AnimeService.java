package com.animation.aaa.service;

import com.animation.aaa.model.BgmDetail;
import com.animation.aaa.model.BgmItem;
import com.animation.aaa.model.BgmPage;
import com.animation.aaa.model.BgmSubject;
import com.animation.aaa.model.CatalogStatus;
import com.animation.aaa.model.TagCount;
import com.animation.aaa.model.WeekdayGroup;
import com.animation.aaa.mapper.BgmAnimeMapper;
import com.animation.aaa.mapper.BgmAnimeTagMapper;
import com.animation.aaa.mapper.BgmSubjectMapper;
import com.animation.aaa.mapper.BgmTagStatMapper;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 番剧数据服务（数据源：Bangumi api.bgm.tv，中文标题/简介原生齐全）。
 *
 * 读取侧：页面接口只查本地库 bgm_subject / bgm_anime，不等待外部 API；
 * 同步侧：定时任务拉取上游数据 upsert 入库，详情页按 7 天保鲜期后台异步回补。
 * 封面存 lain.bgm.tv 的 URL，由浏览器直连。
 * 抓取会跟随 Windows 系统代理，代理不可用时自动降级直连、恢复后自动切回；
 * 也可在 application.yml 配 anime.http.proxy-host/proxy-port 强制指定。
 *
 * 方法：
 *   getSeasonByWeekday：当季番剧按更新星期分组（首页七栏展示）
 *   getDetail：番剧详情读取（超 7 天保鲜期后台异步回补）
 *   getCatalogPage：全量目录分页读取（支持关键词/标签筛选）
 *   getTopTags：分类栏 Top 题材标签统计（读计数物化表，关系表变更后节流异步重建）
 *   syncSeason：同步当季列表入库
 *   startFullSyncAsync：异步触发全量目录重建（自愈功能）
 *   fullSyncCatalog：全量目录同步（重建数据库时）
 *   syncCatalogNew：全量目录增量同步（只回拉新增的尾部页）
 *   catalogCount：本地已收录条数
 *   getCatalogStatus：全量目录同步进度快照
 */
@Slf4j
@Service
public class AnimeService {

    private static final String BASE = "https://api.bgm.tv";

    /** 周一~周日中文标签（下标 0~6 对应 weekday 1~7） */
    private static final String[] WEEKDAY_LABELS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    /** 单次外部请求的重试次数与退避 */
    private static final int FETCH_MAX_ATTEMPTS = 3;
    private static final long FETCH_RETRY_BACKOFF_MS = 1500;
    /** Bangumi 要求带浏览器 UA，匿名即可访问 */
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36";
    /**
     * 代理被判定拒绝连接后的冷却时长：冷却期内直接走直连，避免每条请求都白等一次失败；
     * 冷却结束后下一轮请求会重新尝试代理，因此代理恢复后无需重启服务。
     */
    private static final long PROXY_RETRY_COOLDOWN_MS = 60_000L;

    /* ===== 全量目录（bgm_anime）同步参数 ===== */
    /** 目录列表接口每页条数（/v0/subjects 上限 50） */
    private static final int CATALOG_PAGE_SIZE = 50;
    /** 全量/增量翻页时页间 sleep，控制匿名限流 */
    private static final long CATALOG_PAGE_INTERVAL_MS = 300;
    /** 目录搜索关键词与标签长度上限（防恶意超长查询穿透） */
    private static final int MAX_KEYWORD_LEN = 50;
    private static final int MAX_TAG_LEN = 64;
    /** 增量单轮最多回补的尾部页数（每页 50 部 → 最多 1000 部/轮），防止长期未同步时一次拉爆 */
    private static final int CATALOG_INCREMENTAL_MAX_PAGES = 20;

    /* ===== 分类栏 Top 标签：读计数物化表 bgm_tag_stat（约 0.2ms）；关系表变更后节流异步重建 ===== */
    /** 从物化表取前 300 个高频标签再过滤，保证剔除非题材标签后仍能凑满 20 个 */
    private static final int TAG_SCAN_LIMIT = 300;
    /** 过滤后的返回上限（最多返回 50 个） */
    private static final int TAG_RESULT_LIMIT = 50;
    /**
     * 两次重建的最小间隔。详情懒补由用户访问触发，翻几个详情页就会改好几次关系表，
     * 不节流的话每次都要对 18 万行关系表重聚合，比原先的 1 小时缓存还差。
     */
    private static final long TAG_STAT_REBUILD_MIN_INTERVAL_MS = 5 * 60 * 1000L;
    /**
     * 不作为分类展示的“元标签”：格式/载体、地区、改编来源、年代/杂项、厂牌。
     * 纯英文（TV/WEB/OVA/工作室名等）、纯数字（年份）、以“改”结尾（漫画改等）另由规则过滤。
     */
    private static final Set<String> META_TAGS = Set.of(
            "短片", "剧场版", "动画", "泡面番", "动画片", "动画电影", "独立ova", "电影", "总集篇",
            "定格动画", "动态漫画", "mv", "未定档", "实验", "赛璐珞",
            "欧美", "中国", "国产", "日本", "美国", "日本动画", "法国", "国漫", "韩国", "英国", "国产动画",
            "原创", "改编", "童年", "旧物", "空", "无",
            "迪士尼", "东映", "東映アニメーション", "上海美术电影制片厂");
    /** 标签数据最近一次变更时刻（写路径推进；与 tagStatSyncedAt 比较判断物化表是否落后） */
    private volatile long tagStatDirtyAt = 0L;
    /** 已同步进物化表的数据时刻（重建成功后推进到“重建开始时刻”，重建期间的变更仍会被判脏） */
    private volatile long tagStatSyncedAt = 0L;
    /** 最近一次重建尝试时刻（失败退避：持续失败时不会每次读请求都排一次任务） */
    private volatile long tagStatAttemptAt = 0L;
    /** 重建任务单飞标志：并发读请求同时发现落后时只排一个重建任务 */
    private final AtomicBoolean tagStatRebuilding = new AtomicBoolean(false);
    /** 有效标签内存白名单（volatile + 不可变 Set 整包替换，无锁并发读，防无效 tag 穿透） */
    private volatile Set<String> validTags = Set.of();

    private final BgmSubjectMapper bgmSubjectMapper;
    private final BgmAnimeMapper bgmAnimeMapper;
    /** 标签关系表（tag → anime_id 反向索引）：标签筛选计数走覆盖索引，替代 FIND_IN_SET 全表扫描 */
    private final BgmAnimeTagMapper bgmAnimeTagMapper;
    /** 标签计数物化表：分类栏 TopN 直读，避免每次对关系表做 GROUP BY */
    private final BgmTagStatMapper bgmTagStatMapper;
    /** 标签关系表整表重建放在事务里，重建窗口内读请求看到旧快照而不是空表 */
    private final TransactionTemplate txTemplate;
    /** 目录总数 Redis 缓存 */
    private final CatalogCountCache catalogCountCache;
    /** 线程池 */
    private final ThreadPoolTaskExecutor bgmSyncExecutor;
    /** yml 显式指定的代理（优先于系统代理）；留空则跟随 Windows 系统代理 */
    private final String configuredProxyHost;
    private final int configuredProxyPort;
    /** 抓取专用 RestClient：线路切换时整体重建（volatile，读取无锁） */
    private volatile RestClient restClient;
    /** 当前抓取线路描述（"直连" / "127.0.0.1:7897"），用于日志与切换判定 */
    private volatile String routeDesc = "";
    /** 代理冷却截止时间：早于此时间不走代理（用于代理闪断时快速降级） */
    private volatile long proxyRetryAt = 0L;

    /** 正在做"读时补全"的 subject id，防同一部并发重复回源 */
    private final Set<Integer> enriching = ConcurrentHashMap.newKeySet();

    /** 同步侧锁：不与读接口争锁 */
    private final Object seasonLock = new Object();
    /** 目录全量同步互斥锁 + 运行标志（全量与增量互斥，避免同时翻页打架） */
    private final Object catalogLock = new Object();
    private final AtomicBoolean catalogRunning = new AtomicBoolean(false);
    /** 全量进度快照（供状态查询）：上游 total / 本轮已处理条数 */
    private volatile int catalogUpstreamTotal = -1;
    private volatile long catalogProcessed = 0;

    public AnimeService(BgmSubjectMapper bgmSubjectMapper,
                        BgmAnimeMapper bgmAnimeMapper,
                        BgmAnimeTagMapper bgmAnimeTagMapper,
                        BgmTagStatMapper bgmTagStatMapper,
                        TransactionTemplate txTemplate,
                        CatalogCountCache catalogCountCache,
                        @Qualifier("bgmSyncExecutor") ThreadPoolTaskExecutor bgmSyncExecutor,
                        @Value("${anime.http.proxy-host:}") String proxyHost,
                        @Value("${anime.http.proxy-port:0}") int proxyPort) {
        this.bgmSubjectMapper = bgmSubjectMapper;
        this.bgmAnimeMapper = bgmAnimeMapper;
        this.bgmAnimeTagMapper = bgmAnimeTagMapper;
        this.bgmTagStatMapper = bgmTagStatMapper;
        this.txTemplate = txTemplate;
        this.catalogCountCache = catalogCountCache;
        this.bgmSyncExecutor = bgmSyncExecutor;
        this.configuredProxyHost = proxyHost;
        this.configuredProxyPort = proxyPort;
        // 首次选路：系统代理可用则走代理，否则直连（详见 refreshRoute）
        refreshRoute();
    }

    @PostConstruct
    void initValidTags() {
        reloadValidTags();
    }

    /** 重新加载全部有效标签白名单；空库或异常时保留为空集合（放行请求不误杀） */
    public void reloadValidTags() {
        try {
            List<String> tags = bgmTagStatMapper.selectAllTags();
            if (tags == null || tags.isEmpty()) {
                tags = bgmAnimeTagMapper.selectAllTags();
            }
            if (tags == null || tags.isEmpty()) {
                this.validTags = Set.of();
                return;
            }
            this.validTags = tags.stream()
                    .filter(t -> t != null && !t.isBlank())
                    .map(String::trim)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        } catch (Exception e) {
            log.warn("加载标签白名单失败，本次放行标签校验: {}", e.getMessage());
        }
    }

    /* ==================== 读取==================== */

    /**
     * 当季番剧按更新星期（周一~周日）分组，供首页分栏展示。
     * 固定返回 1~7 七个分组
     * 库为空时异步触发一次当季同步。
     */
    public List<WeekdayGroup> getSeasonByWeekday() {
        if (bgmSubjectMapper.count() == 0) {
            triggerAsync(this::syncSeason, "当季列表补偿同步");
            return emptyWeekdayGroups();   //返回值是星期和番剧对应
        }
        List<BgmItem> all = bgmSubjectMapper.selectAllOrderByWeekday();
        // 已按 weekday 升序 + 热度倒序，按 weekday 桶分装
        List<BgmItem>[] buckets = newListArray(8);
        List<BgmItem> other = new ArrayList<>();
        for (BgmItem s : all) {
            Integer w = s.airWeekday();
            if (w != null && w >= 1 && w <= 7) {
                buckets[w].add(s);    //表示周几有什么番
            } else {
                other.add(s);        //airday为空时触发
            }
        }
        List<WeekdayGroup> groups = new ArrayList<>();
        for (int w = 1; w <= 7; w++) {
            groups.add(new WeekdayGroup(w, WEEKDAY_LABELS[w - 1], buckets[w]));
        }
        if (!other.isEmpty()) {
            groups.add(new WeekdayGroup(0, "其他", other));
        }
        return groups;
    }

    private List<WeekdayGroup> emptyWeekdayGroups() {
        List<WeekdayGroup> groups = new ArrayList<>();
        for (int w = 1; w <= 7; w++) {
            groups.add(new WeekdayGroup(w, WEEKDAY_LABELS[w - 1], List.of()));
        }
        return groups;
    }

    /**
     * 详情页读取：查本地库并立即返回；只要距上次成功回源超过 7 天保鲜期
     * （或从未补过），就在后台无条件重新抓取一次并刷新全部详情字段，不阻塞当前请求
     * （失败保留旧数据，下次访问再试）；保鲜期内不重复抓取。
     *
     * @return 详情数据；库中无此作品时返回 null
     */
    public BgmDetail getDetail(Integer id) {
        if (id == null || id <= 0) {
            return null;
        }
        BgmSubject row = bgmSubjectMapper.selectById(id);
        boolean fromAnime = false;
        // 当季表没有 → 回退到全量目录表 bgm_anime（目录页点进来的条目大多只在此表）
        if (row == null) {
            row = bgmAnimeMapper.selectById(id);
            fromAnime = true;
        }
        if (row == null) {
            return null;
        }
        // 出了 7 天保鲜期就重抓一次，
        boolean needEnrich = row.getDetailSyncTime() == null
                || row.getDetailSyncTime().isBefore(LocalDateTime.now().minusDays(7));
        if (needEnrich && enriching.add(id)) {
            // 异步刷新：本次仍先返回库里的旧数据，后台补完后前端静默重拉即可拿到新值。
            boolean animeRow = fromAnime;
            triggerAsync(() -> {
                try {
                    if (animeRow) {
                        enrichAnimeOne(id);
                    } else {
                        enrichOne(id);
                    }
                } catch (Exception e) {
                    log.warn("详情异步补全失败 id={}: {}（保留已有字段）", id, e.getMessage());
                } finally {
                    enriching.remove(id);
                }
            }, "详情异步补全-" + id, () -> enriching.remove(id));
        }
        return row == null ? null : toDetail(row);
    }

    /**
     * 番剧目录分页读取（读全量表 bgm_anime，page 从 1 起，按热度倒序）。
     * keyword 非空时按原名/中文名模糊过滤；tag 非空时按标签精确过滤（FIND_IN_SET）。
     */
    public BgmPage getCatalogPage(int page, int size, String keyword, String tag) {
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        String kw = (keyword == null || keyword.isBlank()) ? null : keyword.trim();
        String tg = (tag == null || tag.isBlank()) ? null : tag.trim();
        if ((kw != null && kw.length() > MAX_KEYWORD_LEN)
                || (tg != null && (tg.length() > MAX_TAG_LEN || !isAllowedTag(tg)))) {
            return new BgmPage(0, p, s, List.of());
        }
        // 总数走 Redis：缓存做翻页免回源（未命中时加互斥锁防击穿）
        int total = catalogCountCache.getOrLoad(kw, tg, () -> countCatalog(kw, tg));
        List<BgmItem> list = total == 0
                ? List.of()
                : bgmAnimeMapper.selectPageFiltered((p - 1) * s, s, kw, tg);
        return new BgmPage(total, p, s, list);
    }

    private boolean isAllowedTag(String tag) {
        Set<String> allowed = this.validTags;
        return allowed.isEmpty() || allowed.contains(tag);
    }

    /**
     * 目录总数：无标签时走原名/中文名模糊；有标签时走关系表覆盖索引，
     *
     */
    private int countCatalog(String kw, String tg) {
        if (tg == null) {
            return bgmAnimeMapper.countByKeyword(kw);
        }
        return kw == null
                ? bgmAnimeTagMapper.countByTag(tg)
                : bgmAnimeTagMapper.countByTagAndKeyword(tg, kw);
    }

    /**
     * 分类筛选用：读标签计数物化表，按出现次数倒序取前 N（默认 20）的“题材标签”。
     * 过滤掉 TV/剧场版/欧美/年份 等非题材标签。
     * 物化表尚未建立快照（首次启动/重建失败）时回退到关系表实时统计，并标记待重建。
     */
    public List<TagCount> getTopTags(int limit) {
        int n = Math.max(1, Math.min(limit, TAG_RESULT_LIMIT));
        List<TagCount> top = bgmTagStatMapper.selectTopTags(TAG_SCAN_LIMIT);
        if (top.isEmpty()) {
            // 物化表为空：先用关系表兜底，避免分类栏整栏空白；随后由异步重建补齐快照
            top = bgmAnimeTagMapper.selectTopTags(TAG_SCAN_LIMIT);
            markTagStatDirty();
        }
        List<TagCount> filtered = top.stream()
                .filter(t -> isGenreTag(t.getTag()))
                .limit(TAG_RESULT_LIMIT)
                .toList();
        maybeRefreshTagStatAsync();
        return filtered.size() > n ? new ArrayList<>(filtered.subList(0, n)) : filtered;
    }

    /** 标记标签计数可能落后于关系表（任何改写 bgm_anime_tag 的路径都要调用） */
    private void markTagStatDirty() {
        tagStatDirtyAt = System.currentTimeMillis();
    }

    /**
     * 物化表落后时按最小间隔触发一次异步重建（单飞 + 失败退避）。
     * 本次请求仍返回旧快照，重建完成后下一批请求即可读到新计数。
     */
    private void maybeRefreshTagStatAsync() {
        long now = System.currentTimeMillis();
        if (tagStatDirtyAt <= tagStatSyncedAt) {
            return; // 物化表已是最新
        }
        if (now - tagStatAttemptAt < TAG_STAT_REBUILD_MIN_INTERVAL_MS) {
            return; // 距上次重建尝试不足间隔，等下一次读请求补触发
        }
        if (!tagStatRebuilding.compareAndSet(false, true)) {
            return; // 已有重建在跑
        }
        tagStatAttemptAt = now;
        Runnable release = () -> tagStatRebuilding.set(false);
        triggerAsync(() -> {
            try {
                rebuildTagStat();
            } finally {
                release.run();
            }
        }, "标签计数表重建", release);
    }

    /** 判断是否为“题材类”标签：排除纯英文/数字、改编来源及 META_TAGS 中的格式/地区等元标签 */
    private static boolean isGenreTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return false;
        }
        String t = tag.trim();
        if (t.matches("^[\\x00-\\x7F]+$") || t.matches("^\\d+$")) {
            return false;
        }
        if (t.endsWith("改")) { // 漫画改/小说改/游戏改/网文改/GAL改……
            return false;
        }
        return !META_TAGS.contains(t.toLowerCase(Locale.ROOT));
    }

    /* ==================== 同步侧（定时任务调用，写库） ==================== */

    /**
     * 同步当季列表：GET /calendar 一次返回全部在播番剧（含中文名/评分/封面），upsert 入库。
     * 只更新基础字段，已补全的详情列不受影响。
     * @return 写入条数；-1 表示拉取失败，旧数据保留
     */
    public int syncSeason() {
        synchronized (seasonLock) {
            try {
                CalendarDay[] days = fetchWithRetry("calendar", () ->
                        restClient.get().uri(BASE + "/calendar")
                                .retrieve().body(CalendarDay[].class));
                if (days == null || days.length == 0) {
                    log.warn("Bangumi 日历拉取失败（已重试），保留旧数据");
                    return -1;
                }
                LocalDateTime now = LocalDateTime.now();
                int count = 0;
                for (CalendarDay day : days) {
                    if (day.items() == null) {
                        continue;
                    }
                    for (CalendarItem it : day.items()) {
                        if (it.id() == null || it.name() == null) {
                            continue;
                        }
                        bgmSubjectMapper.upsertBasic(toEntity(it, now));
                        count++;
                    }
                }
                log.info("Bangumi 当季列表同步完成，共 {} 部入库", count);
                return count;
            } catch (Exception e) {
                log.error("Bangumi 当季列表同步异常，保留旧数据", e);
                return -1;
            }
        }
    }

    /** 单部详情补全：拉详情接口并 UPDATE；返回是否成功 */
    private boolean enrichOne(Integer id) {
        SubjectDetail d = fetchWithRetry("subject-" + id, () ->
                restClient.get().uri(BASE + "/v0/subjects/{id}", id)
                        .retrieve().body(SubjectDetail.class));
        if (d == null || d.id() == null) {
            log.warn("Bangumi 详情拉取失败 id={}", id);
            return false;
        }
        bgmSubjectMapper.updateDetail(toDetailEntity(d));
        return true;
    }

    /** 全量目录表单部详情补全：同样拉 /v0/subjects/{id}，UPDATE 写回 bgm_anime */
    private boolean enrichAnimeOne(Integer id) {
        SubjectDetail d = fetchWithRetry("anime-" + id, () ->
                restClient.get().uri(BASE + "/v0/subjects/{id}", id)
                        .retrieve().body(SubjectDetail.class));
        if (d == null || d.id() == null) {
            log.warn("Bangumi 目录详情拉取失败 id={}", id);
            return false;
        }
        BgmSubject entity = toDetailEntity(d);
        bgmAnimeMapper.updateDetail(entity);
        // 详情接口的标签可能比列表更全，同步刷新该部的标签关系
        refreshTagIndex(entity);
        // 懒补由用户访问触发，只按间隔异步重建计数，避免每翻一个详情页就排一次全表聚合
        maybeRefreshTagStatAsync();
        return true;
    }

    /* ==================== 标签关系表（bgm_anime_tag）维护 ==================== */

    /**
     * 全量重建标签关系表：清空 + 按 tags 列重新拆分写入。
     * 18 万行约 1~2 秒，放在事务里执行，重建窗口内读请求看到旧快照而不是空表。
     * 整表重写后同步重建计数物化表（标签数万级行，约几十毫秒）。
     */
    private void rebuildTagIndex() {
        long t0 = System.currentTimeMillis();
        try {
            txTemplate.executeWithoutResult(status -> {
                bgmAnimeTagMapper.deleteAll();
                bgmAnimeTagMapper.rebuildAll();
            });
            log.info("标签关系表重建完成，耗时 {} ms", System.currentTimeMillis() - t0);
            markTagStatDirty();
            rebuildTagStat();
        } catch (Exception e) {
            log.error("标签关系表重建失败（标签筛选会退化到旧口径）", e);
        }
    }

    /** 单部番剧的标签关系重算（先删后插）；失败只记日志，不阻断同步主流程 */
    private void refreshTagIndex(BgmSubject s) {
        if (s == null || s.getId() == null) {
            return;
        }
        try {
            bgmAnimeTagMapper.deleteByAnimeId(s.getId());
            List<String> tags = splitTags(s.getTags());
            if (!tags.isEmpty()) {
                bgmAnimeTagMapper.insertTags(s.getId(), tags);
            }
            // 关系表变了，计数物化表落后：此处只打标记，何时重建由调用方决定（同步或节流异步）
            markTagStatDirty();
        } catch (Exception e) {
            log.warn("标签关系更新失败 id={}: {}", s.getId(), e.getMessage());
        }
    }

    /**
     * 重建标签计数物化表：清空 + 按关系表重新聚合，事务内整表覆盖。
     * 读请求在重建窗口内看到的是旧快照；标签去重后万级行，DELETE + INSERT 约几十毫秒。
     *
     * @return 是否成功；失败时保留脏标记，间隔到了由读路径重试
     */
    private boolean rebuildTagStat() {
        long begin = System.currentTimeMillis(); // 快照时刻：此后提交的关系表变更仍会被判脏
        try {
            txTemplate.executeWithoutResult(status -> {
                bgmTagStatMapper.deleteAll();
                bgmTagStatMapper.rebuildAll();
            });
            // 推进到 begin 而非当前时刻：重建期间发生的变更（dirtyAt > begin）下一轮仍会触发重建
            tagStatSyncedAt = Math.max(tagStatSyncedAt, begin);
            reloadValidTags();
            log.info("标签计数表重建完成，耗时 {} ms", System.currentTimeMillis() - begin);
            return true;
        } catch (Exception e) {
            log.error("标签计数表重建失败（分类栏继续读旧快照）", e);
            return false;
        }
    }

    /** 逗号分隔的 tags → 去重后的标签列表（截断到表字段长度 64） */
    private static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return Arrays.stream(tags.split(","))
                .map(String::trim)
                .filter(x -> !x.isEmpty())
                .distinct()
                .map(x -> x.length() > 64 ? x.substring(0, 64) : x)
                .toList();
    }

    /* ==================== 全量目录同步（bgm_anime：初始化 + 定时增量） ==================== */

    /**
     * 后台自动判定异步触发全量目录重建；
     * 立即返回，不阻塞请求。幂等：若已有全量在跑，fullSyncCatalog 内部会拒绝重复触发。
     */
    public void startFullSyncAsync() {
        triggerAsync(() -> fullSyncCatalog(), "Bangumi 全量目录初始化");
    }

    /**
     * 手动触发数据库补全
     */
    public int fullSyncCatalog() {
        if (!catalogRunning.compareAndSet(false, true)) {
            log.warn("Bangumi 全量目录同步已在运行，忽略重复触发");
            return -1;
        }
        synchronized (catalogLock) {
            try {
                AnimeListPage first = fetchCatalogPage(0);
                if (first == null || first.total() <= 0) {
                    log.warn("Bangumi 目录首页拉取失败/为空，放弃全量");
                    return -1;
                }
                int total = first.total();
                catalogUpstreamTotal = total;
                catalogProcessed = 0;
                LocalDateTime now = LocalDateTime.now();
                int processed = 0;
                int failedPages = 0;
                for (int offset = 0; offset < total; offset += CATALOG_PAGE_SIZE) {
                    AnimeListPage pg = (offset == 0) ? first : fetchCatalogPage(offset);
                    if (pg == null || pg.data() == null) {
                        failedPages++;
                        log.warn("Bangumi 目录 offset={} 页拉取失败（已重试），跳过", offset);
                    } else {
                        for (AnimeListItem it : pg.data()) {
                            if (it.id() == null || it.name() == null) {
                                continue;
                            }
                            bgmAnimeMapper.upsertFull(toCatalogEntity(it, now));
                            processed++;
                        }
                    }
                    catalogProcessed = processed;
                    sleep(CATALOG_PAGE_INTERVAL_MS);
                }
                log.info("Bangumi 全量目录同步完成：处理 {} 条，失败 {} 页，本地累计 {} 条",
                        processed, failedPages, bgmAnimeMapper.count());
                rebuildTagIndex();   // 内部会同步重建计数物化表
                catalogCountCache.evictAll();
                return processed;
            } catch (Exception e) {
                log.error("Bangumi 全量目录同步异常", e);
                return -1;
            } finally {
                catalogRunning.set(false);
            }
        }
    }

    /**
     * 定时增量（判断有无新动画 → 入库）：
     *   1) 单次 limit=1 读取上游 total；
     *   2) 与本地 count 比较：total>local 即判定“有新动画”；
     *   3) 列表按 id 升序、新番落在尾部 → 只回拉最后几页 upsert（不重拉全表）。
     * 未初始化（local=0）时不动作并提示先跑全量；全量进行中同样跳过避免打架。
     *
     * @return 本轮真正新增条数；-1 表示未初始化或上游不可达；0 表示无新增
     */
    public int syncCatalogNew() {
        if (catalogRunning.get()) {
            return 0; // 全量正在跑，交给全量负责
        }
        synchronized (catalogLock) {
            try {
                AnimeListPage head = fetchCatalogPage(0);
                if (head == null || head.total() <= 0) {
                    log.warn("Bangumi 目录增量：上游 total 获取失败，跳过本轮");
                    return -1;
                }
                int total = head.total();
                int local = catalogCount();
                if (local == 0) {
                    log.warn("Bangumi 目录增量：bgm_anime 为空，尚未做全量初始化，跳过（total={}）", total);
                    return -1;
                }
                if (total <= local) {
                    return 0; // 无新动画
                }
                int delta = total - local;
                int pages = (int) Math.min(CATALOG_INCREMENTAL_MAX_PAGES,
                        Math.ceil(delta / (double) CATALOG_PAGE_SIZE));
                int start = Math.max(0, total - pages * CATALOG_PAGE_SIZE);
                LocalDateTime now = LocalDateTime.now();
                int inserted = 0, scanned = 0;
                for (int offset = start; offset < total; offset += CATALOG_PAGE_SIZE) {
                    AnimeListPage pg = fetchCatalogPage(offset);
                    if (pg == null || pg.data() == null) {
                        log.warn("Bangumi 目录增量 offset={} 失败，跳过", offset);
                        continue;
                    }
                    for (AnimeListItem it : pg.data()) {
                        if (it.id() == null || it.name() == null) {
                            continue;
                        }
                        scanned++;
                        BgmSubject entity = toCatalogEntity(it, now);
                        // affectedRows=1 表示新插入（=2 为更新，=0 为无变化）
                        if (bgmAnimeMapper.upsertFull(entity) == 1) {
                            inserted++;
                        }
                        // 重拉的尾部条目标签也可能变化，逐条刷新关系表
                        refreshTagIndex(entity);
                    }
                    sleep(CATALOG_PAGE_INTERVAL_MS);
                }
                log.info("Bangumi 目录增量：本地 {} / 上游 {}，扫 {} 条新增 {} 条", local, total, scanned, inserted);
                if (scanned > 0) {
                    catalogCountCache.evictAll();
                    // 本轮 refreshTagIndex 已逐条打脏，这里同步重建一次，下一轮分类栏就是新计数
                    rebuildTagStat();
                }
                return inserted;
            } catch (Exception e) {
                log.error("Bangumi 目录增量异常", e);
                return -1;
            }
        }
    }

    /** 本地 bgm_anime 已收录条数（启动自愈判定是否空库用） */
    public int catalogCount() {
        return bgmAnimeMapper.count();
    }

    /** 全量目录同步状态快照（供触发后轮询进度） */
    public CatalogStatus getCatalogStatus() {
        return new CatalogStatus(catalogRunning.get(), catalogUpstreamTotal,
                catalogProcessed, bgmAnimeMapper.count(), bgmAnimeMapper.maxId());
    }

    /** 拉取目录列表某页（type=2 动画，按 id 升序）；失败返回 null */
    private AnimeListPage fetchCatalogPage(int offset) {
        return fetchWithRetry("catalog-offset-" + offset, () ->
                restClient.get()
                        .uri(BASE + "/v0/subjects?type=2&limit=" + CATALOG_PAGE_SIZE + "&offset=" + offset)
                        .retrieve().body(AnimeListPage.class));
    }

    /** 列表项 → bgm_anime 实体（复用 BgmSubject）；标签取按人数排序前 8；hold 来自 on_hold */
    private static BgmSubject toCatalogEntity(AnimeListItem it, LocalDateTime syncTime) {
        BgmSubject s = new BgmSubject();
        s.setId(it.id());
        s.setName(it.name());
        s.setNameCn(blankToNull(it.nameCn()));
        s.setCover(it.images() == null ? null : firstNonNull(it.images().large(), it.images().common()));
        s.setSummary(blankToNull(it.summary()));
        if (it.tags() != null && !it.tags().isEmpty()) {
            List<String> names = it.tags().stream()
                    .filter(t -> t != null && t.name() != null && !t.name().isBlank())
                    .sorted((a, b) -> Integer.compare(
                            b.count() == null ? 0 : b.count(),
                            a.count() == null ? 0 : a.count()))
                    .limit(8)
                    .map(Tag::name)
                    .toList();
            s.setTags(names.isEmpty() ? null : String.join(",", names));
        }
        s.setAirDate(blankToNull(it.date()));
        if (it.rating() != null) {
            s.setRatingScore(it.rating().score());
            s.setRatingTotal(it.rating().total());
            s.setRatingRank(it.rating().rank());
        }
        if (it.collection() != null) {
            s.setWish(it.collection().wish());
            s.setDoing(it.collection().doing());
            s.setCollect(it.collection().collect());
            s.setHold(it.collection().hold());
            s.setDropped(it.collection().dropped());
        }
        s.setBgmUrl("https://bgm.tv/subject/" + it.id());
        s.setSyncTime(syncTime);
        return s;
    }

    /** 统一 sleep 封装（保留中断标志） */
    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /* ==================== 抓取工具 ==================== */

    /**
     * 回源前刷新抓取线路：系统代理可用则走代理；代理端口拒绝连接（工具未启动/正在重启）
     * 则回退直连；代理恢复后下一次请求自动切回，无需重启服务。
     * 仅在“所选线路发生变化”时重建 RestClient，正常请求无额外开销。
     */
    private synchronized void refreshRoute() {
        Proxy proxy = chooseProxy();
        String desc = proxy.type() == Proxy.Type.DIRECT ? "直连" : String.valueOf(proxy.address());
        if (desc.equals(routeDesc)) {
            return;
        }
        // 超时必须显式设置：默认 JDK 工厂无读取超时，上游挂起会永久占住同步锁
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(java.time.Duration.ofSeconds(5));
        factory.setReadTimeout(java.time.Duration.ofSeconds(15));
        // 总是显式指定代理（不可用时为 NO_PROXY），避免落到 JVM 默认 ProxySelector 的未知行为
        factory.setProxy(proxy);
        restClient = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("User-Agent", BROWSER_UA)
                .defaultHeader("Accept", "application/json")
                .build();
        routeDesc = desc;
        if ("直连".equals(desc)) {
            log.warn("Bangumi 抓取线路：直连（未配置代理且未读到系统代理；若拉取超时请在 application.yml 配置 anime.http.proxy-host/port）");
        } else {
            log.info("Bangumi 抓取线路：{}", desc);
        }
    }

    /** 选路：yml 显式代理优先；否则读 Windows 系统代理；代理刚被判定拒绝连接则在冷却期内直连 */
    private Proxy chooseProxy() {
        if (System.currentTimeMillis() < proxyRetryAt) {
            return Proxy.NO_PROXY;
        }
        if (!configuredProxyHost.isBlank() && configuredProxyPort > 0) {
            return new Proxy(Proxy.Type.HTTP,
                    InetSocketAddress.createUnresolved(configuredProxyHost, configuredProxyPort));
        }
        try {
            for (Proxy p : ProxySelector.getDefault().select(URI.create(BASE))) {
                if (p.type() == Proxy.Type.HTTP || p.type() == Proxy.Type.SOCKS) {
                    return p;
                }
            }
        } catch (Exception e) {
            log.debug("读取系统代理设置失败：{}", e.getMessage());
        }
        return Proxy.NO_PROXY;
    }

    /** 判断异常是否为“代理端口拒绝连接”（不依赖预探测：本机有网络驱动会代答 TCP 握手，探测会误报可用） */
    private static boolean isConnectRefused(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String msg = t.getMessage();
            if (msg != null) {
                String s = msg.toLowerCase(Locale.ROOT);
                if (s.contains("connection refused") || s.contains("getsockopt")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 带退避重试的外部请求；全部失败返回 null（调用方保留旧数据） */
    private <T> T fetchWithRetry(String name, java.util.function.Supplier<T> call) {
        for (int attempt = 1; attempt <= FETCH_MAX_ATTEMPTS; attempt++) {
            try {
                refreshRoute(); // 代理冷却到期/开启后自动切回，无需重启服务
                return call.get();
            } catch (Exception e) {
                log.warn("Bangumi {} 第 {} 次拉取失败: {}", name, attempt, e.getMessage());
                // 代理端口拒绝连接（代理工具未启动/正在重启）→ 立即降级直连，后续请求先走直连
                if (!"直连".equals(routeDesc) && isConnectRefused(e)) {
                    proxyRetryAt = System.currentTimeMillis() + PROXY_RETRY_COOLDOWN_MS;
                    log.warn("代理 {} 拒绝连接，已切换直连重试（{} 秒后再尝试代理）",
                            routeDesc, PROXY_RETRY_COOLDOWN_MS / 1000);
                }
                try {
                    Thread.sleep(FETCH_RETRY_BACKOFF_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * 后台补偿任务提交到线程池
     * 池满被拒绝时直接丢弃并按任务名记日志——任务均为“补损”性质，定时任务会兜底重采。
     */
    private void triggerAsync(Runnable job, String name) {
        triggerAsync(job, name, null);
    }

    /**
     * @param onReject 提交被拒绝时的回调（可为 null）。用于让调用方回滚提交前的占位状态，
     *                 例如详情补全的 enriching 去重 id：若任务从未进池，其 finally 不会执行，
     *                 必须在此把 id 从集合移除，否则该 id 会被永久占用、再也不会触发补全。
     */
    private void triggerAsync(Runnable job, String name, Runnable onReject) {
        try {
            bgmSyncExecutor.execute(() -> {
                try {
                    job.run();
                } catch (Exception e) {
                    log.error("{}异常", name, e);
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("{}提交被拒绝（bgm-sync 池与队列已满，交由定时任务兜底）", name);
            if (onReject != null) {
                onReject.run();
            }
        }
    }

    /* ==================== 映射 ==================== */

    /** 日历条目 → 实体（仅基础字段；doing 用 collection.doing） */
    private static BgmSubject toEntity(CalendarItem it, LocalDateTime syncTime) {
        BgmSubject s = new BgmSubject();
        s.setId(it.id());
        s.setName(it.name());
        s.setNameCn(blankToNull(it.nameCn()));
        s.setCover(it.images() == null ? null : firstNonNull(it.images().large(), it.images().common()));
        s.setAirDate(it.airDate());
        s.setAirWeekday(it.airWeekday());
        if (it.rating() != null) {
            s.setRatingScore(it.rating().score());
            s.setRatingTotal(it.rating().total());
        }
        if (it.collection() != null) {
            s.setDoing(it.collection().doing());
        }
        s.setBgmUrl("https://bgm.tv/subject/" + it.id());
        s.setSyncTime(syncTime);
        return s;
    }

    /** 详情响应 → 实体（仅详情列；标签取按人数排序的前 8 个） */
    private static BgmSubject toDetailEntity(SubjectDetail d) {
        BgmSubject s = new BgmSubject();
        s.setId(d.id());
        s.setSummary(blankToNull(d.summary()));
        if (d.tags() != null && !d.tags().isEmpty()) {
            List<String> names = d.tags().stream()
                    .filter(t -> t != null && t.name() != null && !t.name().isBlank())
                    .sorted((a, b) -> Integer.compare(
                            b.count() == null ? 0 : b.count(),
                            a.count() == null ? 0 : a.count()))
                    .limit(8)
                    .map(Tag::name)
                    .toList();
            s.setTags(names.isEmpty() ? null : String.join(",", names));
        }
        s.setTotalEpisodes(d.totalEpisodes());
        if (d.rating() != null) {
            s.setRatingRank(d.rating().rank());
        }
        if (d.collection() != null) {
            s.setWish(d.collection().wish());
            s.setDoing(d.collection().doing());
            s.setCollect(d.collection().collect());
            s.setHold(d.collection().hold());
            s.setDropped(d.collection().dropped());
        }
        s.setDetailSyncTime(LocalDateTime.now());
        return s;
    }

    /** 实体 → 详情页展示项 */
    private static BgmDetail toDetail(BgmSubject s) {
        List<String> tagList = (s.getTags() == null || s.getTags().isBlank())
                ? List.of()
                : Arrays.stream(s.getTags().split(","))
                        .map(String::trim).filter(x -> !x.isEmpty()).toList();
        String syncTime = s.getDetailSyncTime() != null ? fmt(s.getDetailSyncTime())
                : s.getSyncTime() != null ? fmt(s.getSyncTime()) : null;
        Long nextAiring = computeNextAiringUtc(s.getAirWeekday());
        return new BgmDetail(s.getId(), s.getName(), s.getNameCn(), s.getCover(),
                s.getSummary(), tagList, s.getTotalEpisodes(), s.getAirDate(), s.getAirWeekday(),
                s.getRatingScore(), s.getRatingTotal(), s.getRatingRank(),
                s.getWish(), s.getDoing(), s.getCollect(), s.getHold(), s.getDropped(),
                s.getBgmUrl(), syncTime, nextAiring);
    }

    private static String fmt(LocalDateTime t) {
        return t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    /** 创建并初始化 n 个空 ArrayList 的数组（规避泛型数组创建） */
    @SuppressWarnings("unchecked")
    private static <T> List<T>[] newListArray(int n) {
        List<T>[] arr = new List[n];
        for (int i = 0; i < n; i++) {
            arr[i] = new ArrayList<>();
        }
        return arr;
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    /**
     * 根据 airWeekday（1=周一~7=周日）推算下一次更新时刻（UTC epoch 秒）。
     * 规则：倒计时到 JST 播出日当天结束（次日 0:00 JST = UTC 15:00）。
     * 若今天就是播出日，则倒计时到今天 24:00 JST（约不足 24 小时）；
     * 其他日子倒计时到下一个播出日 24:00 JST。
     */
    private static Long computeNextAiringUtc(Integer airWeekday) {
        if (airWeekday == null || airWeekday < 1 || airWeekday > 7) {
            return null;
        }
        ZoneId jst = ZoneId.of("Asia/Tokyo");
        ZonedDateTime nowJst = ZonedDateTime.now(jst);
        int dow = nowJst.getDayOfWeek().getValue(); // 1=Mon..7=Sun
        int diff = airWeekday - dow;
        if (diff < 0) diff += 7;
        // 播出日 JST 当天结束 = 播出日+1 的 0:00 JST
        LocalDate airingDay = nowJst.toLocalDate().plusDays(diff);
        ZonedDateTime target = airingDay.plusDays(1).atStartOfDay(jst);
        long epochSec = target.toEpochSecond();
        // 极端边界（刚好跨日）保护：若算出值小于当前则推 7 天
        long now = Instant.now().getEpochSecond();
        if (epochSec <= now) epochSec += 7L * 86400;
        return epochSec;
    }

    /* ===== Bangumi 响应结构映射（Jackson 按 @JsonProperty 绑定） ===== */

    /** /calendar：按星期分组的当季番剧列表 */
    private record CalendarDay(List<CalendarItem> items) {
    }

    private record CalendarItem(Integer id,
                                String name,
                                @JsonProperty("name_cn") String nameCn,
                                String type,
                                String url,
                                @JsonProperty("air_date") String airDate,
                                @JsonProperty("air_weekday") Integer airWeekday,
                                Images images,
                                BgmRating rating,
                                Counts collection) {
    }

    /** /v0/subjects/{id}：单部详情（只映射需要的列） */
    private record SubjectDetail(Integer id,
                                 String name,
                                 @JsonProperty("name_cn") String nameCn,
                                 String summary,
                                 List<Tag> tags,
                                 @JsonProperty("total_episodes") Integer totalEpisodes,
                                 BgmRating rating,
                                 Counts collection) {
    }

    private record Images(String large, String common, String medium) {
    }

    private record BgmRating(Integer total, Double score, Integer rank) {
    }

    /** 列表收藏数：想看/在看/看过/搁置/丢弃（注意：上游详情接口的“搁置”键名是 on_hold） */
    private record Counts(Integer wish, Integer doing, Integer collect,
                          @JsonProperty("on_hold") Integer hold, Integer dropped) {
    }

    private record Tag(String name, Integer count) {
    }

    /** /v0/subjects?type=2 分页响应：{ total, limit, offset, data: Subject[] } */
    private record AnimeListPage(int total, int limit, int offset, List<AnimeListItem> data) {
    }

    /** 目录列表单条（列表接口即带回简介/标签/评分/收藏数） */
    private record AnimeListItem(Integer id,
                                 String name,
                                 @JsonProperty("name_cn") String nameCn,
                                 String summary,
                                 List<Tag> tags,
                                 Images images,
                                 BgmRating rating,
                                 ListCollection collection,
                                 String date) {
    }

    /** 列表收藏数：想看/在看/看过/搁置/丢弃（注意“搁置”上游键名为 on_hold） */
    private record ListCollection(Integer wish, Integer doing, Integer collect,
                                  @JsonProperty("on_hold") Integer hold, Integer dropped) {
    }
}
