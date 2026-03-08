#pragma once

#include "Types.h"

#include <cstdint>
#include <string>

/**
 * @file StorageNodeStatus.h
 * @brief Modelo de status do nó de armazenamento.
 */

/**
 * @brief Status atual de um nó de armazenamento.
 *
 * Retornado pela operação `GetStatus` e utilizado pelo Control Plane Java
 * para monitoramento de saúde e métricas de recursos do StorageEngine.
 *
 * Espelha a classe Java `StorageNodeStatus` do Control Plane.
 */
struct StorageNodeStatus {
    std::string nodeId;            ///< Identificador único do nó (configurado via variável de ambiente NODE_ID)
    std::string availabilityZone;  ///< Zona de disponibilidade onde o nó está executando
    NodeHealth health;             ///< Estado de saúde atual do nó
    int64_t diskUsageBytes;        ///< Uso total de disco em bytes (WAL + snapshots)
    int64_t walSizeBytes;          ///< Tamanho atual do arquivo WAL em bytes
    int64_t lastCheckpointLsn;     ///< LSN do último checkpoint persistido com sucesso
    int64_t uptimeMs;              ///< Tempo de execução do processo em milissegundos

    /**
     * @brief Compara dois StorageNodeStatus por igualdade.
     * @param other O outro StorageNodeStatus a comparar.
     * @return true se todos os campos forem iguais.
     */
    bool operator==(const StorageNodeStatus& other) const;
};
