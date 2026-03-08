package com.mycloud.vpc.intent;

import com.mycloud.vpc.control.IntentElement;
import com.mycloud.vpc.control.IntentVisitor;
import java.util.List;

/**
 * Política stateful de firewall associada a Attachments.
 *
 * <p>Define regras de ingress e egress avaliadas por match em (protocolo, porta,
 * origem/destino). Tráfego de retorno de conexão já permitida é aceito automaticamente
 * via ConntrackEntry, sem necessidade de regra explícita.
 *
 * <p>Múltiplos SecurityGroups podem ser associados a um único Attachment; as regras de
 * todos os grupos são avaliadas como união (OR lógico para ALLOW). Deny é implícito:
 * pacotes sem correspondência em nenhuma regra ALLOW são descartados.
 *
 * @param securityGroupId  identificador único do security group
 * @param virtualNetworkId identificador da VirtualNetwork pai
 * @param groupName        nome descritivo do grupo
 * @param description      descrição do propósito do grupo
 * @param ingressRules     regras de tráfego de entrada
 * @param egressRules      regras de tráfego de saída
 * @param isDefault        {@code true} se este é o SecurityGroup padrão da VirtualNetwork
 * @param createdAt        timestamp de criação em milissegundos (epoch)
 */
public record SecurityGroup(
    String securityGroupId,
    String virtualNetworkId,
    String groupName,
    String description,
    List<SecurityGroupRule> ingressRules,
    List<SecurityGroupRule> egressRules,
    boolean isDefault,
    long createdAt
) implements IntentElement {

    @Override
    public void accept(IntentVisitor visitor) {
        visitor.visit(this);
    }
}
