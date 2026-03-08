package com.mycloud.storage.election;

public interface LeaderChangeObserver {
    void onLeaderChanged(LeaderChangeEvent event);
}
