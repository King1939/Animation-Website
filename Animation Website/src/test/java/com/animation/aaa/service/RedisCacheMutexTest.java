package com.animation.aaa.service;

import com.animation.aaa.mapper.UserMessageMapper;
import com.animation.aaa.mapper.UserNotificationMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证互斥锁从 UnreadCounter 迁移到 CatalogCountCache / SourcePlayCache 后的并发防击穿与降级行为。
 */
class RedisCacheMutexTest {

    private static final class InMemoryRedisStub {
        final StringRedisTemplate template = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        final Map<String, String> store = new ConcurrentHashMap<>();

        InMemoryRedisStub() {
            when(template.opsForValue()).thenReturn(valueOps);
            when(valueOps.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0, String.class)));
            doAnswer(inv -> {
                store.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
                return null;
            }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
            when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
                String k = inv.getArgument(0, String.class);
                String v = inv.getArgument(1, String.class);
                return store.putIfAbsent(k, v) == null;
            });
            when(template.hasKey(anyString())).thenAnswer(inv -> store.containsKey(inv.getArgument(0, String.class)));
            when(template.execute(ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any())).thenAnswer(inv -> {
                List<String> keys = inv.getArgument(1);
                Object[] args = inv.getArguments();
                String token = args.length >= 3 ? String.valueOf(args[2]) : null;
                String key = keys.get(0);
                return token != null && store.remove(key, token) ? 1L : 0L;
            });
        }
    }

    @Test
    void catalogCountCacheSerializesConcurrentMissesWithMutex() throws Exception {
        InMemoryRedisStub stub = new InMemoryRedisStub();
        CatalogCountCache cache = new CatalogCountCache(stub.template);
        AtomicInteger dbCalls = new AtomicInteger();

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return cache.getOrLoad(null, null, () -> {
                        dbCalls.incrementAndGet();
                        try {
                            Thread.sleep(40);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        return 12345;
                    });
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            for (Future<Integer> f : futures) {
                assertEquals(12345, f.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, dbCalls.get(), "并发未命中时应仅放行 1 个请求回源 MySQL");
            assertEquals("12345", stub.store.get("anime:catalog:count:-:-"));
            assertEquals(1, stub.store.size(), "回源完成后锁 key 应已释放");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void sourcePlayCacheSerializesConcurrentMissesAndReleasesLockOnFailure() throws Exception {
        InMemoryRedisStub stub = new InMemoryRedisStub();
        SourcePlayCache cache = new SourcePlayCache(stub.template);
        AtomicInteger resolveCalls = new AtomicInteger();

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return cache.getOrLoad(1L, "https://example.com/ep/1", () -> {
                        resolveCalls.incrementAndGet();
                        try {
                            Thread.sleep(60);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        return "https://cdn.example.com/ep1.m3u8";
                    });
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            for (Future<String> f : futures) {
                assertEquals("https://cdn.example.com/ep1.m3u8", f.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, resolveCalls.get(), "并发点播未命中时应仅解析一次上游直链");
        } finally {
            pool.shutdownNow();
        }

        // 解析抛异常时，锁必须被释放，下一次请求可以重新尝试
        assertThrows(IllegalStateException.class, () ->
                cache.getOrLoad(2L, "https://example.com/ep/bad", () -> {
                    throw new IllegalStateException("upstream error");
                }));
        String recovered = cache.getOrLoad(2L, "https://example.com/ep/bad", () -> "https://cdn.example.com/ok.m3u8");
        assertEquals("https://cdn.example.com/ok.m3u8", recovered);
    }

    @Test
    void catalogCountCacheFallsBackWhenRedisUnavailable() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(broken.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("redis down"));

        CatalogCountCache cache = new CatalogCountCache(broken);
        int total = cache.getOrLoad("进击", null, () -> 42);
        assertEquals(42, total);
    }

    @Test
    void unreadCounterReadsDbDirectlyWithoutLockOnCacheMiss() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        @SuppressWarnings("unchecked")
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.opsForHash()).thenReturn(hashOps);
        when(hashOps.multiGet(anyString(), anyCollection())).thenReturn(Arrays.asList(null, null));

        UserNotificationMapper notifyMapper = mock(UserNotificationMapper.class);
        UserMessageMapper messageMapper = mock(UserMessageMapper.class);
        when(notifyMapper.countUnread("alice")).thenReturn(2);
        when(messageMapper.countUnread("alice")).thenReturn(3);

        UnreadCounter counter = new UnreadCounter(redis, notifyMapper, messageMapper);
        assertEquals(5, counter.total("alice"));

        verify(valueOps, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(hashOps).putAll(anyString(), any());
    }
}
