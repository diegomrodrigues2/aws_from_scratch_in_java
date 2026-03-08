#pragma once

#include "wal/WriteAheadLog.h"
#include "btree/BTreeStore.h"
#include "recovery/CrashRecoveryManager.h"
#include "grpc/StatusReporter.h"
#include "storage_node.grpc.pb.h"

#include <atomic>
#include <grpcpp/grpcpp.h>
#include <memory>

/**
 * @file StorageNodeServiceImpl.h
 * @brief Implementação do serviço gRPC StorageNodeService.
 *
 * Delega cada RPC para o componente interno apropriado (WAL, BTree,
 * CrashRecoveryManager, StatusReporter). Traduz exceções C++ em códigos
 * de erro gRPC e rejeita requisições com UNAVAILABLE enquanto o nó
 * estiver em crash recovery (ready_ == false).
 *
 * Requisitos: 4.4, 6.1, 6.2, 6.3, 6.4, 6.5, 6.6
 */
class StorageNodeServiceImpl final : public storagenode::StorageNodeService::Service {
public:
    /**
     * @brief Constrói o serviço com os componentes internos.
     *
     * Inicializa ready_ como false — o chamador deve invocar setReady(true)
     * após a conclusão do crash recovery.
     */
    StorageNodeServiceImpl(std::shared_ptr<WriteAheadLog> wal,
                           std::shared_ptr<BTreeStore> btree,
                           std::shared_ptr<CrashRecoveryManager> recovery,
                           std::shared_ptr<StatusReporter> status);

    /**
     * @brief Define o estado de prontidão do serviço de forma atômica.
     *
     * Deve ser chamado com true após o crash recovery concluir.
     * Enquanto false, todos os RPCs (exceto GetStatus) retornam UNAVAILABLE.
     */
    void setReady(bool ready);

    grpc::Status AppendWAL(grpc::ServerContext* ctx,
                           const storagenode::AppendWalRequest* req,
                           google::protobuf::Empty* resp) override;

    grpc::Status ReadWAL(grpc::ServerContext* ctx,
                         const storagenode::ReadWalRequest* req,
                         storagenode::ReadWalResponse* resp) override;

    grpc::Status PutItem(grpc::ServerContext* ctx,
                         const storagenode::PutItemRequest* req,
                         google::protobuf::Empty* resp) override;

    grpc::Status GetItem(grpc::ServerContext* ctx,
                         const storagenode::GetItemRequest* req,
                         storagenode::GetItemResponse* resp) override;

    grpc::Status DeleteItem(grpc::ServerContext* ctx,
                            const storagenode::DeleteItemRequest* req,
                            google::protobuf::Empty* resp) override;

    grpc::Status RangeScan(grpc::ServerContext* ctx,
                           const storagenode::RangeScanRequest* req,
                           storagenode::RangeScanResponse* resp) override;

    grpc::Status GetStatus(grpc::ServerContext* ctx,
                           const google::protobuf::Empty* req,
                           storagenode::GetStatusResponse* resp) override;

    grpc::Status Checkpoint(grpc::ServerContext* ctx,
                            const google::protobuf::Empty* req,
                            google::protobuf::Empty* resp) override;

private:
    std::shared_ptr<WriteAheadLog> wal_;
    std::shared_ptr<BTreeStore> btree_;
    std::shared_ptr<CrashRecoveryManager> recovery_;
    std::shared_ptr<StatusReporter> status_;
    std::atomic<bool> ready_;

    // Conversion helpers: C++ domain types <-> Protobuf messages
    static storagenode::WalEntryProto toProto(const WalEntry& entry);
    static WalEntry fromProto(const storagenode::WalEntryProto& proto);
    static storagenode::AttributeValueProto toProto(const AttributeValue& av);
    static AttributeValue fromProto(const storagenode::AttributeValueProto& proto);
    static storagenode::ItemResultProto toProto(const ItemResult& item);
    static storagenode::StorageNodeStatusProto toProto(const StorageNodeStatus& status);
};
