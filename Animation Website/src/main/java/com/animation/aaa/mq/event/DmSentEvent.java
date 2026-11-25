package com.animation.aaa.mq.event;

import java.time.LocalDateTime;

/**
 * 私信副作用事件，消息本体已同步落库，这里承担可以异步的部分
 * 消费端对同一会话合并摘要更新、黑接收者累加未读、并准时推送消息体
 * @param eventId 幂等标识（UUID）
 *                 * @param conversationId 会话 id
 *  * @param sender         发送人用户名
 *  * @param receiver       接收人用户名
 *  * @param summary        会话列表用的最新消息摘要（已截断 60 字）
 *  * @param messageId      消息 id（INSERT 回填的自增值）
 *  * @param content        完整消息内容（用于实时推送）
 *  * @param createTime     发送时间（应用侧时间，与 DB 的 CURRENT_TIMESTAMP 同源同机）
 */
public record DmSentEvent(
        String eventId,
        long conversationId,
        String sender,
        String receiver,
        String summary,
        long messageId,
        String content,
        LocalDateTime createTime
){

}
