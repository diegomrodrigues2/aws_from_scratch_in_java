#pragma once

#include "wal/WalSerializer.h"
#include "crypto/EncryptionManager.h"
#include "model/WalEntry.h"

#include <cstdint>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

/**
 * @file WriteAheadLog.h
 * @brief WAL append-only com fsync por registro, integridade CRC32 e criptografia AES-256-GCM.
 */

/**
 * @brief Implementa um Write-Ahead Log (WAL) durável e thread-safe.
 *
 * Cada entrada é persistida no formato:
 * @code
 * [4 bytes: tamanho do payload, little-endian uint32]
 * [N bytes: payload (WalEntry serializado via Protobuf, opcionalmente criptografado AES-256-GCM)]
 * [4 bytes: CRC32 do payload, little-endian uint32]
 * @endcode
 *
 * Um índice em memória (`offsetIndex_`) mapeia LSN → byte offset no arquivo,
 * permitindo acesso O(1) por LSN. O arquivo é aberto com `O_APPEND` para
 * garantir atomicidade nas escritas.
 *
 * Thread safety: todos os métodos públicos são protegidos por `std::mutex`.
 */
class WriteAheadLog {
public:
    /**
     * @brief Constrói o WAL apontando para o diretório de dados fornecido.
     *
     * Abre (ou cria) o arquivo `dataDir/wal.log`. Não carrega o índice
     * automaticamente — chame `loadIndex()` após construção para recuperar
     * entradas existentes.
     *
     * @param dataDir  Diretório onde o arquivo `wal.log` será criado/aberto.
     * @param crypto   Gerenciador de criptografia (pode estar em modo passthrough).
     * @throws std::runtime_error Se o arquivo não puder ser aberto/criado.
     */
    explicit WriteAheadLog(const std::string& dataDir,
                           std::shared_ptr<EncryptionManager> crypto);

    /** @brief Fecha o file descriptor do WAL (RAII). */
    ~WriteAheadLog();

    /**
     * @brief Acrescenta uma entrada ao WAL e executa fsync.
     *
     * Atribui o próximo LSN disponível à entrada, serializa via Protobuf,
     * criptografa (se habilitado), calcula CRC32, escreve no disco e chama
     * `fsync`. Registra o byte offset no índice em memória.
     *
     * @param entry Entrada a ser persistida (campo `lsn` será sobrescrito).
     * @return LSN atribuído à entrada.
     * @throws std::runtime_error Se a escrita ou fsync falhar.
     */
    int64_t append(const WalEntry& entry);

    /**
     * @brief Lê uma entrada pelo seu LSN.
     *
     * Usa o índice em memória para seek O(1), lê o payload, verifica CRC32
     * e descriptografa.
     *
     * @param lsn LSN da entrada desejada (deve ser >= 1 e <= latestLsn()).
     * @return WalEntry correspondente ao LSN.
     * @throws std::out_of_range   Se o LSN for inválido (< 1 ou > latestLsn()).
     * @throws std::runtime_error  Com "DATA_LOSS" na mensagem se CRC32 não bater.
     */
    WalEntry read(int64_t lsn) const;

    /**
     * @brief Remove entradas com LSN < prefixLsn reescrevendo o arquivo.
     *
     * Mantém apenas entradas com LSN >= prefixLsn e reconstrói o índice.
     * Se prefixLsn > latestLsn(), o arquivo é truncado para vazio.
     *
     * @param prefixLsn LSN a partir do qual as entradas são mantidas.
     */
    void truncatePrefix(int64_t prefixLsn);

    /**
     * @brief Retorna o LSN mais recente (0 se o WAL estiver vazio).
     * @return Último LSN atribuído, ou 0 se não houver entradas.
     */
    int64_t latestLsn() const;

    /**
     * @brief Retorna o tamanho atual do arquivo WAL em bytes.
     * @return Tamanho em bytes, ou 0 se o arquivo não existir.
     */
    int64_t sizeBytes() const;

    /**
     * @brief Reconstrói o índice em memória a partir do arquivo WAL existente.
     *
     * Deve ser chamado na inicialização para recuperar entradas persistidas
     * em execuções anteriores. Percorre o arquivo do início, lendo cabeçalhos
     * para reconstruir `offsetIndex_` e `nextLsn_`.
     *
     * @throws std::runtime_error Se o arquivo estiver corrompido.
     */
    void loadIndex();

    /**
     * @brief Retorna todas as entradas com LSN >= startLsn (inclusive).
     *
     * @param startLsn LSN inicial (inclusive).
     * @return Vetor de WalEntry em ordem crescente de LSN.
     */
    std::vector<WalEntry> readFrom(int64_t startLsn) const;

private:
    std::string walFilePath_;                  ///< Caminho completo para o arquivo wal.log
    std::shared_ptr<EncryptionManager> crypto_; ///< Gerenciador de criptografia
    std::vector<int64_t> offsetIndex_;         ///< offsetIndex_[i] = byte offset da entrada com LSN (i+1)
    int64_t nextLsn_;                          ///< Próximo LSN a ser atribuído
    mutable std::mutex mutex_;                 ///< Mutex para thread safety
    int fd_;                                   ///< File descriptor (-1 se não aberto)

    /** @brief Abre o arquivo WAL, criando-o se necessário. */
    void openFile();

    /** @brief Fecha o file descriptor se estiver aberto. */
    void closeFile();

    /**
     * @brief Calcula o CRC32 de um vetor de bytes usando zlib.
     * @param data Bytes de entrada.
     * @return Valor CRC32 de 32 bits.
     */
    static uint32_t computeCrc32(const std::vector<uint8_t>& data);
};
