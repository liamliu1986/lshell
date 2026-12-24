package com.scterm.ai;

import com.scterm.model.AiChatResult;
import com.scterm.model.AiProtocol;
import com.scterm.model.ChatTurn;
import com.scterm.dto.ProviderDtos.ProviderRuntime;

import java.util.List;

public interface AiProviderClient {

    AiProtocol protocol();

    AiChatResult chat(ProviderRuntime provider, String model, String systemPrompt, List<ChatTurn> turns,
                      boolean useTools, int maxTokens, double temperature);

    List<String> listModels(ProviderRuntime provider);
}
