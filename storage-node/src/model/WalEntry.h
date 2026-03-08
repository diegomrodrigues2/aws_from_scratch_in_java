#pragma once

#include "Types.h"

#include <cstdint>
#include <map>
#include <string>

/**
 * @file WalEntry.h
 * @brief Modelo de entrada do Write-Ahead Log.
 */

/**
 * @brief Representa uma entrada no Write-Ahead Log (WAL).
 *
 * Cada entrada registra uma operação de escrita com seu LSN único,
 * identificação da partição, tipo de operação, chaves e atributos do item.
 * O checksum CRC32 garante integridade na leitura.
 *
 * Espelha a classe Java `WALEntry` do Control Plane.
 */
struct WalEntry {
    int64_t lsn;                                       ///< Log Sequence Number — identificador único monotonicamente crescente
    std::string partitionId;                           ///< Identificador da partição lógica
    OperationType operationType;                       ///< Tipo da operação (PUT_ITEM, UPDATE_ITEM, DELETE_ITEM)
    std::string partitionKey;                          ///< Chave de partição do item
    std::string sortKey;                               ///< Chave de ordenação do item (string vazia = null)
    std::map<std::string, AttributeValue> item;        ///< Mapa de atributos do item (nome → valor)
    int64_t timestamp;                                 ///< Timestamp da operação em milissegundos desde epoch
    std::string checksum;                              ///< Checksum CRC32 do payload serializado (hex string)

    /**
     * @brief Compara dois WalEntry por igualdade.
     * @param other O outro WalEntry a comparar.
     * @return true se todos os campos forem iguais.
     */
    bool operator==(const WalEntry& other) const;
};
