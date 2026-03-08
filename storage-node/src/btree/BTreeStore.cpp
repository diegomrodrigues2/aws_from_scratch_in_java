#include "btree/BTreeStore.h"
#include "storage_node.pb.h"

#include <algorithm>
#include <cstring>
#include <shared_mutex>
#include <stdexcept>

// ===========================================================================
// Internal page layout helpers
// ===========================================================================

/**
 * @brief A single entry in a LeafPage.
 */
struct LeafEntry {
    std::string key;    ///< compositeKey = partitionKey + '\x00' + sortKey
    std::string value;  ///< Protobuf-serialized ItemResultProto bytes
};

/**
 * @brief Reads all entries from a LeafPage's data area.
 *
 * Binary layout:
 *   [4 bytes: entry count N]
 *   For each entry:
 *     [4 bytes: key length]  [key bytes]
 *     [4 bytes: val length]  [val bytes]
 */
static std::vector<LeafEntry> readLeafEntries(const Page& page) {
    const uint8_t* src = page.data.data();
    const uint8_t* end = src + page.header.dataSize;

    if (page.header.dataSize < 4) {
        return {};
    }

    uint32_t count = 0;
    std::memcpy(&count, src, 4);
    src += 4;

    std::vector<LeafEntry> entries;
    entries.reserve(count);

    for (uint32_t i = 0; i < count && src < end; ++i) {
        if (src + 4 > end) break;
        uint32_t keyLen = 0;
        std::memcpy(&keyLen, src, 4);
        src += 4;

        if (src + keyLen > end) break;
        std::string key(reinterpret_cast<const char*>(src), keyLen);
        src += keyLen;

        if (src + 4 > end) break;
        uint32_t valLen = 0;
        std::memcpy(&valLen, src, 4);
        src += 4;

        if (src + valLen > end) break;
        std::string value(reinterpret_cast<const char*>(src), valLen);
        src += valLen;

        entries.push_back({std::move(key), std::move(value)});
    }

    return entries;
}

/**
 * @brief Writes entries into a LeafPage's data area.
 * Asserts that the data fits within the page boundary.
 */
static void writeLeafEntries(Page& page, const std::vector<LeafEntry>& entries) {
    page.data.fill(0);
    uint8_t* const base = page.data.data();
    uint8_t* const limit = base + page.data.size();
    uint8_t* dst = base;

    uint32_t count = static_cast<uint32_t>(entries.size());
    if (dst + 4 > limit) return;
    std::memcpy(dst, &count, 4);
    dst += 4;

    for (const auto& e : entries) {
        uint32_t keyLen = static_cast<uint32_t>(e.key.size());
        uint32_t valLen = static_cast<uint32_t>(e.value.size());

        // Bounds check: 4+keyLen+4+valLen must fit
        if (dst + 4 + keyLen + 4 + valLen > limit) break;

        std::memcpy(dst, &keyLen, 4);
        dst += 4;
        std::memcpy(dst, e.key.data(), keyLen);
        dst += keyLen;

        std::memcpy(dst, &valLen, 4);
        dst += 4;
        std::memcpy(dst, e.value.data(), valLen);
        dst += valLen;
    }

    page.header.dataSize = static_cast<uint32_t>(dst - base);
}

/// Returns the serialized byte size of a list of LeafEntries (including 4-byte count header).
static std::size_t leafEntriesSize(const std::vector<LeafEntry>& entries) {
    std::size_t size = 4;  // count field
    for (const auto& e : entries) {
        size += 4 + e.key.size() + 4 + e.value.size();
    }
    return size;
}

static constexpr std::size_t LEAF_DATA_CAPACITY =
    PAGE_SIZE - sizeof(PageHeader);  // bytes available in page.data

/**
 * @brief Represents an InternalPage node.
 *
 * Binary layout:
 *   [4 bytes: child count N]
 *   [8 bytes: child[0] PageId]
 *   For i in 1..N-1:
 *     [4 bytes: separator key length]  [separator key bytes]
 *     [8 bytes: child[i] PageId]
 */
struct InternalNode {
    uint64_t firstChild = INVALID_PAGE_ID;
    struct Entry {
        std::string separatorKey;
        uint64_t    childPageId = INVALID_PAGE_ID;
    };
    std::vector<Entry> entries;  ///< entries[i].separatorKey separates child[i] from child[i+1]
};

