package com.mycloud.dynamodb.routing;

import com.mycloud.dynamodb.admission.CapacityUnit;
import com.mycloud.dynamodb.admission.GlobalAdmissionControl;
import com.mycloud.dynamodb.exception.ProvisionedThroughputExceededException;
import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;

import java.util.Objects;

/**
 * Gateway filter that enforces provisioned throughput limits before routing
 * (Requisitos 2.8, 2.9, 2.10).
 *
 * <p>Runs at order 35 — after RateLimit (30) and before Routing (40).
 * Consults the {@link GlobalAdmissionControl} to verify token availability.
 * Rejects with {@link ProvisionedThroughputExceededException} when tokens are
 * exhausted.
 *
 * <p>The {@code tableId} is resolved from the request attribute {@code "tableId"}
 * (set by an upstream filter) or, as a fallback, from the {@code X-Table-Id} header.
 * The capacity unit type is inferred from the HTTP method: GET/HEAD consume RCU;
 * all other methods consume WCU.
 */
public class DynamoDBAdmissionFilter implements GatewayFilter {

    /** Attribute key set by upstream filters carrying the resolved table identifier. */
    static final String TABLE_ID_ATTRIBUTE = "tableId";

    /** Fallback header name when the attribute is absent. */
    static final String TABLE_ID_HEADER = "X-Table-Id";

    private final GlobalAdmissionControl globalAdmissionControl;

    public DynamoDBAdmissionFilter(GlobalAdmissionControl globalAdmissionControl) {
        this.globalAdmissionControl = Objects.requireNonNull(
                globalAdmissionControl, "globalAdmissionControl must not be null");
    }

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        String tableId = resolveTableId(request);
        CapacityUnit unit = resolveCapacityUnit(request);

        boolean admitted = globalAdmissionControl.tryConsume(tableId, unit, 1.0);
        if (!admitted) {
            throw new ProvisionedThroughputExceededException(tableId);
        }

        chain.doFilter(request, response);
    }

    /** Returns 35 — between RateLimit (30) and Routing (40). */
    @Override
    public int getOrder() {
        return 35;
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private String resolveTableId(GatewayRequest request) {
        Object attribute = request.getAttribute(TABLE_ID_ATTRIBUTE);
        if (attribute instanceof String tableId && !tableId.isBlank()) {
            return tableId;
        }
        String header = request.getHeader(TABLE_ID_HEADER);
        if (header != null && !header.isBlank()) {
            return header;
        }
        throw new IllegalStateException("tableId not found in request attributes or headers");
    }

    private CapacityUnit resolveCapacityUnit(GatewayRequest request) {
        String method = request.getMethod();
        return ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method))
                ? CapacityUnit.READ_CAPACITY_UNIT
                : CapacityUnit.WRITE_CAPACITY_UNIT;
    }
}
