package com.mycloud.vpc.intent;

import com.mycloud.vpc.control.IntentElement;
import com.mycloud.vpc.control.IntentVisitor;
import java.util.List;

/**
 * Interface lógica de rede (equivalente a ENI — Elastic Network Interface).
 *
 * <p>Unidade atômica de identidade de rede com IP privado, endereço MAC e Security Groups
 * associados. Conecta um workload ou gateway à topologia virtual. O ciclo de vida do
 * Attachment é independente do workload: um Attachment pode existir sem estar anexado
 * a nenhum workload ({@code workloadId} nulo).
 *
 * <p>Suporta hot-attach e hot-detach: ao ser desanexado, o Attachment preserva seu IP
 * e identidade intactos para reanexação futura.
 *
 * @param attachmentId      identificador único do attachment
 * @param subnetId          identificador da Subnet à qual este attachment pertence
 * @param virtualNetworkId  identificador da VirtualNetwork pai
 * @param availabilityZone  AZ da Subnet; usada para validação de compatibilidade no hot-attach
 * @param privateIpAddress  endereço IP privado alocado do CIDR da Subnet (único por Subnet)
 * @param macAddress        endereço MAC gerado automaticamente (único por plataforma)
 * @param securityGroupIds  lista de ids dos SecurityGroups associados; nunca vazia
 * @param isPrimary         {@code true} se este é o attachment primário do workload
 * @param workloadId        id do workload ao qual este attachment está anexado; pode ser nulo
 * @param createdAt         timestamp de criação em milissegundos (epoch)
 */
public record Attachment(
    String attachmentId,
    String subnetId,
    String virtualNetworkId,
    String availabilityZone,
    String privateIpAddress,
    String macAddress,
    List<String> securityGroupIds,
    boolean isPrimary,
    String workloadId,
    long createdAt
) implements IntentElement {

    @Override
    public void accept(IntentVisitor visitor) {
        visitor.visit(this);
    }
}
