package com.mycloud.web;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Envelope de resposta de sucesso no estilo AWS.
 *
 * <p>Formato JSON produzido por {@link #toMap()}:
 * <pre>
 * {
 *   "RequestId": "uuid",
 *   "ResponseMetadata": { "RequestId": "uuid", "HTTPStatusCode": 200 },
 *   // payload entries merged at top level (AWS-style)
 * }
 * </pre>
 */
public final class ApiResponse {

    private final String requestId;
    private final int httpStatusCode;
    private final Object payload;

    public ApiResponse(String requestId, int httpStatusCode, Object payload) {
        this.requestId = requestId;
        this.httpStatusCode = httpStatusCode;
        this.payload = payload;
    }

    public String getRequestId() { return requestId; }
    public int getHttpStatusCode() { return httpStatusCode; }
    public Object getPayload() { return payload; }

    /**
     * Returns the AWS-style response structure as a {@link Map}.
     *
     * <p>If {@code payload} is a {@code Map<String, Object>}, its entries are merged
     * at the top level alongside {@code RequestId} and {@code ResponseMetadata},
     * matching the AWS SDK response envelope pattern.
     * Otherwise, the payload is placed under the key {@code "Payload"}.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toMap() {
        Map<String, Object> responseMetadata = new LinkedHashMap<>();
        responseMetadata.put("RequestId", requestId);
        responseMetadata.put("HTTPStatusCode", httpStatusCode);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("RequestId", requestId);
        result.put("ResponseMetadata", responseMetadata);

        if (payload instanceof Map<?, ?> payloadMap) {
            ((Map<String, Object>) payloadMap).forEach(result::put);
        } else if (payload != null) {
            result.put("Payload", payload);
        }

        return result;
    }
}
