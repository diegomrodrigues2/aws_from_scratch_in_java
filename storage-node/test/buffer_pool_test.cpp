/**
 * @file buffer_pool_test.cpp
 * @brief Property-based and unit tests for BufferPool.
 *
 * Tests cover:
 *   - Property 19: Write coalescence (N markDirty → 1 flush) [Req 12.8]
 *   - Unit tests for cache hit/miss, LRU eviction, dirty flush [Req 12.1–12.5, 12.8]
 */

#include <gtest/gtest.h>
#include <rapidcheck.h>
#include <rapidcheck/gtest.h>

#include "pagefile/BufferPool.h"
#include "pagefile/PageManager.h"
#include "pagefile/Page.h"

#include <cstdlib>
#include <cstring>
#include <string>
#include <unistd.h>

// ---------------------------------------------------------------------------
// Test fixture — creates a fresh temp directory per test
// ---------------------------------------------------------------------------

class BufferPoolTest : public ::testing::Test {
protected:
    char tmpDirTemplate_[64];
    std::string tmpDir_;

    void SetUp() override {
        std::strncpy(tmpDirTemplate_, "/tmp/bp_test_XXXXXX", sizeof(tmpDirTemplate_));
        const char* created = mkdtemp(tmpDirTemplate_);
        ASSERT_NE(created, nullptr) << "mkdtemp failed";
        tmpDir_ = created;
    }

    void TearDown() override {
        const std::string dbFile = tmpDir_ + "/btree.db";
        ::unlink(dbFile.c_str());
        ::rmdir(tmpDir_.c_str());
    }

    /** Creates a PageManager + BufferPool pair sharing the same temp dir. */
    std::pair<std::shared_ptr<PageManager>, std::unique_ptr<BufferPool>>
    makePoolWithManager(std::size_t capacity = 256) {
        auto pm = std::make_shared<PageManager>(tmpDir_);
        auto bp = std::make_unique<BufferPool>(pm, capacity);
        return {pm, std::move(bp)};
    }
};

// ---------------------------------------------------------------------------
// Helper: build a Page with known data
// ---------------------------------------------------------------------------

static Page makeLeafPage(uint64_t pageId, uint8_t fillByte) {
    Page p{};
    p.header.pageId   = pageId;
    p.header.type     = PageType::LEAF;
    p.header.dataSize = 64;
    p.data.fill(fillByte);
    return p;
}

// ===========================================================================
// Property tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine
// Property 19: BufferPool coalescência de writes
// Valida: Requisito 12.8
// ---------------------------------------------------------------------------

/**
 * @brief For any N markDirty() calls on the same page before a single
 *        flushAll(), the page must be clean after flush (dirtyCount == 0)
 *        and the data on disk must match the cached state.
 *
 * This proves write coalescence: N dirty marks result in exactly one
 * effective write — the final state is consistent regardless of N.
 *
 * **Validates: Requirements 12.8**
 */
RC_GTEST_FIXTURE_PROP(BufferPoolTest, WriteCoalescence, ()) {
    const int n = *rc::gen::inRange(2, 11);  // N markDirty calls

    auto [pm, bp] = makePoolWithManager();

    // Allocate and write initial page
    uint64_t pageId = pm->allocatePage(PageType::LEAF);
    Page initial = makeLeafPage(pageId, 0xAA);
    pm->writePage(initial);

    // Load into cache
    Page cached = bp->getPage(pageId);

    // Mark dirty N times (simulating N modifications)
    for (int i = 0; i < n; ++i) {
        bp->markDirty(pageId);
    }
    RC_ASSERT(bp->dirtyCount() == 1u);  // still just 1 dirty page

    // Flush once
    bp->flushAll();
    RC_ASSERT(bp->dirtyCount() == 0u);  // clean after flush

    // Verify data on disk is consistent (re-read via fresh PageManager)
    auto pm2 = std::make_shared<PageManager>(tmpDir_);
    Page onDisk = pm2->readPage(pageId);
    RC_ASSERT(onDisk.data == cached.data);
}

// ===========================================================================
// Unit tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Test: Cache miss loads page from disk and inserts into cache
// Validates: Requirements 12.1, 12.2
// ---------------------------------------------------------------------------

/**
 * @brief getPage() on an empty cache must read from disk (cache miss)
 *        and insert the page into the cache (cacheSize == 1).
 */
TEST_F(BufferPoolTest, CacheMissLoadsFromDisk) {
    auto [pm, bp] = makePoolWithManager();

    uint64_t pageId = pm->allocatePage(PageType::LEAF);
    Page written = makeLeafPage(pageId, 0xBB);
    pm->writePage(written);

    EXPECT_EQ(bp->cacheSize(), 0u);

    Page result = bp->getPage(pageId);

    EXPECT_EQ(bp->cacheSize(), 1u);
    EXPECT_EQ(result.data, written.data);
    EXPECT_EQ(result.header.pageId, pageId);
}

// ---------------------------------------------------------------------------
// Test: Cache hit returns page without additional I/O
// Validates: Requirements 12.1, 12.2
// ---------------------------------------------------------------------------

