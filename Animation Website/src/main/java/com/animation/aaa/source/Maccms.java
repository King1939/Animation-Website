package com.animation.aaa.source;

import com.animation.aaa.model.SourceRoad;
import com.animation.aaa.model.SourceRule;
import com.animation.aaa.model.SourceSearchItem;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 苹果 CMS（maccms）采集接口解析：搜索与分集都走 /api.php/provide/vod/ 的 JSON，
 * 响应字段固定（list[].vod_name / vod_id / vod_play_from / vod_play_url），
 * 所以这条路线不用写任何选择器，规则里只填 mac_cms_api 就能跑通。
 * 约定：
 *   搜索结果 url 用 maccms://{vod_id} 标记，分集时据此回查详情，不依赖网页结构
 *   线路用 $$$ 分隔，集用 # 分隔，名称与直链用 $ 分隔
 * 方法：
 *   search：ac=detail&wd=关键词
 *   chapters：ac=detail&ids=vodId
 */
@Component
public class Maccms {

    private static final Duration TIMEOUT = Duration.ofSeconds(12);
    private static final String PREFIX = "maccms://";

    private final SourceHttp http;

    public Maccms(SourceHttp http) {
        this.http = http;
    }

    /** 搜索：返回名称 + maccms://id 标记地址（自动去空格防 OR 误匹配，并过滤非动漫分类）。 */
    public List<SourceSearchItem> search(SourceRule rule, String keyword) {
        String api = apiOf(rule);
        // 苹果CMS 按空格做 OR 拆词，带空格的「XXX 第二季」「XXX 2」会召回满屏无关综艺/赛事，先去空格
        String query = keyword == null ? "" : keyword.replaceAll("\\s+", "");
        if (query.isBlank()) {
            return List.of();
        }
        String url = appendQuery(api, "ac=detail&wd=" + SourceHttp.encode(query));
        String json = http.get(url, rule, TIMEOUT);
        List<SourceSearchItem> items = new ArrayList<>();
        for (Map<String, String> row : JsonLite.objectsInArray(json, "list")) {
            if (!isAnimeType(row.get("type_name"))) {
                continue;
            }
            String name = firstNonBlank(row.get("vod_name"), row.get("vod_sub"));
            String id = row.get("vod_id");
            if (name == null || id == null || id.isBlank()) {
                continue;
            }
            items.add(new SourceSearchItem(name, PREFIX + id.trim()));
        }
        return items;
    }

    /**
     * 动漫分类过滤：综合采集站混有电影/短剧/综艺/体育赛事，只保留动漫/动画/番剧分类；
     * 排除里番、伦理、漫剧/AI漫剧等无关内容；站点未返回 type_name 时放行以兼容精简接口。
     */
    static boolean isAnimeType(String typeName) {
        if (typeName == null || typeName.isBlank()) {
            return true;
        }
        String t = typeName.trim().toLowerCase();
        if (t.contains("里番") || t.contains("伦理") || t.contains("三级")
                || t.contains("写真") || t.contains("漫剧")) {
            return false;
        }
        return t.contains("动漫") || t.contains("动画") || t.contains("番剧")
                || t.contains("新番") || t.contains("anime");
    }

    /** 分集：按 vod_play_from / vod_play_url 拆线路与集，直链已是播放地址。 */
    public List<SourceRoad> chapters(SourceRule rule, String vodId) {
        String api = apiOf(rule);
        String url = appendQuery(api, "ac=detail&ids=" + SourceHttp.encode(vodId));
        String json = http.get(url, rule, TIMEOUT);
        List<Map<String, String>> rows = JsonLite.objectsInArray(json, "list");
        List<SourceRoad> roads = new ArrayList<>();
        if (rows.isEmpty()) {
            return roads;
        }
        Map<String, String> row = rows.get(0);
        return parseDelimitedRoads(rule.getBaseUrl(),
                row.getOrDefault("vod_play_from", ""),
                row.getOrDefault("vod_play_url", ""));
    }

    /**
     * 解析苹果CMS 风格的分隔串线路：线路用 $$$ 分隔，分集用 # 分隔，名称与播放地址用 $ 分隔。
     * 复用于标准 maccms 采集接口与自定义 api 模式的 format=delimited 分集响应。
     */
    static List<SourceRoad> parseDelimitedRoads(String baseUrl, String from, String playUrl) {
        List<SourceRoad> roads = new ArrayList<>();
        if (playUrl == null || playUrl.isBlank()) {
            return roads;
        }
        String safeFrom = from == null ? "" : from;
        String[] groups = playUrl.split("\\$\\$\\$");
        String[] froms = roadNames(safeFrom, groups.length);

        for (int i = 0; i < groups.length; i++) {
            String group = groups[i];
            if (group == null || group.isBlank()) {
                continue;
            }
            List<String> names = new ArrayList<>();
            List<String> urls = new ArrayList<>();
            for (String episode : group.split("#")) {
                if (episode == null || episode.isBlank()) {
                    continue;
                }
                int sep = episode.indexOf('$');
                String name = sep > 0 ? episode.substring(0, sep) : null;
                String link = sep >= 0 ? episode.substring(sep + 1) : episode;
                if (link.isBlank()) {
                    continue;
                }
                names.add(firstNonBlank(name, "第" + (names.size() + 1) + "集"));
                urls.add(SourceUrls.resolve(baseUrl, link));
            }
            if (urls.isEmpty()) {
                continue;
            }
            String roadName = i < froms.length ? firstNonBlank(froms[i], null) : null;
            roads.add(new SourceRoad(firstNonBlank(roadName, "线路" + (roads.size() + 1)), urls, names));
        }
        return roads;
    }

    /**
     * 线路名：vod_play_from 有两种写法——多条线路用 $$$ 分隔，同一部番的语言线路用逗号分隔
     * （cht,chs），而 vod_play_url 始终用 $$$ 分组；两者对不上时才退回逗号切分。
     */
    static String[] roadNames(String from, int groups) {
        String[] bySep = from.split("\\$\\$\\$");
        if (bySep.length == groups) {
            return bySep;
        }
        String[] byComma = from.split(",");
        return byComma.length == groups ? byComma : bySep;
    }

    /** 标记地址是否来自 maccms 搜索结果。 */
    public static boolean isMarked(String url) {
        return url != null && url.startsWith(PREFIX);
    }

    /** 从标记地址取 vod id。 */
    public static String vodIdOf(String url) {
        return url == null ? null : url.substring(PREFIX.length()).trim();
    }

    private static String apiOf(SourceRule rule) {
        String api = rule.getMacCmsApi();
        if (api == null || api.isBlank()) {
            api = rule.getBaseUrl();
        }
        if (api == null || api.isBlank()) {
            throw new IllegalStateException("规则 " + rule.getName() + " 缺少 mac_cms_api 配置");
        }
        return api.trim().replaceAll("/+$", "/");
    }

    /** 追加查询串：接口地址已带 ? 时用 & 连接。 */
    private static String appendQuery(String url, String query) {
        char sep = url.contains("?") ? '&' : '?';
        return url + sep + query;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a.trim() : (b != null && !b.isBlank() ? b.trim() : null);
    }
}