static InternalNode readInternalNode(const Page& page) {
    const uint8_t* src = page.data.data();
    const uint8_t* end = src + page.header.dataSize;

    InternalNode node;
    if (page.header.dataSize < 4) return node;

    uint32_t childCount = 0;
    std::memcpy(&childCount, src, 4);
    src += 4;

    if (childCount == 0 || src + 8 > end) return node;

    std::memcpy(&node.firstChild, src, 8);
    src += 8;

    for (uint32_t i = 1; i < childCount && src < end; ++i) {
        if (src + 4 > end) break;
        uint32_t sepLen = 0;
        std::memcpy(&sepLen, src, 4);
        src += 4;

        if (src + sepLen > end) break;
        std::string sep(reinterpret_cast<const char*>(src), sepLen);
        src += sepLen;

        if (src + 8 > end) break;
        uint64_t childId = INVALID_PAGE_ID;
        std::memcpy(&childId, src, 8);
        src += 8;

        node.entries.push_back({std::move(sep), childId});
    }

    return node;
}

static void writeInternalNode(Page& page, const InternalNode& node) {
    page.data.fill(0);
    uint8_t* dst = page.data.data();

    uint32_t childCount = static_cast<uint32_t>(1 + node.entries.size());
    std::memcpy(dst, &childCount, 4);
    dst += 4;

    std::memcpy(dst, &node.firstChild, 8);
    dst += 8;

    for (const auto& e : node.entries) {
        uint32_t sepLen = static_cast<uint32_t>(e.separatorKey.size());
        std::memcpy(dst, &sepLen, 4);
        dst += 4;
        std::memcpy(dst, e.separatorKey.data(), sepLen);
        dst += sepLen;
        std::memcpy(dst, &e.childPageId, 8);
        dst += 8;
    }

    page.header.dataSize = static_cast<uint32_t>(dst - page.data.data());
}

// ===========================================================================
// Attribute serialization helpers
// ===========================================================================

static storagenode::AttributeValueProto attrToProto(const AttributeValue& av) {
    storagenode::AttributeValueProto proto;
    switch (av.type) {
        case AttributeType::STRING:
            proto.set_type(storagenode::AttributeType::STRING); break;
        case AttributeType::NUMBER:
            proto.set_type(storagenode::AttributeType::NUMBER); break;
        case AttributeType::BINARY:
            proto.set_type(storagenode::AttributeType::BINARY); break;
    }
    proto.set_value(av.value);
    return proto;
}

static AttributeValue attrFromProto(const storagenode::AttributeValueProto& proto) {
    AttributeValue av;
    switch (proto.type()) {
        case storagenode::AttributeType::NUMBER:
            av.type = AttributeType::NUMBER; break;
        case storagenode::AttributeType::BINARY:
            av.type = AttributeType::BINARY; break;
        default:
            av.type = AttributeType::STRING; break;
    }
    av.value = proto.value();
    return av;
}

// ===========================================================================
// BTreeStore — public API
// ===========================================================================

BTreeStore::BTreeStore(std::shared_ptr<PageManager> pageManager,
                       std::shared_ptr<BufferPool> bufferPool)
    : pageManager_(std::move(pageManager))
    , bufferPool_(std::move(bufferPool)) {}

// ---------------------------------------------------------------------------
// put
// ---------------------------------------------------------------------------

void BTreeStore::put(const std::string& partitionKey,
                     const std::string& sortKey,
                     const AttributeMap& attributes) {
    std::unique_lock lock(mutex_);

    const std::string ck    = makeCompositeKey(partitionKey, sortKey);
    const std::string value = serializeAttributes(attributes);

    PageFileHeader hdr = pageManager_->readHeader();

    if (hdr.rootPageId == INVALID_PAGE_ID) {
        // Tree is empty: allocate first LeafPage and set as root.
        uint64_t leafId = pageManager_->allocatePage(PageType::LEAF);

        Page leaf{};
        leaf.header.pageId   = leafId;
        leaf.header.type     = PageType::LEAF;
        leaf.header.dataSize = 0;
        leaf.data.fill(0);

        writeLeafEntries(leaf, {{ck, value}});
        pageManager_->writePage(leaf);

        hdr.rootPageId = leafId;
        pageManager_->writeHeader(hdr);
        return;
    }

    uint64_t leafId = findLeafPage(ck);
    if (leafId == INVALID_PAGE_ID) {
        leafId = hdr.rootPageId;
    }

    insertIntoLeaf(leafId, ck, value);
}

// ---------------------------------------------------------------------------
// get
// ---------------------------------------------------------------------------

