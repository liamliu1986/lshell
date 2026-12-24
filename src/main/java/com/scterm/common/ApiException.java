package com.scterm.common;

/**
 * Domain error surfaced to the desktop UI. The numeric status mirrors HTTP
 * semantics for familiarity, but no HTTP layer exists in the desktop client.
 */
public class ApiException extends RuntimeException {

    public static final int BAD_REQUEST = 400;
    public static final int NOT_FOUND = 404;
    public static final int CONFLICT = 409;
    public static final int BAD_GATEWAY = 502;
    public static final int INTERNAL = 500;

    private final int status;
    private final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public ApiException(int status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(BAD_REQUEST, code, message);
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(NOT_FOUND, code, message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(CONFLICT, code, message);
    }

    public static ApiException conflict(String code, String message, Throwable cause) {
        return new ApiException(CONFLICT, code, message, cause);
    }

    public static ApiException badGateway(String code, String message) {
        return new ApiException(BAD_GATEWAY, code, message);
    }

    public static ApiException internal(String code, String message) {
        return new ApiException(INTERNAL, code, message);
    }

    public static ApiException internal(String code, String message, Throwable cause) {
        return new ApiException(INTERNAL, code, message, cause);
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
