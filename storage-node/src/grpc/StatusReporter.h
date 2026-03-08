#pragma once

#include "model/StorageNodeStatus.h"
#include "model/Types.h"
#include "wal/WriteAheadLog.h"
#include "recovery/CrashRecoveryManager.h"

#include <atomic>
#include <chrono>
#include <memory>
#include <string>

/**
 * @file StatusReporter.h
 * @brief Coleta métricas de saúde e recursos do StorageEngine.
 */

/**
 * @brief Agrega métricas do nó para responder à operação GetStatus.
 *
 * Consulta o WriteAheadLog e o CrashRecoveryManager para obter métricas
 * em tempo real (tamanho do WAL, LSN do último checkpoint) e mantém o
 * estado de saúde do nó de forma thread-safe via std::atomic.
 *
 * Requisitos: 6.3, 9.4
 */
class StatusReporter {
public:
    /**
     * @brief Constrói o StatusReporter com os componentes necessários.
     *
     * Inicializa health_ como NodeHealth::STARTING e registra o instante
     * de criação em startTime_ para cálculo de uptime.
     *
     * @param nodeId           Identificador único do nó (variável NODE_ID).
     * @param availabilityZone Zona de disponibilidade do nó.
     * @param wal              Write-Ahead Log para consulta de sizeBytes().
     * @param recovery         CrashRecoveryManager para consulta de lastCheckpointLsn().
     */
    StatusReporter(const std::string& nodeId,
                   const std::string& availabilityZone,
                   std::shared_ptr<WriteAheadLog> wal,
                   std::shared_ptr<CrashRecoveryManager> recovery);

    /**
     * @brief Retorna o status atual do nó com todas as métricas populadas.
     *
     * Consulta wal_->sizeBytes() para walSizeBytes e diskUsageBytes,
     * recovery_->lastCheckpointLsn() para lastCheckpointLsn, e calcula
     * uptimeMs como milissegundos decorridos desde startTime_.
     *
     * @return StorageNodeStatus com todos os campos preenchidos.
     */
    StorageNodeStatus getStatus() const;

    /**
     * @brief Define o estado de saúde atual do nó de forma atômica.
     *
     * @param health Novo estado de saúde (HEALTHY, UNHEALTHY, STARTING, STOPPING).
     */
    void setHealth(NodeHealth health);

private:
    std::string nodeId_;
    std::string availabilityZone_;
    std::shared_ptr<WriteAheadLog> wal_;
    std::shared_ptr<CrashRecoveryManager> recovery_;
    std::atomic<NodeHealth> health_;
    std::chrono::steady_clock::time_point startTime_;
};
