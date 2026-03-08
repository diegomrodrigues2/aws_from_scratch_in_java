#pragma once

#include "wal/WriteAheadLog.h"
#include "btree/BTreeStore.h"
#include "crypto/EncryptionManager.h"
#include "pagefile/BufferPool.h"
#include "pagefile/PageManager.h"

#include <cstdint>
#include <memory>
#include <string>

/**
 * @brief Coordena crash recovery e checkpoint do storage engine.
 *
 * Integra WAL + PageFile para recovery inteligente:
 * - Se btree.db válido: carrega estado do PageFile + replaya WAL pós-checkpoint
 * - Se btree.db inválido/ausente: btree.clear() + replaya WAL completo
 *
 * Checkpoint executa na ordem: flushAll() → fsync btree.db → saveCheckpointMeta()
 * → truncatePrefix()
 */
class CrashRecoveryManager {
public:
    /**
     * @brief Constrói o gerenciador com suporte a PageFile + BufferPool.
     *
     * @param dataDir     Diretório onde checkpoint.meta e btree.db residem.
     * @param wal         Write-Ahead Log para replay de entradas.
     * @param btree       BTree a ser restaurado durante recovery.
     * @param crypto      Gerenciador de criptografia.
     * @param pageManager Gerenciador de páginas do btree.db.
     * @param bufferPool  Cache de páginas com suporte a flushAll().
     */
    CrashRecoveryManager(const std::string& dataDir,
                         std::shared_ptr<WriteAheadLog> wal,
                         std::shared_ptr<BTreeStore> btree,
                         std::shared_ptr<EncryptionManager> crypto,
                         std::shared_ptr<PageManager> pageManager,
                         std::shared_ptr<BufferPool> bufferPool);

    /** Executa crash recovery. Retorna número de entradas WAL reaplicadas. */
    int64_t recover();

    /** Persiste estado: flushAll → fsync → saveCheckpointMeta → truncatePrefix. */
    void checkpoint();

    /** Retorna LSN do último checkpoint (0 se nenhum). */
    int64_t lastCheckpointLsn() const;

private:
    std::string dataDir_;
    std::shared_ptr<WriteAheadLog> wal_;
    std::shared_ptr<BTreeStore> btree_;
    std::shared_ptr<EncryptionManager> crypto_;
    std::shared_ptr<PageManager> pageManager_;
    std::shared_ptr<BufferPool> bufferPool_;
    int64_t checkpointLsn_;

    /**
     * @brief Verifica se btree.db existe e tem PageFileHeader com CRC32 válido.
     * @return true se o PageFile é válido e pode ser usado para recovery.
     */
    bool isPageFileValid() const;

    /** Lê checkpoint.meta e inicializa checkpointLsn_. */
    void loadCheckpointMeta();

    /** Persiste checkpointLsn_ e timestamp atual em checkpoint.meta. */
    void saveCheckpointMeta();

    /**
     * @brief Reaaplica uma entrada WAL no BTree.
     * PUT_ITEM / UPDATE_ITEM → btree_->put(); DELETE_ITEM → btree_->remove()
     */
    void replayEntry(const WalEntry& entry);
};