std::optional<ItemResult> BTreeStore::get(const std::string& partitionKey,
                                           const std::string& sortKey) const {
    std::shared_lock lock(mutex_);

    PageFileHeader hdr = pageManager_->readHeader();
    if (hdr.rootPageId == INVALID_PAGE_ID) {
        return std::nullopt;
    }

    const std::string ck = makeCompositeKey(partitionKey, sortKey);
    uint64_t leafId = findLeafPage(ck);
    if (leafId == INVALID_PAGE_ID) {
        return std::nullopt;
    }

    Page leaf = pageManager_->readPage(leafId);
    auto entries = readLeafEntries(leaf);

    for (const auto& e : entries) {
        if (e.key == ck) {
            AttributeMap attrs = deserializeAttributes(e.value);
            return ItemResult{partitionKey, sortKey, std::move(attrs), true};
        }
    }

    return std::nullopt;
}

// ---------------------------------------------------------------------------
// remove
// ---------------------------------------------------------------------------

void BTreeStore::remove(const std::string& partitionKey,
                        const std::string& sortKey) {
    std::unique_lock lock(mutex_);

    PageFileHeader hdr = pageManager_->readHeader();
    if (hdr.rootPageId == INVALID_PAGE_ID) {
        return;
    }

    const std::string ck = makeCompositeKey(partitionKey, sortKey);
    uint64_t leafId = findLeafPage(ck);
    if (leafId == INVALID_PAGE_ID) {
        return;
    }

    Page leaf = pageManager_->readPage(leafId);
    auto entries = readLeafEntries(leaf);

    auto it = std::find_if(entries.begin(), entries.end(),
        [&ck](const LeafEntry& e) { return e.key == ck; });

    if (it == entries.end()) {
        return;  // key not found — no-op
    }

    entries.erase(it);
    writeLeafEntries(leaf, entries);
    pageManager_->writePage(leaf);
}

// ---------------------------------------------------------------------------
// rangeScan
// ---------------------------------------------------------------------------

std::vector<ItemResult> BTreeStore::rangeScan(const std::string& partitionKey,
                                               const std::string& startKey,
                                               const std::string& endKey) const {
    std::shared_lock lock(mutex_);

    PageFileHeader hdr = pageManager_->readHeader();
    if (hdr.rootPageId == INVALID_PAGE_ID) {
        return {};
    }

    const std::string startCk = makeCompositeKey(partitionKey, startKey);
    const std::string endCk   = endKey.empty()
        ? makeCompositeKey(partitionKey, "\xFF\xFF\xFF\xFF")
        : makeCompositeKey(partitionKey, endKey);

    // Collect all leaf page IDs to scan
    std::vector<uint64_t> leafIds;

    Page root = pageManager_->readPage(hdr.rootPageId);
    if (root.header.type == PageType::LEAF) {
        leafIds.push_back(hdr.rootPageId);
    } else if (root.header.type == PageType::INTERNAL) {
        InternalNode node = readInternalNode(root);
        leafIds.push_back(node.firstChild);
        for (const auto& e : node.entries) {
            leafIds.push_back(e.childPageId);
        }
    }

    std::vector<ItemResult> results;

    for (uint64_t leafId : leafIds) {
        if (leafId == INVALID_PAGE_ID) continue;

        Page leaf = pageManager_->readPage(leafId);
        auto entries = readLeafEntries(leaf);

        for (const auto& e : entries) {
            if (e.key < startCk) continue;
            if (!endKey.empty() && e.key > endCk) continue;

            // Check that the entry belongs to this partition
            auto [pk, sk] = splitCompositeKey(e.key);
            if (pk != partitionKey) continue;

            // Check sort key bounds
            if (sk < startKey) continue;
            if (!endKey.empty() && sk > endKey) continue;

            AttributeMap attrs = deserializeAttributes(e.value);
            results.push_back({pk, sk, std::move(attrs), true});
        }
    }

    // Sort by sortKey ascending
    std::sort(results.begin(), results.end(),
        [](const ItemResult& a, const ItemResult& b) {
            return a.sortKey < b.sortKey;
        });

    return results;
}

// ---------------------------------------------------------------------------
// clear
// ---------------------------------------------------------------------------

void BTreeStore::clear() {
    std::unique_lock lock(mutex_);

    PageFileHeader hdr{};
    hdr.formatVersion = 1;
    hdr.rootPageId    = INVALID_PAGE_ID;
    hdr.totalPages    = 1;
    hdr.freeList      = {};

    pageManager_->writeHeader(hdr);
}

// ---------------------------------------------------------------------------
// serialize / deserialize
// ---------------------------------------------------------------------------

