package com.animation.aaa.controller;

import com.animation.aaa.service.SourceService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;

/**
 * 视频流代理入口。
 * 单独一个 Controller 的原因：<video> 与 hls.js 发起的请求带不了自定义 token 头，
 * 所以本路径在 WebConfig 里免 token，改由 URL 上的 HMAC 签名（r/u/s）鉴权。
 * 只有本服务自己签发的地址才能通过，不会被当成开放代理。
 * 方法：
 *   proxy：GET /api/source/proxy?r=规则id&u=编码后的直链&s=签名
 *   download：GET /api/source/download?r=..&u=..&s=..&name=文件名（m3u8 在这里合并）
 */
@Controller
@RequestMapping("/api/source")
public class SourceProxyController {

    private final SourceService sourceService;

    public SourceProxyController(SourceService sourceService) {
        this.sourceService = sourceService;
    }

    @GetMapping("/proxy")
    public void proxy(@RequestParam Long r,
                      @RequestParam String u,
                      @RequestParam(required = false) String s,
                      HttpServletRequest request,
                      HttpServletResponse response) throws IOException {
        sourceService.proxy(request, response, r, u, s);
    }

    /**
     * 下载：和 proxy 同一套签名鉴权（浏览器下载是页面导航，带不了 token 头）。
     * 响应带 Content-Disposition: attachment，所以浏览器会存文件而不是播放。
     */
    @GetMapping("/download")
    public void download(@RequestParam Long r,
                         @RequestParam String u,
                         @RequestParam(required = false) String s,
                         @RequestParam(required = false) String name,
                         HttpServletRequest request,
                         HttpServletResponse response) throws IOException {
        sourceService.download(request, response, r, u, s, name);
    }
}
