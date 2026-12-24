package com.scterm.service;

import com.scterm.ai.AiClientRegistry;
import com.scterm.common.ApiException;
import com.scterm.dto.ProviderDtos.DiscoverResult;
import com.scterm.dto.ProviderDtos.ProviderDto;
import com.scterm.dto.ProviderDtos.ProviderRequest;
import com.scterm.dto.ProviderDtos.ProviderRuntime;
import com.scterm.dto.ProviderDtos.RouteDto;
import com.scterm.dto.ProviderDtos.RoutingDto;
import com.scterm.dto.ProviderDtos.RoutingRequest;
import com.scterm.dto.ProviderDtos.TestResult;
import com.scterm.model.AiProtocol;
import com.scterm.model.AiRouting;
import com.scterm.model.AppState;
import com.scterm.model.ProviderConfig;
import com.scterm.security.SecretCipher;
import com.scterm.store.AppStore;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class ProviderService {

    private static final int MAX_STORED_MODELS = 400;

    private final AppStore store;
    private final SecretCipher cipher;
    private final AiClientRegistry clients;

    public ProviderService(AppStore store, SecretCipher cipher, AiClientRegistry clients) {
        this.store = store;
        this.cipher = cipher;
        this.clients = clients;
    }

    public List<ProviderDto> list() {
        return store.read(state -> state.getProviders().stream().map(this::toDto).toList());
    }

    public ProviderDto create(ProviderRequest request) {
        Normalized n = normalize(request);
        return store.update(state -> {
            ProviderConfig p = new ProviderConfig();
            p.setId(UUID.randomUUID().toString());
            p.setName(n.name);
            p.setProtocol(request.protocol());
            p.setBaseUrl(n.baseUrl);
            p.setModels(n.models);
            p.setDefaultModel(n.defaultModel);
            p.setApiKey(request.apiKey() == null || request.apiKey().isEmpty() ? null : cipher.encrypt(request.apiKey()));
            String now = Instant.now().toString();
            p.setCreatedAt(now);
            p.setUpdatedAt(now);
            state.getProviders().add(p);
            if (p.getDefaultModel() != null) {
                if (!routeConfigured(state.getRouting().getChat())) {
                    state.getRouting().getChat().setProviderId(p.getId());
                    state.getRouting().getChat().setModel(p.getDefaultModel());
                }
                if (!routeConfigured(state.getRouting().getCompletion())) {
                    state.getRouting().getCompletion().setProviderId(p.getId());
                    state.getRouting().getCompletion().setModel(p.getDefaultModel());
                }
            }
            return toDto(p);
        });
    }

    public ProviderDto update(String id, ProviderRequest request) {
        Normalized n = normalize(request);
        return store.update(state -> {
            ProviderConfig p = find(state, id);
            p.setName(n.name);
            p.setProtocol(request.protocol());
            p.setBaseUrl(n.baseUrl);
            p.setModels(n.models);
            p.setDefaultModel(n.defaultModel);
            // null preserves, empty clears, non-empty replaces
            if (request.apiKey() != null) {
                p.setApiKey(request.apiKey().isEmpty() ? null : cipher.encrypt(request.apiKey()));
            }
            p.setUpdatedAt(Instant.now().toString());
            // Repair routes that point at this provider but lost their model.
            repairRoute(state.getRouting().getChat(), p);
            repairRoute(state.getRouting().getCompletion(), p);
            return toDto(p);
        });
    }

    public void delete(String id) {
        store.update(state -> {
            boolean removed = state.getProviders().removeIf(p -> p.getId().equals(id));
            if (!removed) {
                throw notFound();
            }
            if (id.equals(state.getRouting().getChat().getProviderId())) {
                state.getRouting().setChat(new AiRouting.Route());
            }
            if (id.equals(state.getRouting().getCompletion().getProviderId())) {
                state.getRouting().setCompletion(new AiRouting.Route());
            }
            return null;
        });
    }

    public RoutingDto getRouting() {
        return store.read(state -> new RoutingDto(
                new RouteDto(nullToEmpty(state.getRouting().getChat().getProviderId()),
                        nullToEmpty(state.getRouting().getChat().getModel())),
                new RouteDto(nullToEmpty(state.getRouting().getCompletion().getProviderId()),
                        nullToEmpty(state.getRouting().getCompletion().getModel())),
                nullToEmpty(state.getRouting().getGlobalPrompt())
        ));
    }

    public RoutingDto updateRouting(RoutingRequest request) {
        if (request == null || request.chat() == null
                || request.chat().providerId() == null || request.chat().providerId().isBlank()
                || request.chat().model() == null || request.chat().model().isBlank()) {
            throw ApiException.badRequest("AI_ROUTE_INVALID", "请为对话模型选择供应商和模型。");
        }
        String globalPrompt = normalizeGlobalPrompt(request.globalPrompt());
        return store.update(state -> {
            ProviderConfig chatProvider = find(state, request.chat().providerId().trim());
            state.getRouting().setChat(toRoute(request.chat(), chatProvider));
            RouteDto completion = request.completion();
            if (completion != null && completion.providerId() != null && !completion.providerId().isBlank()
                    && completion.model() != null && !completion.model().isBlank()) {
                ProviderConfig completionProvider = find(state, completion.providerId().trim());
                state.getRouting().setCompletion(toRoute(completion, completionProvider));
            } else {
                // Empty completion route means "follow the chat model".
                state.getRouting().setCompletion(new AiRouting.Route());
            }
            // Null means an older client did not include prompt settings; preserve the saved value.
            if (request.globalPrompt() != null) {
                state.getRouting().setGlobalPrompt(globalPrompt);
            }
            return new RoutingDto(
                    new RouteDto(state.getRouting().getChat().getProviderId(), state.getRouting().getChat().getModel()),
                    new RouteDto(nullToEmpty(state.getRouting().getCompletion().getProviderId()),
                            nullToEmpty(state.getRouting().getCompletion().getModel())),
                    nullToEmpty(state.getRouting().getGlobalPrompt())
            );
        });
    }

    public String globalPrompt() {
        return store.read(state -> nullToEmpty(state.getRouting().getGlobalPrompt()));
    }

    static String normalizeGlobalPrompt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.strip();
        if (value.length() > 8000) {
            throw ApiException.badRequest("AI_PROMPT_TOO_LONG", "全局补充提示词不能超过 8000 个字符。");
        }
        return value;
    }

    public ProviderRuntime runtimeFor(String providerId) {
        return store.read(state -> {
            ProviderConfig p = find(state, providerId);
            String apiKey;
            try {
                apiKey = cipher.decrypt(p.getApiKey());
            } catch (ApiException ex) {
                throw new ApiException(ex.getStatus(), ex.getCode(),
                        "无法解密供应商「" + p.getName() + "」的 API Key，请编辑该供应商重新填写。", ex);
            }
            return new ProviderRuntime(p.getId(), p.getName(), p.getProtocol(), p.getBaseUrl(), apiKey,
                    List.copyOf(p.getModels()), p.getDefaultModel());
        });
    }

    public TestResult test(String providerId) {
        ProviderRuntime runtime = runtimeFor(providerId);
        long start = System.nanoTime();
        List<String> models = clients.forProtocol(runtime.protocol()).listModels(runtime);
        long latency = (System.nanoTime() - start) / 1_000_000;
        return new TestResult(true, "连接成功，服务端返回 " + models.size() + " 个可用模型。", latency, models.size());
    }

    public DiscoverResult discoverModels(String providerId) {
        ProviderRuntime runtime = runtimeFor(providerId);
        List<String> discovered = clients.forProtocol(runtime.protocol()).listModels(runtime);
        return store.update(state -> {
            ProviderConfig p = find(state, providerId);
            Set<String> merged = new LinkedHashSet<>(p.getModels());
            merged.addAll(discovered);
            List<String> combined = merged.stream().limit(MAX_STORED_MODELS).toList();
            p.setModels(new ArrayList<>(combined));
            if (p.getDefaultModel() == null || p.getDefaultModel().isBlank()) {
                if (!combined.isEmpty()) {
                    p.setDefaultModel(combined.get(0));
                }
            } else if (!combined.contains(p.getDefaultModel())) {
                List<String> withDefault = new ArrayList<>(combined);
                withDefault.add(0, p.getDefaultModel());
                p.setModels(withDefault);
            }
            p.setUpdatedAt(Instant.now().toString());
            if (p.getDefaultModel() != null) {
                repairRoute(state.getRouting().getChat(), p);
                repairRoute(state.getRouting().getCompletion(), p);
            }
            return new DiscoverResult(List.copyOf(p.getModels()), "发现 " + discovered.size() + " 个模型，当前共有 "
                    + p.getModels().size() + " 个。");
        });
    }

    private void repairRoute(AiRouting.Route route, ProviderConfig provider) {
        if (provider.getId().equals(route.getProviderId())
                && (route.getModel() == null || route.getModel().isBlank())
                && provider.getDefaultModel() != null) {
            route.setModel(provider.getDefaultModel());
        }
    }

    private AiRouting.Route toRoute(RouteDto dto, ProviderConfig provider) {
        String model = dto.model().trim();
        AiRouting.Route route = new AiRouting.Route();
        route.setProviderId(provider.getId());
        route.setModel(model);
        // Remember custom model names so they stay selectable in the UI.
        if (!provider.getModels().contains(model) && provider.getModels().size() < MAX_STORED_MODELS) {
            List<String> models = new ArrayList<>(provider.getModels());
            models.add(model);
            provider.setModels(models);
        }
        return route;
    }

    private ProviderConfig find(AppState state, String id) {
        return state.getProviders().stream()
                .filter(p -> p.getId().equals(id))
                .findFirst()
                .orElseThrow(this::notFound);
    }

    private ApiException notFound() {
        return ApiException.notFound("PROVIDER_NOT_FOUND", "未找到该模型供应商。");
    }

    private ProviderDto toDto(ProviderConfig p) {
        return new ProviderDto(p.getId(), p.getName(), p.getProtocol(), p.getBaseUrl(), p.getApiKey() != null,
                List.copyOf(p.getModels()), p.getDefaultModel(), p.getCreatedAt(), p.getUpdatedAt());
    }

    private Normalized normalize(ProviderRequest request) {
        if (request == null) {
            throw ApiException.badRequest("PROVIDER_INVALID", "供应商信息不能为空。");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw ApiException.badRequest("PROVIDER_NAME_REQUIRED", "供应商名称不能为空。");
        }
        String name = request.name().trim();
        if (name.length() > 80) {
            throw ApiException.badRequest("PROVIDER_NAME_TOO_LONG", "供应商名称不能超过 80 个字符。");
        }
        if (request.protocol() == null) {
            throw ApiException.badRequest("PROVIDER_PROTOCOL_REQUIRED", "接口协议不能为空。");
        }
        if (request.baseUrl() == null || request.baseUrl().isBlank()) {
            throw ApiException.badRequest("PROVIDER_URL_INVALID", "Base URL 不能为空。");
        }
        String baseUrl = request.baseUrl().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        if (baseUrl.length() > 500) {
            throw ApiException.badRequest("PROVIDER_URL_INVALID", "Base URL 过长。");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("PROVIDER_URL_INVALID", "Base URL 格式不正确。");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
            throw ApiException.badRequest("PROVIDER_URL_INVALID",
                    "Base URL 必须是完整的 http:// 或 https:// 地址，例如 https://api.openai.com/v1。");
        }
        Set<String> models = new LinkedHashSet<>();
        if (request.models() != null) {
            for (String m : request.models()) {
                if (m != null && !m.isBlank()) {
                    String trimmed = m.trim();
                    if (trimmed.length() > 200) {
                        throw ApiException.badRequest("PROVIDER_MODEL_TOO_LONG", "模型名称过长。");
                    }
                    models.add(trimmed);
                }
            }
        }
        String defaultModel = request.defaultModel() == null ? "" : request.defaultModel().trim();
        if (defaultModel.length() > 200) {
            throw ApiException.badRequest("PROVIDER_MODEL_TOO_LONG", "默认模型名称过长。");
        }
        if (!defaultModel.isEmpty()) {
            models.add(defaultModel);
        }
        List<String> modelList = models.stream().limit(MAX_STORED_MODELS).toList();
        if (defaultModel.isEmpty() && !modelList.isEmpty()) {
            defaultModel = modelList.get(0);
        }
        if (!modelList.contains(defaultModel)) {
            defaultModel = "";
        }
        return new Normalized(name, baseUrl, modelList, defaultModel.isEmpty() ? null : defaultModel);
    }

    private boolean routeConfigured(AiRouting.Route route) {
        return route != null && route.isConfigured();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private record Normalized(String name, String baseUrl, List<String> models, String defaultModel) {
    }
}
