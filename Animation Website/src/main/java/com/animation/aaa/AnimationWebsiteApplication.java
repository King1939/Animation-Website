package com.animation.aaa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 应用启动类：开启定时任务调度，并启用 JVM 系统代理支持。
 * 方法：
 *   main：启动 Spring Boot 应用
 */
@SpringBootApplication
@EnableScheduling
public class AnimationWebsiteApplication {

    public static void main(String[] args) {
        // JVM 默认不读 Windows 的“系统代理”设置：浏览器/命令行能打开 api.bgm.tv，
        // 而本服务请求却 Connect timed out，原因就在这里（被墙直连超时）。
        // 开启 useSystemProxies 后，Clash/V2Ray 等工具的“系统代理”开关对 Java 同样生效；
        // 必须早于任何网络请求设置（ProxySelector 首次使用时才读取该属性）。
        if (System.getProperty("java.net.useSystemProxies") == null) {
            System.setProperty("java.net.useSystemProxies", "true");
        }
        SpringApplication.run(AnimationWebsiteApplication.class, args);
    }

}
