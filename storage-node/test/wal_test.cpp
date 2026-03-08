/**
 * @file wal_test.cpp
 * @brief Property-based and unit tests for WriteAheadLog.
 *
 * Tests cover:
 *   - Property 1: Round-trip WAL (append → read)          [Req 2.2, 2.3, 10.6]
 *   - Property 2: Invalid LSN throws out_of_range         [Req 2.4]
 *   - Property 3: TruncatePrefix removes old entries      [Req 2.6]
 *   - Property 4: CRC32 integrity (corruption → DATA_LOSS)[Req 2.7]
 *   - Unit tests for specific scenarios                   [Req 2.1–2.8]
 */

#include <gtest/gtest.h>
#include <rapidcheck.h>
#include <rapidcheck/gtest.h>

#include "wal/WriteAheadLog.h"
#include "crypto/EncryptionManager.h"
#include "model/WalEntry.h"
#include "model/Types.h"

#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <fstream>
#include <limits>
#include <string>
#include <unistd.h>
#include <vector>

// ---------------------------------------------------------------------------
// Test fixture — creates a fresh temp directory per test
// ---------------------------------------------------------------------------

class WalTest : public ::testing::Test {
protected:
    char tmpDirTemplate_[64];
    std::string tmpDir_;

    void SetUp() override {
        std::strncpy(tmpDirTemplate_, "/tmp/wal_test_XXXXXX", sizeof(tmpDirTemplate_));
        const char* created = mkdtemp(tmpDirTemplate_);
        ASSERT_NE(created, nullptr) << "mkdtemp failed";
        tmpDir_ = created;
    }

    void TearDown() override {
        // Remove WAL file and directory
        const std::string walFile = tmpDir_ + "/wal.log";
        ::unlink(walFile.c_str());
        ::rmdir(tmpDir_.c_str());
    }

    /** Creates a passthrough (no-op) WAL for most tests. */
    std::unique_ptr<WriteAheadLog> makeWal() {
        auto crypto = std::make_shared<EncryptionManager>("");
        return std::make_unique<WriteAheadLog>(tmpDir_, crypto);
    }

    /** Creates an encrypted WAL using a valid 64-char hex key. */
    std::unique_ptr<WriteAheadLog> makeEncryptedWal() {
        const std::string key(64, 'a'); // 32 x 0xAA
        auto crypto = std::make_shared<EncryptionManager>(key);
        return std::make_unique<WriteAheadLog>(tmpDir_, crypto);
    }
};

// ---------------------------------------------------------------------------
// Helper: build a WalEntry with the given partition/sort keys
// ---------------------------------------------------------------------------

static WalEntry makeEntry(const std::string& pk, const std::string& sk = "") {
    WalEntry e;
    e.lsn = 0; // will be assigned by WAL
    e.partitionId = "partition-1";
    e.operationType = OperationType::PUT_ITEM;
    e.partitionKey = pk;
    e.sortKey = sk;
    e.timestamp = 1700000000000LL;
    e.checksum = "";
    return e;
}

// ---------------------------------------------------------------------------
// RapidCheck generator for WalEntry
//
// Protobuf `string` fields require valid UTF-8. We constrain all string
// fields to printable ASCII (0x20–0x7E) to avoid serialization errors.
// ---------------------------------------------------------------------------

/// Generates a string composed only of printable ASCII characters.
static rc::Gen<std::string> genAsciiString() {
    return rc::gen::container<std::string>(
        rc::gen::map(
            rc::gen::inRange<uint8_t>(0x20, 0x7F),
            [](uint8_t c) { return static_cast<char>(c); }
        )
    );
}

static auto genWalEntry() {
    return rc::gen::build<WalEntry>(
        rc::gen::set(&WalEntry::partitionKey,  genAsciiString()),
        rc::gen::set(&WalEntry::sortKey,       genAsciiString()),
        rc::gen::set(&WalEntry::partitionId,   genAsciiString()),
        rc::gen::set(&WalEntry::timestamp,     rc::gen::arbitrary<int64_t>()),
        rc::gen::set(&WalEntry::checksum,      genAsciiString()),
        rc::gen::set(&WalEntry::operationType, rc::gen::element(
            OperationType::PUT_ITEM,
            OperationType::UPDATE_ITEM,
            OperationType::DELETE_ITEM))
    );
}

