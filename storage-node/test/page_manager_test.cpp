/**
 * @file page_manager_test.cpp
 * @brief Property-based and unit tests for PageManager.
 *
 * Tests cover:
 *   - Property 16: Direct persistence (write → restart → read)  [Req 11.9]
 *   - Property 17: CRC32 detects page corruption                 [Req 11.6]
 *   - Property 18: FreeList reuses freed pages                   [Req 11.4, 11.5]
 *   - Unit tests for specific scenarios                          [Req 11.1, 11.2, 11.4, 11.6]
 */

#include <gtest/gtest.h>
#include <rapidcheck.h>
#include <rapidcheck/gtest.h>

#include "pagefile/PageManager.h"
#include "pagefile/Page.h"

#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <string>
#include <unistd.h>
#include <vector>

// ---------------------------------------------------------------------------
// Test fixture — creates a fresh temp directory per test
// ---------------------------------------------------------------------------

class PageManagerTest : public ::testing::Test {
protected:
    char tmpDirTemplate_[64];
    std::string tmpDir_;

    void SetUp() override {
        std::strncpy(tmpDirTemplate_, "/tmp/pm_test_XXXXXX", sizeof(tmpDirTemplate_));
        const char* created = mkdtemp(tmpDirTemplate_);
        ASSERT_NE(created, nullptr) << "mkdtemp failed";
        tmpDir_ = created;
    }

    void TearDown() override {
        const std::string dbFile = tmpDir_ + "/btree.db";
        ::unlink(dbFile.c_str());
        ::rmdir(tmpDir_.c_str());
    }

    /** Creates a fresh PageManager pointing at the temp dir. */
    std::unique_ptr<PageManager> makeManager() {
        return std::make_unique<PageManager>(tmpDir_);
    }
};

// ---------------------------------------------------------------------------
// Helper: build a Page with given pageId, type, and data bytes
// ---------------------------------------------------------------------------

static Page makePage(uint64_t pageId, PageType type, const std::vector<uint8_t>& bytes) {
    Page p{};
    p.header.pageId   = pageId;
    p.header.type     = type;
    p.header.dataSize = static_cast<uint32_t>(std::min(bytes.size(), sizeof(p.data)));
    std::copy_n(bytes.begin(), p.header.dataSize, p.data.begin());
    return p;
}

// ===========================================================================
// Property tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 16: Persistência direta (put → restart → get sem WAL replay)
// Valida: Requisito 11.9
// ---------------------------------------------------------------------------

/**
 * @brief For any sequence of pages written to a PageManager, after destroying
 *        and re-creating the PageManager (simulating a restart), all written
 *        pages must be readable and return identical data.
 *
 * **Validates: Requirements 11.9**
 */
