#pragma once

#include "Page.h"
#include <mutex>
#include <string>

/**
 * @file PageManager.h
 * @brief Gerenciador de I/O page-based para o arquivo btree.db.
 *
 * Gerencia alocação, leitura, escrita e liberação de páginas de tamanho fixo
 * (PAGE_SIZE = 4096 bytes). Thread-safe via std::mutex. Usa RAII para o
 * file descriptor. A PageId 0 é sempre reservada para o PageFileHeader.
 */
class PageManager {
public:
    /**
     * @brief Abre ou cria o arquivo btree.db no diretório especificado.
     *
     * Se o arquivo for novo (tamanho == 0), inicializa o PageFileHeader com
     * formatVersion=1, rootPageId=INVALID_PAGE_ID, totalPages=1, freeList={}.
     *
     * @param dataDir Diretório onde btree.db será criado/aberto.
     * @throws std::runtime_error se o arquivo não puder ser aberto.
     */
    explicit PageManager(const std::string& dataDir);

    /**
     * @brief Fecha o file descriptor se válido (RAII).
     */
    ~PageManager();

    // Non-copyable
    PageManager(const PageManager&) = delete;
    PageManager& operator=(const PageManager&) = delete;

    /**
     * @brief Aloca uma nova página: reutiliza da FreeList se disponível,
     *        caso contrário estende o arquivo.
     *
     * @param type Tipo da nova página (INTERNAL, LEAF, etc.).
     * @return PageId da página alocada.
     */
    uint64_t allocatePage(PageType type);

    /**
     * @brief Lê uma página pelo PageId e verifica o CRC32.
     *
     * @param pageId Identificador da página a ler.
     * @return Página lida do disco.
     * @throws std::runtime_error("DATA_LOSS: page X corrupted") se CRC32 inválido.
     */
    Page readPage(uint64_t pageId) const;

    /**
     * @brief Escreve uma página no disco, calculando e armazenando o CRC32.
     *
     * @param page Página a escrever (header.pageId determina a posição no arquivo).
     */
    void writePage(const Page& page);

    /**
     * @brief Libera uma página: adiciona à FreeList e persiste o PageFileHeader.
     *
     * Escreve uma página do tipo FREE na posição liberada e persiste o
     * PageFileHeader atualizado com fsync.
     *
     * @param pageId PageId da página a liberar.
     */
    void freePage(uint64_t pageId);

    /**
     * @brief Lê e desserializa o PageFileHeader da PageId 0.
     *
     * @return PageFileHeader atual do arquivo.
     */
    PageFileHeader readHeader() const;

    /**
     * @brief Serializa e escreve o PageFileHeader na PageId 0 com fsync.
     *
     * @param header PageFileHeader a persistir.
     */
    void writeHeader(const PageFileHeader& header);

    /**
     * @brief Retorna o tamanho total do arquivo em bytes.
     *
     * @return Tamanho do arquivo em bytes, ou -1 em caso de erro.
     */
    int64_t fileSizeBytes() const;

private:
    std::string filePath_;
    int fd_;  ///< File descriptor (RAII: fechado no destrutor)
    mutable std::mutex mutex_;

    /**
     * @brief Calcula CRC32 sobre todos os bytes da página exceto o campo crc32.
     *
     * Estratégia: trata a página como array de bytes, zera os 4 bytes do campo
     * crc32 e calcula o CRC32 sobre os PAGE_SIZE bytes completos.
     *
     * @param page Página sobre a qual calcular o CRC32.
     * @return Valor CRC32 calculado.
     */
    static uint32_t calculateCrc32(const Page& page);

    /**
     * @brief Posiciona o cursor em pageId * PAGE_SIZE e lê PAGE_SIZE bytes.
     *
     * @param pageId Identificador da página a ler.
     * @return Página lida do disco (sem verificação de CRC32).
     * @throws std::runtime_error se a leitura falhar.
     */
    Page readPageRaw(uint64_t pageId) const;

    /**
     * @brief Posiciona o cursor em page.header.pageId * PAGE_SIZE e escreve
     *        PAGE_SIZE bytes com fsync.
     *
     * @param page Página a escrever.
     * @throws std::runtime_error se a escrita ou fsync falhar.
     */
    void writePageRaw(const Page& page);

    /**
     * @brief Serializa um PageFileHeader na área de dados de uma Page (type=HEADER, pageId=0).
     *
     * Layout binário na área data:
     *   [4 bytes] formatVersion
     *   [8 bytes] rootPageId
     *   [8 bytes] totalPages
     *   [8 bytes] freeList.size()
     *   [8 bytes each] freeList entries
     *
     * @param header PageFileHeader a serializar.
     * @return Page com o header serializado.
     */
    static Page serializeHeader(const PageFileHeader& header);

    /**
     * @brief Desserializa um PageFileHeader a partir da área de dados de uma Page.
     *
     * @param page Page contendo o PageFileHeader serializado.
     * @return PageFileHeader desserializado.
     */
    static PageFileHeader deserializeHeader(const Page& page);
};
