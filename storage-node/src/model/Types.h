#pragma once

#include <string>

/**
 * @file Types.h
 * @brief Enums e tipos básicos do Storage Engine.
 *
 * Define os tipos fundamentais compartilhados entre os componentes do
 * Storage Engine, espelhando os enums Java do Control Plane.
 */

/**
 * @brief Tipo de operação registrada no Write-Ahead Log.
 *
 * Espelha o enum Java `OperationType` do domínio do Control Plane.
 */
enum class OperationType {
    PUT_ITEM,    ///< Inserção ou substituição de item
    UPDATE_ITEM, ///< Atualização parcial de atributos de um item
    DELETE_ITEM  ///< Remoção de item
};

/**
 * @brief Tipo de dado de um atributo armazenado.
 *
 * Espelha o enum Java `AttributeType`. O valor é sempre serializado
 * como `std::string`: STRING e NUMBER como texto direto, BINARY como base64.
 */
enum class AttributeType {
    STRING, ///< Valor textual UTF-8
    NUMBER, ///< Valor numérico representado como string
    BINARY  ///< Dados binários codificados em base64
};

/**
 * @brief Estado de saúde do nó de armazenamento.
 *
 * Espelha o enum Java `NodeHealth` reportado via `GetStatus`.
 */
enum class NodeHealth {
    HEALTHY,   ///< Nó operacional e aceitando requisições
    UNHEALTHY, ///< Nó com falha ou degradado
    STARTING,  ///< Nó em inicialização ou crash recovery
    STOPPING   ///< Nó em processo de encerramento
};

/**
 * @brief Valor tipado de um atributo de item.
 *
 * Armazena o tipo do atributo e seu valor serializado como string.
 * Para BINARY, o valor é codificado em base64.
 */
struct AttributeValue {
    AttributeType type;  ///< Tipo do atributo (STRING, NUMBER ou BINARY)
    std::string value;   ///< Valor serializado como string

    /**
     * @brief Compara dois AttributeValue por igualdade.
     * @param other O outro AttributeValue a comparar.
     * @return true se type e value forem iguais.
     */
    bool operator==(const AttributeValue& other) const;
};
