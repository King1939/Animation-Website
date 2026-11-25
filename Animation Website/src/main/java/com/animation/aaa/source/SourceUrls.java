package com.animation.aaa.source;

import java.net.URI;

/**
 * 视频源地址工具：把规则里的相对链接统一拼成绝对地址。
 * 处理四种形态：绝对 http(s)、协议相对 //host/path、站内绝对 /path、相对 path。
 * 方法：
 *   resolve：相对地址 → 绝对地址（base 为空时原样返回）
 *   isMediaUrl：判断是否 m3u8/mp4/flv 直链
 *   formatOf：按 URL 推断播放格式（m3u8/mp4/flv），无法判断返回 mp4
 */
public final class SourceUrls {

    private SourceUrls() {
    }

    /** 相对地址归一为绝对地址；任何异常都退化为字符串拼接，保证不抛错。 */
    public static String resolve(String base, String url) {
        if (url == null) {
            return null;
        }
        String u = url.trim();
        if (u.isEmpty()) {
            return base;
        }
        String b = base == null ? "" : base.trim();
        if (u.startsWith("http://") || u.startsWith("https://")) {
            return u;
        }
        // 协议相对：//host/path
        if (u.startsWith("//")) {
            return (b.startsWith("http://") ? "http:" : "https:") + u;
        }
        if (b.isEmpty()) {
            return u;
        }
        try {
            // 不能给 base 补 “/”：base 是页面地址时补成目录会让 a/c.html + b.jpg 变成 a/c.html/b.jpg
            return URI.create(b).resolve(u).toString();
        } catch (Exception e) {
            // CDN 用中文目录名很常见（/video/haizeiwang/第001集/index.m3u8），URI 直接解析会报非法字符；
            // 先转义再拼，拼得出来就返回转义后的绝对地址（下游请求本来就要转义）。
            try {
                return URI.create(SourceHttp.escapeIllegal(b)).resolve(SourceHttp.escapeIllegal(u)).toString();
            } catch (Exception ignored) {
                if (b.endsWith("/") && u.startsWith("/")) {
                    return b.substring(0, b.length() - 1) + u;
                }
                return b + (u.startsWith("/") || b.endsWith("/") ? "" : "/") + u;
            }
        }
    }

    /** 是否媒体直链（含查询串也能识别）。 */
    public static boolean isMediaUrl(String url) {
        if (url == null) {
            return false;
        }
        String u = url.toLowerCase();
        return u.contains(".m3u8") || u.contains(".mp4") || u.contains(".flv");
    }

    /** 按地址推断格式，供前端选择原生 video 或 hls.js。 */
    public static String formatOf(String url) {
        String u = url == null ? "" : url.toLowerCase();
        if (u.contains(".m3u8") || u.contains("mpegurl")) {
            return "m3u8";
        }
        if (u.contains(".flv")) {
            return "flv";
        }
        return "mp4";
    }
}
