package com.animation.aaa.service;

import com.animation.aaa.model.CollectionPage;
import com.animation.aaa.model.CollectionPage.CollectionItem;
import com.animation.aaa.mapper.UserCollectionMapper;
import com.animation.aaa.mapper.UserCollectionMapper.CollectionRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * 用户追番服务：维护 user_collection 表并组装追番列表。
 * 收藏变化会影响推荐结果，写操作成功后立即失效该用户的推荐缓存。
 * 方法：
 *   setStatus：设置/更新追番状态（非法状态抛 IllegalArgumentException）
 *   remove：取消追番
 *   getMyStatus：查询用户对某部番的追番状态（null = 未收录）
 *   list：分页查询用户追番列表（可按状态筛选）
 */
@Slf4j
@Service
public class UserCollectionService {

    private static final Set<String> VALID_STATUSES = Set.of("wish", "doing", "collect", "hold", "dropped");

    private final UserCollectionMapper mapper;
    /** 收藏变更后清掉推荐候选池，下一次进「猜你喜欢」立即按新画像重算 */
    private final RecommendCache recommendCache;

    public UserCollectionService(UserCollectionMapper mapper, RecommendCache recommendCache) {
        this.mapper = mapper;
        this.recommendCache = recommendCache;
    }

    /**
     * 设置/更新追番状态。
     * @return true 成功；status 非法时抛异常
     */
    public boolean setStatus(String username, Integer subjectId, String status) {
        if (!VALID_STATUSES.contains(status)) {
            throw new IllegalArgumentException("无效的追番状态: " + status);
        }
        mapper.upsert(username, subjectId, status);
        recommendCache.evict(username);
        return true;
    }

    /**
     * 取消追番。
     */
    public boolean remove(String username, Integer subjectId) {
        mapper.delete(username, subjectId);
        recommendCache.evict(username);
        return true;
    }

    /**
     * 查询当前用户对某部的追番状态（null 表示未收录）。
     */
    public String getMyStatus(String username, Integer subjectId) {
        return mapper.findStatus(username, subjectId);
    }

    /**
     * 分页查询用户追番列表。
     * @param status 筛选状态，null 或 "all" 表示全部
     */
    public CollectionPage list(String username, String status, int page, int size) {
        String filter = (status == null || status.isBlank() || "all".equals(status)) ? null : status;
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int total = mapper.countByUser(username, filter);
        List<CollectionItem> items = total == 0
                ? List.of()
                : mapper.selectPaged(username, filter, (p - 1) * s, s).stream()
                        .map(UserCollectionService::toItem).toList();
        return new CollectionPage(total, p, s, items);
    }

    private static CollectionItem toItem(CollectionRow r) {
        return new CollectionItem(
                r.getSubjectId(), r.getStatus(),
                r.getName(), r.getNameCn(), r.getCover(),
                r.getRatingScore(), r.getAirWeekday(), r.getTotalEpisodes()
        );
    }
}
