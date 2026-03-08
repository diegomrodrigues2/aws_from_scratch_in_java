#pragma once

#include "Types.h"

#include <map>
#include <string>

/**
 * @file ItemResult.h
 * @brief Modelo de resultado de leitura de item.
 */

/**
 * @brief Resultado de uma operação de leitura de item (GetItem ou RangeScan).
 *
 * Contém as chaves do item, seus atributos e um flag indicando se o item
 * foi encontrado. Quando `found` é false, os demais campos podem estar vazios.
 *
 * Espelha a classe Java `ItemResult` do Control Plane.
 */
struct ItemResult {
    std::string partitionKey;                          ///< Chave de partição do item
    std::string sortKey;                               ///< Chave de ordenação do item (string vazia = null)
    std::map<std::string, AttributeValue> attributes;  ///< Mapa de atributos do item (nome → valor)
    bool found;                                        ///< true se o item existe no BTree; false caso contrário

    /**
     * @brief Compara dois ItemResult por igualdade.
     * @param other O outro ItemResult a comparar.
     * @return true se todos os campos forem iguais.
     */
    bool operator==(const ItemResult& other) const;
};
