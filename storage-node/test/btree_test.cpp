/**
 * @file btree_test.cpp
 * @brief Property-based and unit tests for BTreeStore (page-backed).
 *
 * Tests cover:
 *   - Property 5: Consistência put/get (last-write-wins)    [Req 3.2, 3.3, 10.4]
 *   - Property 6: GetItem para chave inexistente             [Req 3.4]
 *   - Property 7: DeleteItem remove item e é idempotente    [Req 3.5]
 *   - Property 8: RangeScan retorna itens corretos/ordenados [Req 3.6, 3.7]
 *   - Unit tests for specific scenarios                     [Req 3.2–3.7]
 */

#include <gtest/gtest.h>
#include <rapidcheck.h>
#include <rapidcheck/gtest.h>

#include "btree/BTreeStore.h"
#include "model/ItemResult.h"
#include "model/Types.h"
#include "pagefile/BufferPool.h"
#include "pagefile/PageManager.h"

#include <algorithm>
#include <cstring>
#include <memory>
#include <string>
#include <unistd.h>
#include <vector>

// ---------------------------------------------------------------------------
// Test fixture — fresh BTreeStore backed by a temp directory per test
// ---------------------------------------------------------------------------

class BTreeTest : public ::testing::Test {
protected:
    char tmpDirTemplate_[64];
    std::string tmpDir_;
    std::shared_ptr<PageManager> pm_;
    std::shared_ptr<BufferPool>  bp_;
    std::unique_ptr<BTreeStore>  store_;

    void SetUp() override {
        std::strncpy(tmpDirTemplate_, "/tmp/btree_test_XXXXXX",
                     sizeof(tmpDirTemplate_));
        const char* created = mkdtemp(tmpDirTemplate_);
        ASSERT_NE(created, nullptr);
        tmpDir_ = created;
        pm_     = std::make_shared<PageManager>(tmpDir_);
        bp_     = std::make_shared<BufferPool>(pm_);
        store_  = std::make_unique<BTreeStore>(pm_, bp_);
    }

    void TearDown() override {
        store_.reset();
        bp_.reset();
        pm_.reset();
        ::unlink((tmpDir_ + "/btree.db").c_str());
        ::rmdir(tmpDir_.c_str());
    }
};

// ---------------------------------------------------------------------------
// RapidCheck generators
// ---------------------------------------------------------------------------

/// Generates a non-empty string of printable ASCII characters, max 64 chars.
static rc::Gen<std::string> genAsciiString() {
    return rc::gen::suchThat(
        rc::gen::resize(64, rc::gen::container<std::string>(
            rc::gen::map(rc::gen::inRange<uint8_t>(0x21, 0x7F),
                         [](uint8_t c) { return static_cast<char>(c); })
        )),
        [](const std::string& s) { return !s.empty(); }
    );
}

/// Generates an AttributeValue with STRING or NUMBER type.
static rc::Gen<AttributeValue> genAttributeValue() {
    return rc::gen::build<AttributeValue>(
        rc::gen::set(&AttributeValue::type,
            rc::gen::element(AttributeType::STRING, AttributeType::NUMBER)),
        rc::gen::set(&AttributeValue::value, genAsciiString())
    );
}

/// Generates an AttributeMap with up to 4 STRING or NUMBER typed values.
static rc::Gen<BTreeStore::AttributeMap> genAttributeMap() {
    return rc::gen::resize(4, rc::gen::container<BTreeStore::AttributeMap>(
        genAsciiString(),
        genAttributeValue()
    ));
}

// ===========================================================================
// Property tests
// ===========================================================================

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine, Property 5: Consistência put/get (last-write-wins)
// Valida: Requisitos 3.2, 3.3, 10.4
// ---------------------------------------------------------------------------

/**
 * @brief Two consecutive puts on the same key must result in get returning
 *        the attributes from the second (last) put — last-write-wins semantics.
 *
 * **Validates: Requirements 3.2, 3.3, 10.4**
 */
