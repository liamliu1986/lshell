package com.scterm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scterm.common.ApiException;
import com.scterm.dto.ProviderDtos.ProviderRuntime;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

abstract class AiHttpSupport {

    static final String TOOL_NAME = "run_command";
    static final String TOOL_DESCRIPTION =
            "在用户当前打开的交互式终端（SSH Shell）中执行一条 shell 命令。命令会直接输入到用户可见的 Shell 中运行，"
                    + "用户能实时看到执行过程；每次调用只执行一条命令，请勿执行 vim/top 等需要交互前台阻塞的程序。"
                    + "命令只有在用户明确批准后才会真正执行，执行结果（退出码与输出）会返回给你。";

    protected final ObjectMapper mapper;
    private final HttpClient httpClient;

    protected AiHttpSupport(ObjectMapper mapper) {
        this.mapper = mapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    protected JsonNode sendJson(String method, String url, Map<String, String> headers, JsonNode body, int timeoutSeconds,
                                ProviderRuntime provider) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Accept", "application/json");
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                    builder.header(entry.getKey(), entry.getValue());
                }
            }
            if (body != null) {
                builder.header("Content-Type", "application/json");
                builder.method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            String responseBody = response.body() == null ? "" : response.body();
            if (status < 200 || status >= 300) {
                throw providerError(provider, status, extractErrorMessage(responseBody));
            }
            if (responseBody.isBlank()) {
                throw ApiException.badGateway("AI_PROVIDER_ERROR",
                        "模型服务「" + provider.name() + "」返回了空响应（HTTP " + status + "）。");
            }
            try {
                JsonNode root = mapper.readTree(responseBody);
                if (root.has("error") && !root.get("error").isNull()) {
                    throw ApiException.badGateway("AI_PROVIDER_ERROR",
                            "模型服务「" + provider.name() + "」返回错误：" + extractErrorMessage(responseBody));
                }
                return root;
            } catch (ApiException ex) {
                throw ex;
            } catch (Exception ex) {
                throw ApiException.badGateway("AI_PROVIDER_ERROR",
                        "模型服务「" + provider.name() + "」返回了无法解析的响应（HTTP " + status + "）。");
            }
        } catch (HttpTimeoutException ex) {
            throw ApiException.badGateway("AI_PROVIDER_TIMEOUT",
                    "模型服务「" + provider.name() + "」请求超时（" + timeoutSeconds + " 秒），请检查网络或稍后重试。");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw ApiException.badGateway("AI_PROVIDER_ERROR", "调用模型服务被中断。");
        } catch (IOException | IllegalArgumentException ex) {
            String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            throw ApiException.badGateway("AI_PROVIDER_UNREACHABLE",
                    "无法连接到模型服务「" + provider.name() + "」(" + provider.baseUrl() + ")："
                            + truncate(detail, 200));
        }
    }

    private ApiException providerError(ProviderRuntime provider, int status, String detail) {
        StringBuilder message = new StringBuilder();
        message.append("模型服务「").append(provider.name()).append("」返回错误（HTTP ").append(status).append("）");
        if (detail != null && !detail.isBlank()) {
            message.append("：").append(truncate(detail, 500));
        }
        if (status == 401 || status == 403) {
            message.append("。请检查 API Key 是否正确以及是否有权限使用该模型。");
        } else if (status == 404) {
            message.append("。请检查 Base URL 与模型名称是否正确。");
        } else if (status == 429) {
            message.append("。请求过于频繁或额度不足，请稍后重试。");
        }
        return ApiException.badGateway("AI_PROVIDER_ERROR", message.toString());
    }

    protected String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode error = root.path("error");
            if (error.isTextual()) {
                return error.asText();
            }
            if (error.has("message")) {
                return error.get("message").asText();
            }
            if (root.has("message")) {
                return root.get("message").asText();
            }
            if (root.has("detail")) {
                return root.get("detail").asText();
            }
        } catch (Exception ignored) {
            // fall through to raw body
        }
        return body.replaceAll("\\s+", " ").trim();
    }

    protected ObjectNode toolParameters() {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ObjectNode command = properties.putObject("command");
        command.put("type", "string");
        command.put("description", "要执行的完整单行 shell 命令");
        ObjectNode explanation = properties.putObject("explanation");
        explanation.put("type", "string");
        explanation.put("description", "用一两句话说明执行这条命令的目的以及可能的影响");
        schema.putArray("required").add("command").add("explanation");
        return schema;
    }

    protected static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max) + "…";
    }

    protected static String blankToEmpty(String value) {
        return value == null ? "" : value;
    }
}
