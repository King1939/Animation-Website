package com.animation.aaa.mq;

import com.animation.aaa.config.MqConfig;
import com.animation.aaa.utils.JsonUtil;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * MQ统一发布器：序列化+发送+熔断降级+确认回调日志
 * 降级策略：发送抛异常熔断30秒，期间无法publish
 *          调用方走同步直写
 * 方法：
 *  publish：发送JSON信息，返回false标识未进入Broker
 */
@Slf4j
@Component
public class MqPublisher {
    //熔断时长
    private static final long UNAVAILABLE_COOLDOWN_MS = 30000;

    private final RabbitTemplate rabbitTemplate;
    private volatile long unavailableUntil = 0L;

    public MqPublisher(RabbitTemplate rabbitTemplate){
        this.rabbitTemplate = rabbitTemplate;
    }

    @PostConstruct
    public void init() {
        // 消息投递到 Broker 但路由不到任何队列时触发（配合 template.mandatory: true）
        rabbitTemplate.setReturnsCallback(returned -> log.error(
                "MQ 消息无法路由，已被退回：exchange={} routingKey={} replyText={}",
                returned.getExchange(), returned.getRoutingKey(), returned.getReplyText()));
        // Broker 确认回调：nack 只记日志（要严格回退需要 Outbox，见手册附录）
        rabbitTemplate.setConfirmCallback((correlation, ack, cause) -> {
            if (!ack) {
                log.error("MQ 未确认投递：correlation={} cause={}",
                        correlation == null ? "-" : correlation.getId(), cause);
            }
        });
    }

    /**
     * 发送到业务交换机。
     *
     * @return true 已交给 Broker；false 表示不可用，调用方必须执行同步兜底
     */
    public boolean publish(String routingKey, Object payload) {
        if (System.currentTimeMillis() < unavailableUntil) {
            return false;
        }
        try {
            String json = JsonUtil.toJson(payload);
            rabbitTemplate.convertAndSend(MqConfig.EXCHANGE_BIZ, routingKey, json, message -> {
                MessageProperties props = message.getMessageProperties();
                props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
                props.setContentEncoding("UTF-8");
                props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                return message;
            });
            return true;
        } catch (Exception e) {
            unavailableUntil = System.currentTimeMillis() + UNAVAILABLE_COOLDOWN_MS;
            log.warn("MQ 发布失败，{} 秒内改走同步直写（routingKey={} 详情：{}）",
                    UNAVAILABLE_COOLDOWN_MS / 1000, routingKey, e.getMessage());
            return false;
        }
    }
}
