package com.mycloud.vpc.intent;

import com.mycloud.vpc.control.IntentElement;
import com.mycloud.vpc.control.IntentVisitor;
import java.util.List;

/**
 * Política stateless de perímetro associada a Subnets.
 *
 * <p>Contém regras numeradas ({@link NetworkAclRule}) avaliadas em ordem crescente de
 * {@code ruleNumber}, parando na primeira correspondência. Se nenhuma regra corresponder,
 * o pacote é negado (deny implícito via regra catch-all de número máximo).
 *
 * <p>Ao contrário dos SecurityGroups, a NetworkAcl é stateless: cada pacote é avaliado
 * independentemente, sem rastreamento de conexão. Múltiplas Subnets podem compartilhar
 * uma NetworkAcl, mas cada Subnet tem exatamente uma NetworkAcl efetiva.
 *
 * <p>A NetworkAcl padrão criada com a VirtualNetwork contém regras que permitem todo
 * tráfego de ingress e egress (ALLOW ALL).
 *
 * @param networkAclId     identificador único da network ACL
 * @param virtualNetworkId identificador da VirtualNetwork pai
 * @param ingressRules     regras de tráfego de entrada, ordenadas por {@code ruleNumber}
 * @param egressRules      regras de tráfego de saída, ordenadas por {@code ruleNumber}
 * @param isDefault        {@code true} se esta é a NetworkAcl padrão da VirtualNetwork
 * @param createdAt        timestamp de criação em milissegundos (epoch)
 */
public record NetworkAcl(
    String networkAclId,
    String virtualNetworkId,
    List<NetworkAclRule> ingressRules,
    List<NetworkAclRule> egressRules,
    boolean isDefault,
    long createdAt
) implements IntentElement {

    @Override
    public void accept(IntentVisitor visitor) {
        visitor.visit(this);
    }
}
