package com.animation.aaa.controller;

import com.animation.aaa.model.RecommendPage;
import com.animation.aaa.model.Result;
import com.animation.aaa.service.RecommendService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 猜你喜欢接口（受 TokenInterceptor 保护，未登录 401）。
 * 方法：
 *   list：按批次返回当前登录用户的推荐列表
 */
@Slf4j
@RestController
@RequestMapping("/api/recommend")
public class RecommendController {

    private final RecommendService service;

    public RecommendController(RecommendService service) {
        this.service = service;
    }

    /**
     * 推荐列表：候选池只算一次，batch 变化只在缓存池里切片。
     *
     * @param batch 批次（从 1 起，超出总批数时回绕）
     * @param size  每批条数（限制 1~48，默认 24）
     */
    @GetMapping("/list")
    public Result<RecommendPage> list(@RequestAttribute("currentUser") String username,
                                      @RequestParam(defaultValue = "1") int batch,
                                      @RequestParam(defaultValue = "24") int size) {
        try {
            return Result.success("ok", service.list(username, batch, size));
        } catch (Exception e) {
            log.error("推荐列表计算失败 username={} batch={} size={}", username, batch, size, e);
            return Result.error("推荐计算失败，请稍后重试");
        }
    }
}
