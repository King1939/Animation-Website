package com.animation.aaa.service;

import com.animation.aaa.mapper.RecommendMapper;
import com.animation.aaa.mapper.RecommendMapper.CandidateRow;
import com.animation.aaa.mapper.RecommendMapper.CooccurrenceRow;
import com.animation.aaa.mapper.RecommendMapper.HistorySignalRow;
import com.animation.aaa.mapper.RecommendMapper.HotRow;
import com.animation.aaa.mapper.RecommendMapper.SignalTagRow;
import com.animation.aaa.model.RecommendBasis;
import com.animation.aaa.model.RecommendItem;
import com.animation.aaa.model.RecommendPage;
import com.animation.aaa.model.RecommendPool;
import com.animation.aaa.model.TagCount;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 猜你喜欢推荐服务：取信号 → 建画像 → 召回候选 → 打分 → 多样性 → 组装理由 → 写缓存。
 *
 * <p>数据源只用现表（user_collection / user_play_history / bgm_anime / bgm_anime_tag），
 * 不新增表、不做离线训练。候选池按用户缓存 5 分钟（收藏变更立即失效），
 * 冷启动热门池全局缓存 30 分钟。
 *
 * 方法：
 *   list：按批次返回推荐项（批次超出范围时回绕）
 *   compute：完整推荐计算（缓存未命中时调用）
 */
@Slf4j
@Service
public class RecommendService {

    /** 每类信号最多取多少条，防异常数据拖慢 */
    private static final int SIGNAL_LIMIT = 200;
    /** 召回候选上限（进内存精算的条数） */
    private static final int CANDIDATE_LIMIT = 800;
    /** 共现对上限 */
    private static final int CO_OCCURRENCE_LIMIT = 300;
    /** 候选池大小（3 批 × 24） */
    private static final int POOL_SIZE = 72;
    /** 页头展示的画像标签个数 */
    private static final int BASIS_TAG_SIZE = 6;
    /** 语料条数（bgm_anime 约 2.9 万部，IDF 用常量避免每次 COUNT） */
    private static final int CORPUS_SIZE = 29_000;
    /** 播放共现相对收藏共现的系数 */
    private static final double HISTORY_CF_FACTOR = 0.6;
    private static final int DEFAULT_BATCH_SIZE = 24;
    private static final int MAX_BATCH_SIZE = 48;

    private final RecommendMapper mapper;
    private final RecommendCache cache;

    public RecommendService(RecommendMapper mapper, RecommendCache cache) {
        this.mapper = mapper;
        this.cache = cache;
    }

    /**
     * 按批次返回推荐项：候选池只算一次，之后的「换一批」只在内存里切片。
     *
     * @param batch 批次（从 1 起，超出总批数时回绕）
     * @param size  每批条数（1~48）
     */
    public RecommendPage list(String username, int batch, int size) {
        int batchSize = Math.min(Math.max(1, size), MAX_BATCH_SIZE);
        RecommendPool pool = cache.getPool(username, () -> compute(username));
        List<RecommendItem> items = pool.items() == null ? List.of() : pool.items();
        int totalBatches = Math.max(1, (items.size() + batchSize - 1) / batchSize);
        int current = normalizeBatch(batch, totalBatches);
        int from = (current - 1) * batchSize;
        List<RecommendItem> slice = from >= items.size()
                ? List.of()
                : List.copyOf(items.subList(from, Math.min(from + batchSize, items.size())));
        return new RecommendPage(current, totalBatches, batchSize, pool.coldStart(), pool.basis(), slice);
    }

    /** 批次回绕：1,2,3 → 4 回 1；非法值按 1 处理 */
    private static int normalizeBatch(int batch, int totalBatches) {
        int b = batch < 1 ? 1 : batch;
        return (b - 1) % totalBatches + 1;
    }

