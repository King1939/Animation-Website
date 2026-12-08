package com.animation.aaa.service;

import com.animation.aaa.mapper.RecommendMapper;
import com.animation.aaa.model.RecommendBasis;
import com.animation.aaa.model.RecommendItem;
import com.animation.aaa.model.RecommendPage;
import com.animation.aaa.model.RecommendPool;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 推荐算法单元测试：覆盖权重、衰减、负信号、CF 缺席重归一化、多样性、冷启动与批次切片。
 */
class RecommendScorerTest {

    private static final long DAY = 86_400L;

    /* ==================== 信号权重 ==================== */

    @Test
    void genreFilterDropsMetaAndDateTags() {
        assertTrue(GenreTags.isGenre("奇幻"));
        assertFalse(GenreTags.isGenre("TV"));
        assertFalse(GenreTags.isGenre("剧场版"));
        assertFalse(GenreTags.isGenre("漫画改"));
        assertFalse(GenreTags.isGenre("2008"));
        assertFalse(GenreTags.isGenre("2026年10月"));
        assertFalse(GenreTags.isGenre("10年代"));
        assertEquals(List.of("奇幻", "战斗"), GenreTags.splitGenre("奇幻,TV,战斗,2026年10月"));
    }

    @Test
    void collectionWeightsRankCollectAboveWishAboveHold() {
        double collect = RecommendScorer.collectionWeight("collect", 0);
        double doing = RecommendScorer.collectionWeight("doing", 0);
        double wish = RecommendScorer.collectionWeight("wish", 0);
        double hold = RecommendScorer.collectionWeight("hold", 0);
        double dropped = RecommendScorer.collectionWeight("dropped", 0);

        assertEquals(3.0, collect, 1e-9);
        assertEquals(2.6, doing, 1e-9);
        assertEquals(1.6, wish, 1e-9);
        assertEquals(1.0, hold, 1e-9);
        assertEquals(-2.5, dropped, 1e-9);
        assertTrue(collect > wish);
        assertTrue(wish > hold);
    }

    @Test
    void historyProgressAndQuickBounceAreWeightedDown() {
        double low = RecommendScorer.historyWeight(70, 1400, 0);    // 5%
        double high = RecommendScorer.historyWeight(1330, 1400, 0); // 95%
        double bounce = RecommendScorer.historyWeight(30, 1400, 0); // 点开即走

        assertEquals(1.9, high, 1e-9);      // 95% 进度
        assertEquals(0.2, low, 1e-9);       // 5% 被夹到 10%
        assertEquals(0.05, bounce, 1e-9);   // 再 × 0.25
        assertTrue(high > low);
        assertTrue(bounce < low);
        // 时长未知时给 0.35 的保守进度
        assertEquals(0.7, RecommendScorer.historyWeight(0, 0, 0), 1e-9);
    }

    @Test
    void oldSignalsKeepFloorInsteadOfZero() {
        // 400 天前：0.5^(400/120)≈0.099，应被下限 0.55 托住
        assertEquals(3.0 * 0.55, RecommendScorer.collectionWeight("collect", 400 * DAY), 1e-9);
        assertTrue(RecommendScorer.historyWeight(600, 1200, 400 * DAY) > 0);
    }

    @Test
    void mergeWeightStacksWithoutDoubleCounting() {
        assertEquals(3.0 + 0.5 * 2.0, RecommendScorer.mergeWeight(3.0, 2.0), 1e-9);
        assertEquals(3.0 + 0.5 * 2.0, RecommendScorer.mergeWeight(2.0, 3.0), 1e-9);
    }

    /* ==================== 标签画像 ==================== */

    @Test
    void profileIsL2Normalized() {
        Map<String, Double> profile = RecommendScorer.buildProfile(
                List.of(new RecommendScorer.Signal(1, 2.0, List.of("奇幻", "战斗"))));
        double norm = Math.sqrt(profile.values().stream().mapToDouble(v -> v * v).sum());
        assertEquals(1.0, norm, 1e-9);
    }

    @Test
    void droppedSignalPressesDownSharedTagInProfile() {
        List<RecommendScorer.Signal> withoutDrop = List.of(
                new RecommendScorer.Signal(1, 3.0, List.of("奇幻", "战斗")),
                new RecommendScorer.Signal(2, 3.0, List.of("奇幻", "冒险")));
        List<RecommendScorer.Signal> withDrop = new ArrayList<>(withoutDrop);
        withDrop.add(new RecommendScorer.Signal(3, -2.5, List.of("奇幻", "日常")));

        double before = RecommendScorer.buildProfile(withoutDrop).get("奇幻");
        double after = RecommendScorer.buildProfile(withDrop).get("奇幻");

        assertTrue(after < before);
    }

