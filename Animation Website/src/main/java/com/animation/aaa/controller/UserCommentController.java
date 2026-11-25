package com.animation.aaa.controller;

import com.animation.aaa.model.CommentLikeState;
import com.animation.aaa.model.Result;
import com.animation.aaa.model.CommentView;
import com.animation.aaa.service.UserCommentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 番剧评论接口（全部受 TokenInterceptor 保护）。
 * 方法：
 *   save：发表/更新主评论（评分 0.5-5 星，支持半星）
 *   reply：回复某条评论（可对回复继续回复，不限层级）
 *   list：某部番的全部评论（主评论 + 回复，时间正序，含当前用户点赞状态）
 *   mine：当前用户对某部番的主评论（弹窗回填）
 *   like：点赞/取消点赞（点赞接口幂等切换）
 */
@RestController
@RequestMapping("/api/comment")
public class UserCommentController {

    private final UserCommentService service;

    public UserCommentController(UserCommentService service) {
        this.service = service;
    }

    /**
     * 发表/更新主评论。
     * body: { subjectId: int, score: 0.5-5 (0.5 步进), content: string }
     */
    @PostMapping("/save")
    public Result<Void> save(@RequestAttribute("currentUser") String username,
                             @RequestBody SaveRequest req) {
        try {
            service.save(username, req.subjectId(), req.score(), req.content());
            return Result.success("评论已保存", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 回复某条评论（回复本身也可被回复）。
     * body: { subjectId: int, parentId: long, content: string }
     */
    @PostMapping("/reply")
    public Result<Void> reply(@RequestAttribute("currentUser") String username,
                              @RequestBody ReplyRequest req) {
        try {
            service.reply(username, req.subjectId(), req.parentId(), req.content());
            return Result.success("回复成功", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 某部番的全部评论（扁平列表，前端按 rootId/parentId 组装楼层）。
     */
    @GetMapping("/list")
    public Result<List<CommentView>> list(@RequestAttribute("currentUser") String username,
                                          @RequestParam Integer subjectId) {
        if (subjectId == null) {
            return Result.error("参数缺失");
        }
        return Result.success("ok", service.list(subjectId, username));
    }

    /**
     * 当前用户对某部番的主评论（详情页弹窗回填；无记录 data 为 null）。
     */
    @GetMapping("/mine")
    public Result<CommentView> mine(@RequestAttribute("currentUser") String username,
                                    @RequestParam Integer subjectId) {
        if (subjectId == null) {
            return Result.error("参数缺失");
        }
        return Result.success("ok", service.mine(username, subjectId));
    }

    /**
     * 点赞/取消点赞（同一接口，点一次赞、再点取消）。
     * body: { commentId: long }
     */
    @PostMapping("/like")
    public Result<CommentLikeState> like(@RequestAttribute("currentUser") String username,
                                         @RequestBody LikeRequest req) {
        try {
            return Result.success("ok", service.toggleLike(username, req.commentId()));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /** 主评论请求体 */
    public record SaveRequest(Integer subjectId, Double score, String content) {
    }

    /** 回复请求体 */
    public record ReplyRequest(Integer subjectId, Long parentId, String content) {
    }

    /** 点赞请求体 */
    public record LikeRequest(Long commentId) {
    }
}
