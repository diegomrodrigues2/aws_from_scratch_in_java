#include "PageManager.h"

#include <fcntl.h>
#include <unistd.h>
#include <zlib.h>

#include <cstring>
#include <stdexcept>
#include <string>

// -------------------------------------------------------------------------
// Constructor / Destructor
// -------------------------------------------------------------------------

PageManager::PageManager(const std::string& dataDir)
    : filePath_(dataDir + "/btree.db"), fd_(-1) {

    fd_ = ::open(filePath_.c_str(), O_RDWR | O_CREAT, 0644);
    if (fd_ < 0) {
        throw std::runtime_error("PageManager: cannot open file: " + filePath_);
    }

    // If the file is new (empty), write the initial PageFileHeader at PageId 0.
    off_t size = ::lseek(fd_, 0, SEEK_END);
    if (size == 0) {
        PageFileHeader initial{};
        initial.formatVersion = 1;
        initial.rootPageId    = INVALID_PAGE_ID;
        initial.totalPages    = 1;
        initial.freeList      = {};

        Page headerPage = serializeHeader(initial);
        headerPage.header.crc32 = calculateCrc32(headerPage);
        writePageRaw(headerPage);
    }
}

PageManager::~PageManager() {
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
}

// -------------------------------------------------------------------------
// Public API
// -------------------------------------------------------------------------

uint64_t PageManager::allocatePage(PageType type) {
    std::lock_guard<std::mutex> lock(mutex_);

    PageFileHeader hdr = deserializeHeader(readPageRaw(0));

    uint64_t newPageId{};

    if (!hdr.freeList.empty()) {
        // Reuse a page from the FreeList.
        newPageId = hdr.freeList.back();
        hdr.freeList.pop_back();
    } else {
        // Extend the file with a new page at the end.
        newPageId = hdr.totalPages;
        hdr.totalPages++;

        // Write a blank page to extend the file.
        Page blank{};
        blank.header.pageId   = newPageId;
        blank.header.type     = type;
        blank.header.dataSize = 0;
        blank.data.fill(0);
        blank.header.crc32 = calculateCrc32(blank);
        writePageRaw(blank);
    }

    // Persist the updated header.
    Page headerPage = serializeHeader(hdr);
    headerPage.header.crc32 = calculateCrc32(headerPage);
    writePageRaw(headerPage);

    return newPageId;
}

Page PageManager::readPage(uint64_t pageId) const {
    std::lock_guard<std::mutex> lock(mutex_);

    Page page = readPageRaw(pageId);

    uint32_t stored   = page.header.crc32;
    uint32_t computed = calculateCrc32(page);

    if (stored != computed) {
        throw std::runtime_error(
            "DATA_LOSS: page " + std::to_string(pageId) + " corrupted");
    }

    return page;
}

void PageManager::writePage(const Page& page) {
    std::lock_guard<std::mutex> lock(mutex_);

    Page copy = page;
    copy.header.crc32 = calculateCrc32(copy);
    writePageRaw(copy);
}

void PageManager::freePage(uint64_t pageId) {
    std::lock_guard<std::mutex> lock(mutex_);

    PageFileHeader hdr = deserializeHeader(readPageRaw(0));
    hdr.freeList.push_back(pageId);

    // Overwrite the freed page with a blank FREE-type page.
    Page freePg{};
    freePg.header.pageId   = pageId;
    freePg.header.type     = PageType::FREE;
    freePg.header.dataSize = 0;
    freePg.data.fill(0);
    freePg.header.crc32 = calculateCrc32(freePg);
    writePageRaw(freePg);

    // Persist the updated header (includes fsync via writePageRaw).
    Page headerPage = serializeHeader(hdr);
    headerPage.header.crc32 = calculateCrc32(headerPage);
    writePageRaw(headerPage);
}

PageFileHeader PageManager::readHeader() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return deserializeHeader(readPageRaw(0));
}

void PageManager::writeHeader(const PageFileHeader& header) {
    std::lock_guard<std::mutex> lock(mutex_);

    Page headerPage = serializeHeader(header);
    headerPage.header.crc32 = calculateCrc32(headerPage);
    writePageRaw(headerPage);
}

int64_t PageManager::fileSizeBytes() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return static_cast<int64_t>(::lseek(fd_, 0, SEEK_END));
}

// -------------------------------------------------------------------------
// Private helpers
// -------------------------------------------------------------------------

