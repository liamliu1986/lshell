package com.lshell.ai;

import com.lshell.model.AiChatResult;
import com.lshell.model.AiProtocol;
import com.lshell.model.ChatTurn;
import com.lshell.dto.ProviderDtos.ProviderRuntime;

import java.util.List;

public interface AiProviderClient {

    AiProtocol protocol();

    AiChatResult chat(ProviderRuntime provider, String model, String systemPrompt, List<ChatTurn> turns,
                      boolean useTools, int maxTokens, double temperature);

    List<String> listModels(ProviderRuntime provider);
}
