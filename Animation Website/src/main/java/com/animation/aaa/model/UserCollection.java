package com.animation.aaa.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户追番记录，对应 user_collection 表。
 */
@Data
public class UserCollection {

    private Long id;
    private String username;
    private Integer subjectId;
    /** wish / doing / collect / hold / dropped */
    private String status;
    private String remark;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
