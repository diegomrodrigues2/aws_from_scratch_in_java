package com.mycloud.vpc.intent;

import com.mycloud.vpc.control.IntentElement;
import com.mycloud.vpc.control.IntentVisitor;

/**
 * Domínio de rede virtual isolado por tenant.
 *
 * <p>Boundary de tenancy que contém sub-redes, attachments, route domains e policies.
 * Identificado por um VNI (VXLAN Network Identifier) único para isolamento no overlay.
 * Dois tenants distintos podem usar CIDRs sobrepostos porque o VNI distingue os contextos.
 *
 * <p>Ao ser criada, uma VirtualNetwork recebe automaticamente:
 * <ul>
 *   <li>Um RouteDomain padrão com rota LOCAL para o CIDR da rede</li>
 *   <li>Um SecurityGroup padrão</li>
 *   <li>Uma NetworkAcl padrão com regras ALLOW ALL</li>
 * </ul>
 *
 * @param virtualNetworkId    identificador único da rede virtual
 * @param accountId           identificador do tenant proprietário
 * @param vni                 VXLAN Network Identifier (24-bit, 1–16777215); único por plataforma
 * @param cidrBlock           bloco de endereçamento RFC 1918 com prefixo entre /16 e /28
 * @param defaultRouteDomainId id do RouteDomain padrão (main route table) criado automaticamente
 * @param defaultSecurityGroupId id do SecurityGroup padrão criado automaticamente
 * @param defaultNetworkAclId id da NetworkAcl padrão criada automaticamente
 * @param region              região onde a rede virtual está provisionada
 * @param createdAt           timestamp de criação em milissegundos (epoch)
 */
public record VirtualNetwork(
    String virtualNetworkId,
    String accountId,
    int vni,
    CidrBlock cidrBlock,
    String defaultRouteDomainId,
    String defaultSecurityGroupId,
    String defaultNetworkAclId,
    String region,
    long createdAt
) implements IntentElement {

    @Override
    public void accept(IntentVisitor visitor) {
        visitor.visit(this);
    }
}