    /** 完整推荐计算：仅在缓存未命中时执行 */
    private RecommendPool compute(String username) {
        List<HistorySignalRow> histories = safe(mapper.selectHistorySignals(username, SIGNAL_LIMIT));
        List<RecommendMapper.CollectionSignalRow> collections =
                safe(mapper.selectCollectionSignals(username, SIGNAL_LIMIT));
        int collected = collections.size();
        int played = histories.size();
        if (collected == 0 && played == 0) {
            return hotPool(collected, played);
        }

        LocalDateTime now = LocalDateTime.now();
        Map<Integer, Double> weights = new LinkedHashMap<>();
        Set<Integer> excludeIds = new LinkedHashSet<>();
        for (RecommendMapper.CollectionSignalRow row : collections) {
            if (row.getSubjectId() == null) {
                continue;
            }
            excludeIds.add(row.getSubjectId());
            weights.merge(row.getSubjectId(),
                    RecommendScorer.collectionWeight(row.getStatus(),
                            ageSeconds(row.getUpdateTime(), now)),
                    RecommendScorer::mergeWeight);
        }
        for (HistorySignalRow row : histories) {
            if (row.getSubjectId() == null) {
                continue;
            }
            excludeIds.add(row.getSubjectId());
            weights.merge(row.getSubjectId(),
                    RecommendScorer.historyWeight(nz(row.getPositionSeconds()), nz(row.getDurationSeconds()),
                            ageSeconds(row.getUpdateTime(), now)),
                    RecommendScorer::mergeWeight);
        }

        // 只保留有题材标签的信号；同时记下种子番名，供「看过《X》的人也看了」使用
        Map<Integer, SignalTagRow> tagRows = loadTagRows(weights.keySet());
        Map<Integer, String> seedNames = new HashMap<>();
        List<RecommendScorer.Signal> signals = new ArrayList<>();
        for (Map.Entry<Integer, Double> entry : weights.entrySet()) {
            SignalTagRow row = tagRows.get(entry.getKey());
            if (row == null) {
                continue;
            }
            List<String> tags = GenreTags.splitGenre(row.getTags());
            if (tags.isEmpty()) {
                continue;
            }
            seedNames.put(entry.getKey(), displayName(row.getNameCn(), row.getName()));
            signals.add(new RecommendScorer.Signal(entry.getKey(), entry.getValue(), tags));
        }

        Map<String, Double> profile = RecommendScorer.buildProfile(signals);
        List<String> profileTags = RecommendScorer.topTags(profile, RecommendScorer.PROFILE_LIMIT);
        if (profileTags.isEmpty()) {
            // 信号番全部缺标签：退化为热门，不抛异常
            return hotPool(collected, played);
        }

        Map<String, Integer> df = loadDf(profileTags);
        List<CandidateRow> rows = safe(mapper.selectCandidatePool(
                profileTags, new ArrayList<>(excludeIds), CANDIDATE_LIMIT));
        if (rows.isEmpty()) {
            return hotPool(collected, played);
        }

        Map<Integer, Cooccurrence> cooccurrence = cooccurrence(username, new ArrayList<>(seedNames.keySet()));
        List<RecommendScorer.Candidate> candidates = new ArrayList<>(rows.size());
        for (CandidateRow row : rows) {
            if (row.getId() == null) {
                continue;
            }
            List<String> tags = GenreTags.splitGenre(row.getTags());
            if (tags.isEmpty()) {
                continue;
            }
            Cooccurrence co = cooccurrence.get(row.getId());
            candidates.add(new RecommendScorer.Candidate(row.getId(), row.getName(), row.getNameCn(),
                    row.getCover(), row.getRatingScore(), row.getRatingTotal(), tags,
                    nz(row.getMatched()), co == null ? 0.0 : co.weight()));
        }
        if (candidates.isEmpty()) {
            return hotPool(collected, played);
        }

        List<RecommendScorer.Scored> scored = RecommendScorer.score(candidates, profile, df, CORPUS_SIZE);
        List<RecommendScorer.Scored> picked = RecommendScorer.diversify(scored, POOL_SIZE);
        if (picked.isEmpty()) {
            return hotPool(collected, played);
        }

        List<RecommendItem> items = new ArrayList<>(picked.size());
        for (RecommendScorer.Scored item : picked) {
            Cooccurrence co = cooccurrence.get(item.candidate().id());
            items.add(toItem(item, co == null ? null : seedNames.get(co.seedId())));
        }
        List<String> basisTags = profileTags.stream().limit(BASIS_TAG_SIZE).toList();
        return new RecommendPool(false, new RecommendBasis(collected, played, basisTags), items);
    }

    /** 冷启动：全库热门高分池（全局缓存 30 分钟），画像摘要按当前用户填 */
    private RecommendPool hotPool(int collected, int played) {
        RecommendPool hot = cache.getHot(() -> {
            List<RecommendItem> items = new ArrayList<>();
            for (HotRow row : safe(mapper.selectHotPool(POOL_SIZE))) {
                if (row.getId() == null) {
                    continue;
                }
                List<String> tags = GenreTags.splitGenre(row.getTags());
                items.add(new RecommendItem(row.getId(), row.getName(), row.getNameCn(), row.getCover(),
                        row.getRatingScore(), row.getRatingTotal(),
                        tags.stream().limit(2).toList(), "近期高分热门", "hot"));
            }
            return new RecommendPool(true, new RecommendBasis(0, 0, List.of()), items);
        });
        return new RecommendPool(true, new RecommendBasis(collected, played, List.of()),
                hot.items() == null ? List.of() : hot.items());
    }

