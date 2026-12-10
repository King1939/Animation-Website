package com.animation.aaa.source;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 直链抽取：从播放页 HTML 里找第一个 m3u8 / mp4 / flv 地址。
 * 适用于「静态页」型资源站（支持苹果CMS player_aaaa 的明文及 encrypt=1/2 解码）；
 * 需要动态接口签名或复杂 JS 混淆生成地址的站点仍不适用。
 * 方法：
 *   find：优先用规则里的自定义正则，其次内置「绝对地址」与「引号包裹的相对地址」，最后尝试解码 player_aaaa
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

    /** 苹果CMS player_aaaa 加密标记与 url 字段（encrypt=1 为 URL 编码，encrypt=2 为 Base64+URL 编码） */
    private static final Pattern PLAYER_AAAA_ENC = Pattern.compile("\"encrypt\"\\s*:\\s*\"?([12])\"?");
    private static final Pattern PLAYER_AAAA_URL = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JS_UNESCAPE_U = Pattern.compile("%u([0-9a-fA-F]{4})");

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
        // player_aaaa(encrypt=1/2) 需在 REL 之前解码，否则 URL 编码的 https%3A%2F%2F...m3u8 会被 REL 误判为相对路径
        String decoded = decodePlayerAaaa(src, baseUrl);
        if (decoded != null) {
            return decoded;
        }
        Matcher rel = REL.matcher(src);
        if (rel.find()) {
            return SourceUrls.resolve(baseUrl, rel.group(1));
        }
        return null;
    }

    /** 尝试解码苹果CMS player_aaaa（encrypt=1: unescape；encrypt=2: base64 + unescape）。 */
    static String decodePlayerAaaa(String html, String baseUrl) {
        int idx = html.indexOf("player_aaaa");
        if (idx < 0) {
            return null;
        }
        String slice = html.substring(idx, Math.min(html.length(), idx + 4096));
        Matcher encM = PLAYER_AAAA_ENC.matcher(slice);
        Matcher urlM = PLAYER_AAAA_URL.matcher(slice);
        if (!encM.find() || !urlM.find()) {
            return null;
        }
        String raw = urlM.group(1).trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            String decoded = raw;
            if ("2".equals(encM.group(1))) {
                decoded = new String(Base64.getDecoder().decode(decoded), StandardCharsets.UTF_8);
            }
            decoded = jsUnescape(decoded);
            if (SourceUrls.isMediaUrl(decoded)) {
                return SourceUrls.resolve(baseUrl, decoded);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    /** 兼容 JS unescape（含 %uXXXX 与标准 %XX）。 */
    private static String jsUnescape(String s) {
        String u = JS_UNESCAPE_U.matcher(s)
                .replaceAll(m -> String.valueOf((char) Integer.parseInt(m.group(1), 16)));
        return URLDecoder.decode(u.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    /** 还原 JSON 转义：先把反斜杠斜杠还原成斜杠，再把反斜杠 u 加四位十六进制还原成字符（中文路径靠这一步）。 */
    static String unescapeJson(String html) {
        return UNICODE_ESC.matcher(html.replace("\\/", "/"))
                .replaceAll(m -> String.valueOf((char) Integer.parseInt(m.group(1), 16)));
    }
}
