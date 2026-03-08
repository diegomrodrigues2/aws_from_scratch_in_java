package com.mycloud.vpc.intent;

import com.mycloud.vpc.control.IntentElement;
import com.mycloud.vpc.control.IntentVisitor;

/**
 * Partição topológica dentro de uma VirtualNetwork.
 *
 * <p>Domínio de reachability local associado a exatamente uma Availability Zone e um
 * RouteDomain. O CIDR deve estar contido no CIDR da VirtualNetwork pai e não pode
 * sobrepor outros CIDRs de Subnets na mesma VirtualNetwork.
 *
 * <p>Os primeiros 4 endereços e o último endereço do bloco CIDR são reservados
 * (endereço de rede, gateway, DNS, reservado futuro e broadcast).
 *
 * @param subnetId          identificador único da subnet
 * @param virtualNetworkId  identificador da VirtualNetwork pai
 * @param cidrBlock         bloco de endereçamento contido no CIDR da VirtualNetwork
 * @param availabilityZone  domínio de falha isolado ao qual esta subnet está vinculada
 * @param routeDomainId     id do RouteDomain efetivo para esta subnet
 * @param networkAclId      id da NetworkAcl efetiva para esta subnet
 * @param createdAt         timestamp de criação em milissegundos (epoch)
 */
public record Subnet(
    String subnetId,
    String virtualNetworkId,
    CidrBlock cidrBlock,
    String availabilityZone,
    String routeDomainId,
    String networkAclId,
    long createdAt
) implements IntentElement {

    @Override
    public void accept(IntentVisitor visitor) {
        visitor.visit(this);
    }
}
