package com.scterm.ai;

import com.scterm.common.ApiException;
import com.scterm.model.AiChatResult;
import com.scterm.model.AiRouting;
import com.scterm.model.AppState;
import com.scterm.model.ChatTurn;
import com.scterm.model.ToolCall;
import com.scterm.service.ProviderService;
import com.scterm.ssh.TerminalSessionManager;
import com.scterm.store.AppStore;
import com.scterm.dto.AiDtos.ChatRequest;
import com.scterm.dto.AiDtos.ChatResponse;
import com.scterm.dto.AiDtos.ChatTurnDto;
import com.scterm.dto.AiDtos.CompleteRequest;
import com.scterm.dto.AiDtos.CompleteResponse;
import com.scterm.dto.AiDtos.CompletionSuggestion;
import com.scterm.dto.AiDtos.ToolCallDto;
import com.scterm.dto.AiDtos.Usage;
import com.scterm.dto.ProviderDtos.ProviderRuntime;
import com.scterm.dto.SshDtos.SessionInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AiService {

    private static final int MAX_HISTORY_CHARS = 300_000;
    private static final int CHAT_MAX_TOKENS = 2048;
    private static final Pattern LEADING_TARGET_MARKER =
            Pattern.compile("\\[目标连接：[^\\r\\n\\[\\]]{1,500}]");
    private static final int COMPLETION_MAX_TOKENS = 800;

    private final AppStore store;
    private final ProviderService providers;
    private final AiClientRegistry clients;
    private final TerminalSessionManager sessions;
    private final int maxToolRounds;

    public AiService(AppStore store, ProviderService providers, AiClientRegistry clients,
                     TerminalSessionManager sessions) {
        this(store, providers, clients, sessions, 50);
    }

    public AiService(AppStore store, ProviderService providers, AiClientRegistry clients,
                     TerminalSessionManager sessions, int maxToolRounds) {
        this.store = store;
        this.providers = providers;
        this.clients = clients;
        this.sessions = sessions;
        this.maxToolRounds = Math.max(10, Math.min(100, maxToolRounds));
    }

    public ChatResponse chat(ChatRequest request) {
        if (request == null || request.sessionId() == null || request.sessionId().isBlank()) {
            throw ApiException.badRequest("AI_CHAT_INVALID", "会话 ID 不能为空。");
        }
        if (request.messages() == null || request.messages().isEmpty()) {
            throw ApiException.badRequest("AI_CHAT_INVALID", "消息不能为空。");
        }
        SessionInfo info = sessions.sessionInfo(request.sessionId());
        List<ChatTurnDto> scopedMessages = historyForSession(request.messages(), request.sessionId());
        int usedToolRounds = countToolRounds(scopedMessages);
        if (usedToolRounds >= maxToolRounds) {
            throw ApiException.badRequest("AI_TOOL_ROUND_LIMIT",
                    "本次对话已达到 " + maxToolRounds
                            + " 轮命令执行上限（可配置范围 10–100）；为避免模型循环调用，已暂停自动续聊。"
                            + "请检查已有结果，或开始新的对话后继续。");
        }
        ResolvedRoute route = resolveChatRoute();
        List<ChatTurn> turns = convertTurns(scopedMessages);
        String connectionRules = connectionRules(info.connectionId());
        String systemPrompt = AiPrompts.chatSystem(info, request.context(),
                providers.globalPrompt(), connectionRules);
        AiChatResult result = clients.forProtocol(route.runtime().protocol())
                .chat(route.runtime(), route.model(), systemPrompt, turns, true, CHAT_MAX_TOKENS, 0.2);
        String content = result.content() == null ? "" : removeLeadingTargetMarkers(result.content());
        List<ToolCallDto> toolCalls = result.toolCalls().stream()
                .map(tc -> new ToolCallDto(tc.id(),
                        tc.name() == null || tc.name().isBlank() ? "run_command" : tc.name(),
                        tc.command() == null ? "" : tc.command(),
                        tc.explanation() == null ? "" : tc.explanation()))
                .toList();
        boolean hasExecutableCommand = toolCalls.stream()
                .anyMatch(tc -> tc.command() != null && !tc.command().isBlank());
        if (content.isBlank() && !hasExecutableCommand) {
            throw ApiException.badGateway("AI_EMPTY_RESPONSE",
                    "模型未给出有效回复（可能只返回了重复的目标标记）。请重试，或开始新的对话。");
        }
        return new ChatResponse(
                content,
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
                .map(com.scterm.model.ConnectionProfile::getAiRules)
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
    public static List<ChatTurnDto> historyForSession(List<ChatTurnDto> messages, String sessionId) {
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

    /**
     * Counts assistant turns that proposed at least one executable command in the
     * already session-scoped history. Each assistant response that triggers the
     * approve/execute/continue loop is one tool round, regardless of batch size.
     */
    public static int countToolRounds(List<ChatTurnDto> messages) {
        return countToolRounds(messages, null);
    }

    public static int countToolRounds(List<ChatTurnDto> messages, String sessionId) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int rounds = 0;
        for (ChatTurnDto message : messages) {
            if (message == null || !"assistant".equalsIgnoreCase(message.role())) {
                continue;
            }
            if (sessionId != null && !sessionId.isBlank()
                    && message.sessionId() != null && !sessionId.equals(message.sessionId())) {
                continue;
            }
            if (message.toolCalls() == null) {
                continue;
            }
            boolean hasCommand = message.toolCalls().stream()
                    .anyMatch(call -> call != null && call.command() != null && !call.command().isBlank());
            if (hasCommand) {
                rounds++;
            }
        }
        return rounds;
    }

    static List<ChatTurn> convertTurns(List<ChatTurnDto> messages) {
        List<ChatTurn> turns = new ArrayList<>();
        long totalChars = 0;
        for (ChatTurnDto dto : messages) {
            String role = dto.role() == null ? "" : dto.role().trim().toLowerCase(Locale.ROOT);
            String content = dto.content() == null ? "" : dto.content();
            if ("assistant".equals(role)) {
                content = removeLeadingTargetMarkers(content);
            }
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

    /**
     * Older turns were sent with a target prefix on every message. Some models echoed
     * that metadata until the reply consisted only of repeated markers. Remove those
     * prefixes from assistant content without touching user/tool content or text that
     * appears after the actual answer has started.
     */
    static String removeLeadingTargetMarkers(String content) {
        if (content == null || !content.startsWith("[目标连接：")) {
            return content;
        }
        Matcher matcher = LEADING_TARGET_MARKER.matcher(content);
        int position = 0;
        int answerStart = 0;
        boolean found = false;
        while (matcher.find(position) && matcher.start() == position) {
            found = true;
            answerStart = matcher.end();
            if (answerStart + 1 < content.length()
                    && content.charAt(answerStart) == '\r' && content.charAt(answerStart + 1) == '\n') {
                answerStart += 2;
            } else if (answerStart < content.length() && content.charAt(answerStart) == '\n') {
                answerStart++;
            }
            position = answerStart;
            while (position < content.length() && isTargetSeparator(content.charAt(position))) {
                position++;
            }
            answerStart = position;
        }
        return found ? content.substring(answerStart) : content;
    }

    private static boolean isTargetSeparator(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private record RouteRef(String providerId, String model) {
    }

    private record ResolvedRoute(ProviderRuntime runtime, String model) {
    }
}
