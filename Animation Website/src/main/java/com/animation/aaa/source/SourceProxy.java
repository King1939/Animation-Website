package com.animation.aaa.source;

import com.animation.aaa.model.SourceRule;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 流代理：让浏览器能播「带防盗链 / 需要 Referer 的直链」。
 * 做四件事：
 *   1. 注入规则的 User-Agent / Referer（多数资源站缺这个就 403）
 *   2. 透传 Range（视频拖动进度条依赖 206 分片，不能整段读进内存）
 *   3. m3u8 逐行改写：分片、#EXT-X-KEY / #EXT-X-MAP 的 URI 全部换成走本代理，密钥也能取到
 *   4. 边读边写（64KB 缓冲），大文件不占内存
 * 方法：
 *   forward：请求 → 上游 → 响应（调用方已完成签名校验）
 */
@Component
public class SourceProxy {

    /** m3u8 里所有 URI="..." 属性（KEY / MAP / MEDIA 序列） */
    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]*)\"");
    private static final int BUFFER = 64 * 1024;

    private final SourceSigner signer;
    private final SourceHttp http;

    public SourceProxy(SourceSigner signer, SourceHttp http) {
        this.signer = signer;
        this.http = http;
    }

    public void forward(HttpServletRequest request, HttpServletResponse response,
                        SourceRule rule, String target) throws IOException {
        if (target == null || !(target.startsWith("http://") || target.startsWith("https://"))) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "非法的代理目标");
            return;
        }

        HttpRequest.Builder builder;
        try {
            builder = HttpRequest.newBuilder(SourceHttp.toUri(target))
                    .timeout(Duration.ofSeconds(30))
                    .GET();
        } catch (IllegalArgumentException e) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "直链格式非法");
            return;
        }
        builder.header("User-Agent", notBlank(rule.getUserAgent()) ? rule.getUserAgent()
                : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/124.0.0.0 Safari/537.36");
        String referer = notBlank(rule.getReferer()) ? rule.getReferer() : rule.getBaseUrl();
        if (notBlank(referer)) {
            builder.header("Referer", referer);
        }
        String range = request.getHeader("Range");
        if (notBlank(range)) {
            builder.header("Range", range);
        }

        HttpResponse<InputStream> upstream;
        try {
            upstream = http.stream(builder);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            response.sendError(HttpServletResponse.SC_BAD_GATEWAY, "上游请求被中断");
            return;
        } catch (Exception e) {
            response.sendError(HttpServletResponse.SC_BAD_GATEWAY, "上游不可达: " + e.getMessage());
            return;
        }

        int status = upstream.statusCode();
        String contentType = upstream.headers().firstValue("content-type").orElse("");
        try (InputStream in = upstream.body()) {
            if (status >= 400) {
                response.setStatus(status);
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("上游返回 HTTP " + status);
                return;
            }
            response.setStatus(status);
            copyHeader(upstream, response, "content-range");
            copyHeader(upstream, response, "accept-ranges");
            copyHeader(upstream, response, "last-modified");
            copyHeader(upstream, response, "etag");

            if (isPlaylist(contentType, target)) {
                writePlaylist(request, response, rule, target, in);
            } else {
                copyHeader(upstream, response, "content-length");
                response.setContentType(notBlank(contentType) ? contentType : "application/octet-stream");
                copy(in, response.getOutputStream());
            }
        } catch (IOException e) {
            // 用户拖动进度条 / 关闭页面会主动断连，属于正常现象，不记错误
            if (!response.isCommitted()) {
                response.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
            }
        }
    }

    /** m3u8：整段读入（通常几十 KB），把每一行地址改写成本代理地址。 */
    private void writePlaylist(HttpServletRequest request, HttpServletResponse response,
                               SourceRule rule, String target, InputStream in) throws IOException {
        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        String rewritten = rewrite(text, rule, target);
        response.setContentType("application/vnd.apple.mpegurl;charset=UTF-8");
        // 补过 ENDLIST 的列表就是点播清单，内容不会再变：给一段短缓存，
        // 免得快进/重播时反复回源拉同一份 playlist（分片本身不缓存）
        response.setHeader("Cache-Control", "private, max-age=30");
        byte[] body = rewritten.getBytes(StandardCharsets.UTF_8);
        response.setContentLength(body.length);
        if (!"HEAD".equalsIgnoreCase(request.getMethod())) {
            response.getOutputStream().write(body);
            response.getOutputStream().flush();
        }
    }

    /** 逐行改写：普通行是分片地址，属性行里的 URI="..." 是密钥/初始化分片。 */
    private String rewrite(String playlist, SourceRule rule, String base) {
        StringBuilder sb = new StringBuilder(playlist.length() * 2);
        for (String rawLine : playlist.split("\n", -1)) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                sb.append('\n');
                continue;
            }
            if (line.startsWith("#")) {
                sb.append(rewriteAttributes(line, rule, base)).append('\n');
                continue;
            }
            sb.append(proxyOf(rule, base, line)).append('\n');
        }
        return closeIfOpenEnded(sb, playlist);
    }

    /**
     * 补上 #EXT-X-ENDLIST：上游不少站点的点播列表漏写这一行。
     * 缺了它 hls.js 会把整集当成直播流：按 target duration 反复重拉列表、一直追新的分片，
     * 即使这一集早就播完了下载也不会停（Network 里表现为 ts 请求源源不断）。
     * master 列表（含 #EXT-X-STREAM-INF）本来就不该有 ENDLIST，必须原样放过。
     */
    private String closeIfOpenEnded(StringBuilder sb, String original) {
        if (original.contains("#EXT-X-STREAM-INF") || original.contains("#EXT-X-ENDLIST")) {
            return sb.toString();
        }
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
            sb.append('\n');
        }
        return sb.append("#EXT-X-ENDLIST\n").toString();
    }

    private String rewriteAttributes(String line, SourceRule rule, String base) {
        Matcher m = URI_ATTR.matcher(line);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String replaced = "URI=\"" + proxyOf(rule, base, m.group(1)) + "\"";
            m.appendReplacement(sb, Matcher.quoteReplacement(replaced));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 相对地址先转绝对，再包一层带签名的代理路径。 */
    private String proxyOf(SourceRule rule, String base, String url) {
        return signer.proxyPath(rule.getId(), SourceUrls.resolve(base, url));
    }

    private boolean isPlaylist(String contentType, String target) {
        String ct = contentType == null ? "" : contentType.toLowerCase();
        return ct.contains("mpegurl") || target.toLowerCase().contains(".m3u8");
    }

    private void copyHeader(HttpResponse<?> upstream, HttpServletResponse response, String name) {
        upstream.headers().firstValue(name).ifPresent(v -> response.setHeader(name, v));
    }

    private void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[BUFFER];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