std::string BTreeStore::serialize() const {
    std::shared_lock lock(mutex_);

    storagenode::RangeScanResponse response;

    PageFileHeader hdr = pageManager_->readHeader();
    if (hdr.rootPageId == INVALID_PAGE_ID) {
        return response.SerializeAsString();
    }

    // Collect all leaf pages
    std::vector<uint64_t> leafIds;
    Page root = pageManager_->readPage(hdr.rootPageId);

    if (root.header.type == PageType::LEAF) {
        leafIds.push_back(hdr.rootPageId);
    } else if (root.header.type == PageType::INTERNAL) {
        InternalNode node = readInternalNode(root);
        leafIds.push_back(node.firstChild);
        for (const auto& e : node.entries) {
            leafIds.push_back(e.childPageId);
        }
    }

    for (uint64_t leafId : leafIds) {
        if (leafId == INVALID_PAGE_ID) continue;

        Page leaf = pageManager_->readPage(leafId);
        auto entries = readLeafEntries(leaf);

        for (const auto& e : entries) {
            auto [pk, sk] = splitCompositeKey(e.key);
            AttributeMap attrs = deserializeAttributes(e.value);

            auto* item = response.add_results();
            item->set_partition_key(pk);
            item->set_sort_key(sk);
            item->set_found(true);
            for (const auto& [name, val] : attrs) {
                (*item->mutable_attributes())[name] = attrToProto(val);
            }
        }
    }

    return response.SerializeAsString();
}

void BTreeStore::deserialize(const std::string& data) {
    storagenode::RangeScanResponse response;
    if (!response.ParseFromString(data)) {
        throw std::runtime_error("BTreeStore::deserialize: failed to parse snapshot");
    }

    // Clear existing data
    {
        PageFileHeader hdr{};
        hdr.formatVersion = 1;
        hdr.rootPageId    = INVALID_PAGE_ID;
        hdr.totalPages    = 1;
        hdr.freeList      = {};
        pageManager_->writeHeader(hdr);
    }

    // Re-insert all items (lock is NOT held here — put() acquires it)
    for (const auto& item : response.results()) {
        AttributeMap attrs;
        for (const auto& [name, val] : item.attributes()) {
            attrs[name] = attrFromProto(val);
        }
        // Release shared lock temporarily to call put() which needs unique lock
        // We call the internal logic directly to avoid deadlock
        const std::string ck    = makeCompositeKey(item.partition_key(), item.sort_key());
        const std::string value = serializeAttributes(attrs);

        PageFileHeader hdr = pageManager_->readHeader();

        if (hdr.rootPageId == INVALID_PAGE_ID) {
            uint64_t leafId = pageManager_->allocatePage(PageType::LEAF);
            Page leaf{};
            leaf.header.pageId   = leafId;
            leaf.header.type     = PageType::LEAF;
            leaf.header.dataSize = 0;
            leaf.data.fill(0);
            writeLeafEntries(leaf, {{ck, value}});
            pageManager_->writePage(leaf);
            hdr.rootPageId = leafId;
            pageManager_->writeHeader(hdr);
        } else {
            uint64_t leafId = findLeafPage(ck);
            if (leafId == INVALID_PAGE_ID) leafId = hdr.rootPageId;
            insertIntoLeaf(leafId, ck, value);
        }
    }
}

// ===========================================================================
// Private helpers
// ===========================================================================

std::string BTreeStore::makeCompositeKey(const std::string& pk, const std::string& sk) {
    return pk + '\x00' + sk;
}

std::pair<std::string, std::string> BTreeStore::splitCompositeKey(const std::string& ck) {
    auto pos = ck.find('\x00');
    if (pos == std::string::npos) {
        return {ck, ""};
    }
    return {ck.substr(0, pos), ck.substr(pos + 1)};
}

uint64_t BTreeStore::findLeafPage(const std::string& compositeKey) const {
    PageFileHeader hdr = pageManager_->readHeader();
    if (hdr.rootPageId == INVALID_PAGE_ID) {
        return INVALID_PAGE_ID;
    }

    Page root = pageManager_->readPage(hdr.rootPageId);

    if (root.header.type == PageType::LEAF) {
        return hdr.rootPageId;
    }

    if (root.header.type != PageType::INTERNAL) {
        return INVALID_PAGE_ID;
    }

    // Navigate InternalPage: find the correct child
    InternalNode node = readInternalNode(root);
    uint64_t childId = node.firstChild;

    for (const auto& e : node.entries) {
        if (compositeKey < e.separatorKey) {
            break;
        }
        childId = e.childPageId;
    }

    return childId;
}

