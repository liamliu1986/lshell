package com.lshell.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lshell.common.ApiException;
import com.lshell.dto.ProviderDtos.ProviderRuntime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Android HTTP transport for AI provider clients. Mirrors the desktop
 * {@code AiHttpSupport} contract (same methods/messages) but uses
 * {@link HttpURLConnection} because {@code java.net.http} is not available on
 * Android.
 */
abstract class AiHttpSupport {

    static final String TOOL_NAME = "run_command";
    static final String TOOL_DESCRIPTION =
            "在用户当前打开的交互式终端（SSH Shell）中执行一条 shell 命令。命令会直接输入到用户可见的 Shell 中运行，"
                    + "用户能实时看到执行过程；每次调用只执行一条命令，请勿执行 vim/top 等需要交互前台阻塞的程序。"
                    + "命令只有在用户明确批准后才会真正执行，执行结果（退出码与输出）会返回给你。";

    protected final ObjectMapper mapper;

    protected AiHttpSupport(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    protected JsonNode sendJson(String method, String url, Map<String, String> headers, JsonNode body,
                                int timeoutSeconds, ProviderRuntime provider) {
        HttpURLConnection connection = null;
        try {
            URL target = URI.create(url).toURL();
            connection = (HttpURLConnection) target.openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(Math.max(1, timeoutSeconds) * 1000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                    connection.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = mapper.writeValueAsBytes(body);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(bytes);
                }
            } else {
                connection.setDoOutput(false);
            }

            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String responseBody = readAll(stream);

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
        } catch (SocketTimeoutException ex) {
            throw ApiException.badGateway("AI_PROVIDER_TIMEOUT",
                    "模型服务「" + provider.name() + "」请求超时（" + timeoutSeconds + " 秒），请检查网络或稍后重试。");
        } catch (IOException | IllegalArgumentException ex) {
            String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            throw ApiException.badGateway("AI_PROVIDER_UNREACHABLE",
                    "无法连接到模型服务「" + provider.name() + "」(" + provider.baseUrl() + ")："
                            + truncate(detail, 200));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (InputStream in = stream) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toString(StandardCharsets.UTF_8.name());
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
