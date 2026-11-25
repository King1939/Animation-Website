package com.animation.aaa.model;

/**
 * 统一返回结果封装：所有 Controller 接口的响应体。
 * code：业务状态码（0 表示成功，非 0 表示失败）；
 * msg：提示信息；
 * data：实际返回的数据。
 * 方法：
 *   success()：成功（无数据）
 *   success(data)：成功（带数据）
 *   success(msg, data)：成功（自定义提示 + 数据）
 *   error(msg)：失败（默认状态码 1）
 *   error(code, msg)：失败（自定义状态码）
 *
 * @param <T> 数据类型
 */
public class Result<T> {

    private Integer code;
    private String msg;
    private T data;

    public Result() {
    }

    public Result(Integer code, String msg, T data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
    }

    /** 成功（无数据） */
    public static <T> Result<T> success() {
        return new Result<>(0, "操作成功", null);
    }

    /** 成功（带数据） */
    public static <T> Result<T> success(T data) {
        return new Result<>(0, "操作成功", data);
    }

    /** 成功（自定义提示 + 数据） */
    public static <T> Result<T> success(String msg, T data) {
        return new Result<>(0, msg, data);
    }

    /** 失败（默认状态码 1） */
    public static <T> Result<T> error(String msg) {
        return new Result<>(1, msg, null);
    }

    /** 失败（自定义状态码） */
    public static <T> Result<T> error(Integer code, String msg) {
        return new Result<>(code, msg, null);
    }

    public Integer getCode() {
        return code;
    }

    public void setCode(Integer code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }
}
