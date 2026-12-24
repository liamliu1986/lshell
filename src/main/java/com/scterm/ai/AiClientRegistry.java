package com.scterm.ai;

import com.scterm.model.AiProtocol;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class AiClientRegistry {

    private final Map<AiProtocol, AiProviderClient> clients = new EnumMap<>(AiProtocol.class);

    public AiClientRegistry(List<AiProviderClient> implementations) {
        for (AiProviderClient client : implementations) {
            clients.put(client.protocol(), client);
        }
    }

    public AiProviderClient forProtocol(AiProtocol protocol) {
        AiProviderClient client = clients.get(protocol);
        if (client == null) {
            throw new IllegalStateException("No AI client registered for protocol " + protocol);
        }
        return client;
    }
}
