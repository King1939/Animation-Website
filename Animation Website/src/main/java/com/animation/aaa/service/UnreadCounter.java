package com.animation.aaa.service;

import com.animation.aaa.mapper.UserMessageMapper;
import com.animation.aaa.mapper.UserNotificationMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 *
 * 方法：
 * total：红点总数：（通知+私信）
 * refresh：回源DB重算回写，返回最新总数
 * incrNotify/incrDm：写入方落库后调整计数
 * setDm：私信已读后仅覆盖dm字段
 */
@Slf4j
@Component
public class UnreadCounter {
    private static final String KEY_PREFIX="unread:";
    private static final String LOCK_PREFIX="unread:lock";
    private static final String FIELD_NOTIFY="notify";
    private static final String FIELD_DM="dm";
    //计数器存活时间：到期后下次读会整组回源
    private static final Duration TTL=Duration.ofHours(6);
    //回源锁的存活时间，防止进程崩在回源途中锁死
    private static final Duration LOCK_TTL=Duration.ofSeconds(3);
    //Redis故障后的熔断时间
    private static final long UNAVAILABLE_COOLDOWN_MS=30000;
    //没抢到回源锁的等待时间
    private static final long LOCK_WAIT_MS=50;

    private final StringRedisTemplate redis;
    private final UserNotificationMapper notificationMapper;
    private final UserMessageMapper messageMapper;
    //Redis熔断截止时间戳
    private volatile long unavailableUntil=0L;
    public UnreadCounter(StringRedisTemplate redis,
                         UserNotificationMapper notificationMapper,
                         UserMessageMapper messageMapper){
        this.redis=redis;
        this.notificationMapper=notificationMapper;
        this.messageMapper=messageMapper;
    }
    /*=============  读 ======================*/
    //红点总数=未读通知+未读私信
    public int total(String username){
        int[] v=values(username);
        return Math.max(0,v[0])+Math.max(0,v[1]);
    }
    //回源DB重算并回写Redis
    public int refresh(String username){
        int[] v=countFromDb(username);
        write(username,v[0],v[1]);
        return v[0]+v[1];
    }
    //仅回源私信未读数
    public int refreshDm(String username){
        int dm=messageMapper.countUnread(username);
        setDm(username,dm);
        return dm;
    }
    //[notify，dm]：缓存命中直接用，未命中回源
    private int[] values(String username){
        int[] cached=cached(username);
        if(cached!=null){
            return cached;
        }
        return loadFromDb(username);
    }
    //两个字段都存在算作命中缓存
    private int[] cached(String username){
        if(!available()){
            return null;
        }
        try{
            List<Object> vals= redis.opsForHash().multiGet(key(username),
                    List.of(FIELD_NOTIFY,FIELD_DM));
            if(vals==null || vals.size()<2 || vals.get(0)==null || vals.get(1)==null){
                return null;
            }
            return new int[]{Integer.parseInt(vals.get(0).toString()),
                        Integer.parseInt(vals.get(1).toString())};
        }catch (Exception e){
            markUnavailable(e);
            return null;
        }
    }
    //回源DB，持锁者负责写缓存，没抢到锁的等待
    private int[] loadFromDb(String username){
        String lockKey=LOCK_PREFIX+username;
        if(available()&&tryLock(lockKey)){
            try{
                int[] again=cached(username);
                if(again!=null){
                    return again;
                }
                int[] v=countFromDb(username);
                write(username,v[0],v[1]);
                return v;
            }finally {
                unlock(lockKey);
            }
        }
        sleepQuietly(LOCK_WAIT_MS);
        int[] cached=cached(username);
        return cached != null ? cached : countFromDb(username);
    }
    private int[] countFromDb(String username){
        return new int[]{notificationMapper.countUnread(username),
                messageMapper.countUnread(username)};
    }
    /*============= 写 ====================*/
    //通知落库后调用
    public void incrNotify(String username,int delta){
        incr(username,FIELD_NOTIFY,delta);
    }
    //私信落库后调用
    public void incrDm(String username,int delta){
        incr(username,FIELD_DM,delta);
    }
    //私信已读后调用，将dm覆盖到DB里成为真实值
    public void setDm(String username,int dm){
        if(!available()){
            return;
        }
        try{
            redis.opsForHash().put(key(username), FIELD_DM, Integer.toString(Math.max(0, dm)));
            redis.expire(key(username), TTL);
        }catch (Exception e){
            markUnavailable(e);
        }
    }
    private void incr(String username, String field, int delta) {
        if (delta == 0) {
            return;
        }
        if (!available()) {
            return;
        }
        try {
            redis.opsForHash().increment(key(username), field, delta);
            redis.expire(key(username), TTL);  //增加key在Redis内的保质期
        } catch (Exception e) {
            markUnavailable(e);
        }
    }
    private void write(String username, int notify, int dm) {
        if (!available()) {
            return;
        }
        try {
            redis.opsForHash().putAll(key(username), Map.of(
                    FIELD_NOTIFY, Integer.toString(Math.max(0, notify)),
                    FIELD_DM, Integer.toString(Math.max(0, dm))));
            redis.expire(key(username), TTL);
        } catch (Exception e) {
            markUnavailable(e);
        }
    }
    /* =============== 基础设施 =================== */
    private static String key(String username) {
        return KEY_PREFIX + username;
    }
    private boolean tryLock(String lockKey) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lockKey, "1", LOCK_TTL));
        } catch (Exception e) {
            markUnavailable(e);
            return false;
        }
    }
    private void unlock(String lockKey) {
        try {
            redis.delete(lockKey);
        } catch (Exception ignored) {
            // 锁会随 TTL 自动释放，这里失败无需处理
        }
    }
    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    private boolean available() {
        return System.currentTimeMillis() >= unavailableUntil;
    }
    private void markUnavailable(Exception e) {
        unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_COOLDOWN_MS;
        log.warn("Redis 不可用，{} 秒内未读计数直接回源（详情：{}）",
                UNAVAILABLE_COOLDOWN_MS / 1000, e.getMessage());
    }
}
