package com.mycloud.vpc.intent;

import com.mycloud.vpc.control.IntentElement;
import com.mycloud.vpc.control.IntentVisitor;
import java.util.List;

/**
 * Tabela de decisão topológica associada a uma ou mais Subnets.
 *
 * <p>Resolve "dado um destino, qual {@link NextHopIntent} se aplica" via Longest Prefix Match
 * (LPM). A rota mais específica (maior prefixo) vence. Cada Subnet tem exatamente um
 * RouteDomain efetivo.
 *
 * <p>O RouteDomain padrão (main route table) é criado automaticamente com a VirtualNetwork
 * e contém uma rota LOCAL imutável cobrindo o CIDR da rede. Essa rota não pode ser
 * removida nem substituída.
 *
 * @param routeDomainId    identificador único do route domain
 * @param virtualNetworkId identificador da VirtualNetwork pai
 * @param routes           lista de {@link RouteEntry}s; inclui sempre a rota LOCAL
 * @param isDefault        {@code true} se este é o RouteDomain padrão da VirtualNetwork
 * @param createdAt        timestamp de criação em milissegundos (epoch)
 */
public record RouteDomain(
    String routeDomainId,
    String virtualNetworkId,
    List<RouteEntry> routes,
    boolean isDefault,
    long createdAt
) implements IntentElement {

    @Override
    public void accept(IntentVisitor visitor) {
        visitor.visit(this);
    }
}
