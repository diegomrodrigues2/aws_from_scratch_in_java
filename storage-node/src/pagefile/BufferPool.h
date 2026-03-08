#pragma once

#include "Page.h"
#include "PageManager.h"
#include <list>
#include <memory>
#include <shared_mutex>
#include <unordered_map>

/**
 * @file BufferPool.h
 * @brief Cache LRU de páginas com suporte a dirty tracking e flush.
 *
 * Mantém até `capacity` páginas em memória. Em cache miss, lê do PageManager.
 * Na evicção de página dirty, faz flush antes de remover. Thread-safe via
 * std::shared_mutex (leituras concorrentes permitidas).
 */
class BufferPool {
public:
    /**
     * @brief Constrói o BufferPool com o PageManager de backing store.
     * @param pageManager Backing store para I/O de páginas.
     * @param capacity Número máximo de páginas no cache (padrão: 256).
     */
    explicit BufferPool(std::shared_ptr<PageManager> pageManager,
                        std::size_t capacity = 256);

    /**
     * @brief Retorna a página do cache (hit) ou do disco (miss).
     *
     * Em cache hit, atualiza a ordem LRU. Em cache miss, lê via PageManager
     * e insere no cache, evictando o LRU se necessário.
     *
     * @param pageId Identificador da página.
     * @return Página solicitada.
     */
    Page getPage(uint64_t pageId);

    /**
     * @brief Marca uma página como dirty (modificada em memória).
     *
     * No-op se a página não estiver no cache.
     *
     * @param pageId Identificador da página a marcar.
     */
    void markDirty(uint64_t pageId);

    /**
     * @brief Escreve todas as páginas dirty no PageManager.
     *
     * Após o flush, as páginas são marcadas como não-dirty.
     */
    void flushAll();

    /**
     * @brief Evicta a página LRU do cache.
     *
     * Se a página for dirty, faz flush via PageManager antes de remover.
     * No-op se o cache estiver vazio.
     */
    void evict();

    /**
     * @brief Retorna o número atual de páginas no cache.
     * @return Número de páginas em cache.
     */
    std::size_t cacheSize() const;

    /**
     * @brief Retorna o número de páginas dirty no cache.
     * @return Número de páginas marcadas como dirty.
     */
    std::size_t dirtyCount() const;

private:
    struct CacheEntry {
        Page page;
        bool dirty = false;
    };

    std::shared_ptr<PageManager> pageManager_;
    std::size_t capacity_;

    /// LRU tracking: front = mais recente, back = menos recente (candidato a evicção)
    std::list<uint64_t> lruList_;
    std::unordered_map<uint64_t,
        std::pair<CacheEntry, std::list<uint64_t>::iterator>> cache_;

    mutable std::shared_mutex mutex_;

    /**
     * @brief Evicta a página LRU. Assume que o write lock já está adquirido.
     *
     * Se a página for dirty, faz flush antes de remover. No-op se vazio.
     */
    void evictLocked();

    /**
     * @brief Insere uma página no cache. Assume que o write lock já está adquirido.
     *
     * Evicta o LRU via evictLocked() se o cache estiver cheio.
     *
     * @param page Página a inserir.
     */
    void insertIntoCache(const Page& page);

    /**
     * @brief Move pageId para o início da lista LRU. Assume write lock adquirido.
     * @param pageId Identificador da página a promover.
     */
    void touchLru(uint64_t pageId);
};
