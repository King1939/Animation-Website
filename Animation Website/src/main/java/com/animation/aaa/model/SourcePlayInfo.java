package com.animation.aaa.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 单集播放信息：解析出的视频直链及其代理地址。
 * url：资源站给出的真实直链（可能带防盗链，浏览器直接访问会 403）
 * proxyUrl：经本服务转发的地址（带 Referer/UA，支持 Range 与 m3u8 分片改写），前端统一播这个
 * format：mp4 / m3u8 / flv，前端据此选择原生 video 或 hls.js
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SourcePlayInfo {

    private String url;
    private String proxyUrl;
    private String format;
    /** 直链所属规则 id，便于前端再次请求代理 */
    private Long ruleId;
}
