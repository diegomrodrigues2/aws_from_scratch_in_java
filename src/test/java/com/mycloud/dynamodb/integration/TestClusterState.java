package com.mycloud.dynamodb.integration;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Representa o estado atual de um cluster de teste.
 * 
 * @param nodes lista de instâncias de StorageNode no cluster
 * @param tableNames mapeamento de nomes lógicos para nomes reais com sufixo UUID
 * @param controlPlaneEndpoint endpoint do Control Plane para conexão do cliente
 * 
 * <p>Requirements: 1.7, NF-1.3
 */
public record TestClusterState(
    List<StorageNodeInstance> nodes,
    Map<String, String> tableNames,
    String controlPlaneEndpoint
) {
    public TestClusterState {
        if (nodes == null) {
            throw new IllegalArgumentException("nodes cannot be null");
        }
        if (tableNames == null) {
            throw new IllegalArgumentException("tableNames cannot be null");
        }
        if (controlPlaneEndpoint == null || controlPlaneEndpoint.isBlank()) {
            throw new IllegalArgumentException("controlPlaneEndpoint cannot be null or blank");
        }
        
        nodes = Collections.unmodifiableList(nodes);
        tableNames = Collections.unmodifiableMap(tableNames);
    }
    
    /**
     * Retorna o número de nós no cluster.
     */
    public int nodeCount() {
        return nodes.size();
    }
    
    /**
     * Retorna o número de tabelas registradas.
     */
    public int tableCount() {
        return tableNames.size();
    }
    
    /**
     * Retorna o nome real da tabela dado seu nome lógico.
     * 
     * @param logicalName nome lógico da tabela
     * @return nome real com sufixo UUID, ou null se não encontrado
     */
    public String getTableName(String logicalName) {
        return tableNames.get(logicalName);
    }
}
