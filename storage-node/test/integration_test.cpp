/**
 * @file integration_test.cpp
 * @brief Property-based and integration tests for the gRPC layer.
 *
 * Tests cover:
 *   - Property 13: GetStatus retorna todos os campos obrigatórios  [Req 6.3]
 *   - Integration: Ciclo completo via gRPC local                   [Req 10.2]
 */

#include <gtest/gtest.h>
#include <rapidcheck.h>
#include <rapidcheck/gtest.h>

#include "grpc/StorageNodeServiceImpl.h"
#include "grpc/StatusReporter.h"
#include "recovery/CrashRecoveryManager.h"
#include "wal/WriteAheadLog.h"
#include "btree/BTreeStore.h"
#include "pagefile/PageManager.h"
#include "pagefile/BufferPool.h"
#include "crypto/EncryptionManager.h"
#include "model/Types.h"
#include "model/StorageNodeStatus.h"
#include "storage_node.grpc.pb.h"

#include <grpcpp/grpcpp.h>
#include <grpcpp/server_builder.h>

#include <cstdlib>
#include <cstring>
#include <string>
#include <unistd.h>

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

namespace {

/// Creates a temp directory and returns its path. Caller must clean up.
std::string makeTempDir() {
    char tmpl[] = "/tmp/integration_test_XXXXXX";
    const char* created = mkdtemp(tmpl);
    if (!created) {
        throw std::runtime_error("mkdtemp failed");
    }
    return created;
}

/// Removes all known storage files from a temp directory and the directory itself.
void cleanupTempDir(const std::string& dir) {
    for (const auto* f : {"wal.log", "checkpoint.meta", "checkpoint.snapshot", "btree.db"}) {
        ::unlink((dir + "/" + f).c_str());
    }
    ::rmdir(dir.c_str());
}

/// Bundle of all components sharing the same dataDir.
struct Components {
    std::shared_ptr<EncryptionManager>    crypto;
    std::shared_ptr<WriteAheadLog>        wal;
    std::shared_ptr<BTreeStore>           btree;
    std::shared_ptr<CrashRecoveryManager> recovery;
    std::shared_ptr<StatusReporter>       statusReporter;
};

/// Instantiates all components pointing to the given dataDir.
Components makeComponents(const std::string& dataDir,
                          const std::string& nodeId,
                          const std::string& availabilityZone) {
    auto crypto        = std::make_shared<EncryptionManager>("");
    auto wal           = std::make_shared<WriteAheadLog>(dataDir, crypto);
    auto pm            = std::make_shared<PageManager>(dataDir);
    auto bp            = std::make_shared<BufferPool>(pm);
    auto btree         = std::make_shared<BTreeStore>(pm, bp);
    auto recovery      = std::make_shared<CrashRecoveryManager>(dataDir, wal, btree, crypto, pm, bp);
    auto statusReporter = std::make_shared<StatusReporter>(nodeId, availabilityZone, wal, recovery);
    return {crypto, wal, btree, recovery, statusReporter};
}

/// RapidCheck generator for non-empty printable ASCII strings.
rc::Gen<std::string> genPrintableString() {
    return rc::gen::nonEmpty(
        rc::gen::container<std::string>(
            rc::gen::map(
                rc::gen::inRange<uint8_t>(0x21, 0x7F),
                [](uint8_t c) { return static_cast<char>(c); }
            )
        )
    );
}

} // anonymous namespace

// ===========================================================================
// Property 13: GetStatus retorna todos os campos obrigatórios
// ===========================================================================

/**
 * @brief For any nodeId and availabilityZone, getStatus() must return a
 *        StorageNodeStatus with all required fields populated correctly.
 *
 * Feature: cpp-storage-engine, Property 13: GetStatus retorna todos os campos obrigatórios
 * **Validates: Requirements 6.3**
 */
