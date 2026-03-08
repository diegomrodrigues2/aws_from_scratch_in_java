package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.model.NodeHealth;

/**
 * Representa uma instância de StorageNode em execução no cluster de teste.
 * 
 * <p>Cada instância é lançada como um container finch via ComputeServiceFactory
 * e registrada no Service Discovery.
 * 
 * @param instanceId ID da instância de computação (ex: i-storage-node-0)
 * @param nodeId ID único do nó de armazenamento (ex: storage-node-0)
 * @param host hostname ou endereço IP do nó
 * @param port porta gRPC do StorageNode (padrão: 9090)
 * @param availabilityZone zona de disponibilidade onde o nó está executando
 * @param health estado de saúde atual do nó
 * 
 * <p>Requirements: 1.7, 16.1, 16.2, NF-1.3
 */
public record StorageNodeInstance(
    String instanceId,
    String nodeId,
    String host,
    int port,
    String availabilityZone,
    NodeHealth health
) {
    public StorageNodeInstance {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instanceId cannot be null or blank");
        }
        if (nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("nodeId cannot be null or blank");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host cannot be null or blank");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
        if (availabilityZone == null || availabilityZone.isBlank()) {
            throw new IllegalArgumentException("availabilityZone cannot be null or blank");
        }
        if (health == null) {
            throw new IllegalArgumentException("health cannot be null");
        }
    }
    
    /**
     * Retorna true se o nó está saudável e pronto para servir requisições.
     */
    public boolean isHealthy() {
        return health == NodeHealth.HEALTHY;
    }
    
    /**
     * Retorna o endpoint completo do nó (host:port).
     */
    public String endpoint() {
        return host + ":" + port;
    }
    
    /**
     * Cria uma nova instância com o estado de saúde atualizado.
     */
    public StorageNodeInstance withHealth(NodeHealth newHealth) {
        return new StorageNodeInstance(instanceId, nodeId, host, port, availabilityZone, newHealth);
    }
}
