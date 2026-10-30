package com.majiang.app.majiang.room;

/**
 * 业务异常，直接返回给前端提示。
 * @author PC
 */
public class ApiException extends RuntimeException {

    public ApiException(String message) {
        super(message);
    }
}
