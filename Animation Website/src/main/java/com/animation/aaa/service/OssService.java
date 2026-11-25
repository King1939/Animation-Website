package com.animation.aaa.service;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.ObjectMetadata;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 阿里云 OSS 头像上传。
 *
 * <p>文件路径 {@code avatar/{userId}/{uuid}.{ext}}，返回公共读 URL 形如
 * {@code https://{bucket}.oss-cn-beijing.aliyuncs.com/avatar/1/xxx.jpg}。
 * AccessKey 只存在于服务端，前端不接触。</p>
 * 方法：
 *   uploadAvatar：上传头像并返回可公开访问的 URL
 *   deleteByUrl：删除旧头像（失败只记日志）
 *   shutdown：应用关闭时释放 OSS 客户端
 */
@Slf4j
@Service
public class OssService {

    /** 业务层限制：头像不超过 2MB */
    private static final long MAX_AVATAR_BYTES = 2 * 1024 * 1024;
    private static final Set<String> ALLOWED_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private final OSS ossClient;
    private final String bucket;
    private final String avatarDir;
    /** 公共访问前缀：https://{bucket}.{host}/ */
    private final String urlPrefix;

    public OssService(@Value("${aliyun.oss.endpoint}") String endpoint,
                      @Value("${aliyun.oss.access-key-id}") String accessKeyId,
                      @Value("${aliyun.oss.access-key-secret}") String accessKeySecret,
                      @Value("${aliyun.oss.bucket}") String bucket,
                      @Value("${aliyun.oss.avatar-dir:avatar/}") String avatarDir) {
        this.bucket = bucket;
        this.avatarDir = avatarDir.endsWith("/") ? avatarDir : avatarDir + "/";
        this.ossClient = new OSSClientBuilder().build(endpoint, accessKeyId, accessKeySecret);
        URI uri = URI.create(endpoint);
        this.urlPrefix = uri.getScheme() + "://" + bucket + "." + uri.getHost() + "/";
        log.info("OSS 初始化完成：bucket={} endpoint={}", bucket, endpoint);
    }

    /**
     * 上传头像并返回可公开访问的 URL。
     *
     * @throws IllegalArgumentException 文件为空 / 超过 2MB / 格式不支持
     */
    public String uploadAvatar(long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请先选择图片");
        }
        if (file.getSize() > MAX_AVATAR_BYTES) {
            throw new IllegalArgumentException("图片不能超过 2MB");
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        if (!ALLOWED_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("仅支持 JPG / PNG / WebP 格式");
        }
        String ext = switch (contentType) {
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> "jpg";
        };
        String key = avatarDir + userId + "/" + UUID.randomUUID() + "." + ext;
        ObjectMetadata meta = new ObjectMetadata();
        meta.setContentType(contentType);
        meta.setContentLength(file.getSize());
        try (InputStream in = file.getInputStream()) {
            ossClient.putObject(bucket, key, in, meta);
        } catch (IOException e) {
            throw new IllegalStateException("读取上传文件失败", e);
        }
        return urlPrefix + key;
    }

    /** 删除旧头像；URL 不属于本 bucket 时跳过。失败只记日志，不影响主流程。 */
    public void deleteByUrl(String url) {
        if (url == null || !url.startsWith(urlPrefix)) {
            return;
        }
        String key = url.substring(urlPrefix.length());
        if (key.isBlank()) {
            return;
        }
        try {
            ossClient.deleteObject(bucket, key);
        } catch (Exception e) {
            log.warn("删除旧头像失败 key={}: {}", key, e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (ossClient != null) {
            ossClient.shutdown();
        }
    }
}
