package com.animation.aaa.utils;

import tools.jackson.databind.json.JsonMapper;

/**
 * JSON工具：RabbitMQ消息体和WebSocket payload的统一序列化入口
 * 方法：
 *  toJson：对象转JSON字符串
 *  fromJson：JSON字符串转对象
 */
public final class JsonUtil {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private JsonUtil(){
    }

    public static String toJson(Object value){
        return MAPPER.writeValueAsString(value);
    }

    public static <T> T fromJson(String json, Class<T> type){
        return MAPPER.readValue(json, type);
    }
}