    @Test
    void topTagsOnlyKeepsPositiveWeights() {
        Map<String, Double> profile = RecommendScorer.buildProfile(List.of(
                new RecommendScorer.Signal(1, 3.0, List.of("奇幻", "战斗")),
                new RecommendScorer.Signal(2, -2.5, List.of("战斗"))));
        List<String> tags = RecommendScorer.topTags(profile, 5);
        assertTrue(tags.contains("奇幻"));
        assertFalse(tags.contains("战斗"));
    }

    /* ==================== 打分与 CF 重归一化 ==================== */

    @Test
    void missingCfRenormalizesWeightsInsteadOfScoringZero() {
        Map<String, Double> profile = Map.of("科幻", 1.0);
        RecommendScorer.Candidate candidate = new RecommendScorer.Candidate(
                1, "X", "X", null, 9.0, 5000, List.of("科幻"), 1, 0);

        RecommendScorer.Scored scored = RecommendScorer
                .score(List.of(candidate), profile, Map.of("科幻", 200), 29_000)
                .get(0);

        assertEquals(0.0, scored.cf(), 1e-9);
        assertEquals(0.70 * scored.content() + 0.30 * scored.quality(), scored.score(), 1e-9);
        assertEquals(0.0, scored.cfPart(), 1e-9);
        assertTrue(scored.score() > 0.5);
    }

    @Test
    void collaborativeSignalRaisesScoreAndFillsCfPart() {
        Map<String, Double> profile = Map.of("科幻", 1.0);
        List<RecommendScorer.Candidate> candidates = List.of(
                new RecommendScorer.Candidate(1, "A", "A", null, 8.0, 1000, List.of("科幻"), 1, 10),
                new RecommendScorer.Candidate(2, "B", "B", null, 8.0, 1000, List.of("科幻"), 1, 0));

        List<RecommendScorer.Scored> scored = RecommendScorer.score(
                candidates, profile, Map.of("科幻", 200), 29_000);

        RecommendScorer.Scored withCf = scored.get(0);
        RecommendScorer.Scored withoutCf = scored.get(1);
        assertEquals(1, withCf.candidate().id());
        assertTrue(withCf.score() > withoutCf.score());
        assertTrue(withCf.cfPart() > 0);
    }

    @Test
    void sameMainTagIsCappedButPoolStillFills() {
        List<RecommendScorer.Scored> input = new ArrayList<>();
        String[] tags = {"异世界", "科幻", "日常"};
        for (int g = 0; g < tags.length; g++) {
            for (int i = 0; i < 8; i++) {
                input.add(fake(tags[g], 1.0 - g * 0.1 - i * 0.01));
            }
        }
        List<RecommendScorer.Scored> picked = RecommendScorer.diversify(input, 9);

        assertEquals(9, picked.size());
        for (String tag : tags) {
            long count = picked.stream().filter(s -> tag.equals(s.mainTag())).count();
            assertEquals(RecommendScorer.PER_TAG_CAP, count);
        }
    }

    /* ==================== 服务层：冷启动与批次 ==================== */

    @Test
    void coldStartFallsBackToHotPoolWithHotReason() {
        RecommendMapper mapper = mock(RecommendMapper.class);
        RecommendCache cache = mock(RecommendCache.class);
        when(mapper.selectCollectionSignals(anyString(), anyInt())).thenReturn(List.of());
        when(mapper.selectHistorySignals(anyString(), anyInt())).thenReturn(List.of());

        RecommendMapper.HotRow row = new RecommendMapper.HotRow();
        row.setId(5);
        row.setName("Hot");
        row.setNameCn("热门番");
        row.setRatingScore(8.8);
        row.setRatingTotal(9000);
        row.setTags("科幻,战斗,TV");
        when(mapper.selectHotPool(anyInt())).thenReturn(List.of(row));
        passthroughCache(cache);

        RecommendService service = new RecommendService(mapper, cache);
        RecommendPage page = service.list("newbie", 1, 24);

        assertTrue(page.coldStart());
        assertEquals(1, page.totalBatches());
        assertEquals(1, page.list().size());
        assertEquals("hot", page.list().get(0).reasonType());
        // TV 属于元标签，不应出现在标签里
        assertEquals(List.of("科幻", "战斗"), page.list().get(0).tags());
        assertEquals(0, page.basis().collected());
    }

