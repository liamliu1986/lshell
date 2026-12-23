package com.lshell.ai;

import com.lshell.common.ApiException;
import com.lshell.model.AiChatResult;
import com.lshell.model.AiRouting;
import com.lshell.model.AppState;
import com.lshell.model.ChatTurn;
import com.lshell.model.ToolCall;
import com.lshell.service.ProviderService;
import com.lshell.ssh.TerminalSessionManager;
import com.lshell.store.AppStore;
import com.lshell.dto.AiDtos.ChatRequest;
import com.lshell.dto.AiDtos.ChatResponse;
import com.lshell.dto.AiDtos.ChatTurnDto;
import com.lshell.dto.AiDtos.CompleteRequest;
import com.lshell.dto.AiDtos.CompleteResponse;
import com.lshell.dto.AiDtos.CompletionSuggestion;
import com.lshell.dto.AiDtos.ToolCallDto;
import com.lshell.dto.AiDtos.Usage;
import com.lshell.dto.ProviderDtos.ProviderRuntime;
import com.lshell.dto.SshDtos.SessionInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AiService {

    private static final int MAX_HISTORY_CHARS = 300_000;
    private static final int CHAT_MAX_TOKENS = 2048;
    private static final int COMPLETION_MAX_TOKENS = 800;

    private final AppStore store;
    private final ProviderService providers;
    private final AiClientRegistry clients;
    private final TerminalSessionManager sessions;

    public AiService(AppStore store, ProviderService providers, AiClientRegistry clients,
                     TerminalSessionManager sessions) {
        this.store = store;
        this.providers = providers;
        this.clients = clients;
        this.sessions = sessions;
    }

    public ChatResponse chat(ChatRequest request) {
        if (request == null || request.sessionId() == null || request.sessionId().isBlank()) {
            throw ApiException.badRequest("AI_CHAT_INVALID", "会话 ID 不能为空。");
        }
        if (request.messages() == null || request.messages().isEmpty()) {
            throw ApiException.badRequest("AI_CHAT_INVALID", "消息不能为空。");
        }
        SessionInfo info = sessions.sessionInfo(request.sessionId());
        ResolvedRoute route = resolveChatRoute();
        List<ChatTurn> turns = convertTurns(historyForSession(request.messages(), request.sessionId()));
        String connectionRules = connectionRules(info.connectionId());
        String systemPrompt = AiPrompts.chatSystem(info, request.context(),
                providers.globalPrompt(), connectionRules);
        AiChatResult result = clients.forProtocol(route.runtime().protocol())
                .chat(route.runtime(), route.model(), systemPrompt, turns, true, CHAT_MAX_TOKENS, 0.2);
        List<ToolCallDto> toolCalls = result.toolCalls().stream()
                .map(tc -> new ToolCallDto(tc.id(),
                        tc.name() == null || tc.name().isBlank() ? "run_command" : tc.name(),
                        tc.command() == null ? "" : tc.command(),
                        tc.explanation() == null ? "" : tc.explanation()))
                .toList();
        return new ChatResponse(
                result.content() == null ? "" : result.content(),
                toolCalls,
                result.model() == null || result.model().isBlank() ? route.model() : result.model(),
                new Usage(result.inputTokens(), result.outputTokens())
        );
    }

    public CompleteResponse complete(CompleteRequest request) {
        if (request == null || request.input() == null || request.input().isBlank()) {
            return new CompleteResponse(List.of(), null);
        }
        String input = request.input();
        int cursor = request.cursor() == null ? input.length() : request.cursor();
        if (input.isBlank() || cursor != input.length() || input.contains("\n") || input.contains("\r")) {
            return new CompleteResponse(List.of(), null);
        }
        ResolvedRoute route = resolveCompletionRoute();
        if (route == null) {
            return new CompleteResponse(List.of(), null);
        }
        SessionInfo info = null;
        if (request.sessionId() != null && !request.sessionId().isBlank()) {
            try {
                info = sessions.sessionInfo(request.sessionId());
            } catch (ApiException ignored) {
                // Completion still works with a stale session; just omit host info.
            }
        }
        String systemPrompt = AiPrompts.completionSystem();
        String userPrompt = AiPrompts.completionUser(input, info, request.context());
        AiChatResult result = clients.forProtocol(route.runtime().protocol())
                .chat(route.runtime(), route.model(), systemPrompt,
                        List.of(new ChatTurn("user", userPrompt)), false, COMPLETION_MAX_TOKENS, 0.1);
        List<CompletionSuggestion> suggestions = CompletionPostProcessor.process(input, cursor, result.content());
        return new CompleteResponse(suggestions, route.model());
    }

    String connectionRules(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) {
            return null;
        }
        return store.read(state -> state.getConnections().stream()
                .filter(c -> connectionId.equals(c.getId()))
                .map(com.lshell.model.ConnectionProfile::getAiRules)
                .filter(rules -> rules != null && !rules.isBlank())
                .findFirst().orElse(null));
    }

    private ResolvedRoute resolveChatRoute() {
        RouteRef ref = store.read(state -> {
            AiRouting.Route route = state.getRouting().getChat();
            return new RouteRef(route.getProviderId(), route.getModel());
        });
        if (ref.providerId() == null || ref.providerId().isBlank() || ref.model() == null || ref.model().isBlank()) {
            throw ApiException.badRequest("AI_NOT_CONFIGURED", "尚未配置 AI 对话模型，请先在模型设置中选择供应商和模型。");
        }
        try {
            ProviderRuntime runtime = providers.runtimeFor(ref.providerId());
            return new ResolvedRoute(runtime, ref.model().trim());
        } catch (ApiException ex) {
            if ("PROVIDER_NOT_FOUND".equals(ex.getCode())) {
                throw ApiException.badRequest("AI_NOT_CONFIGURED", "AI 对话模型引用的供应商已不存在，请重新配置模型。");
            }
            throw ex;
        }
    }

    private ResolvedRoute resolveCompletionRoute() {
        RouteRef ref = store.read(state -> {
            AiRouting.Route completion = state.getRouting().getCompletion();
            AiRouting.Route chat = state.getRouting().getChat();
            AiRouting.Route chosen = completion.isConfigured() ? completion : chat;
            return new RouteRef(chosen.getProviderId(), chosen.getModel());
        });
        if (ref.providerId() == null || ref.providerId().isBlank() || ref.model() == null || ref.model().isBlank()) {
            return null;
        }
        try {
            ProviderRuntime runtime = providers.runtimeFor(ref.providerId());
            return new ResolvedRoute(runtime, ref.model().trim());
        } catch (ApiException ex) {
            if ("PROVIDER_NOT_FOUND".equals(ex.getCode())) {
                return null;
            }
            throw ex;
        }
    }

    /**
     * The UI keeps one shared timeline, but model context is scoped to the requested session.
     * Messages from older clients have no session metadata and are retained for compatibility.
     */
    static List<ChatTurnDto> historyForSession(List<ChatTurnDto> messages, String sessionId) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        boolean hasTargetMetadata = messages.stream()
                .anyMatch(m -> m != null && m.sessionId() != null && !m.sessionId().isBlank());
        if (!hasTargetMetadata) {
            return messages;
        }
        return messages.stream()
                .filter(m -> m != null && sessionId.equals(m.sessionId()))
                .toList();
    }

    private List<ChatTurn> convertTurns(List<ChatTurnDto> messages) {
        List<ChatTurn> turns = new ArrayList<>();
        long totalChars = 0;
        for (ChatTurnDto dto : messages) {
            String role = dto.role() == null ? "" : dto.role().trim().toLowerCase(Locale.ROOT);
            String content = withTarget(dto.content() == null ? "" : dto.content(), dto.target());
            totalChars += content.length();
            if (totalChars > MAX_HISTORY_CHARS) {
                throw ApiException.badRequest("AI_HISTORY_TOO_LONG", "对话上下文过长，请开始新的对话。");
            }
            switch (role) {
                case "user" -> {
                    if (content.isBlank()) {
                        throw ApiException.badRequest("AI_INVALID_HISTORY", "用户消息不能为空。");
                    }
                    turns.add(new ChatTurn("user", content));
                }
                case "assistant" -> {
                    List<ToolCall> calls = new ArrayList<>();
                    if (dto.toolCalls() != null) {
                        for (ToolCallDto tc : dto.toolCalls()) {
                            String name = tc.name() == null || tc.name().isBlank() ? "run_command" : tc.name();
                            calls.add(new ToolCall(tc.id(), name,
                                    tc.command() == null ? "" : tc.command(),
                                    tc.explanation() == null ? "" : tc.explanation()));
                        }
                    }
                    turns.add(ChatTurn.assistant(content, calls));
                }
                case "tool" -> {
                    if (dto.toolCallId() == null || dto.toolCallId().isBlank()) {
                        throw ApiException.badRequest("AI_INVALID_HISTORY", "工具结果缺少 toolCallId。");
                    }
                    String name = dto.toolName() == null || dto.toolName().isBlank() ? "run_command" : dto.toolName();
                    turns.add(ChatTurn.toolResult(dto.toolCallId(), name,
                            content.isBlank() ? "(no output)" : content, Boolean.TRUE.equals(dto.error())));
                }
                default -> throw ApiException.badRequest("AI_INVALID_HISTORY", "未知的消息角色：" + role);
            }
        }
        return turns;
    }

    /** Keeps the shared timeline unambiguous when several connections are used in one chat. */
    private static String withTarget(String content, String target) {
        if (target == null || target.isBlank()) {
            return content;
        }
        String safe = target.replaceAll("[\\r\\n\\[\\]]", " ").trim();
        if (safe.isBlank()) {
            return content;
        }
        return "[目标连接：" + safe + "]\n" + content;
    }

    private record RouteRef(String providerId, String model) {
    }

    private record ResolvedRoute(ProviderRuntime runtime, String model) {
    }
}