uint32_t PageManager::calculateCrc32(const Page& page) {
    // Copy the page bytes into a buffer, zero out the crc32 field, then
    // compute CRC32 over the full PAGE_SIZE bytes.
    static_assert(sizeof(Page) == PAGE_SIZE,
                  "Page size mismatch — check struct layout");

    uint8_t buf[PAGE_SIZE];
    std::memcpy(buf, &page, PAGE_SIZE);

    // Offset of the crc32 field inside PageHeader:
    //   pageId (8) + type (4) = 12 bytes before crc32.
    constexpr std::size_t CRC_OFFSET = offsetof(PageHeader, crc32);
    std::memset(buf + CRC_OFFSET, 0, sizeof(uint32_t));

    uLong crc = ::crc32(0L, Z_NULL, 0);
    crc = ::crc32(crc, buf, static_cast<uInt>(PAGE_SIZE));
    return static_cast<uint32_t>(crc);
}

Page PageManager::readPageRaw(uint64_t pageId) const {
    off_t offset = static_cast<off_t>(pageId) * static_cast<off_t>(PAGE_SIZE);
    if (::lseek(fd_, offset, SEEK_SET) < 0) {
        throw std::runtime_error(
            "PageManager: lseek failed for page " + std::to_string(pageId));
    }

    Page page{};
    ssize_t bytesRead = ::read(fd_, &page, PAGE_SIZE);
    if (bytesRead != static_cast<ssize_t>(PAGE_SIZE)) {
        throw std::runtime_error(
            "PageManager: read failed for page " + std::to_string(pageId));
    }

    return page;
}

void PageManager::writePageRaw(const Page& page) {
    off_t offset = static_cast<off_t>(page.header.pageId) * static_cast<off_t>(PAGE_SIZE);
    if (::lseek(fd_, offset, SEEK_SET) < 0) {
        throw std::runtime_error(
            "PageManager: lseek failed for page " +
            std::to_string(page.header.pageId));
    }

    ssize_t written = ::write(fd_, &page, PAGE_SIZE);
    if (written != static_cast<ssize_t>(PAGE_SIZE)) {
        throw std::runtime_error(
            "PageManager: write failed for page " +
            std::to_string(page.header.pageId));
    }

    if (::fsync(fd_) != 0) {
        throw std::runtime_error(
            "PageManager: fsync failed for page " +
            std::to_string(page.header.pageId));
    }
}

Page PageManager::serializeHeader(const PageFileHeader& header) {
    Page page{};
    page.header.pageId   = 0;
    page.header.type     = PageType::HEADER;
    page.header.crc32    = 0;  // Will be computed by the caller.
    page.data.fill(0);

    uint8_t* dst = page.data.data();

    // [4 bytes] formatVersion
    std::memcpy(dst, &header.formatVersion, 4);
    dst += 4;

    // [8 bytes] rootPageId
    std::memcpy(dst, &header.rootPageId, 8);
    dst += 8;

    // [8 bytes] totalPages
    std::memcpy(dst, &header.totalPages, 8);
    dst += 8;

    // [8 bytes] freeList.size()
    uint64_t freeListSize = static_cast<uint64_t>(header.freeList.size());
    std::memcpy(dst, &freeListSize, 8);
    dst += 8;

    // [8 bytes each] freeList entries
    for (uint64_t id : header.freeList) {
        std::memcpy(dst, &id, 8);
        dst += 8;
    }

    uint32_t dataSize = static_cast<uint32_t>(
        4 + 8 + 8 + 8 + header.freeList.size() * 8);
    page.header.dataSize = dataSize;

    return page;
}

PageFileHeader PageManager::deserializeHeader(const Page& page) {
    PageFileHeader header{};

    const uint8_t* src = page.data.data();

    // [4 bytes] formatVersion
    std::memcpy(&header.formatVersion, src, 4);
    src += 4;

    // [8 bytes] rootPageId
    std::memcpy(&header.rootPageId, src, 8);
    src += 8;

    // [8 bytes] totalPages
    std::memcpy(&header.totalPages, src, 8);
    src += 8;

    // [8 bytes] freeList.size()
    uint64_t freeListSize = 0;
    std::memcpy(&freeListSize, src, 8);
    src += 8;

    // [8 bytes each] freeList entries
    header.freeList.reserve(freeListSize);
    for (uint64_t i = 0; i < freeListSize; ++i) {
        uint64_t id = 0;
        std::memcpy(&id, src, 8);
        src += 8;
        header.freeList.push_back(id);
    }

    return header;
}
