package com.mycloud.compute.instance;

import com.mycloud.compute.network.ENI;

import java.util.List;

/**
 * Encapsulates the network configuration of an instance: the list of ENIs.
 * Security group associations are managed by the VPC module via the ENI's securityGroupIds.
 */
public final class NetworkComponent {

    private final List<ENI> enis;

    public NetworkComponent(List<ENI> enis) {
        if (enis == null || enis.isEmpty())
            throw new IllegalArgumentException("enis must not be null or empty");
        this.enis = List.copyOf(enis);
    }

    public List<ENI> getEnis() { return enis; }

    /** Returns the primary ENI, or throws if none is marked primary. */
    public ENI getPrimaryEni() {
        return enis.stream()
                .filter(ENI::isPrimary)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No primary ENI found"));
    }

    @Override
    public String toString() {
        return "NetworkComponent{enis=" + enis.size() + "}";
    }
}
