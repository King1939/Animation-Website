package com.animation.aaa.controller;

import com.animation.aaa.model.Result;
import com.animation.aaa.model.CollectionPage;
import com.animation.aaa.service.UserCollectionService;
import org.springframework.web.bind.annotation.*;

/**
 * 用户追番接口（全部受 TokenInterceptor 保护）。
 * 方法：
 *   setStatus：设置/切换追番状态（wish/doing/collect/hold/dropped）
 *   remove：取消追番
 *   myStatus：查询当前用户对某部番的追番状态
 *   list：分页查询用户追番列表（可按状态筛选）
 */
@RestController
@RequestMapping("/api/collection")
public class UserCollectionController {

    private final UserCollectionService service;

    public UserCollectionController(UserCollectionService service) {
        this.service = service;
    }

    /**
     * 设置/更新追番状态。
     * body: { subjectId: int, status: "wish"|"doing"|"collect"|"hold"|"dropped" }
     */
    @PostMapping("/set")
    public Result<Void> setStatus(@RequestAttribute("currentUser") String username,
                                  @RequestBody SetRequest req) {
        if (req.subjectId() == null || req.status() == null || req.status().isBlank()) {
            return Result.error("参数不完整");
        }
        try {
            service.setStatus(username, req.subjectId(), req.status());
            return Result.success("操作成功", null);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        }
    }

    /**
     * 取消追番（移除记录）。
     */
    @DeleteMapping("/remove")
    public Result<Void> remove(@RequestAttribute("currentUser") String username,
                               @RequestParam Integer subjectId) {
        if (subjectId == null) {
            return Result.error("参数缺失");
        }
        service.remove(username, subjectId);
        return Result.success("已取消", null);
    }

    /**
     * 查询当前用户对某部番的追番状态（前端详情页高亮用）。
     * @return data 为状态字符串或 null（未收录）
     */
    @GetMapping("/my")
    public Result<String> myStatus(@RequestAttribute("currentUser") String username,
                                   @RequestParam Integer subjectId) {
        String status = service.getMyStatus(username, subjectId);
        return Result.success("ok", status);
    }

    /**
     * 分页查询用户追番列表。
     * @param status 可选筛选（wish/doing/collect/hold/dropped/all）
     */
    @GetMapping("/list")
    public Result<CollectionPage> list(@RequestAttribute("currentUser") String username,
                                       @RequestParam(required = false, defaultValue = "all") String status,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "25") int size) {
        CollectionPage pg = service.list(username, status, page, size);
        return Result.success("ok", pg);
    }

    /** 请求体 record */
    public record SetRequest(Integer subjectId, String status) {}
}
