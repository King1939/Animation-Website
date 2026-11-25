package com.animation.aaa.source;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * 代理地址签名：把「规则 id + 目标直链」做成带签名的 URL。
 * 为什么不直接用 token：<video>/hls.js 发起的请求带不了自定义请求头，
 * 所以播放地址改用查询参数里的短签名鉴权，同时避免接口变成任意 URL 的开放代理。
 * 签名覆盖 ruleId 与直链，改任何一个都会校验失败；密钥可用 anime.source.secret 固定，
 * 不配置时启动随机生成（重启后旧播放地址失效，重新获取一次即可）。
 * 方法：
 *   proxyPath：生成 /api/source/proxy?r=..&u=..&s=..
 *   verify：校验 r/u/s 三参数是否匹配
 */
@Component
public class SourceSigner {

    private static final String HMAC = "HmacSHA256";

    private final byte[] secret;

    public SourceSigner(@Value("${anime.source.secret:}") String configured) {
        if (configured != null && !configured.isBlank()) {
            this.secret = configured.trim().getBytes(StandardCharsets.UTF_8);
        } else {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        }
    }

    /** 生成代理地址（同源绝对路径，m3u8 分片改写时直接拼在行首即可）。 */
    public String proxyPath(Long ruleId, String target) {
        String u = URLEncoder.encode(target, StandardCharsets.UTF_8);
        return "/api/source/proxy?r=" + ruleId + "&u=" + u + "&s=" + sign(ruleId, target);
    }

    /** 校验签名；参数缺失或篡改都返回 false。 */
    public boolean verify(Long ruleId, String target, String sig) {
        if (ruleId == null || target == null || sig == null || sig.isBlank()) {
            return false;
        }
        byte[] expect = sign(ruleId, target).getBytes(StandardCharsets.UTF_8);
        byte[] actual = sig.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expect, actual);
    }

    /** 查询参数里的 u 按 URL 编码传输，取出来后要解码再校验。 */
    public String decodeTarget(String encoded) {
        return encoded == null ? null : URLDecoder.decode(encoded, StandardCharsets.UTF_8);
    }

    private String sign(Long ruleId, String target) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(secret, HMAC));
            byte[] raw = mac.doFinal((ruleId + "|" + target).getBytes(StandardCharsets.UTF_8));
            // 取前 16 字节（128 位）足够抗伪造，同时让 URL 短一些
            return HexFormat.of().formatHex(raw, 0, 16);
        } catch (Exception e) {
            throw new IllegalStateException("代理地址签名失败", e);
        }
    }
}
