package com.mycloud.compute.agent;

import com.mycloud.vpc.data.VirtualPacket;

public interface VxlanTransport {
    void send(String destinationHostId, int vni, VirtualPacket packet);
}
