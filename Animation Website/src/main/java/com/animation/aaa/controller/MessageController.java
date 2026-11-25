package com.animation.aaa.controller;

import com.animation.aaa.model.ConversationView;
import com.animation.aaa.model.MessageView;
import com.animation.aaa.model.Result;
import com.animation.aaa.model.UserBrief;
import com.animation.aaa.service.MessageService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 私信接口（全部受 TokenInterceptor 保护）。
 * 方法：
 *   conversations：我的会话列表（对方 + 最新消息摘要 + 未读数）
 *   peer：聊天页头部用的对方资料（头像/昵称）
 *   history：与某人的聊天记录（时间正序）
 *   send：发送私信
 *   read：进入会话标记已读，返回我的私信未读总数
 */
@RestController
@RequestMapping("/api/dm")
public class MessageController {

    private final MessageService service;

    public MessageController(MessageService service) {
        this.service = service;
    }

    /** 会话列表（铃铛「私信」板块） */
    @GetMapping("/conversations")
    public Result<List<ConversationView>> conversations(@RequestAttribute("currentUser") String username) {
        return Result.success("ok", service.conversations(username));
    }

    /** 对方资料：聊天页头部展示头像与姓名 */
    @GetMapping("/peer")
    public Result<UserBrief> peer(@RequestParam String username) {
        try {
            return Result.success("ok", service.peerProfile(username));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /** 聊天记录：peer 为对方用户名，最近 50 条，时间正序 */
    @GetMapping("/history")
    public Result<List<MessageView>> history(@RequestAttribute("currentUser") String username,
                                             @RequestParam String peer,
                                             @RequestParam(defaultValue = "50") int limit) {
        return Result.success("ok", service.history(username, peer, limit));
    }

    /**
     * 发送私信。body: { to: string, content: string }
     * 返回刚发出的消息（含数据库生成的发送时间）。
     */
    @PostMapping("/send")
    public Result<MessageView> send(@RequestAttribute("currentUser") String username,
                                    @RequestBody SendRequest req) {
        try {
            return Result.success("已发送", service.send(username, req.to(), req.content()));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 进入会话即已读。body: { peer: string }
     * 返回我的私信未读总数，前端直接覆盖红点。
     */
    @PostMapping("/read")
    public Result<Integer> read(@RequestAttribute("currentUser") String username,
                                @RequestBody ReadRequest req) {
        return Result.success("已读", service.markRead(username, req.peer()));
    }

    /** 发送请求体 */
    public record SendRequest(String to, String content) {
    }

    /** 已读请求体：peer 为会话对方用户名 */
    public record ReadRequest(String peer) {
    }
}
