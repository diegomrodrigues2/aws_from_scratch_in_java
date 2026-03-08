package com.mycloud.web;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Envelope de erro no estilo AWS.
 *
 * <p>Formato JSON produzido por {@link #toMap()}:
 * <pre>
 * {
 *   "Error": { "Code": "ResourceNotFoundException", "Message": "..." },
 *   "RequestId": "uuid"
 * }
 * </pre>
 */
public final class ApiError {

    private final String errorCode;
    private final String errorMessage;
    private final String requestId;

    public ApiError(String errorCode, String errorMessage, String requestId) {
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.requestId = requestId;
    }

    public String getErrorCode() { return errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public String getRequestId() { return requestId; }

    /**
     * Returns the AWS-style error structure as a {@link Map}.
     */
    public Map<String, Object> toMap() {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("Code", errorCode);
        error.put("Message", errorMessage);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Error", error);
        result.put("RequestId", requestId);

        return result;
    }
}
