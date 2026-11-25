package com.animation.aaa.controller;

import com.animation.aaa.model.PlayHistoryPage;
import com.animation.aaa.model.PlayHistoryPage.Item;
import com.animation.aaa.model.PlayHistoryReport;
import com.animation.aaa.model.Result;
import com.animation.aaa.service.PlayHistoryService;
import org.springframework.web.bind.annotation.*;

/**
 * 播放记录接口（全部受 TokenInterceptor 保护）。
 * 方法：
 *   report：上报播放进度（观看页每 5 秒 + 暂停/播完/关页面时调用）
 *   one：查询某部番的续播记录（观看页进入时读取，用于定位到上次进度）
 *   list：分页查询播放记录（侧边栏「播放记录」页）
 *   remove：删除一部番的记录
 *   clear：清空全部播放记录
 */
@RestController
@RequestMapping("/api/play-history")
public class PlayHistoryController {

    private final PlayHistoryService service;

    public PlayHistoryController(PlayHistoryService service) {
        this.service = service;
    }

    /**
     * 上报播放进度。
     * body: { subjectId, animeName, cover, ruleId, ruleName, detailUrl, episodeName, episodeUrl,
     *         positionSeconds, durationSeconds }
     */
    @PostMapping("/report")
    public Result<Void> report(@RequestAttribute("currentUser") String username,
                               @RequestBody PlayHistoryReport req) {
        try {
            service.report(username, req);
            return Result.success("已记录", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 查询某部番的续播记录（无记录时 data 为 null，前端按「没有历史」处理）。
     */
    @GetMapping("/one")
    public Result<Item> one(@RequestAttribute("currentUser") String username,
                            @RequestParam Integer subjectId) {
        return Result.success("ok", service.one(username, subjectId));
    }

    /**
     * 分页查询播放记录，最近观看倒序。
     */
    @GetMapping("/list")
    public Result<PlayHistoryPage> list(@RequestAttribute("currentUser") String username,
                                        @RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "24") int size) {
        return Result.success("ok", service.list(username, page, size));
    }

    /**
     * 删除一部番的记录。
     */
    @DeleteMapping
    public Result<Void> remove(@RequestAttribute("currentUser") String username,
                               @RequestParam Integer subjectId) {
        try {
            service.remove(username, subjectId);
            return Result.success("已删除", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 清空全部播放记录。
     */
    @DeleteMapping("/clear")
    public Result<Integer> clear(@RequestAttribute("currentUser") String username) {
        return Result.success("已清空", service.clear(username));
    }
}
