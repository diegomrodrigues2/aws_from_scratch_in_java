#pragma once

#include <array>
#include <cstdint>
#include <cstring>
#include <vector>

/**
 * @file Page.h
 * @brief Tipos e estruturas de dados para o sistema de páginas do PageFile.
 *
 * Define as abstrações fundamentais de I/O em disco: PageType, PageHeader,
 * Page e PageFileHeader, além das constantes PAGE_SIZE e INVALID_PAGE_ID.
 */

/// Tamanho fixo de cada página em bytes.
static constexpr uint64_t PAGE_SIZE = 4096;

/// Valor sentinela para PageId inválido ou ausente.
static constexpr uint64_t INVALID_PAGE_ID = UINT64_MAX;

/**
 * @brief Tipos de página no PageFile.
 *
 * Cada página carrega seu tipo no PageHeader, permitindo que o PageManager
 * e o BTreeStore interpretem o conteúdo do campo `data` corretamente.
 */
enum class PageType : uint32_t {
    HEADER   = 0,  ///< PageFileHeader (PageId 0) — metadados do arquivo
    INTERNAL = 1,  ///< Nó interno da B-Tree (chaves de separação + PageIds dos filhos)
    LEAF     = 2,  ///< Nó folha da B-Tree (chaves compostas + AttributeMap serializado)
    FREE     = 3,  ///< Página na FreeList — não contém dados válidos
};

/**
 * @brief Cabeçalho comum a todas as páginas.
 *
 * Ocupa os primeiros bytes de cada página. O CRC32 é calculado sobre todos
 * os bytes da página que seguem o campo `crc32` (ou seja, `dataSize` + `data`),
 * permitindo verificação de integridade independente do tipo da página.
 */
struct PageHeader {
    uint64_t pageId;    ///< Identificador único da página (0-based)
    PageType type;      ///< Tipo da página (HEADER, INTERNAL, LEAF ou FREE)
    uint32_t crc32;     ///< CRC32 calculado sobre os bytes após este campo
    uint32_t dataSize;  ///< Número de bytes de dados válidos no campo `data`
};

/**
 * @brief Página completa com cabeçalho e área de dados.
 *
 * O tamanho total é sempre PAGE_SIZE (4096 bytes). O campo `data` ocupa
 * os bytes restantes após o PageHeader. Apenas os primeiros `header.dataSize`
 * bytes de `data` contêm dados válidos.
 */
struct Page {
    PageHeader header;  ///< Cabeçalho da página

    /// Área de dados brutos — primeiros `header.dataSize` bytes são válidos.
    std::array<uint8_t, PAGE_SIZE - sizeof(PageHeader)> data;

    /**
     * @brief Compara duas páginas por igualdade (cabeçalho + dados completos).
     * @param other A outra página a comparar.
     * @return true se cabeçalho e todos os bytes de `data` forem iguais.
     */
    bool operator==(const Page& other) const {
        return header.pageId   == other.header.pageId
            && header.type     == other.header.type
            && header.crc32    == other.header.crc32
            && header.dataSize == other.header.dataSize
            && data            == other.data;
    }
};

/**
 * @brief Metadados lógicos do PageFile, serializados na área de dados da PageId 0.
 *
 * A PageId 0 é reservada para o PageFileHeader. Seu conteúdo é serializado
 * no campo `data` de uma Page com type=HEADER. Contém informações globais
 * sobre o arquivo: versão do formato, raiz da B-Tree, total de páginas e
 * a FreeList de páginas disponíveis para reutilização.
 */
struct PageFileHeader {
    uint32_t              formatVersion;  ///< Versão do formato do arquivo (atual: 1)
    uint64_t              rootPageId;     ///< PageId da raiz da B-Tree (INVALID_PAGE_ID se vazia)
    uint64_t              totalPages;     ///< Total de páginas alocadas no arquivo
    std::vector<uint64_t> freeList;       ///< PageIds disponíveis para reutilização

    /**
     * @brief Compara dois PageFileHeader por igualdade.
     * @param other O outro PageFileHeader a comparar.
     * @return true se todos os campos forem iguais.
     */
    bool operator==(const PageFileHeader& other) const {
        return formatVersion == other.formatVersion
            && rootPageId    == other.rootPageId
            && totalPages    == other.totalPages
            && freeList      == other.freeList;
    }
};
