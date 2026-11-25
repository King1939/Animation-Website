package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 私信会话列表项（铃铛「私信」板块用）。
 * peer：会话对方用户名；peerName/peerAvatar：对方昵称与头像（昵称未设置时回退用户名）；
 * lastMessage：最新一条消息摘要（过长前端省略号截断）；lastSender：最新消息发送人（用于“我：”前缀）；
 * unread：该会话里我未读的消息数。
 */
@Data
public class ConversationView {

    private String peer;
    private String peerName;
    private String peerAvatar;
    private String lastMessage;
    private String lastSender;
    private LocalDateTime lastTime;
    private Integer unread;
}
