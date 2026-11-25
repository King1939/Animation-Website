package com.animation.aaa.source;

import com.animation.aaa.model.SourceRule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 切片合并下载：m3u8 在浏览器里存不成视频文件，只能由服务端把分片按顺序拼好再吐出去。
 * 做四件事：
 *   1. master playlist 先挑最高码率的变体，再拉它的媒体列表
 *   2. 有 #EXT-X-MAP（fMP4）先写 init 段 → 输出 .mp4；没有（TS）直接拼 → 输出 .ts
 *   3. #EXT-X-KEY METHOD=AES-128 的分片先解密，否则下下来是一堆密文
 *   4. #EXT-X-BYTERANGE 转成 Range 请求，单文件切片也能取到正确的一段
 * 方法：
 *   plan：拉 m3u8 解析成「分片清单 + 密钥 + 输出类型」，调用方定完响应头再写
 *   Plan.kind：拼出来是 MP4 还是 TS，决定扩展名与 Content-Type
 *   Plan.writeTo：逐片下载（含解密）写入输出流，边下边写不占内存
 */
@Slf4j
@Component
public class SourceDownloader {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Pattern BANDWIDTH = Pattern.compile("BANDWIDTH=(\\d+)");
    private static final Pattern ATTR = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)");
    private static final Pattern SEQ = Pattern.compile("#EXT-X-MEDIA-SEQUENCE:(\\d+)");

    private final SourceHttp http;

    public SourceDownloader(SourceHttp http) {
        this.http = http;
    }

    /** 输出类型：fMP4 拼出来是标准 mp4；TS 只能给 .ts（PotPlayer/VLC 能播，系统播放器不行） */
    public enum Kind {MP4, TS}

    /**
     * 解析播放列表，返回可直接写出的下载计划。
     * 遇到 master playlist 会再拉一次最高码率的变体，最多两层（再深直接当媒体列表用）。
     */
    public Plan plan(SourceRule rule, String playlistUrl) throws IOException {
        String text = fetchText(rule, playlistUrl);
        if (text.contains("#EXT-X-STREAM-INF")) {
            String best = bestVariant(playlistUrl, text);
            if (best != null) {
                text = fetchText(rule, best);
            }
        }

        List<Segment> segments = new ArrayList<>();
        String initUri = null;
        byte[] key = null;
        byte[] iv = null;
        long seq = 0;
        String pendingRange = null;
        long nextOffset = 0;
        for (String raw : text.split("\n", -1)) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                Matcher m = SEQ.matcher(line);
                if (m.find()) {
                    seq = Long.parseLong(m.group(1));
                }
                continue;
            }
            if (line.startsWith("#EXT-X-KEY:")) {
                Map<String, String> attrs = attrs(line.substring("#EXT-X-KEY:".length()));
                String uri = attrs.get("URI");
                if ("AES-128".equalsIgnoreCase(attrs.getOrDefault("METHOD", "NONE")) && uri != null) {
                    key = fetchBytes(rule, SourceUrls.resolve(playlistUrl, uri), null);
                    iv = hexToBytes(attrs.get("IV"));
                } else {
                    // METHOD=NONE 与 SAMPLE-AES（浏览器同样解不了）都按明文处理
                    key = null;
                    iv = null;
                }
                continue;
            }
            if (line.startsWith("#EXT-X-MAP:")) {
                String uri = attrs(line.substring("#EXT-X-MAP:".length())).get("URI");
                if (uri != null && !uri.isBlank()) {
                    initUri = SourceUrls.resolve(playlistUrl, uri);
                }
                continue;
            }
            if (line.startsWith("#EXT-X-BYTERANGE:")) {
                pendingRange = byteRange(line.substring("#EXT-X-BYTERANGE:".length()).trim(), nextOffset);
                continue;
            }
            if (line.startsWith("#")) {
                continue;
            }
            // 没写 IV 时按规范用媒体序号推导，所以序号必须跟着分片一起走
            long number = seq + segments.size();
            byte[] segmentIv = key == null ? null : (iv != null ? iv : sequenceIv(number));
            segments.add(new Segment(SourceUrls.resolve(playlistUrl, line), pendingRange, key, segmentIv));
            if (pendingRange != null) {
                nextOffset = rangeEnd(pendingRange) + 1;
                pendingRange = null;
            }
        }
        if (segments.isEmpty()) {
            throw new IOException("这个播放列表里没有可下载的分片");
        }
        return new Plan(rule, initUri != null ? Kind.MP4 : Kind.TS, segments, initUri);
    }

    /** 下载计划：分片已经解析好，调用方定完响应头就能直接写 */
    public final class Plan {

        private final SourceRule rule;
        private final Kind kind;
        private final List<Segment> segments;
        private final String initUri;

        private Plan(SourceRule rule, Kind kind, List<Segment> segments, String initUri) {
            this.rule = rule;
            this.kind = kind;
            this.segments = segments;
            this.initUri = initUri;
        }

        public Kind kind() {
            return kind;
        }

        /** 逐片下载（有密钥的解密）写入输出流；客户端取消下载时抛 IOException，由调用方忽略 */
        public void writeTo(OutputStream out) throws IOException {
            if (initUri != null) {
                out.write(fetchBytes(rule, initUri, null));
            }
            for (Segment seg : segments) {
                byte[] data = fetchBytes(rule, seg.uri(), seg.range());
                if (seg.key() != null) {
                    data = decrypt(data, seg.key(), seg.iv());
                }
                out.write(data);
                out.flush();
            }
            out.flush();
            log.info("切片合并下载完成：{} 片 → {}", segments.size(), kind);
        }
    }

    /* ==================== 内部工具 ==================== */

    /** 一个分片：地址 + 可选字节范围 + 当前生效的密钥与 IV */
    private record Segment(String uri, String range, byte[] key, byte[] iv) {
    }

    /** 文本请求（只用于 m3u8，几十 KB） */
    private String fetchText(SourceRule rule, String url) throws IOException {
        HttpResponse<InputStream> resp = send(http.buildGet(url, rule, TIMEOUT), url);
        try (InputStream in = resp.body()) {
            if (resp.statusCode() >= 400) {
                throw new IOException("m3u8 拉取失败：HTTP " + resp.statusCode() + " @ " + url);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 二进制请求（分片 / 密钥 / init 段）：网络抖动重试一次，仍失败才抛 */
    private byte[] fetchBytes(SourceRule rule, String url, String range) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                HttpRequest.Builder builder = http.buildGet(url, rule, TIMEOUT);
                if (range != null) {
                    builder.header("Range", "bytes=" + range);
                }
                HttpResponse<InputStream> resp = send(builder, url);
                try (InputStream in = resp.body()) {
                    if (resp.statusCode() >= 400) {
                        throw new IOException("HTTP " + resp.statusCode() + " @ " + url);
                    }
                    return in.readAllBytes();
                }
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("分片下载失败: " + url) : last;
    }

    private HttpResponse<InputStream> send(HttpRequest.Builder builder, String url) throws IOException {
        try {
            return http.stream(builder);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("下载被中断: " + url);
        }
    }

    /** HLS 的 AES-128 是 CBC + PKCS7；少数源不带填充，两种都试一次 */
    private byte[] decrypt(byte[] data, byte[] key, byte[] iv) throws IOException {
        try {
            return cipher("AES/CBC/PKCS5Padding", key, iv).doFinal(data);
        } catch (Exception e) {
            try {
                return cipher("AES/CBC/NoPadding", key, iv).doFinal(data);
            } catch (Exception e2) {
                throw new IOException("分片解密失败：" + e2.getMessage());
            }
        }
    }

    private static Cipher cipher(String alg, byte[] key, byte[] iv) throws Exception {
        Cipher cipher = Cipher.getInstance(alg);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher;
    }

    /** 没写 IV 时按规范用媒体序号推导：16 字节大端 */
    private static byte[] sequenceIv(long seq) {
        byte[] iv = new byte[16];
        for (int i = 0; i < 8; i++) {
            iv[15 - i] = (byte) (seq >>> (i * 8));
        }
        return iv;
    }

    /** "0x1a2b..." → 16 字节；格式不对返回 null，交给序号推导兜底 */
    private static byte[] hexToBytes(String hex) {
        if (hex == null) {
            return null;
        }
        String h = hex.trim();
        if (h.startsWith("0x") || h.startsWith("0X")) {
            h = h.substring(2);
        }
        if (h.isEmpty() || h.length() % 2 != 0) {
            return null;
        }
        byte[] out = new byte[h.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(h.charAt(i * 2), 16);
            int lo = Character.digit(h.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    /** 属性行解析：KEY=VALUE 或 KEY="VALUE"，逗号分隔 */
    private static Map<String, String> attrs(String line) {
        Map<String, String> map = new HashMap<>();
        Matcher m = ATTR.matcher(line);
        while (m.find()) {
            String value = m.group(2).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            map.put(m.group(1), value);
        }
        return map;
    }

    /** master playlist 里码率最高的变体地址 */
    private static String bestVariant(String base, String text) {
        String[] lines = text.split("\n");
        long best = -1;
        String bestUri = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.startsWith("#EXT-X-STREAM-INF:")) {
                continue;
            }
            Matcher m = BANDWIDTH.matcher(line);
            long bandwidth = m.find() ? Long.parseLong(m.group(1)) : 0;
            for (int j = i + 1; j < lines.length; j++) {
                String next = lines[j].trim();
                if (next.isEmpty() || next.startsWith("#")) {
                    continue;
                }
                if (bandwidth > best) {
                    best = bandwidth;
                    bestUri = SourceUrls.resolve(base, next);
                }
                break;
            }
        }
        return bestUri;
    }

    /** #EXT-X-BYTERANGE:length[@offset] → Range 头的 "start-end"（省略 offset 表示接上一片末尾） */
    private static String byteRange(String spec, long nextOffset) {
        try {
            int at = spec.indexOf('@');
            long length = Long.parseLong((at < 0 ? spec : spec.substring(0, at)).trim());
            long start = at < 0 ? nextOffset : Long.parseLong(spec.substring(at + 1).trim());
            return length <= 0 ? null : start + "-" + (start + length - 1);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long rangeEnd(String range) {
        try {
            return Long.parseLong(range.substring(range.indexOf('-') + 1));
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
