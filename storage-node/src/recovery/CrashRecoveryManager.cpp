#include "recovery/CrashRecoveryManager.h"

#include <chrono>
#include <fcntl.h>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <unistd.h>
#include <vector>

// ---------------------------------------------------------------------------
// Constructor
// ---------------------------------------------------------------------------

CrashRecoveryManager::CrashRecoveryManager(const std::string& dataDir,
                                           std::shared_ptr<WriteAheadLog> wal,
                                           std::shared_ptr<BTreeStore> btree,
                                           std::shared_ptr<EncryptionManager> crypto,
                                           std::shared_ptr<PageManager> pageManager,
                                           std::shared_ptr<BufferPool> bufferPool)
    : dataDir_(dataDir)
    , wal_(std::move(wal))
    , btree_(std::move(btree))
    , crypto_(std::move(crypto))
    , pageManager_(std::move(pageManager))
    , bufferPool_(std::move(bufferPool))
    , checkpointLsn_(0) {}

// ---------------------------------------------------------------------------
// Public methods
// ---------------------------------------------------------------------------

int64_t CrashRecoveryManager::recover() {
    loadCheckpointMeta();
    wal_->loadIndex();

    int64_t startLsn;
    if (isPageFileValid()) {
        // PageFile is valid: BTree state is already on disk.
        // WAL may have been truncated after the last checkpoint, so entries
        // are renumbered from 1. Replay everything remaining in the WAL.
        startLsn = 1;
    } else {
        // PageFile absent or corrupted: start from scratch.
        btree_->clear();
        startLsn = 1;
    }

    const int64_t latestLsn = wal_->latestLsn();
    int64_t replayed = 0;

    for (int64_t lsn = startLsn; lsn <= latestLsn; ++lsn) {
        try {
            replayEntry(wal_->read(lsn));
            ++replayed;
        } catch (const std::runtime_error& e) {
            std::cerr << "[CrashRecoveryManager] WARNING: Skipping LSN "
                      << lsn << ": " << e.what() << "\n";
        } catch (const std::exception& e) {
            std::cerr << "[CrashRecoveryManager] WARNING: Skipping LSN "
                      << lsn << ": " << e.what() << "\n";
        }
    }

    return replayed;
}

void CrashRecoveryManager::checkpoint() {
    const int64_t latestLsn = wal_->latestLsn();

    // Step 1: flush all dirty pages to btree.db
    bufferPool_->flushAll();

    // Step 2: fsync btree.db to guarantee durability
    const std::string btreePath = dataDir_ + "/btree.db";
    const int fd = ::open(btreePath.c_str(), O_RDWR);
    if (fd >= 0) {
        ::fsync(fd);
        ::close(fd);
    }

    // Step 3: record checkpoint LSN and persist checkpoint.meta
    checkpointLsn_ = latestLsn;
    saveCheckpointMeta();

    // Step 4: truncate WAL up to (and including) the checkpoint LSN
    if (checkpointLsn_ > 0) {
        wal_->truncatePrefix(checkpointLsn_ + 1);
    }
}

int64_t CrashRecoveryManager::lastCheckpointLsn() const {
    return checkpointLsn_;
}

// ---------------------------------------------------------------------------
// Private methods
// ---------------------------------------------------------------------------

bool CrashRecoveryManager::isPageFileValid() const {
    const std::string btreePath = dataDir_ + "/btree.db";
    std::ifstream f(btreePath, std::ios::binary);
    if (!f.is_open()) {
        return false;
    }
    f.close();

    try {
        const PageFileHeader header = pageManager_->readHeader();
        return header.formatVersion == 1;
    } catch (const std::exception&) {
        return false;
    }
}

void CrashRecoveryManager::loadCheckpointMeta() {
    const std::string metaPath = dataDir_ + "/checkpoint.meta";
    std::ifstream metaFile(metaPath);
    if (!metaFile.is_open()) {
        checkpointLsn_ = 0;
        return;
    }

    std::string content((std::istreambuf_iterator<char>(metaFile)),
                        std::istreambuf_iterator<char>());
    metaFile.close();

    const std::string key = "\"lastCheckpointLsn\":";
    size_t pos = content.find(key);
    if (pos == std::string::npos) {
        checkpointLsn_ = 0;
        return;
    }

    pos += key.size();
    while (pos < content.size() && (content[pos] == ' ' || content[pos] == '\t')) {
        ++pos;
    }

    size_t numStart = pos;
    if (pos < content.size() && content[pos] == '-') {
        ++pos;
    }
    while (pos < content.size() && content[pos] >= '0' && content[pos] <= '9') {
        ++pos;
    }

    if (pos == numStart || (pos == numStart + 1 && content[numStart] == '-')) {
        checkpointLsn_ = 0;
        return;
    }

    try {
        checkpointLsn_ = std::stoll(content.substr(numStart, pos - numStart));
    } catch (const std::exception&) {
        checkpointLsn_ = 0;
    }
}

void CrashRecoveryManager::saveCheckpointMeta() {
    using namespace std::chrono;
    const int64_t timestampMs = duration_cast<milliseconds>(
        system_clock::now().time_since_epoch()).count();

    const std::string metaPath = dataDir_ + "/checkpoint.meta";
    std::ofstream metaFile(metaPath, std::ios::trunc);
    if (!metaFile.is_open()) {
        throw std::runtime_error("Failed to open checkpoint.meta for writing: " + metaPath);
    }

    metaFile << "{\"lastCheckpointLsn\": " << checkpointLsn_
             << ", \"timestamp\": " << timestampMs << "}";
    metaFile.close();
}

void CrashRecoveryManager::replayEntry(const WalEntry& entry) {
    if (entry.operationType == OperationType::PUT_ITEM ||
        entry.operationType == OperationType::UPDATE_ITEM) {
        btree_->put(entry.partitionKey, entry.sortKey, entry.item);
    } else if (entry.operationType == OperationType::DELETE_ITEM) {
        btree_->remove(entry.partitionKey, entry.sortKey);
    }
}
