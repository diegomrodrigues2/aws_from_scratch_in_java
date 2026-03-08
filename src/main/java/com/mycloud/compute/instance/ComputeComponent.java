package com.mycloud.compute.instance;

/**
 * Encapsulates the compute shape of an instance: InstanceType, vCPU count,
 * memory allocation and the VMM provider reference.
 * The vmmProviderRef is a logical identifier (e.g. "mock", "kvm") resolved
 * at runtime by the VMMProviderFactory — kept as a String to avoid coupling
 * this domain model to the vmm package before it exists.
 */
public final class ComputeComponent {

    private final InstanceType instanceType;
    private final int vCPUs;
    private final long memoryMB;
    private final String vmmProviderRef;

    public ComputeComponent(InstanceType instanceType, int vCPUs, long memoryMB, String vmmProviderRef) {
        if (instanceType == null) throw new IllegalArgumentException("instanceType must not be null");
        if (vCPUs <= 0) throw new IllegalArgumentException("vCPUs must be positive");
        if (memoryMB <= 0) throw new IllegalArgumentException("memoryMB must be positive");
        if (vmmProviderRef == null || vmmProviderRef.isBlank())
            throw new IllegalArgumentException("vmmProviderRef must not be blank");
        this.instanceType = instanceType;
        this.vCPUs = vCPUs;
        this.memoryMB = memoryMB;
        this.vmmProviderRef = vmmProviderRef;
    }

    public InstanceType getInstanceType() { return instanceType; }
    public int getVCPUs() { return vCPUs; }
    public long getMemoryMB() { return memoryMB; }
    public String getVmmProviderRef() { return vmmProviderRef; }

    @Override
    public String toString() {
        return "ComputeComponent{type=" + instanceType.typeId() + ", vCPUs=" + vCPUs
                + ", memoryMB=" + memoryMB + ", provider=" + vmmProviderRef + "}";
    }
}
