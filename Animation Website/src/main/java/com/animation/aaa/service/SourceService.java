package com.animation.aaa.service;

import com.animation.aaa.mapper.SourceRuleMapper;
import com.animation.aaa.model.SourcePlayInfo;
import com.animation.aaa.model.SourceRoad;
import com.animation.aaa.model.SourceRule;
import com.animation.aaa.model.SourceRuleBrief;
import com.animation.aaa.model.SourceSearchItem;
import com.animation.aaa.source.SourceDownloader;
import com.animation.aaa.source.SourceEngine;
import com.animation.aaa.source.SourceProxy;
import com.animation.aaa.source.SourceSigner;
import com.animation.aaa.source.SourceUrls;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 视频源服务：读取已启用的规则，做多源并发搜索 + 分集/直链编排 + 代理鉴权。
 * 并发策略：规则之间互不影响，单条规则失败或超时只丢这一条，
 * 并把失败写回 source_rule.health_status / success_rate，在库里就能看到哪条规则废了。
 * 直链解析结果按 ruleId + 播放页地址进 Redis 缓存（见 SourcePlayCache），
 * 命中缓存不再回源、也不刷健康度——成功率必须反映上游真实状态，不能被缓存抬高。
 * 规则只读：增删改直接操作 source_rule 表，本层不提供写入方法，也不暴露写接口。
 * 方法：
 *   enabledRules：启用中的规则摘要（id + 名字），前端画源切换按钮用
 *   search：多源并发搜索，按权重顺序合并
 *   chapters / play：单条规则的分集与播放地址（play 支持 refresh 跳过缓存）
 *   proxy：校验签名后转发上游流
 *   download：校验签名后把直链存成文件（m3u8 走分片合并）
 */
@Slf4j
@Service
public class SourceService {

    /** 单条规则超时时间：站点慢不能拖垮整次搜索 */
    private static final long RULE_TIMEOUT_SECONDS = 9;
    /** 播放页地址长度上限：拦截异常超长探测参数 */
    private static final int MAX_PLAY_URL_LEN = 2048;

    private final SourceRuleMapper ruleMapper;
    private final SourceEngine engine;
    private final SourceSigner signer;
    private final SourceProxy proxy;
    private final SourceDownloader downloader;
    private final SourcePlayCache playCache;
    private final ExecutorService pool;

    public SourceService(SourceRuleMapper ruleMapper, SourceEngine engine,
                         SourceSigner signer, SourceProxy proxy,
                         SourceDownloader downloader, SourcePlayCache playCache) {
        this.ruleMapper = ruleMapper;
        this.engine = engine;
        this.signer = signer;
        this.proxy = proxy;
        this.downloader = downloader;
        this.playCache = playCache;
        AtomicInteger seq = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "source-search-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /* ==================== 规则读取 ==================== */

    /** 启用中的规则摘要（id + 名字），前端用它画源切换按钮，不给站点配置与请求头。 */
    public List<SourceRuleBrief> enabledRules() {
        List<SourceRuleBrief> list = new ArrayList<>();
        for (SourceRule rule : ruleMapper.listEnabled()) {
            list.add(new SourceRuleBrief(rule.getId(), rule.getName()));
        }
        return list;
    }

    /* ==================== 搜索 / 分集 / 播放 ==================== */

    /** 多源并发搜索：结果按规则权重顺序拼接，单条失败只记健康度不抛错。 */
    public List<SourceSearchItem> search(String keyword) {
        return search(keyword, null);
    }

    /**
     * 搜索。ruleId 为空时问所有启用的规则；给了 ruleId 就只问这一条。
     * 前端按源分页懒加载，只请求当前这一页，不把其它站一起拖进等待。
     */
    public List<SourceSearchItem> search(String keyword, Long ruleId) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        List<SourceRule> rules = ruleMapper.listEnabled();
        if (ruleId != null) {
            rules = rules.stream().filter(r -> ruleId.equals(r.getId())).toList();
        }
        if (rules.isEmpty()) {
            return List.of();
        }

        List<CompletableFuture<List<SourceSearchItem>>> futures = new ArrayList<>();
        for (SourceRule rule : rules) {
            futures.add(CompletableFuture.supplyAsync(() -> searchOne(rule, keyword), pool));
        }

        List<SourceSearchItem> merged = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            SourceRule rule = rules.get(i);
            CompletableFuture<List<SourceSearchItem>> future = futures.get(i);
            try {
                for (SourceSearchItem item : future.get(RULE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    merged.add(new SourceSearchItem(rule.getId(), rule.getName(), item.getName(), item.getUrl()));
                }
            } catch (TimeoutException e) {
                future.cancel(true);
                log.warn("视频源搜索超时: {}", rule.getName());
            } catch (Exception e) {
                log.warn("视频源搜索失败: {} ({})", rule.getName(), e.getMessage());
            }
        }
        return merged;
    }

