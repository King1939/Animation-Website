package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户实体，对应 user 表。
 * 依赖 MyBatis 的 map-underscore-to-camel-case：create_time -> createTime。
 */
@Data
public class User {

    private Long id;
    private String username;
    private String password;
    private String nickname;
    /** 头像 URL（阿里云 OSS，公共读）；未设置时为 null */
    private String avatar;
    private LocalDateTime createTime;
}
