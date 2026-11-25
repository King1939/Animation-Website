package com.animation.aaa.source;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 直链抽取：从播放页 HTML 里找第一个 m3u8 / mp4 / flv 地址。
 * 适用于「静态页」型资源站；需要接口签名或 JS 生成地址的站点不适用。
 * 方法：
 *   find：优先用规则里的自定义正则，其次内置「绝对地址」与「引号包裹的相对地址」两条正则
 */
public final class DirectLink {

    /** 绝对地址或协议相对：https://x/a.m3u8?k=v */
    private static final Pattern ABS = Pattern.compile(
            "(https?:)?//[^\"'\\s<>\\\\]+\\.(m3u8|mp4|flv)(\\?[^\"'\\s<>\\\\]*)?",
            Pattern.CASE_INSENSITIVE);

    /** 引号包裹的相对地址："/hls/a.m3u8" */
    private static final Pattern REL = Pattern.compile(
            "[\"']([^\"'\\s<>]+\\.(m3u8|mp4|flv)(\\?[^\"'\\s<>]*)?)[\"']",
            Pattern.CASE_INSENSITIVE);

    /** JSON 里的中文转义：第001集 会被写成 \u7b2c001\u96c6 */
    private static final Pattern UNICODE_ESC = Pattern.compile("\\\\u([0-9a-fA-F]{4})");

    private DirectLink() {
    }

    /**
     * 抽取直链；找不到返回 null。
     * customRegex 为空时用内置正则；自定义正则命中后取第 1 组（无分组则取整个匹配）。
     */
    public static String find(String html, String baseUrl, String customRegex) {
        if (html == null || html.isBlank()) {
            return null;
        }
        // 苹果CMS 的 player_aaaa 是 JSON，地址里的斜杠被转义成 \/（https:\/\/cdn...），
        // 不还原的话内置正则匹配不到、自定义正则抽出来的是带反斜杠的非法 URL，播放必失败。
        // 同理，路径里的中文常被写成 \u7b2c001\u96c6，不还原会抽出一个带反斜杠 u 的地址。
        String src = unescapeJson(html);
        if (customRegex != null && !customRegex.isBlank()) {
            try {
                Matcher m = Pattern.compile(customRegex, Pattern.CASE_INSENSITIVE).matcher(src);
                if (m.find()) {
                    String hit = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : m.group();
                    return SourceUrls.resolve(baseUrl, hit);
                }
            } catch (Exception ignored) {
                // 自定义正则写错时退回内置规则
            }
        }
        Matcher abs = ABS.matcher(src);
        if (abs.find()) {
            return SourceUrls.resolve(baseUrl, abs.group());
        }
        Matcher rel = REL.matcher(src);
        if (rel.find()) {
            return SourceUrls.resolve(baseUrl, rel.group(1));
        }
        return null;
    }

    /** 还原 JSON 转义：先把反斜杠斜杠还原成斜杠，再把反斜杠 u 加四位十六进制还原成字符（中文路径靠这一步）。 */
    static String unescapeJson(String html) {
        return UNICODE_ESC.matcher(html.replace("\\/", "/"))
                .replaceAll(m -> String.valueOf((char) Integer.parseInt(m.group(1), 16)));
    }
}