void BTreeStore::insertIntoLeaf(uint64_t leafPageId, const std::string& key,
                                const std::string& value) {
    Page leaf = pageManager_->readPage(leafPageId);
    auto entries = readLeafEntries(leaf);

    // Update existing entry or insert new one (sorted)
    auto it = std::find_if(entries.begin(), entries.end(),
        [&key](const LeafEntry& e) { return e.key == key; });

    if (it != entries.end()) {
        it->value = value;
    } else {
        auto pos = std::lower_bound(entries.begin(), entries.end(), key,
            [](const LeafEntry& e, const std::string& k) { return e.key < k; });
        entries.insert(pos, {key, value});
    }

    if (entries.size() > 1 &&
        (entries.size() > MAX_LEAF_ENTRIES ||
         leafEntriesSize(entries) > LEAF_DATA_CAPACITY)) {
        splitLeafAndInsert(leafPageId, key, value);
        return;
    }

    writeLeafEntries(leaf, entries);
    pageManager_->writePage(leaf);
}

void BTreeStore::splitLeafAndInsert(uint64_t leafPageId, const std::string& key,
                                    const std::string& value) {
    Page leaf = pageManager_->readPage(leafPageId);
    auto entries = readLeafEntries(leaf);

    // Ensure the new key/value is in the entries list
    auto it = std::find_if(entries.begin(), entries.end(),
        [&key](const LeafEntry& e) { return e.key == key; });
    if (it == entries.end()) {
        auto pos = std::lower_bound(entries.begin(), entries.end(), key,
            [](const LeafEntry& e, const std::string& k) { return e.key < k; });
        entries.insert(pos, {key, value});
    } else {
        it->value = value;
    }

    // Split: left half stays, right half goes to new page
    std::size_t mid = entries.size() / 2;
    std::vector<LeafEntry> leftEntries(entries.begin(), entries.begin() + mid);
    std::vector<LeafEntry> rightEntries(entries.begin() + mid, entries.end());
    const std::string separatorKey = rightEntries.front().key;

    // Write left leaf (reuse existing page)
    writeLeafEntries(leaf, leftEntries);
    pageManager_->writePage(leaf);

    // Allocate and write right leaf
    uint64_t rightId = pageManager_->allocatePage(PageType::LEAF);
    Page rightLeaf{};
    rightLeaf.header.pageId   = rightId;
    rightLeaf.header.type     = PageType::LEAF;
    rightLeaf.header.dataSize = 0;
    rightLeaf.data.fill(0);
    writeLeafEntries(rightLeaf, rightEntries);
    pageManager_->writePage(rightLeaf);

    // Update tree structure
    PageFileHeader hdr = pageManager_->readHeader();

    if (hdr.rootPageId == leafPageId) {
        // Root was the leaf: create new InternalPage as root
        uint64_t internalId = pageManager_->allocatePage(PageType::INTERNAL);
        Page internalPage{};
        internalPage.header.pageId   = internalId;
        internalPage.header.type     = PageType::INTERNAL;
        internalPage.header.dataSize = 0;
        internalPage.data.fill(0);

        InternalNode node;
        node.firstChild = leafPageId;
        node.entries.push_back({separatorKey, rightId});
        writeInternalNode(internalPage, node);
        pageManager_->writePage(internalPage);

        hdr.rootPageId = internalId;
        pageManager_->writeHeader(hdr);
    } else {
        // Root is InternalPage: add new child to it
        Page root = pageManager_->readPage(hdr.rootPageId);
        InternalNode node = readInternalNode(root);

        auto pos = std::lower_bound(node.entries.begin(), node.entries.end(),
            separatorKey,
            [](const InternalNode::Entry& e, const std::string& k) {
                return e.separatorKey < k;
            });
        node.entries.insert(pos, {separatorKey, rightId});

        writeInternalNode(root, node);
        pageManager_->writePage(root);
    }
}

std::string BTreeStore::serializeAttributes(const AttributeMap& attrs) {
    storagenode::ItemResultProto proto;
    proto.set_found(true);
    for (const auto& [name, val] : attrs) {
        (*proto.mutable_attributes())[name] = attrToProto(val);
    }
    return proto.SerializeAsString();
}

BTreeStore::AttributeMap BTreeStore::deserializeAttributes(const std::string& data) {
    storagenode::ItemResultProto proto;
    if (!proto.ParseFromString(data)) {
        return {};
    }
    AttributeMap attrs;
    for (const auto& [name, val] : proto.attributes()) {
        attrs[name] = attrFromProto(val);
    }
    return attrs;
}
