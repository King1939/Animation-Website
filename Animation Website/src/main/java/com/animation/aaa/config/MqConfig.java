package com.animation.aaa.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 三个队列配置以及死信交换机
 * 方法：
 *     bizExchange / dlxExchange：业务与死信交换机
 *     notifyQueue / dmQueue / historyQueue 以及对应的DLQ
 *     binding：队列与路由键的绑定
 */
@Configuration
public class MqConfig {
    //业务直连交换机
    public static final String EXCHANGE_BIZ = "biz.direct";
    //死信交换机
    public static final String EXCHANGE_DLX = "blz.dlx";
    //通知落库路由键
    public static final String RK_NOTIFY = "notify.persist";
    //私信副作用路由键
    public static final String RK_DM = "dm.side";
    //播放进度路由键
    public static final String RK_HISTORY = "history.persist";
    //通知落库队列
    public static final String Q_NOTIFY = "q.notify.persist";
    //私信副作用队列
    public static final String Q_DM = "q.dm.side-effect";
    //播放进度队列
    public static final String Q_HISTORY = "q.history.persist";
    //单队列最大堆积条数，超过后拒绝新消息
    private static final int MAX_LENGTH = 200_000;
    /* ================== 交换机 ================*/
    @Bean
    public DirectExchange bizExchange(){
        return new DirectExchange(EXCHANGE_BIZ, true, false);
    }

    @Bean
    public DirectExchange dlxExchange(){
        return new DirectExchange(EXCHANGE_DLX, true, false);
    }

    /* ==================== 通知队列 ==================== */

    @Bean
    public Queue notifyQueue() {
        return bizQueue(Q_NOTIFY);
    }

    @Bean
    public Queue notifyDlq() {
        return dlq(Q_NOTIFY);
    }

    @Bean
    public Binding notifyBinding(Queue notifyQueue, DirectExchange bizExchange) {
        return BindingBuilder.bind(notifyQueue).to(bizExchange).with(RK_NOTIFY);
    }

    @Bean
    public Binding notifyDlqBinding(Queue notifyDlq, DirectExchange dlxExchange) {
        return BindingBuilder.bind(notifyDlq).to(dlxExchange).with(Q_NOTIFY + ".dlq");
    }

    /* ==================== 私信副作用队列 ==================== */
    //推送消息、往数据库插入记录等即时任务之外的用途
    //譬如：更新会话时间，增加消息未读数，推送红
    @Bean
    public Queue dmQueue() {
        return bizQueue(Q_DM);
    }

    @Bean
    public Queue dmDlq() {
        return dlq(Q_DM);
    }

    @Bean
    public Binding dmBinding(Queue dmQueue, DirectExchange bizExchange) {
        return BindingBuilder.bind(dmQueue).to(bizExchange).with(RK_DM);
    }

    @Bean
    public Binding dmDlqBinding(Queue dmDlq, DirectExchange dlxExchange) {
        return BindingBuilder.bind(dmDlq).to(dlxExchange).with(Q_DM + ".dlq");
    }

    /* ==================== 播放进度队列（非持久化） ==================== */

    @Bean
    public Queue historyQueue() {
        // durable=false：进度丢几秒可以接受，换取更低的落盘开销
        return QueueBuilder.nonDurable(Q_HISTORY)
                .withArgument("x-dead-letter-exchange", EXCHANGE_DLX)
                .withArgument("x-dead-letter-routing-key", Q_HISTORY + ".dlq")
                .withArgument("x-max-length", MAX_LENGTH)
                .withArgument("x-overflow", "reject-publish")
                .build();
    }

    @Bean
    public Queue historyDlq() {
        return dlq(Q_HISTORY);
    }

    @Bean
    public Binding historyBinding(Queue historyQueue, DirectExchange bizExchange) {
        return BindingBuilder.bind(historyQueue).to(bizExchange).with(RK_HISTORY);
    }

    @Bean
    public Binding historyDlqBinding(Queue historyDlq, DirectExchange dlxExchange) {
        return BindingBuilder.bind(historyDlq).to(dlxExchange).with(Q_HISTORY + ".dlq");
    }

    /* ==================== 构造辅助 ==================== */

    private static Queue bizQueue(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", EXCHANGE_DLX)
                .withArgument("x-dead-letter-routing-key", name + ".dlq")
                .withArgument("x-max-length", MAX_LENGTH)
                .withArgument("x-overflow", "reject-publish")
                .build();
    }

    private static Queue dlq(String sourceName) {
        return QueueBuilder.durable(sourceName + ".dlq").build();
    }
}
