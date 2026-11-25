package com.animation.aaa.model;

import lombok.Data;

/**
 * 用户简要资料（聊天页头部展示对方身份用）。
 * nickname 已做空值兜底：未设置昵称时回退 username；avatar 未设置时为 null。
 */
@Data
public class UserBrief {

    private String username;
    private String nickname;
    private String avatar;
}