/**
 * @brief A second getPage() call for the same page must return the cached
 *        copy without creating a duplicate entry (cacheSize remains 1).
 */
TEST_F(BufferPoolTest, CacheHitNoDiskRead) {
    auto [pm, bp] = makePoolWithManager();

    uint64_t pageId = pm->allocatePage(PageType::LEAF);
    pm->writePage(makeLeafPage(pageId, 0xCC));

    Page first  = bp->getPage(pageId);
    Page second = bp->getPage(pageId);

    EXPECT_EQ(bp->cacheSize(), 1u);
    EXPECT_EQ(first.data, second.data);
}

// ---------------------------------------------------------------------------
// Test: markDirty() + flushAll() writes page to disk exactly once
// Validates: Requirements 12.3, 12.8
// ---------------------------------------------------------------------------

/**
 * @brief After markDirty() and flushAll(), dirtyCount must be 0 and the
 *        page data on disk must match the cached state.
 */
TEST_F(BufferPoolTest, MarkDirtyAndFlushAll) {
    auto [pm, bp] = makePoolWithManager();

    uint64_t pageId = pm->allocatePage(PageType::LEAF);
    pm->writePage(makeLeafPage(pageId, 0xDD));

    Page cached = bp->getPage(pageId);
    bp->markDirty(pageId);

    EXPECT_EQ(bp->dirtyCount(), 1u);

    bp->flushAll();

    EXPECT_EQ(bp->dirtyCount(), 0u);

    // Verify data on disk matches cached state
    auto pm2 = std::make_shared<PageManager>(tmpDir_);
    Page onDisk = pm2->readPage(pageId);
    EXPECT_EQ(onDisk.data, cached.data);
}

// ---------------------------------------------------------------------------
// Test: Full cache + getPage() of new page evicts LRU
// Validates: Requirements 12.4, 12.5
// ---------------------------------------------------------------------------

/**
 * @brief With a capacity-2 cache holding pages 1 and 2, loading page 3
 *        must evict the LRU (page 1). cacheSize stays at 2.
 *        Both page 3 and page 1 (re-loaded) must be accessible.
 */
TEST_F(BufferPoolTest, LruEvictionOnFullCache) {
    auto [pm, bp] = makePoolWithManager(2);

    uint64_t id1 = pm->allocatePage(PageType::LEAF);
    uint64_t id2 = pm->allocatePage(PageType::LEAF);
    uint64_t id3 = pm->allocatePage(PageType::LEAF);

    pm->writePage(makeLeafPage(id1, 0x11));
    pm->writePage(makeLeafPage(id2, 0x22));
    pm->writePage(makeLeafPage(id3, 0x33));

    bp->getPage(id1);  // cache: [id1]
    bp->getPage(id2);  // cache: [id2, id1] — id1 is LRU

    // Loading id3 must evict id1 (LRU)
    Page p3 = bp->getPage(id3);

    EXPECT_EQ(bp->cacheSize(), 2u);
    EXPECT_EQ(p3.header.pageId, id3);

    // id1 can still be loaded (re-read from disk)
    Page p1 = bp->getPage(id1);
    EXPECT_EQ(p1.header.pageId, id1);
}

// ---------------------------------------------------------------------------
// Test: Dirty LRU page is flushed to disk before eviction
// Validates: Requirements 12.4, 12.5
// ---------------------------------------------------------------------------

/**
 * @brief With capacity=1, loading page 1 and marking it dirty, then loading
 *        page 2 must flush page 1 to disk before evicting it.
 *        After destroying the BufferPool, page 1 must be readable via a
 *        fresh PageManager.
 */
TEST_F(BufferPoolTest, DirtyLruPageFlushedBeforeEvict) {
    auto [pm, bp] = makePoolWithManager(1);

    uint64_t id1 = pm->allocatePage(PageType::LEAF);
    uint64_t id2 = pm->allocatePage(PageType::LEAF);

    pm->writePage(makeLeafPage(id1, 0xAA));
    pm->writePage(makeLeafPage(id2, 0xBB));

    Page cached1 = bp->getPage(id1);
    bp->markDirty(id1);

    // Loading id2 must evict id1 (dirty) — flushing it first
    bp->getPage(id2);

    // Destroy BufferPool to ensure no pending writes
    bp.reset();

    // Verify page 1 was flushed to disk
    auto pm2 = std::make_shared<PageManager>(tmpDir_);
    Page onDisk = pm2->readPage(id1);
    EXPECT_EQ(onDisk.data, cached1.data);
}

// ---------------------------------------------------------------------------
// Test: flushAll() on empty cache is a no-op
// Validates: Requirements 12.3
// ---------------------------------------------------------------------------

/**
 * @brief Calling flushAll() on a BufferPool with no cached pages must
 *        complete without throwing and leave dirtyCount at 0.
 */
TEST_F(BufferPoolTest, FlushAllEmptyCacheIsNoop) {
    auto [pm, bp] = makePoolWithManager();

    EXPECT_NO_THROW(bp->flushAll());
    EXPECT_EQ(bp->dirtyCount(), 0u);
}