RC_GTEST_PROP(StatusPropertyTest, GetStatusReturnsAllRequiredFields, ()) {
    const std::string nodeId          = *genPrintableString();
    const std::string availabilityZone = *genPrintableString();

    const std::string tmpDir = makeTempDir();

    auto c = makeComponents(tmpDir, nodeId, availabilityZone);
    c.statusReporter->setHealth(NodeHealth::HEALTHY);

    const StorageNodeStatus status = c.statusReporter->getStatus();

    cleanupTempDir(tmpDir);

    // nodeId and availabilityZone must match configured values
    RC_ASSERT(status.nodeId == nodeId);
    RC_ASSERT(status.availabilityZone == availabilityZone);

    // health must be a valid NodeHealth value
    const bool validHealth = (status.health == NodeHealth::HEALTHY   ||
                               status.health == NodeHealth::UNHEALTHY ||
                               status.health == NodeHealth::STARTING  ||
                               status.health == NodeHealth::STOPPING);
    RC_ASSERT(validHealth);

    // numeric fields must be non-negative
    RC_ASSERT(status.diskUsageBytes    >= 0);
    RC_ASSERT(status.walSizeBytes      >= 0);
    RC_ASSERT(status.lastCheckpointLsn >= 0);
    RC_ASSERT(status.uptimeMs          >= 0);
}

// ===========================================================================
// Integration test: full gRPC local cycle
// ===========================================================================

/**
 * @brief Exercises the complete gRPC cycle against a real in-process server.
 *
 * Steps:
 *   AppendWAL → ReadWAL → PutItem → GetItem → DeleteItem → GetItem (not found)
 *   → RangeScan → GetStatus → Checkpoint
 *
 * Validates: Requirements 10.2
 */
