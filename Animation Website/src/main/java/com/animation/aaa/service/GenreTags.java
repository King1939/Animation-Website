package com.animation.aaa.service;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 题材标签过滤器：分类栏（AnimeService.getTopTags）与推荐画像共用同一套口径，
 * 避免「分类里看不到 TV/年份，画像却被它们带偏」的两份规则漂移。
 *
 * <p>判定为非题材标签的情况：
 * <ul>
 *   <li>纯 ASCII（TV / WEB / OVA / 工作室名等）+ 纯数字（2008 这类年份）；</li>
 *   <li>年份/档期/年代（2026年10月、1931年、10年代、1990年代）；</li>
 *   <li>以「改」结尾（漫画改 / 小说改 / 游戏改 / 网文改 / GAL改……）；</li>
 *   <li>META_TAGS 中的格式/载体、地区、改编来源、年代杂项、厂牌。</li>
 * </ul>
 *
 * 方法：
 *   isGenre：单个标签是否为题材标签
 *   splitGenre：逗号分隔的 tags 列 → 去重后的题材标签列表
 */
public final class GenreTags {

    /** 不作为题材展示的“元标签”：格式/载体、地区、改编来源、年代/杂项、厂牌。 */
    private static final Set<String> META_TAGS = Set.of(
            "短片", "剧场版", "动画", "泡面番", "动画片", "动画电影", "独立ova", "电影", "总集篇",
            "定格动画", "动态漫画", "mv", "未定档", "实验", "赛璐珞",
            "欧美", "中国", "国产", "日本", "美国", "日本动画", "法国", "国漫", "韩国", "英国", "国产动画",
            "原创", "改编", "童年", "旧物", "空", "无",
            "迪士尼", "东映", "東映アニメーション", "上海美术电影制片厂");

    private GenreTags() {
    }

    /** 判断是否为“题材类”标签：排除纯英文/数字、改编来源及 META_TAGS 中的格式/地区等元标签 */
    public static boolean isGenre(String tag) {
        if (tag == null || tag.isBlank()) {
            return false;
        }
        String t = tag.trim();
        if (t.matches("^[\\x00-\\x7F]+$") || t.matches("^\\d+$")) {
            return false;
        }
        // 年份 / 档期 / 年代：2026年10月、1931年、1931年12月、10年代、1990年代、60年代前
        if (t.matches("^\\d{4}年(\\d{1,2}月)?$") || t.matches("^\\d{1,4}年代(前|动画)?$")) {
            return false;
        }
        if (t.endsWith("改")) { // 漫画改/小说改/游戏改/网文改/GAL改……
            return false;
        }
        return !META_TAGS.contains(t.toLowerCase(Locale.ROOT));
    }

    /** 逗号分隔的 tags 列 → 去重后的题材标签列表（保持原始顺序，空/噪声标签丢弃） */
    public static List<String> splitGenre(String tagsCsv) {
        if (tagsCsv == null || tagsCsv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(tagsCsv.split(","))
                .map(String::trim)
                .filter(t -> !t.isEmpty())
                .filter(GenreTags::isGenre)
                .distinct()
                .toList();
    }
}