    private List<SourceSearchItem> searchOne(SourceRule rule, String keyword) {
        try {
            List<SourceSearchItem> items = engine.search(rule, keyword);
            recordHealth(rule, !items.isEmpty());
            return items;
        } catch (Exception e) {
            recordHealth(rule, false);
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    public List<SourceRoad> chapters(Long ruleId, String detailUrl) {
        SourceRule rule = requireRule(ruleId);
        try {
            List<SourceRoad> roads = engine.chapters(rule, detailUrl);
            recordHealth(rule, !roads.isEmpty());
            return roads;
        } catch (Exception e) {
            recordHealth(rule, false);
            throw new IllegalStateException("分集解析失败: " + e.getMessage(), e);
        }
    }

    /** 解析直链并给出可播地址：raw 用于排错，proxyUrl 才是前端真正播的。 */
    public SourcePlayInfo play(Long ruleId, String playUrl) {
        return play(ruleId, playUrl, false);
    }

    /**
     * 解析直链（优先走缓存）。
     * refresh=true 时跳过缓存强制回源，用于前端发现缓存里的直链已经失效（上游 403/分片拉不到）后的重试；
     * 新结果会覆盖旧缓存，所以重试成功后后续点播又能继续命中。
     */
    public SourcePlayInfo play(Long ruleId, String playUrl, boolean refresh) {
        String normalizedUrl = normalizePlayUrl(playUrl);
        SourceRule rule = requireRule(ruleId);
        if (refresh) {
            return playInfoOf(ruleId, resolveAndCache(rule, normalizedUrl));
        }
        String direct = playCache.getOrLoad(ruleId, normalizedUrl, () -> resolveDirectOrEmpty(rule, normalizedUrl));
        if (direct == null) {
            throw new IllegalStateException("直链解析失败（请检查地址或稍后重试）");
        }
        return playInfoOf(ruleId, direct);
    }

    private String resolveAndCache(SourceRule rule, String playUrl) {
        String direct = resolveDirectRecorded(rule, playUrl);
        playCache.put(rule.getId(), playUrl, direct);
        return direct;
    }

    /** 正常解析路径：失败时记录健康度并返回空占位标记（由缓存短时拦截重复无效请求） */
    private String resolveDirectOrEmpty(SourceRule rule, String playUrl) {
        try {
            String direct = engine.resolveDirect(rule, playUrl);
            recordHealth(rule, true);
            return direct;
        } catch (Exception e) {
            recordHealth(rule, false);
            log.warn("直链解析失败 ruleId={}, url={}: {}", rule.getId(), playUrl, e.getMessage());
            return null;
        }
    }

    private String resolveDirectRecorded(SourceRule rule, String playUrl) {
        try {
            String direct = engine.resolveDirect(rule, playUrl);
            recordHealth(rule, true);
            return direct;
        } catch (Exception e) {
            recordHealth(rule, false);
            throw new IllegalStateException("直链解析失败: " + e.getMessage(), e);
        }
    }

    private static String normalizePlayUrl(String playUrl) {
        if (playUrl == null || playUrl.isBlank()) {
            throw new IllegalArgumentException("缺少播放地址");
        }
        String u = playUrl.trim();
        if (u.length() > MAX_PLAY_URL_LEN) {
            throw new IllegalArgumentException("播放地址过长");
        }
        for (int i = 0; i < u.length(); i++) {
            char c = u.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                throw new IllegalArgumentException("播放地址格式非法");
            }
        }
        return u;
    }

    /** 直链 → 前端可播信息。代理地址每次现签，避免把签名一起缓存到重启后失效。 */
    private SourcePlayInfo playInfoOf(Long ruleId, String direct) {
        return new SourcePlayInfo(direct, signer.proxyPath(ruleId, direct),
                SourceUrls.formatOf(direct), ruleId);
    }

    /* ==================== 代理 / 下载 ==================== */

    /** 代理入口：先验签再转发，避免接口被当成任意 URL 的开放代理。 */
    public void proxy(HttpServletRequest request, HttpServletResponse response,
                      Long ruleId, String encodedUrl, String sig) throws IOException {
        String target = verifyTarget(ruleId, encodedUrl, sig);
        if (target == null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "代理地址签名无效或已过期");
            return;
        }
        SourceRule rule = ruleMapper.getById(ruleId);
        if (rule == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND, "规则不存在");
            return;
        }
        proxy.forward(request, response, rule, target);
    }

    /**
     * 下载入口：浏览器直接存文件而不是播放。
     * mp4 / flv 直链直接透传（保留 Range，下载管理器可续传）；
     * m3u8 是切片清单，浏览器存下来只是一个文本，所以交给 SourceDownloader 逐片拼好再写回。
     */
    public void download(HttpServletRequest request, HttpServletResponse response,
                         Long ruleId, String encodedUrl, String sig, String name) throws IOException {
        String target = verifyTarget(ruleId, encodedUrl, sig);
        if (target == null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "下载地址签名无效或已过期");
            return;
        }
        SourceRule rule = ruleMapper.getById(ruleId);
        if (rule == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND, "规则不存在");
            return;
        }
        String baseName = safeFileName(name);
        String format = SourceUrls.formatOf(target);
        try {
            if (!"m3u8".equals(format)) {
                response.setContentType("application/octet-stream");
                response.setHeader("Content-Disposition", attachment(baseName + "." + format));
                proxy.forward(request, response, rule, target);
                return;
            }
            SourceDownloader.Plan plan = downloader.plan(rule, target);
            boolean mp4 = plan.kind() == SourceDownloader.Kind.MP4;
            response.setContentType(mp4 ? "video/mp4" : "video/mp2t");
            response.setHeader("Content-Disposition", attachment(baseName + (mp4 ? ".mp4" : ".ts")));
            // 总长要边下边算，这里不设 Content-Length，让容器分块传输
            plan.writeTo(response.getOutputStream());
        } catch (IOException e) {
            // 用户取消下载 / 上游断流都会走到这里，不算服务端错误
            log.debug("下载中断: {}", e.getMessage());
            if (!response.isCommitted()) {
                response.sendError(HttpServletResponse.SC_BAD_GATEWAY, "下载失败: " + e.getMessage());
            }
        } catch (IllegalStateException e) {
            if (!response.isCommitted()) {
                response.sendError(HttpServletResponse.SC_BAD_GATEWAY, "下载失败: " + e.getMessage());
            }
        }
    }

    /* ==================== 内部工具 ==================== */

    /**
     * 验签：Spring 已经把查询参数解码过一次，多数情况下到这里就是原始直链；
     * 某些客户端会把 % 再转义一层（%2520），所以再解一次做兼容，两种写法都按同一份签名校验。
     * 校验通过的地址返回原值或解码值，都不通过返回 null。
     */
    private String verifyTarget(Long ruleId, String encodedUrl, String sig) {
        if (signer.verify(ruleId, encodedUrl, sig)) {
            return encodedUrl;
        }
        String once = signer.decodeTarget(encodedUrl);
        return signer.verify(ruleId, once, sig) ? once : null;
    }

    /** 文件名只留安全字符：路径分隔符、控制字符全部换掉，过长截断 */
    private static String safeFileName(String name) {
        String s = name == null ? "" : name.trim();
        if (s.isEmpty()) {
            return "video";
        }
        s = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        if (s.isEmpty()) {
            return "video";
        }
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    /** 中文文件名直接摆进 header 会乱码，按 RFC 5987 给出 filename* 并附一份 ASCII 散名 */
    private static String attachment(String filename) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + encoded + "\"; filename*=UTF-8''" + encoded;
    }

    private SourceRule requireRule(Long ruleId) {
        if (ruleId == null || ruleId <= 0) {
            throw new IllegalArgumentException("规则 ID 非法");
        }
        SourceRule rule = ruleMapper.getById(ruleId);
        if (rule == null) {
            throw new IllegalArgumentException("规则不存在: " + ruleId);
        }
        return rule;
    }

    /** 健康度滑动平均：成功 +0.3，失败 -30%，据此把死源标成 DOWN。 */
    private void recordHealth(SourceRule rule, boolean ok) {
        try {
            double rate = rule.getSuccessRate() == null ? 0 : rule.getSuccessRate();
            double next = ok ? rate * 0.7 + 0.3 : rate * 0.7;
            String status = next >= 0.6 ? "UP" : (next <= 0.2 ? "DOWN" : "UNKNOWN");
            rule.setSuccessRate(next);
            rule.setHealthStatus(status);
            ruleMapper.updateHealth(rule.getId(), status, Math.round(next * 100) / 100.0);
        } catch (Exception e) {
            log.debug("更新源健康度失败: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
    }
}
