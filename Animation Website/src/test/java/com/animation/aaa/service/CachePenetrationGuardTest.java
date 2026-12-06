package com.animation.aaa.service;

import com.animation.aaa.mapper.BgmAnimeMapper;
import com.animation.aaa.mapper.BgmAnimeTagMapper;
import com.animation.aaa.mapper.BgmSubjectMapper;
import com.animation.aaa.mapper.BgmTagStatMapper;
import com.animation.aaa.mapper.SourceRuleMapper;
import com.animation.aaa.model.BgmPage;
import com.animation.aaa.model.SourcePlayInfo;
import com.animation.aaa.model.SourceRule;
import com.animation.aaa.source.SourceDownloader;
import com.animation.aaa.source.SourceEngine;
import com.animation.aaa.source.SourceProxy;
import com.animation.aaa.source.SourceSigner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证防缓存穿透措施：空值短 TTL、失败占位拦截、参数校验与标签白名单拦截。
 */
class CachePenetrationGuardTest {

    private static final class RedisStub {
        final StringRedisTemplate template = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        final Map<String, String> store = new ConcurrentHashMap<>();
        final Map<String, Duration> ttls = new ConcurrentHashMap<>();

        RedisStub() {
            when(template.opsForValue()).thenReturn(valueOps);
            when(valueOps.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0, String.class)));
            doAnswer(inv -> {
                String k = inv.getArgument(0, String.class);
                store.put(k, inv.getArgument(1, String.class));
                ttls.put(k, inv.getArgument(2, Duration.class));
                return null;
            }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
            when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv ->
                    store.putIfAbsent(inv.getArgument(0, String.class), inv.getArgument(1, String.class)) == null);
            when(template.hasKey(anyString())).thenAnswer(inv -> store.containsKey(inv.getArgument(0, String.class)));
            when(template.execute(ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any())).thenAnswer(inv -> {
                List<String> keys = inv.getArgument(1);
                String token = String.valueOf(inv.getArguments()[2]);
                return store.remove(keys.get(0), token) ? 1L : 0L;
            });
        }
    }

    @Test
    void catalogCountCacheUsesShortTtlForZeroAndNormalTtlForPositive() {
        RedisStub stub = new RedisStub();
        CatalogCountCache cache = new CatalogCountCache(stub.template);

        assertEquals(0, cache.getOrLoad("不存在的词", null, () -> 0));
        assertEquals(Duration.ofMinutes(2), stub.ttls.get("anime:catalog:count:-:不存在的词"));

        assertEquals(50, cache.getOrLoad("进击", null, () -> 50));
        assertEquals(Duration.ofMinutes(15), stub.ttls.get("anime:catalog:count:-:进击"));
    }

    @Test
    void sourcePlayCacheCachesEmptyMarkerAndBlocksRepeatedFailuresUntilRefresh() {
        RedisStub stub = new RedisStub();
        SourcePlayCache playCache = new SourcePlayCache(stub.template);
        SourceRuleMapper ruleMapper = mock(SourceRuleMapper.class);
        SourceEngine engine = mock(SourceEngine.class);
        SourceSigner signer = new SourceSigner("test-secret");
        SourceProxy proxy = mock(SourceProxy.class);
        SourceDownloader downloader = mock(SourceDownloader.class);

        SourceRule rule = new SourceRule();
        rule.setId(7L);
        rule.setName("TestRule");
        rule.setSuccessRate(1.0);
        when(ruleMapper.getById(7L)).thenReturn(rule);

        AtomicInteger engineCalls = new AtomicInteger();
        when(engine.resolveDirect(eq(rule), eq("https://bad.example.com/ep/1"))).thenAnswer(inv -> {
            if (engineCalls.incrementAndGet() == 1) {
                throw new IllegalStateException("未解析到直链");
            }
            return "https://cdn.example.com/recovered.m3u8";
        });

        SourceService service = new SourceService(ruleMapper, engine, signer, proxy, downloader, playCache);
        try {
            // 1. 首次失败：回源一次并写入 45 秒空占位
            assertThrows(IllegalStateException.class, () ->
                    service.play(7L, "https://bad.example.com/ep/1", false));
            assertEquals(1, engineCalls.get());

            // 2. 短期内再次请求（refresh=false）：命中空占位，直接拦截不打上游
            assertThrows(IllegalStateException.class, () ->
                    service.play(7L, "https://bad.example.com/ep/1", false));
            assertEquals(1, engineCalls.get());

            // 3. 显式 refresh=true：绕过空占位重新解析并覆盖缓存
            SourcePlayInfo info = service.play(7L, "https://bad.example.com/ep/1", true);
            assertEquals("https://cdn.example.com/recovered.m3u8", info.getUrl());
            assertEquals(2, engineCalls.get());

            // 4. 非法参数直接拦截，不查规则库也不走引擎
            assertThrows(IllegalArgumentException.class, () -> service.play(0L, "https://a.com/1", false));
            assertThrows(IllegalArgumentException.class, () -> service.play(7L, "https://a.com/1\n2", false));
            assertThrows(IllegalArgumentException.class, () -> service.play(7L, "x".repeat(2049), false));
            verify(ruleMapper, never()).getById(0L);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void animeServiceRejectsInvalidDetailIdOverlongKeywordAndUnknownTag() {
        BgmSubjectMapper subjectMapper = mock(BgmSubjectMapper.class);
        BgmAnimeMapper animeMapper = mock(BgmAnimeMapper.class);
        BgmAnimeTagMapper tagMapper = mock(BgmAnimeTagMapper.class);
        BgmTagStatMapper tagStatMapper = mock(BgmTagStatMapper.class);
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);
        CatalogCountCache catalogCountCache = mock(CatalogCountCache.class);
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);

        when(tagStatMapper.selectAllTags()).thenReturn(List.of("科幻", "日常"));

        AnimeService animeService = new AnimeService(
                subjectMapper, animeMapper, tagMapper, tagStatMapper,
                txTemplate, catalogCountCache, executor, "", 0);
        animeService.reloadValidTags();

        // 1. 非法 detail id 直接返回 null，不碰 DB
        assertNull(animeService.getDetail(0));
        assertNull(animeService.getDetail(-10));
        verifyNoInteractions(subjectMapper);

        // 2. 超长关键词直接返回空分页，不碰缓存和 DB
        BgmPage overlong = animeService.getCatalogPage(1, 25, "a".repeat(51), null);
        assertEquals(0, overlong.total());
        verifyNoInteractions(catalogCountCache);

        // 3. 不在白名单内的 tag 直接返回空分页，不碰缓存和 DB
        BgmPage invalidTag = animeService.getCatalogPage(1, 25, null, "恶意随机标签_xyz");
        assertEquals(0, invalidTag.total());
        verifyNoInteractions(catalogCountCache);
        verifyNoInteractions(animeMapper);

        // 4. 白名单内的合法 tag 正常进入缓存查询
        when(catalogCountCache.getOrLoad(eq(null), eq("科幻"), any())).thenReturn(0);
        BgmPage validTag = animeService.getCatalogPage(1, 25, null, "科幻");
        assertEquals(0, validTag.total());
        verify(catalogCountCache, times(1)).getOrLoad(eq(null), eq("科幻"), any());
    }
}
