package com.mycloud.compute.agent;

import com.mycloud.vpc.data.VirtualPacket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Implementação in-memory de {@link VxlanTransport}.
 *
 * <p>Armazena todos os pacotes enviados em uma lista para inspeção — útil tanto
 * em testes quanto no ambiente de desenvolvimento (dev seed).
 *
 * <p>Requirements: 6.1, 6.4
 */
public class InMemoryVxlanTransport implements VxlanTransport {

    /** Captura de uma única operação de envio VXLAN. */
    public record SentEntry(String destinationHostId, int vni, VirtualPacket packet) {}

    private final List<SentEntry> sentEntries = new ArrayList<>();

    @Override
    public void send(String destinationHostId, int vni, VirtualPacket packet) {
        sentEntries.add(new SentEntry(destinationHostId, vni, packet));
    }

    /** Retorna uma visão imutável de todas as entradas enviadas. */
    public List<SentEntry> getSentEntries() {
        return Collections.unmodifiableList(sentEntries);
    }

    /** Limpa todas as entradas registradas. */
    public void clear() {
        sentEntries.clear();
    }
}
