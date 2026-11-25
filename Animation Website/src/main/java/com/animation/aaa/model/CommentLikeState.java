package com.animation.aaa.model;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 评论点赞状态（点赞/取消点赞接口返回）。
 * likeCount：该评论最新点赞数；liked：当前用户点赞后的状态（true 已赞 / false 未赞）。
 */
@Data
@AllArgsConstructor
public class CommentLikeState {

    private int likeCount;
    private boolean liked;
}
