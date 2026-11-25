package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 私信消息展示项。
 * mine：是否我发出的（前端据此左右气泡）；createTime：发送时间（气泡上方展示）。
 */
@Data
public class MessageView {

    private Long id;
    private String sender;
    private String content;
    private LocalDateTime createTime;
    private Boolean mine;
}
