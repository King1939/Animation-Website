package com.animation.aaa.controller;

import com.animation.aaa.model.NotificationView;
import com.animation.aaa.model.Result;
import com.animation.aaa.service.NotificationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 消息通知接口（全部受 TokenInterceptor 保护）。
 * 实时推送走 WebSocket（/ws/notify），这里只提供首屏拉取与已读操作。
 * 方法：
 *   unreadCount：未读数（顶栏红点，SSE/WS 未连上时兜底）
 *   list：最近消息列表（可按 type=like/reply 分流，默认 20 条，最多 30 条）
 *   read：标记已读（指定 id 或全部），返回剩余未读数
 */
@RestController
@RequestMapping("/api/notify")
public class NotificationController {

    private final NotificationService service;

    public NotificationController(NotificationService service) {
        this.service = service;
    }

    /** 未读数（红点数字） */
    @GetMapping("/unread-count")
    public Result<Integer> unreadCount(@RequestAttribute("currentUser") String username) {
        return Result.success("ok", service.unreadCount(username));
    }

    /** 消息列表（新的在前；type 为 like/reply 时只返回该板块，不传则全部） */
    @GetMapping("/list")
    public Result<List<NotificationView>> list(@RequestAttribute("currentUser") String username,
                                               @RequestParam(required = false) String type,
                                               @RequestParam(defaultValue = "20") int limit) {
        return Result.success("ok", service.list(username, type, limit));
    }

    /**
     * 标记已读：body { ids: [1,2] } 指定消息，或 { all: true } 全部已读。
     * 返回操作后的未读数，前端直接覆盖红点，避免自己算错。
     */
    @PostMapping("/read")
    public Result<Integer> read(@RequestAttribute("currentUser") String username,
                                @RequestBody ReadRequest req) {
        if (Boolean.TRUE.equals(req.all())) {
            return Result.success("已全部标记已读", service.markAllRead(username));
        }
        return Result.success("已标记已读", service.markRead(username, req.ids()));
    }

    /** 已读请求体：all=true 表示全部已读，否则按 ids 逐条已读 */
    public record ReadRequest(List<Long> ids, Boolean all) {
    }
}