// ===========================================================================
// Property tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 1: Round-trip WAL (append → read)
// Valida: Requisitos 2.2, 2.3, 10.6
// ---------------------------------------------------------------------------

/**
 * @brief For any valid WalEntry, append followed by read must return an
 *        equivalent entry (ignoring the lsn field assigned by the WAL).
 *
 * **Validates: Requirements 2.2, 2.3, 10.6**
 */
RC_GTEST_FIXTURE_PROP(WalTest, AppendReadRoundTrip, ()) {
    const WalEntry original = *genWalEntry();

    auto wal = makeWal();
    const int64_t lsn = wal->append(original);

    const WalEntry readBack = wal->read(lsn);

    // LSN is assigned by the WAL — compare all other fields
    RC_ASSERT(readBack.partitionKey  == original.partitionKey);
    RC_ASSERT(readBack.sortKey       == original.sortKey);
    RC_ASSERT(readBack.partitionId   == original.partitionId);
    RC_ASSERT(readBack.operationType == original.operationType);
    RC_ASSERT(readBack.timestamp     == original.timestamp);
    RC_ASSERT(readBack.item          == original.item);
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 2: ReadWAL com LSN inválido retorna NOT_FOUND
// Valida: Requisitos 2.4
// ---------------------------------------------------------------------------

/**
 * @brief For any LSN outside the valid range [1, latestLsn], read() must
 *        throw std::out_of_range.
 *
 * **Validates: Requirements 2.4**
 */
RC_GTEST_FIXTURE_PROP(WalTest, InvalidLsnThrowsOutOfRange, ()) {
    // Append between 1 and 10 entries
    const int n = *rc::gen::inRange(1, 11);
    auto wal = makeWal();
    for (int i = 0; i < n; ++i) {
        wal->append(makeEntry("pk-" + std::to_string(i)));
    }
    const int64_t latestLsn = wal->latestLsn();

    // Generate an LSN that is either < 1 or > latestLsn
    const int64_t invalidLsn = *rc::gen::oneOf(
        rc::gen::map(rc::gen::inRange<int64_t>(
            std::numeric_limits<int64_t>::min(), 1LL),
            [](int64_t v) { return v; }),
        rc::gen::map(rc::gen::inRange<int64_t>(
            latestLsn + 1, latestLsn + 1000LL),
            [](int64_t v) { return v; })
    );

    RC_ASSERT_THROWS_AS(wal->read(invalidLsn), std::out_of_range);
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 3: TruncatePrefix remove entradas anteriores
// Valida: Requisitos 2.6
// ---------------------------------------------------------------------------

/**
 * @brief After truncatePrefix(k), entries with original LSN < k must be
 *        inaccessible (latestLsn() < k), and entries with LSN >= k must
 *        remain readable via their new LSNs.
 *
 * **Validates: Requirements 2.6**
 */
RC_GTEST_FIXTURE_PROP(WalTest, TruncatePrefixRemovesOldEntries, ()) {
    // Append at least 2 entries
    const int n = *rc::gen::inRange(2, 8);
    auto wal = makeWal();

    std::vector<WalEntry> appended;
    for (int i = 0; i < n; ++i) {
        WalEntry e = makeEntry("pk-" + std::to_string(i), "sk-" + std::to_string(i));
        wal->append(e);
        appended.push_back(e);
    }

    // Choose cutoff k in [1, n]
    const int64_t k = *rc::gen::inRange<int64_t>(1, static_cast<int64_t>(n) + 1);

    wal->truncatePrefix(k);

    // Entries with original LSN < k must be gone
    // After truncation, the WAL is rewritten starting from LSN 1
    const int64_t expectedCount = static_cast<int64_t>(n) - k + 1;
    RC_ASSERT(wal->latestLsn() == expectedCount);

    // Entries with original LSN >= k are still readable (re-indexed from 1)
    for (int64_t newLsn = 1; newLsn <= expectedCount; ++newLsn) {
        const WalEntry readBack = wal->read(newLsn);
        const int64_t originalIdx = k - 1 + (newLsn - 1); // 0-based index into appended
        RC_ASSERT(readBack.partitionKey == appended[static_cast<size_t>(originalIdx)].partitionKey);
        RC_ASSERT(readBack.sortKey      == appended[static_cast<size_t>(originalIdx)].sortKey);
    }
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 4: Integridade CRC32 do WAL
// Valida: Requisitos 2.7
// ---------------------------------------------------------------------------

/**
 * @brief After appending an entry and corrupting the payload bytes in the
 *        WAL file, read() must throw std::runtime_error containing "DATA_LOSS".
 *
 * **Validates: Requirements 2.7**
 */
RC_GTEST_FIXTURE_PROP(WalTest, CorruptedEntryThrowsDataLoss, ()) {
    auto wal = makeWal();
    wal->append(makeEntry("pk-corrupt", "sk-corrupt"));

    const std::string walPath = tmpDir_ + "/wal.log";

    // Destroy the WAL object so the file descriptor is closed before we corrupt
    wal.reset();

    // Open the file and flip bytes in the payload area (past the 4-byte size header)
    {
        int fd = ::open(walPath.c_str(), O_RDWR);
        RC_ASSERT(fd >= 0);

        // Read the 4-byte size header to know where payload starts
        uint8_t sizeBuf[4];
        RC_ASSERT(::pread(fd, sizeBuf, 4, 0) == 4);
        const uint32_t payloadSize =
            static_cast<uint32_t>(sizeBuf[0])
            | (static_cast<uint32_t>(sizeBuf[1]) << 8)
            | (static_cast<uint32_t>(sizeBuf[2]) << 16)
            | (static_cast<uint32_t>(sizeBuf[3]) << 24);

        RC_ASSERT(payloadSize >= 1u);

        // Flip the first byte of the payload
        uint8_t byte = 0;
        RC_ASSERT(::pread(fd, &byte, 1, 4) == 1);
        byte ^= 0xFF;
        RC_ASSERT(::pwrite(fd, &byte, 1, 4) == 1);

        ::close(fd);
    }

    // Re-open WAL and load index
    auto crypto = std::make_shared<EncryptionManager>("");
    auto wal2 = std::make_unique<WriteAheadLog>(tmpDir_, crypto);
    wal2->loadIndex();

    bool threw = false;
    try {
        wal2->read(1);
    } catch (const std::runtime_error& ex) {
        threw = true;
        const std::string msg = ex.what();
        RC_ASSERT(msg.find("DATA_LOSS") != std::string::npos);
    }
    RC_ASSERT(threw);
}

// ===========================================================================
// Unit tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Test: Append and read a specific entry
// Validates: Requirements 2.1, 2.2, 2.3
// ---------------------------------------------------------------------------

TEST_F(WalTest, AppendAndReadSpecificEntry) {
    auto wal = makeWal();

    WalEntry e = makeEntry("user-123", "order-456");
    e.partitionId = "partition-A";
    e.operationType = OperationType::PUT_ITEM;
    e.timestamp = 1700000001234LL;

    const int64_t lsn = wal->append(e);
    EXPECT_EQ(lsn, 1);

    const WalEntry readBack = wal->read(lsn);
    EXPECT_EQ(readBack.partitionKey,  e.partitionKey);
    EXPECT_EQ(readBack.sortKey,       e.sortKey);
    EXPECT_EQ(readBack.partitionId,   e.partitionId);
    EXPECT_EQ(readBack.operationType, e.operationType);
    EXPECT_EQ(readBack.timestamp,     e.timestamp);
    EXPECT_EQ(readBack.lsn,           lsn);
}

// ---------------------------------------------------------------------------
// Test: Read with LSN 0 throws
// Validates: Requirements 2.4
// ---------------------------------------------------------------------------

TEST_F(WalTest, ReadLsnZeroThrows) {
    auto wal = makeWal();
    wal->append(makeEntry("pk"));

    EXPECT_THROW(wal->read(0), std::out_of_range);
}

// ---------------------------------------------------------------------------
// Test: Read with negative LSN throws
// Validates: Requirements 2.4
// ---------------------------------------------------------------------------

TEST_F(WalTest, ReadNegativeLsnThrows) {
    auto wal = makeWal();
    wal->append(makeEntry("pk"));

    EXPECT_THROW(wal->read(-1), std::out_of_range);
    EXPECT_THROW(wal->read(-100), std::out_of_range);
}

// ---------------------------------------------------------------------------
// Test: Read beyond latest LSN throws
// Validates: Requirements 2.4
// ---------------------------------------------------------------------------

TEST_F(WalTest, ReadBeyondLatestThrows) {
    auto wal = makeWal();
    wal->append(makeEntry("pk-1"));
    wal->append(makeEntry("pk-2"));

    EXPECT_EQ(wal->latestLsn(), 2);
    EXPECT_THROW(wal->read(3), std::out_of_range);
    EXPECT_THROW(wal->read(100), std::out_of_range);
}

// ---------------------------------------------------------------------------
// Test: Corrupted checksum throws DATA_LOSS
// Validates: Requirements 2.7, 2.8
// ---------------------------------------------------------------------------

TEST_F(WalTest, CorruptChecksumThrowsDataLoss) {
    {
        auto wal = makeWal();
        wal->append(makeEntry("pk-corrupt"));
    }

    const std::string walPath = tmpDir_ + "/wal.log";

    // Flip a byte in the payload area (offset 4 = first byte after size header)
    {
        int fd = ::open(walPath.c_str(), O_RDWR);
        ASSERT_GE(fd, 0);

        uint8_t byte = 0;
        ASSERT_EQ(::pread(fd, &byte, 1, 4), 1);
        byte ^= 0xFF;
        ASSERT_EQ(::pwrite(fd, &byte, 1, 4), 1);
        ::close(fd);
    }

    auto crypto = std::make_shared<EncryptionManager>("");
    auto wal = std::make_unique<WriteAheadLog>(tmpDir_, crypto);
    wal->loadIndex();

    EXPECT_THROW({
        try {
            wal->read(1);
        } catch (const std::runtime_error& ex) {
            EXPECT_NE(std::string(ex.what()).find("DATA_LOSS"), std::string::npos);
            throw;
        }
    }, std::runtime_error);
}

// ---------------------------------------------------------------------------
// Test: TruncatePrefix with LSN=1 removes all entries
// Validates: Requirements 2.6
// ---------------------------------------------------------------------------

TEST_F(WalTest, TruncatePrefixBeyondLatestRemovesAll) {
    auto wal = makeWal();
    wal->append(makeEntry("pk-1"));
    wal->append(makeEntry("pk-2"));
    wal->append(makeEntry("pk-3"));

    EXPECT_EQ(wal->latestLsn(), 3);

    // truncatePrefix keeps entries with LSN >= prefixLsn.
    // Using prefixLsn = latestLsn + 1 removes all entries.
    wal->truncatePrefix(4);

    EXPECT_EQ(wal->latestLsn(), 0);
    EXPECT_THROW(wal->read(1), std::out_of_range);
}

// ---------------------------------------------------------------------------
// Test: Empty WAL has latestLsn() == 0
// Validates: Requirements 2.1, 2.8
// ---------------------------------------------------------------------------

TEST_F(WalTest, EmptyWalLatestLsnIsZero) {
    auto wal = makeWal();
    EXPECT_EQ(wal->latestLsn(), 0);
    EXPECT_EQ(wal->sizeBytes(), 0);
}
