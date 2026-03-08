#pragma once

#include <string>

/**
 * @file SortKeyRange.h
 * @brief Modelo de intervalo de sort keys para range scan.
 */

/**
 * @brief Intervalo inclusivo de sort keys para operações de range scan.
 *
 * Define os limites inferior e superior de uma varredura por sort key
 * dentro de uma partição. `endKey` vazio indica sem limite superior
 * (retorna todos os itens a partir de `startKey`).
 *
 * Espelha a classe Java `SortKeyRange` do Control Plane.
 */
struct SortKeyRange {
    std::string startKey; ///< Limite inferior inclusivo do intervalo
    std::string endKey;   ///< Limite superior inclusivo do intervalo (string vazia = sem limite)

    /**
     * @brief Compara dois SortKeyRange por igualdade.
     * @param other O outro SortKeyRange a comparar.
     * @return true se startKey e endKey forem iguais.
     */
    bool operator==(const SortKeyRange& other) const;
};
