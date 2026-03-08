#pragma once

#include "model/ItemResult.h"
#include "model/Types.h"
#include "pagefile/BufferPool.h"
#include "pagefile/PageManager.h"

#include <map>
#include <memory>
#include <optional>
#include <shared_mutex>
#include <string>
#include <vector>

/**
 * @file BTreeStore.h
 * @brief B-Tree persistida em disco via PageManager + BufferPool.
 *
 * Armazena itens como pares (compositeKey → serializedValue) em LeafPages.
 * A chave composta é `partitionKey + '\x00' + sortKey`.
 *
 * Estrutura de dois níveis:
 *   - Root pode ser INVALID_PAGE_ID (vazio), uma LeafPage ou uma InternalPage.
 *   - InternalPage contém chaves separadoras e PageIds de LeafPages filhas.
 *   - LeafPage contém entradas (compositeKey, serializedItemResultProto).
 *
 * Thread-safe via shared_mutex.
 */
class BTreeStore {
public:
    using AttributeMap = std::map<std::string, AttributeValue>;

    /**
     * @brief Constrói BTreeStore com armazenamento em disco.
     * @param pageManager Gerencia I/O de páginas para btree.db.
     * @param bufferPool  Cache LRU de páginas.
     */
    BTreeStore(std::shared_ptr<PageManager> pageManager,
               std::shared_ptr<BufferPool> bufferPool);

    /**
     * @brief Insere ou substitui um item identificado por (partitionKey, sortKey).
     */
    void put(const std::string& partitionKey,
             const std::string& sortKey,
             const AttributeMap& attributes);

    /**
     * @brief Recupera um item pelo par de chaves.
     * @return ItemResult com found=true se existir, std::nullopt caso contrário.
     */
    std::optional<ItemResult> get(const std::string& partitionKey,
                                   const std::string& sortKey) const;

    /**
     * @brief Remove um item. No-op se não existir.
     */
    void remove(const std::string& partitionKey,
                const std::string& sortKey);

    /**
     * @brief Varre um intervalo de sortKeys dentro de uma partição.
     *
     * Se endKey for vazio, não há limite superior.
     * Resultados ordenados por sortKey ascendente.
     */
    std::vector<ItemResult> rangeScan(const std::string& partitionKey,
                                      const std::string& startKey,
                                      const std::string& endKey) const;

    /**
     * @brief Reinicializa o PageFile (rootPageId = INVALID_PAGE_ID).
     */
    void clear();

    /**
     * @brief Serializa todos os itens para binário Protobuf (RangeScanResponse).
     */
    std::string serialize() const;

    /**
     * @brief Restaura estado a partir de binário Protobuf (RangeScanResponse).
     */
    void deserialize(const std::string& data);

private:
    std::shared_ptr<PageManager> pageManager_;
    std::shared_ptr<BufferPool>  bufferPool_;
    mutable std::shared_mutex    mutex_;

    /// Número máximo de entradas por LeafPage (conservador para chaves típicas).
    static constexpr std::size_t MAX_LEAF_ENTRIES = 50;

    // --- Key helpers ---

    static std::string makeCompositeKey(const std::string& pk, const std::string& sk);
    static std::pair<std::string, std::string> splitCompositeKey(const std::string& ck);

    // --- Navigation ---

    /**
     * @brief Navega da raiz até a LeafPage que contém (ou deveria conter) a chave.
     * @return PageId da LeafPage, ou INVALID_PAGE_ID se a árvore estiver vazia.
     */
    uint64_t findLeafPage(const std::string& compositeKey) const;

    // --- Leaf split / insert ---

    /**
     * @brief Insere entrada na LeafPage; faz split se cheia.
     */
    void insertIntoLeaf(uint64_t leafPageId, const std::string& key,
                        const std::string& value);

    /**
     * @brief Divide a LeafPage cheia e insere a nova entrada.
     */
    void splitLeafAndInsert(uint64_t leafPageId, const std::string& key,
                            const std::string& value);

    // --- Serialization helpers ---

    static std::string serializeAttributes(const AttributeMap& attrs);
    static AttributeMap deserializeAttributes(const std::string& data);
};