RC_GTEST_FIXTURE_PROP(BTreeTest, PutGetConsistency, ()) {
    const std::string pk     = *genAsciiString();
    const std::string sk     = *genAsciiString();
    const BTreeStore::AttributeMap first  = *genAttributeMap();
    const BTreeStore::AttributeMap second = *genAttributeMap();

    store_->put(pk, sk, first);
    store_->put(pk, sk, second);

    const auto result = store_->get(pk, sk);

    RC_ASSERT(result.has_value());
    RC_ASSERT(result->found == true);
    RC_ASSERT(result->attributes == second);
    RC_ASSERT(result->partitionKey == pk);
    RC_ASSERT(result->sortKey == sk);
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine, Property 6: GetItem para chave inexistente retorna found=false
// Valida: Requisitos 3.4
// ---------------------------------------------------------------------------

/**
 * @brief For any (pk, sk) that was never inserted, get() must return nullopt.
 *
 * **Validates: Requirements 3.4**
 */
RC_GTEST_FIXTURE_PROP(BTreeTest, GetNonExistentReturnsNotFound, ()) {
    const std::string pk = *genAsciiString();
    const std::string sk = *genAsciiString();

    // Store is fresh per test — nothing has been inserted
    const auto result = store_->get(pk, sk);

    RC_ASSERT(!result.has_value());
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine, Property 7: DeleteItem remove item e é idempotente
// Valida: Requisitos 3.5
// ---------------------------------------------------------------------------

/**
 * @brief After put then remove, get() must return nullopt. A second remove
 *        on the same key must also succeed without throwing.
 *
 * **Validates: Requirements 3.5**
 */
RC_GTEST_FIXTURE_PROP(BTreeTest, DeleteItemIsIdempotent, ()) {
    const std::string pk   = *genAsciiString();
    const std::string sk   = *genAsciiString();
    const BTreeStore::AttributeMap attrs = *genAttributeMap();

    store_->put(pk, sk, attrs);
    store_->remove(pk, sk);

    RC_ASSERT(!store_->get(pk, sk).has_value());

    // Second remove must not throw and item must still be absent
    store_->remove(pk, sk);

    RC_ASSERT(!store_->get(pk, sk).has_value());
}

// ---------------------------------------------------------------------------
// Feature: cpp-storage-engine, Property 8: RangeScan retorna itens corretos e ordenados
// Valida: Requisitos 3.6, 3.7
// ---------------------------------------------------------------------------

/**
 * @brief For any partition with a set of items and any [startKey, endKey] range,
 *        rangeScan must return results ordered by sortKey ascending, containing
 *        exactly the items within the range.
 *
 * **Validates: Requirements 3.6, 3.7**
 */
RC_GTEST_FIXTURE_PROP(BTreeTest, RangeScanCorrectAndOrdered, ()) {
    const std::string pk = *genAsciiString();

    using SortKeyAttrsPair = std::pair<std::string, BTreeStore::AttributeMap>;
    const auto pairs = *rc::gen::resize(8, rc::gen::container<std::vector<SortKeyAttrsPair>>(
        rc::gen::map(
            rc::gen::pair(genAsciiString(), genAttributeMap()),
            [](std::pair<std::string, BTreeStore::AttributeMap> p) {
                return SortKeyAttrsPair{std::move(p.first), std::move(p.second)};
            }
        )
    ));

    for (const auto& [sk, attrs] : pairs) {
        store_->put(pk, sk, attrs);
    }

    // Collect unique sort keys actually stored
    std::vector<std::string> storedKeys;
    for (const auto& [sk, attrs] : pairs) {
        storedKeys.push_back(sk);
    }
    std::sort(storedKeys.begin(), storedKeys.end());
    storedKeys.erase(std::unique(storedKeys.begin(), storedKeys.end()), storedKeys.end());

    const std::string startKey = *genAsciiString();
    const bool bounded         = *rc::gen::arbitrary<bool>();
    const std::string endKey   = bounded ? *genAsciiString() : "";

    const auto results = store_->rangeScan(pk, startKey, endKey);

    // Results must be ordered by sortKey ascending
    for (std::size_t i = 1; i < results.size(); ++i) {
        RC_ASSERT(results[i - 1].sortKey <= results[i].sortKey);
    }

    // All results must have sortKey >= startKey
    for (const auto& item : results) {
        RC_ASSERT(item.sortKey >= startKey);
    }

    // If endKey non-empty, all results must have sortKey <= endKey
    if (!endKey.empty()) {
        for (const auto& item : results) {
            RC_ASSERT(item.sortKey <= endKey);
        }
    }

    // Every stored key in range must appear in results
    for (const auto& sk : storedKeys) {
        bool inRange = (sk >= startKey) && (endKey.empty() || sk <= endKey);
        if (inRange) {
            bool found = std::any_of(results.begin(), results.end(),
                [&sk](const ItemResult& r) { return r.sortKey == sk; });
            RC_ASSERT(found);
        }
    }

    // No result must be outside the range
    for (const auto& item : results) {
        bool inRange = (item.sortKey >= startKey) &&
                       (endKey.empty() || item.sortKey <= endKey);
        RC_ASSERT(inRange);
    }
}

// ===========================================================================
// Unit tests
// ===========================================================================

TEST_F(BTreeTest, PutAndGetSpecificItem) {
    BTreeStore::AttributeMap attrs;
    attrs["name"] = AttributeValue{AttributeType::STRING, "Alice"};
    attrs["age"]  = AttributeValue{AttributeType::NUMBER, "30"};

    store_->put("user-1", "profile", attrs);

    const auto result = store_->get("user-1", "profile");
    ASSERT_TRUE(result.has_value());
    EXPECT_TRUE(result->found);
    EXPECT_EQ(result->partitionKey, "user-1");
    EXPECT_EQ(result->sortKey, "profile");
    EXPECT_EQ(result->attributes, attrs);
}

TEST_F(BTreeTest, GetNonExistentKeyReturnsFalse) {
    const auto result = store_->get("no-such-pk", "no-such-sk");
    EXPECT_FALSE(result.has_value());
}

TEST_F(BTreeTest, DeleteNonExistentKeySucceeds) {
    EXPECT_NO_THROW(store_->remove("ghost-pk", "ghost-sk"));
}

TEST_F(BTreeTest, RangeScanEmptyPartitionReturnsEmpty) {
    const auto results = store_->rangeScan("empty-partition", "a", "z");
    EXPECT_TRUE(results.empty());
}

TEST_F(BTreeTest, RangeScanWithEmptyEndKeyReturnsAllFromStart) {
    BTreeStore::AttributeMap attrs;
    attrs["v"] = AttributeValue{AttributeType::STRING, "val"};

    store_->put("pk", "a", attrs);
    store_->put("pk", "b", attrs);
    store_->put("pk", "c", attrs);
    store_->put("pk", "d", attrs);

    const auto results = store_->rangeScan("pk", "b", "");

    ASSERT_EQ(results.size(), 3u);
    EXPECT_EQ(results[0].sortKey, "b");
    EXPECT_EQ(results[1].sortKey, "c");
    EXPECT_EQ(results[2].sortKey, "d");
}

TEST_F(BTreeTest, SortKeyEmptyStringStoredAndRetrievable) {
    BTreeStore::AttributeMap attrs;
    attrs["flag"] = AttributeValue{AttributeType::STRING, "true"};

    store_->put("pk-no-sk", "", attrs);

    const auto result = store_->get("pk-no-sk", "");
    ASSERT_TRUE(result.has_value());
    EXPECT_TRUE(result->found);
    EXPECT_EQ(result->sortKey, "");
    EXPECT_EQ(result->attributes, attrs);
}

TEST_F(BTreeTest, PutOverwritesExistingItem) {
    BTreeStore::AttributeMap first;
    first["x"] = AttributeValue{AttributeType::STRING, "old"};

    BTreeStore::AttributeMap second;
    second["x"] = AttributeValue{AttributeType::STRING, "new"};

    store_->put("pk", "sk", first);
    store_->put("pk", "sk", second);

    const auto result = store_->get("pk", "sk");
    ASSERT_TRUE(result.has_value());
    EXPECT_EQ(result->attributes, second);
}

TEST_F(BTreeTest, ClearResetsStore) {
    BTreeStore::AttributeMap attrs;
    attrs["k"] = AttributeValue{AttributeType::STRING, "v"};

    store_->put("pk", "sk", attrs);
    store_->clear();

    EXPECT_FALSE(store_->get("pk", "sk").has_value());
}

TEST_F(BTreeTest, SerializeDeserializeRoundTrip) {
    BTreeStore::AttributeMap attrs;
    attrs["name"] = AttributeValue{AttributeType::STRING, "Bob"};

    store_->put("p1", "s1", attrs);
    store_->put("p1", "s2", attrs);

    const std::string snapshot = store_->serialize();

    // Clear and restore into the same store
    store_->clear();
    store_->deserialize(snapshot);

    const auto r1 = store_->get("p1", "s1");
    const auto r2 = store_->get("p1", "s2");

    ASSERT_TRUE(r1.has_value());
    ASSERT_TRUE(r2.has_value());
    EXPECT_EQ(r1->attributes, attrs);
    EXPECT_EQ(r2->attributes, attrs);
}
