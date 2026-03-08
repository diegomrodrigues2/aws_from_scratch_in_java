#pragma once

#include "model/WalEntry.h"
#include "model/Types.h"
#include "storage_node.pb.h"

#include <cstdint>
#include <stdexcept>
#include <vector>

/**
 * @file WalSerializer.h
 * @brief Serialização e deserialização binária de WalEntry via Protobuf.
 */

/**
 * @brief Converte WalEntry para/de representação binária Protobuf.
 *
 * Mapeia entre o struct C++ WalEntry e a mensagem WalEntryProto definida
 * em storage_node.proto, permitindo persistência durável no WAL e
 * interoperabilidade com o cliente Java via gRPC.
 *
 * Todos os métodos são estáticos — a classe não mantém estado.
 */
class WalSerializer {
public:
    /**
     * @brief Serializa um WalEntry para bytes Protobuf.
     *
     * Converte o struct WalEntry para WalEntryProto e serializa para
     * formato binário Protobuf.
     *
     * @param entry A entrada WAL a serializar.
     * @return Vetor de bytes com a representação binária Protobuf.
     */
    static std::vector<uint8_t> serialize(const WalEntry& entry);

    /**
     * @brief Deserializa bytes Protobuf para um WalEntry.
     *
     * Parseia os bytes como WalEntryProto e converte para o struct WalEntry.
     *
     * @param data Vetor de bytes com a representação binária Protobuf.
     * @return WalEntry reconstruído a partir dos bytes.
     * @throws std::runtime_error se os bytes não puderem ser parseados como WalEntryProto.
     */
    static WalEntry deserialize(const std::vector<uint8_t>& data);

private:
    /** @brief Converte OperationType C++ para OperationType Protobuf. */
    static storagenode::OperationType toProtoOperationType(OperationType type);

    /** @brief Converte OperationType Protobuf para OperationType C++. */
    static OperationType fromProtoOperationType(storagenode::OperationType type);

    /** @brief Converte AttributeType C++ para AttributeType Protobuf. */
    static storagenode::AttributeType toProtoAttributeType(AttributeType type);

    /** @brief Converte AttributeType Protobuf para AttributeType C++. */
    static AttributeType fromProtoAttributeType(storagenode::AttributeType type);
};