    /**
     * 按 id 批量取标签：bgm_anime 优先（pri=1），缺失标签时用 bgm_subject 兜底（pri=2）。
     */
    private Map<Integer, SignalTagRow> loadTagRows(Collection<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<Integer, SignalTagRow> rows = new HashMap<>();
        for (SignalTagRow row : safe(mapper.selectSignalTags(new ArrayList<>(ids)))) {
            if (row.getSubjectId() == null) {
                continue;
            }
            SignalTagRow existing = rows.get(row.getSubjectId());
            if (existing == null) {
                rows.put(row.getSubjectId(), row);
            } else if (isBlank(existing.getTags()) && !isBlank(row.getTags())) {
                rows.put(row.getSubjectId(), row);
            }
        }
        return rows;
    }

    /** 画像标签的文档频率（tag → 命中番剧数） */
    private Map<String, Integer> loadDf(List<String> tags) {
        Map<String, Integer> df = new HashMap<>();
        for (TagCount tc : safe(mapper.selectTagDf(tags))) {
            if (tc.getTag() != null && tc.getCount() != null) {
                df.put(tc.getTag(), tc.getCount());
            }
        }
        return df;
    }

    /**
     * 协同过滤（item-based 共现）：收藏共现 + 0.6 × 播放共现。
     * 同时记录每个候选「贡献最大的种子番」，用于生成理由。
     */
    private Map<Integer, Cooccurrence> cooccurrence(String username, List<Integer> seedIds) {
        if (seedIds == null || seedIds.isEmpty()) {
            return Map.of();
        }
        Map<Integer, Double> weights = new HashMap<>();
        Map<Integer, Double> bestPair = new HashMap<>();
        Map<Integer, Integer> bestSeed = new HashMap<>();
        accumulate(safe(mapper.selectCollectionCooccurrence(username, seedIds, CO_OCCURRENCE_LIMIT)),
                1.0, weights, bestPair, bestSeed);
        accumulate(safe(mapper.selectHistoryCooccurrence(username, seedIds, CO_OCCURRENCE_LIMIT)),
                HISTORY_CF_FACTOR, weights, bestPair, bestSeed);

        Map<Integer, Cooccurrence> result = new HashMap<>();
        for (Map.Entry<Integer, Double> entry : weights.entrySet()) {
            result.put(entry.getKey(), new Cooccurrence(entry.getValue(), bestSeed.get(entry.getKey())));
        }
        return result;
    }

    private static void accumulate(List<CooccurrenceRow> rows, double factor,
                                   Map<Integer, Double> weights,
                                   Map<Integer, Double> bestPair,
                                   Map<Integer, Integer> bestSeed) {
        for (CooccurrenceRow row : rows) {
            if (row.getSubjectId() == null || row.getSeedId() == null || row.getCo() == null) {
                continue;
            }
            double value = row.getCo() * factor;
            weights.merge(row.getSubjectId(), value, Double::sum);
            if (value > bestPair.getOrDefault(row.getSubjectId(), 0.0)) {
                bestPair.put(row.getSubjectId(), value);
                bestSeed.put(row.getSubjectId(), row.getSeedId());
            }
        }
    }

    /** 组装推荐项：协同贡献高 → 同好理由；否则 → 标签理由 */
    private static RecommendItem toItem(RecommendScorer.Scored scored, String seedName) {
        RecommendScorer.Candidate candidate = scored.candidate();
        String mainTag = scored.mainTag();
        String reason;
        String reasonType;
        if (scored.cfPart() > scored.contentPart() && seedName != null) {
            reason = "看过《" + seedName + "》的人也看了";
            reasonType = "cf";
        } else if (mainTag != null && !mainTag.isBlank() && !"其他".equals(mainTag)) {
            reason = "你常看「" + mainTag + "」";
            reasonType = "tag";
        } else {
            reason = "近期高分热门";
            reasonType = "hot";
        }
        List<String> tags = new ArrayList<>(2);
        if (mainTag != null && !mainTag.isBlank() && !"其他".equals(mainTag)) {
            tags.add(mainTag);
        }
        if (candidate.tags() != null) {
            for (String tag : candidate.tags()) {
                if (tags.size() >= 2) {
                    break;
                }
                if (!tags.contains(tag)) {
                    tags.add(tag);
                }
            }
        }
        return new RecommendItem(candidate.id(), candidate.name(), candidate.nameCn(), candidate.cover(),
                candidate.ratingScore(), candidate.ratingTotal(), tags, reason, reasonType);
    }

    private record Cooccurrence(double weight, Integer seedId) {
    }

    private static long ageSeconds(LocalDateTime time, LocalDateTime now) {
        if (time == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(time, now).getSeconds());
    }

    private static String displayName(String nameCn, String name) {
        return isBlank(nameCn) ? (isBlank(name) ? "某部番" : name) : nameCn;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    private static boolean isBlank(String v) {
        return v == null || v.isBlank();
    }

    private static <T> List<T> safe(List<T> value) {
        return value == null ? List.of() : value;
    }
}
