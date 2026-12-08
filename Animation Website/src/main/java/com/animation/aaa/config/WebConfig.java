package com.animation.aaa.config;

import com.animation.aaa.interceptor.TokenInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 配置：注册 JWT 登录拦截器 + SPA 页面路由回退。
 * 拦截所有请求（/**），但放行登录/注册、SPA 入口与静态资源等公开路径；
 * WebSocket 握手（/ws/**）由 TokenHandshakeInterceptor 自行校验 query token，这里放行。
 * 页面本身的登录校验由前端带 token 调用受保护接口（如 /api/user/info）完成。
 * 方法：
 *   addInterceptors：注册 TokenInterceptor 并配置免 token 白名单
 *   addViewControllers：SPA history 模式回退（直接访问/刷新页面转发到 index.html）
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final TokenInterceptor tokenInterceptor;

    public WebConfig(TokenInterceptor tokenInterceptor) {
        this.tokenInterceptor = tokenInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(tokenInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                        "/login",
                        "/user/login",
                        "/user/refresh",
                        "/user/logout",
                        "/register",
                        "/user/register",
                        "/",
                        "/index.html",
                        "/assets/**",
                        "/favicon.ico",
                        "/favicon.svg",
                        "/login-bg.jpg",
                        "/anime/**",
                        "/collection",
                        "/catalog",
                        "/recommend",
                        "/profile",
                        // 播放记录页（侧边栏入口）
                        "/history",
                        // 私信聊天页（前端路由，新标签页直达）
                        "/chat/**",
                        // 视频观看页（前端路由，新标签页直达）
                        "/watch/**",
                        // 视频流代理：video/hls.js 带不了自定义请求头，改由 URL 上的 HMAC 签名鉴权
                        "/api/source/proxy",
                        // 视频下载：同样是页面导航式请求，靠 URL 签名鉴权
                        "/api/source/download",
                        // 本地 mock 资源站：给规则引擎做链路演练用，不存放任何第三方内容
                        "/mock/**",
                        // 错误转发：不排除会被拦截器拦下，导致所有错误都变成 401
                        "/error",
                        // WebSocket 握手：原生 WebSocket 不能带 header，token 走 query，由握手拦截器校验
                        "/ws/**"
                );
    }

    /**
     * SPA history 模式回退：浏览器直接访问/刷新 /login、/register 时，
     * 转发到前端构建产物入口 index.html，由 Vue Router 接管页面路由来渲染对应的页面
     */
    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/login").setViewName("forward:/index.html");
        registry.addViewController("/register").setViewName("forward:/index.html");
        // 番剧详情页 SPA 回退：浏览器直接访问/刷新 /anime/{id} 时交给 Vue Router 接管
        registry.addViewController("/anime/**").setViewName("forward:/index.html");
        // 我的追番页 SPA 回退
        registry.addViewController("/collection").setViewName("forward:/index.html");
        // 番剧目录页 SPA 回退
        registry.addViewController("/catalog").setViewName("forward:/index.html");
        // 猜你喜欢页 SPA 回退（侧边栏入口）
        registry.addViewController("/recommend").setViewName("forward:/index.html");
        // 个人中心页 SPA 回退（顶栏头像入口）
        registry.addViewController("/profile").setViewName("forward:/index.html");
        // 播放记录页 SPA 回退（侧边栏入口）
        registry.addViewController("/history").setViewName("forward:/index.html");
        // 私信聊天页 SPA 回退：新标签页直接打开 /chat/{peer}
        registry.addViewController("/chat/**").setViewName("forward:/index.html");
        // 视频观看页 SPA 回退：新标签页直接打开 /watch/{番剧id}
        registry.addViewController("/watch/**").setViewName("forward:/index.html");
    }
}
