#include "crypto/EncryptionManager.h"
#include "wal/WriteAheadLog.h"
#include "btree/BTreeStore.h"
#include "pagefile/PageManager.h"
#include "pagefile/BufferPool.h"
#include "recovery/CrashRecoveryManager.h"
#include "grpc/StatusReporter.h"
#include "grpc/StorageNodeServiceImpl.h"

#include <grpcpp/grpcpp.h>
#include <cstdlib>
#include <iostream>
#include <memory>
#include <string>

int main() {
    // 1. Read environment variables
    const char* nodeIdEnv  = std::getenv("NODE_ID");
    const char* portEnv    = std::getenv("PORT");
    const char* encKeyEnv  = std::getenv("ENCRYPTION_KEY");
    const char* dataDirEnv = std::getenv("DATA_DIR");
    const char* bufPoolEnv = std::getenv("BUFFER_POOL_SIZE");

    const std::string nodeId        = nodeIdEnv  ? nodeIdEnv  : "storage-node-default";
    const std::string port          = portEnv    ? portEnv    : "9090";
    const std::string encryptionKey = encKeyEnv  ? encKeyEnv  : "";
    const std::string dataDir       = dataDirEnv ? dataDirEnv : "/data";
    const std::string availZone     = "az-1";  // could be env var in future
    const std::size_t bufferPoolSize = bufPoolEnv ? static_cast<std::size_t>(std::stoul(bufPoolEnv)) : 256;

    std::cerr << "[main] Starting storage node: nodeId=" << nodeId
              << " port=" << port << " dataDir=" << dataDir << "\n";

    // 2. Instantiate components
    auto crypto   = std::make_shared<EncryptionManager>(encryptionKey);
    auto wal      = std::make_shared<WriteAheadLog>(dataDir, crypto);
    auto pm       = std::make_shared<PageManager>(dataDir);
    auto bp       = std::make_shared<BufferPool>(pm, bufferPoolSize);
    auto btree    = std::make_shared<BTreeStore>(pm, bp);
    auto recovery = std::make_shared<CrashRecoveryManager>(dataDir, wal, btree, crypto, pm, bp);
    auto reporter = std::make_shared<StatusReporter>(nodeId, availZone, wal, recovery);

    // 3. Set health = STARTING, execute crash recovery
    reporter->setHealth(NodeHealth::STARTING);
    std::cerr << "[main] Starting crash recovery...\n";
    const int64_t replayed = recovery->recover();
    std::cerr << "[main] Crash recovery complete. Replayed " << replayed << " WAL entries.\n";

    // 4. Set health = HEALTHY
    reporter->setHealth(NodeHealth::HEALTHY);

    // 5. Create gRPC service and mark ready
    auto service = std::make_shared<StorageNodeServiceImpl>(wal, btree, recovery, reporter);
    service->setReady(true);

    // 6. Start gRPC server
    const std::string serverAddress = "0.0.0.0:" + port;
    grpc::ServerBuilder builder;
    builder.AddListeningPort(serverAddress, grpc::InsecureServerCredentials());
    builder.RegisterService(service.get());

    std::unique_ptr<grpc::Server> server = builder.BuildAndStart();
    if (!server) {
        std::cerr << "[main] ERROR: Failed to start gRPC server on " << serverAddress << "\n";
        return 1;
    }

    std::cerr << "[main] gRPC server listening on " << serverAddress << "\n";
    server->Wait();

    return 0;
}
