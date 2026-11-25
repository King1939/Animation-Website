package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 私信消息实体（user_message 表）。
 * conversation_id 由 user_conversation 的 (user_a, user_b) 唯一会话决定。
 */
@Data
public class UserMessage {

    private Long id;
    private Long conversationId;
    private String sender;
    private String receiver;
    private String content;
    private LocalDateTime createTime;
}