RC_GTEST_FIXTURE_PROP(PageManagerTest, DirectPersistenceAfterRestart, ()) {
    const int n = *rc::gen::inRange(1, 6);

    auto pm = makeManager();

    std::vector<uint64_t> pageIds;
    std::vector<std::vector<uint8_t>> dataVecs;

    for (int i = 0; i < n; ++i) {
        auto bytes = *rc::gen::container<std::vector<uint8_t>>(
            rc::gen::arbitrary<uint8_t>());

        uint64_t pageId = pm->allocatePage(PageType::LEAF);
        Page page = makePage(pageId, PageType::LEAF, bytes);
        pm->writePage(page);

        pageIds.push_back(pageId);
        dataVecs.push_back(bytes);
    }

    // Simulate restart: destroy and re-create PageManager
    pm.reset();
    auto pm2 = makeManager();

    for (int i = 0; i < n; ++i) {
        Page readBack = pm2->readPage(pageIds[static_cast<size_t>(i)]);

        const auto& original = dataVecs[static_cast<size_t>(i)];
        uint32_t expectedSize = static_cast<uint32_t>(
            std::min(original.size(), sizeof(readBack.data)));

        RC_ASSERT(readBack.header.dataSize == expectedSize);
        RC_ASSERT(std::equal(
            original.begin(),
            original.begin() + expectedSize,
            readBack.data.begin()));
    }
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 17: CRC32 de página detecta corrupção
// Valida: Requisito 11.6
// ---------------------------------------------------------------------------

/**
 * @brief For any page written to disk, corrupting any single byte in the
 *        page data area must cause readPage() to throw std::runtime_error
 *        containing "DATA_LOSS".
 *
 * **Validates: Requirements 11.6**
 */
RC_GTEST_FIXTURE_PROP(PageManagerTest, Crc32DetectsPageCorruption, ()) {
    auto pm = makeManager();

    const std::size_t byteCount = *rc::gen::inRange<std::size_t>(1, 16);
    auto bytes = *rc::gen::container<std::vector<uint8_t>>(
        byteCount, rc::gen::arbitrary<uint8_t>());

    uint64_t pageId = pm->allocatePage(PageType::LEAF);
    Page page = makePage(pageId, PageType::LEAF, bytes);
    pm->writePage(page);

    // Destroy PageManager to close the file descriptor
    pm.reset();

    // Corrupt one byte in the data area of the page on disk
    const std::string dbPath = tmpDir_ + "/btree.db";
    off_t corruptOffset = static_cast<off_t>(pageId) * static_cast<off_t>(PAGE_SIZE)
                        + static_cast<off_t>(sizeof(PageHeader))
                        + 1;

    int fd = ::open(dbPath.c_str(), O_RDWR);
    RC_ASSERT(fd >= 0);

    uint8_t byte = 0;
    RC_ASSERT(::pread(fd, &byte, 1, corruptOffset) == 1);
    byte ^= 0xFF;
    RC_ASSERT(::pwrite(fd, &byte, 1, corruptOffset) == 1);
    ::close(fd);

    // Re-create PageManager and verify DATA_LOSS is thrown
    auto pm2 = makeManager();

    bool threw = false;
    try {
        pm2->readPage(pageId);
    } catch (const std::runtime_error& ex) {
        threw = true;
        const std::string msg = ex.what();
        RC_ASSERT(msg.find("DATA_LOSS") != std::string::npos);
    }
    RC_ASSERT(threw);
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 18: FreeList reutiliza páginas liberadas
// Valida: Requisitos 11.4, 11.5
// ---------------------------------------------------------------------------

/**
 * @brief For any sequence of allocate/free operations, allocatePage() must
 *        reuse freed PageIds before extending the file.
 *
 * **Validates: Requirements 11.4, 11.5**
 */
RC_GTEST_FIXTURE_PROP(PageManagerTest, FreeListReusesFreedPages, ()) {
    const int n = *rc::gen::inRange(2, 6);

    auto pm = makeManager();

    std::vector<uint64_t> pageIds;
    for (int i = 0; i < n; ++i) {
        pageIds.push_back(pm->allocatePage(PageType::LEAF));
    }

    // Free one page at a random index
    const int freeIdx = *rc::gen::inRange(0, n);
    uint64_t freedId = pageIds[static_cast<size_t>(freeIdx)];
    pm->freePage(freedId);

    // Next allocation must reuse the freed PageId
    uint64_t reusedId = pm->allocatePage(PageType::LEAF);
    RC_ASSERT(reusedId == freedId);
}

// ===========================================================================
// Unit tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Test: btree.db is created with a valid PageFileHeader
// Validates: Requirements 11.1, 11.2
// ---------------------------------------------------------------------------

/**
 * @brief Creating a PageManager in a temp dir must produce btree.db with a
 *        valid initial PageFileHeader (formatVersion=1, rootPageId=INVALID_PAGE_ID,
 *        totalPages=1, freeList empty).
 */
TEST_F(PageManagerTest, BtreeDbCreatedWithValidHeader) {
    const std::string dbPath = tmpDir_ + "/btree.db";

    auto pm = makeManager();

    EXPECT_EQ(::access(dbPath.c_str(), F_OK), 0) << "btree.db must exist";

    PageFileHeader hdr = pm->readHeader();
    EXPECT_EQ(hdr.formatVersion, 1u);
    EXPECT_EQ(hdr.rootPageId,    INVALID_PAGE_ID);
    EXPECT_EQ(hdr.totalPages,    1u);
    EXPECT_TRUE(hdr.freeList.empty());
}

// ---------------------------------------------------------------------------
// Test: First allocatePage() returns PageId 1 (PageId 0 is the header)
// Validates: Requirements 11.1, 11.2
// ---------------------------------------------------------------------------

/**
 * @brief allocatePage() on a fresh PageManager must return PageId 1,
 *        since PageId 0 is reserved for the PageFileHeader.
 */
TEST_F(PageManagerTest, AllocatePageReturnsPageId1) {
    auto pm = makeManager();

    uint64_t pageId = pm->allocatePage(PageType::LEAF);

    EXPECT_EQ(pageId, 1u);
}

// ---------------------------------------------------------------------------
// Test: writePage() + readPage() round-trip returns identical data
// Validates: Requirements 11.1, 11.2
// ---------------------------------------------------------------------------

/**
 * @brief Writing a page and reading it back must return identical data
 *        and dataSize.
 */
TEST_F(PageManagerTest, WriteReadRoundTrip) {
    auto pm = makeManager();

    uint64_t pageId = pm->allocatePage(PageType::LEAF);

    std::vector<uint8_t> bytes = {0x01, 0x02, 0x03, 0xAB, 0xCD, 0xEF};
    Page page = makePage(pageId, PageType::LEAF, bytes);
    pm->writePage(page);

    Page readBack = pm->readPage(pageId);

    EXPECT_EQ(readBack.header.dataSize, page.header.dataSize);
    EXPECT_TRUE(std::equal(
        bytes.begin(), bytes.end(),
        readBack.data.begin()));
}

// ---------------------------------------------------------------------------
// Test: freePage() + allocatePage() reuses the freed PageId
// Validates: Requirements 11.4
// ---------------------------------------------------------------------------

/**
 * @brief After freeing a page, the next allocatePage() must return the
 *        freed PageId (FreeList reuse).
 */
TEST_F(PageManagerTest, FreePageThenAllocateReusesId) {
    auto pm = makeManager();

    uint64_t id1 = pm->allocatePage(PageType::LEAF);  // PageId 1
    uint64_t id2 = pm->allocatePage(PageType::LEAF);  // PageId 2
    EXPECT_EQ(id1, 1u);
    EXPECT_EQ(id2, 2u);

    pm->freePage(id1);

    uint64_t reused = pm->allocatePage(PageType::LEAF);
    EXPECT_EQ(reused, id1);
}

// ---------------------------------------------------------------------------
// Test: Corrupting a page on disk causes readPage() to throw DATA_LOSS
// Validates: Requirements 11.6
// ---------------------------------------------------------------------------

/**
 * @brief After writing a page and corrupting a byte in its data area on disk,
 *        readPage() must throw std::runtime_error with "DATA_LOSS" in the message.
 */
TEST_F(PageManagerTest, CorruptPageThrowsDataLoss) {
    {
        auto pm = makeManager();
        uint64_t pageId = pm->allocatePage(PageType::LEAF);

        std::vector<uint8_t> bytes(64, 0xAA);
        Page page = makePage(pageId, PageType::LEAF, bytes);
        pm->writePage(page);
    }

    // Flip a byte in the data area of PageId 1
    const std::string dbPath = tmpDir_ + "/btree.db";
    constexpr uint64_t targetPageId = 1;
    off_t offset = static_cast<off_t>(targetPageId) * static_cast<off_t>(PAGE_SIZE)
                 + static_cast<off_t>(sizeof(PageHeader))
                 + 1;

    int fd = ::open(dbPath.c_str(), O_RDWR);
    ASSERT_GE(fd, 0);
    uint8_t byte = 0;
    ASSERT_EQ(::pread(fd, &byte, 1, offset), 1);
    byte ^= 0xFF;
    ASSERT_EQ(::pwrite(fd, &byte, 1, offset), 1);
    ::close(fd);

    auto pm2 = makeManager();
    EXPECT_THROW({
        try {
            pm2->readPage(targetPageId);
        } catch (const std::runtime_error& ex) {
            EXPECT_NE(std::string(ex.what()).find("DATA_LOSS"), std::string::npos);
            throw;
        }
    }, std::runtime_error);
}

// ---------------------------------------------------------------------------
// Test: readHeader() + writeHeader() round-trip
// Validates: Requirements 11.1, 11.2
// ---------------------------------------------------------------------------

/**
 * @brief Writing a custom PageFileHeader and reading it back must return
 *        identical values for all fields.
 */
TEST_F(PageManagerTest, ReadWriteHeaderRoundTrip) {
    auto pm = makeManager();

    PageFileHeader hdr{};
    hdr.formatVersion = 1;
    hdr.rootPageId    = 42;
    hdr.totalPages    = 5;
    hdr.freeList      = {10, 20, 30};

    pm->writeHeader(hdr);

    PageFileHeader readBack = pm->readHeader();

    EXPECT_EQ(readBack.formatVersion, hdr.formatVersion);
    EXPECT_EQ(readBack.rootPageId,    hdr.rootPageId);
    EXPECT_EQ(readBack.totalPages,    hdr.totalPages);
    EXPECT_EQ(readBack.freeList,      hdr.freeList);
}