    @Test
    void noiseOnlySignalsDegradeToHotPool() {
        RecommendMapper mapper = mock(RecommendMapper.class);
        RecommendCache cache = mock(RecommendCache.class);

        RecommendMapper.CollectionSignalRow signal = new RecommendMapper.CollectionSignalRow();
        signal.setSubjectId(1);
        signal.setStatus("collect");
        signal.setUpdateTime(LocalDateTime.now());
        when(mapper.selectCollectionSignals(anyString(), anyInt())).thenReturn(List.of(signal));
        when(mapper.selectHistorySignals(anyString(), anyInt())).thenReturn(List.of());

        RecommendMapper.SignalTagRow tags = new RecommendMapper.SignalTagRow();
        tags.setSubjectId(1);
        tags.setTags("TV,剧场版,2008,2026年10月,10年代");
        tags.setName("Noise");
        when(mapper.selectSignalTags(any())).thenReturn(List.of(tags));

        RecommendMapper.HotRow hot = new RecommendMapper.HotRow();
        hot.setId(9);
        hot.setName("Hot");
        hot.setRatingScore(8.5);
        hot.setRatingTotal(3000);
        hot.setTags("科幻");
        when(mapper.selectHotPool(anyInt())).thenReturn(List.of(hot));
        passthroughCache(cache);

        RecommendService service = new RecommendService(mapper, cache);
        RecommendPage page = service.list("noisy", 1, 24);

        assertTrue(page.coldStart());
        assertEquals(1, page.basis().collected());
        assertEquals("hot", page.list().get(0).reasonType());
    }

    @Test
    void poolRoundTripsThroughJsonCache() {
        RecommendPool pool = new RecommendPool(false, new RecommendBasis(2, 1, List.of("科幻")),
                List.of(new RecommendItem(1, "原作名", "中文名", "https://cover", 8.5, 1200,
                        List.of("科幻", "战斗"), "你常看「科幻」", "tag")));

        RecommendPool back = com.animation.aaa.utils.JsonUtil
                .fromJson(com.animation.aaa.utils.JsonUtil.toJson(pool), RecommendPool.class);

        assertEquals(pool, back);
    }

    @Test
    void batchBeyondTotalWrapsAndSlicesCachedPool() {        RecommendMapper mapper = mock(RecommendMapper.class);
        RecommendCache cache = mock(RecommendCache.class);

        List<RecommendItem> items = new ArrayList<>();
        for (int i = 0; i < 72; i++) {
            items.add(new RecommendItem(i + 1, "番" + i, null, null, 8.0, 100,
                    List.of("科幻"), "你常看「科幻」", "tag"));
        }
        RecommendPool pool = new RecommendPool(false, new RecommendBasis(3, 2, List.of("科幻")), items);
        when(cache.getPool(anyString(), any())).thenAnswer(inv -> pool);

        RecommendService service = new RecommendService(mapper, cache);

        RecommendPage second = service.list("u", 2, 24);
        assertEquals(3, second.totalBatches());
        assertEquals(24, second.list().size());
        assertEquals(25, second.list().get(0).id());

        RecommendPage wrapped = service.list("u", 4, 24);
        assertEquals(1, wrapped.batch());
        assertEquals(1, wrapped.list().get(0).id());

        RecommendPage large = service.list("u", 3, 48);
        assertEquals(2, large.totalBatches());
        assertEquals(1, large.batch());
        assertEquals(48, large.list().size());
    }

    /** 让 mock 缓存直接调用 loader，等价于「缓存未命中」 */
    private static void passthroughCache(RecommendCache cache) {
        when(cache.getPool(anyString(), any())).thenAnswer(inv -> {
            Supplier<RecommendPool> loader = inv.getArgument(1);
            return loader.get();
        });
        when(cache.getHot(any())).thenAnswer(inv -> {
            Supplier<RecommendPool> loader = inv.getArgument(0);
            return loader.get();
        });
    }

    /** 构造一个只用于多样性测试的打分结果 */
    private static RecommendScorer.Scored fake(String mainTag, double score) {
        RecommendScorer.Candidate candidate = new RecommendScorer.Candidate(
                null, "n", "n", null, 8.0, 100, List.of(mainTag), 1, 0);
        return new RecommendScorer.Scored(candidate, mainTag, 0, 0, 0, score, 0, 0);
    }
}
