package com.lshell.dto;

import com.lshell.model.AiProtocol;

import java.util.List;

public final class ProviderDtos {

    private ProviderDtos() {
    }

    /** API key: {@code null} preserves, empty clears, non-empty replaces. */
    public record ProviderRequest(
            String name,
            AiProtocol protocol,
            String baseUrl,
            String apiKey,
            List<String> models,
            String defaultModel
    ) {
    }

    public record ProviderDto(
            String id,
            String name,
            AiProtocol protocol,
            String baseUrl,
            boolean hasApiKey,
            List<String> models,
            String defaultModel,
            String createdAt,
            String updatedAt
    ) {
    }

    public record RouteDto(
            String providerId,
            String model
    ) {
    }

    public record RoutingDto(RouteDto chat, RouteDto completion, String globalPrompt) {
        public RoutingDto(RouteDto chat, RouteDto completion) {
            this(chat, completion, "");
        }
    }

    public record RoutingRequest(RouteDto chat, RouteDto completion, String globalPrompt) {
        public RoutingRequest(RouteDto chat, RouteDto completion) {
            this(chat, completion, null);
        }
    }

    public record ProviderRuntime(
            String id,
            String name,
            AiProtocol protocol,
            String baseUrl,
            String apiKey,
            List<String> models,
            String defaultModel
    ) {
    }

    public record TestResult(boolean ok, String message, long latencyMs, int modelCount) {
    }

    public record DiscoverResult(List<String> models, String message) {
    }
}