TEST(IntegrationTest, FullGrpcLocalCycle) {
    // 1. Create temp dir
    const std::string tmpDir = makeTempDir();
    const std::string nodeId = "integration-test-node";

    // 2. Instantiate all components
    auto c = makeComponents(tmpDir, nodeId, "us-east-1a");

    // 3. Run recovery (empty WAL — no-op)
    c.recovery->recover();

    // 4. Create service and mark ready
    auto service = std::make_shared<StorageNodeServiceImpl>(
        c.wal, c.btree, c.recovery, c.statusReporter);
    c.statusReporter->setHealth(NodeHealth::HEALTHY);
    service->setReady(true);

    // 5. Start gRPC server on a random port
    grpc::ServerBuilder builder;
    int selectedPort = 0;
    builder.AddListeningPort("localhost:0",
                             grpc::InsecureServerCredentials(),
                             &selectedPort);
    builder.RegisterService(service.get());
    auto server = builder.BuildAndStart();
    ASSERT_NE(server, nullptr);
    ASSERT_GT(selectedPort, 0);

    // 6. Create channel and stub
    const std::string address = "localhost:" + std::to_string(selectedPort);
    auto channel = grpc::CreateChannel(address, grpc::InsecureChannelCredentials());
    auto stub    = storagenode::StorageNodeService::NewStub(channel);

    // -----------------------------------------------------------------------
    // a. AppendWAL
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        storagenode::AppendWalRequest req;
        auto* entry = req.mutable_entry();
        entry->set_partition_key("pk-wal");
        entry->set_sort_key("sk-wal");
        entry->set_partition_id("part-1");
        entry->set_operation_type(storagenode::PUT_ITEM);
        entry->set_timestamp(1000);
        (*entry->mutable_item())["attr"].set_type(storagenode::STRING);
        (*entry->mutable_item())["attr"].set_value("hello");

        google::protobuf::Empty resp;
        const grpc::Status status = stub->AppendWAL(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "AppendWAL failed: " << status.error_message();
    }

    // -----------------------------------------------------------------------
    // b. ReadWAL — read back by LSN=1
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        storagenode::ReadWalRequest req;
        req.set_lsn(1);

        storagenode::ReadWalResponse resp;
        const grpc::Status status = stub->ReadWAL(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "ReadWAL failed: " << status.error_message();
        EXPECT_EQ(resp.entry().partition_key(), "pk-wal");
        EXPECT_EQ(resp.entry().sort_key(), "sk-wal");
        EXPECT_EQ(resp.entry().item().at("attr").value(), "hello");
    }

    // -----------------------------------------------------------------------
    // c. PutItem
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        storagenode::PutItemRequest req;
        req.set_partition_key("pk-1");
        req.set_sort_key("sk-1");
        (*req.mutable_item())["name"].set_type(storagenode::STRING);
        (*req.mutable_item())["name"].set_value("Alice");

        google::protobuf::Empty resp;
        const grpc::Status status = stub->PutItem(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "PutItem failed: " << status.error_message();
    }

    // -----------------------------------------------------------------------
    // d. GetItem — assert found=true and attributes match
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        storagenode::GetItemRequest req;
        req.set_partition_key("pk-1");
        req.set_sort_key("sk-1");

        storagenode::GetItemResponse resp;
        const grpc::Status status = stub->GetItem(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "GetItem failed: " << status.error_message();
        EXPECT_TRUE(resp.result().found());
        EXPECT_EQ(resp.result().attributes().at("name").value(), "Alice");
    }

    // -----------------------------------------------------------------------
    // e. DeleteItem
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        storagenode::DeleteItemRequest req;
        req.set_partition_key("pk-1");
        req.set_sort_key("sk-1");

        google::protobuf::Empty resp;
        const grpc::Status status = stub->DeleteItem(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "DeleteItem failed: " << status.error_message();
    }

    // -----------------------------------------------------------------------
    // f. GetItem again — assert found=false
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        storagenode::GetItemRequest req;
        req.set_partition_key("pk-1");
        req.set_sort_key("sk-1");

        storagenode::GetItemResponse resp;
        const grpc::Status status = stub->GetItem(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "GetItem (after delete) failed: " << status.error_message();
        EXPECT_FALSE(resp.result().found());
    }

    // -----------------------------------------------------------------------
    // g. RangeScan — put 3 items with sortKeys "a","b","c", scan ["a","b"]
    // -----------------------------------------------------------------------
    {
        for (const auto& sk : {"a", "b", "c"}) {
            grpc::ClientContext ctx;
            storagenode::PutItemRequest req;
            req.set_partition_key("pk-range");
            req.set_sort_key(sk);
            (*req.mutable_item())["val"].set_type(storagenode::STRING);
            (*req.mutable_item())["val"].set_value(sk);
            google::protobuf::Empty resp;
            ASSERT_TRUE(stub->PutItem(&ctx, req, &resp).ok());
        }

        grpc::ClientContext ctx;
        storagenode::RangeScanRequest req;
        req.set_partition_key("pk-range");
        req.mutable_range()->set_start_key("a");
        req.mutable_range()->set_end_key("b");

        storagenode::RangeScanResponse resp;
        const grpc::Status status = stub->RangeScan(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "RangeScan failed: " << status.error_message();
        ASSERT_EQ(resp.results_size(), 2) << "Expected 2 results for range [a,b]";
        EXPECT_EQ(resp.results(0).sort_key(), "a");
        EXPECT_EQ(resp.results(1).sort_key(), "b");
    }

    // -----------------------------------------------------------------------
    // h. GetStatus — assert health=HEALTHY, nodeId matches
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        google::protobuf::Empty req;
        storagenode::GetStatusResponse resp;
        const grpc::Status status = stub->GetStatus(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "GetStatus failed: " << status.error_message();
        EXPECT_EQ(resp.status().node_id(), nodeId);
        EXPECT_EQ(resp.status().health(), storagenode::HEALTHY);
    }

    // -----------------------------------------------------------------------
    // i. Checkpoint
    // -----------------------------------------------------------------------
    {
        grpc::ClientContext ctx;
        google::protobuf::Empty req;
        google::protobuf::Empty resp;
        const grpc::Status status = stub->Checkpoint(&ctx, req, &resp);
        ASSERT_TRUE(status.ok()) << "Checkpoint failed: " << status.error_message();
    }

    // 10. Shutdown server and channel
    server->Shutdown();
    channel.reset();

    // 11. Cleanup temp dir
    cleanupTempDir(tmpDir);
}
