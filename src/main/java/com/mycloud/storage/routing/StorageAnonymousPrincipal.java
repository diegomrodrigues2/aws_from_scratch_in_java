package com.mycloud.storage.routing;

import com.mycloud.core.identity.ServicePrincipal;

import java.util.Set;

final class StorageAnonymousPrincipal {

    static final ServicePrincipal INSTANCE = new ServicePrincipal(
            "storage-anonymous",
            "anonymous-account",
            "anonymous-org",
            "storage-anonymous",
            "n/a",
            Set.of("storage:anonymous")
    );

    private StorageAnonymousPrincipal() {}
}
