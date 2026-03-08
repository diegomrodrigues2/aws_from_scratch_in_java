#include "BufferPool.h"

BufferPool::BufferPool(std::shared_ptr<PageManager> pageManager,
                       std::size_t capacity)
    : pageManager_(std::move(pageManager))
    , capacity_(capacity)
{}

Page BufferPool::getPage(uint64_t pageId) {
    std::unique_lock lock(mutex_);

    auto it = cache_.find(pageId);
    if (it != cache_.end()) {
        touchLru(pageId);
        return it->second.first.page;
    }

    // Cache miss: lê do disco e insere no cache
    Page page = pageManager_->readPage(pageId);
    insertIntoCache(page);
    return page;
}

void BufferPool::markDirty(uint64_t pageId) {
    std::unique_lock lock(mutex_);

    auto it = cache_.find(pageId);
    if (it != cache_.end()) {
        it->second.first.dirty = true;
    }
}

void BufferPool::flushAll() {
    std::unique_lock lock(mutex_);

    for (auto& [pageId, entryAndIter] : cache_) {
        auto& [entry, iter] = entryAndIter;
        if (entry.dirty) {
            pageManager_->writePage(entry.page);
            entry.dirty = false;
        }
    }
}

void BufferPool::evict() {
    std::unique_lock lock(mutex_);
    evictLocked();
}

std::size_t BufferPool::cacheSize() const {
    std::shared_lock lock(mutex_);
    return cache_.size();
}

std::size_t BufferPool::dirtyCount() const {
    std::shared_lock lock(mutex_);

    std::size_t count = 0;
    for (const auto& [pageId, entryAndIter] : cache_) {
        if (entryAndIter.first.dirty) {
            ++count;
        }
    }
    return count;
}

// --- Private methods ---

void BufferPool::evictLocked() {
    if (cache_.empty()) {
        return;
    }

    uint64_t lruPageId = lruList_.back();
    auto it = cache_.find(lruPageId);

    if (it->second.first.dirty) {
        pageManager_->writePage(it->second.first.page);
    }

    lruList_.pop_back();
    cache_.erase(it);
}

void BufferPool::insertIntoCache(const Page& page) {
    if (cache_.size() >= capacity_) {
        evictLocked();
    }

    lruList_.push_front(page.header.pageId);
    cache_.emplace(page.header.pageId,
                   std::make_pair(CacheEntry{page, false}, lruList_.begin()));
}

void BufferPool::touchLru(uint64_t pageId) {
    auto it = cache_.find(pageId);
    if (it == cache_.end()) {
        return;
    }

    lruList_.erase(it->second.second);
    lruList_.push_front(pageId);
    it->second.second = lruList_.begin();
}
