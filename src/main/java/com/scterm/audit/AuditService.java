package com.scterm.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scterm.common.FileIo;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Append-only local audit log for AI-proposed SSH commands.
 *
 * <p>The log uses one JSON object per line so a crash or a single corrupt line
 * does not make the whole audit history unreadable. Writes are synchronized in
 * this process. No remote output body is persisted by this service.</p>
 */
public final class AuditService {

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final int MAX_ERROR_LENGTH = 500;
    private static final int MAX_COMMAND_LENGTH = 20_000;

    private final ObjectMapper mapper;
    private final Path file;
    private final Object writeLock = new Object();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "scterm-audit-writer");
        thread.setDaemon(true);
        return thread;
    });

    public AuditService(Path dataDir, ObjectMapper mapper) {
        this.mapper = mapper;
        Path auditDir = dataDir.resolve("audit");
        this.file = auditDir.resolve("command-audit.jsonl");
        try {
            Files.createDirectories(auditDir);
        } catch (Exception ignored) {
            // Audit is a best-effort side channel. The intended path is retained for
            // diagnostics and read/query methods degrade to an empty log if unavailable.
        }
    }

    /**
     * Enqueues an append without blocking the Swing EDT. Audit writing must be
     * best-effort and must not delay command approval or execution callbacks.
     */
    public void recordAsync(AuditRecord record) {
        try {
            writer.execute(() -> {
                try {
                    record(record);
                } catch (RuntimeException ignored) {
                    // Disk failures are intentionally non-fatal to the calling UI flow.
                }
            });
        } catch (RuntimeException ignored) {
            // The writer has been shut down or the queue rejected this event.
        }
    }

    public void shutdown() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(2, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException ex) {
            writer.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public Path file() {
        return file;
    }

    public AuditRecord record(AuditRecord record) {
        AuditRecord normalized = normalize(record);
        try {
            synchronized (writeLock) {
                FileIo.writeString(file, mapper.writeValueAsString(normalized) + System.lineSeparator(),
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
            }
            return normalized;
        } catch (Exception ex) {
            throw new IllegalStateException("无法写入审计日志：" + file, ex);
        }
    }

    public List<AuditRecord> list() {
        if (!Files.exists(file)) {
            return List.of();
        }
        List<AuditRecord> records = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                try {
                    AuditRecord record = mapper.readValue(line, AuditRecord.class);
                    if (record != null) {
                        records.add(record);
                    }
                } catch (Exception ignored) {
                    // A damaged trailing line must not prevent reading earlier audit entries.
                }
            }
        } catch (Exception ex) {
            throw new IllegalStateException("无法读取审计日志：" + file, ex);
        }
        records.sort(Comparator
                .comparingLong((AuditRecord r) -> r.timestamp() > 0 ? r.timestamp() : 0L)
                .reversed()
                .thenComparing(r -> r.id() == null ? "" : r.id()));
        return records;
    }

    public List<AuditRecord> query(String connectionId, String riskLevel, String status,
                                    String keyword, int limit) {
        return query(connectionId, riskLevel, status, keyword, null, null, limit);
    }

    public List<AuditRecord> query(String connectionId, String riskLevel, String status,
                                    String keyword, Long sinceEpochMillis, Long untilEpochMillis,
                                    int limit) {
        return query(connectionId, riskLevel, status, null, keyword,
                sinceEpochMillis, untilEpochMillis, limit);
    }

    public List<AuditRecord> query(String connectionId, String riskLevel, String status,
                                    String eventType, String keyword, Long sinceEpochMillis,
                                    Long untilEpochMillis, int limit) {
        String connection = trimToNull(connectionId);
        String risk = trimToNull(riskLevel);
        String state = trimToNull(status);
        String event = trimToNull(eventType);
        String text = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        Predicate<AuditRecord> predicate = record -> true;
        if (connection != null) {
            predicate = predicate.and(record -> connection.equals(record.connectionId()));
        }
        if (risk != null) {
            predicate = predicate.and(record -> risk.equalsIgnoreCase(record.riskLevel()));
        }
        if (state != null) {
            predicate = predicate.and(record -> state.equalsIgnoreCase(record.status()));
        }
        if (event != null) {
            predicate = predicate.and(record -> event.equalsIgnoreCase(record.eventType()));
        }
        if (!text.isEmpty()) {
            predicate = predicate.and(record -> contains(record.command(), text)
                    || contains(record.connectionName(), text)
                    || contains(record.errorMessage(), text)
                    || contains(record.detail(), text)
                    || contains(record.eventType(), text)
                    || contains(record.toolCallId(), text));
        }
        if (sinceEpochMillis != null) {
            long since = sinceEpochMillis;
            predicate = predicate.and(record -> record.timestamp() >= since);
        }
        if (untilEpochMillis != null) {
            long until = untilEpochMillis;
            predicate = predicate.and(record -> record.timestamp() <= until);
        }
        int max = limit <= 0 ? 500 : Math.min(limit, 5000);
        return list().stream().filter(predicate).limit(max).toList();
    }

    public String toJson(List<AuditRecord> records) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(
                    new AuditExport("scterm-command-audit", 1, Instant.now().toString(),
                            records == null ? List.of() : records));
        } catch (Exception ex) {
            throw new IllegalStateException("无法生成审计 JSON", ex);
        }
    }

    public String toMarkdown(List<AuditRecord> records) {
        List<AuditRecord> items = records == null ? List.of() : records;
        StringBuilder sb = new StringBuilder();
        sb.append("# Smartchat Term 命令审计报告\n\n");
        sb.append("- 生成时间：").append(TIME_FORMAT.format(Instant.now())).append('\n');
        sb.append("- 记录数量：").append(items.size()).append('\n');
        sb.append("- 说明：报告只包含命令/动作、目标、风险、审批、执行状态、输出长度和上传元数据；不包含远程输出或脚本正文。\n\n");
        if (items.isEmpty()) {
            sb.append("当前筛选条件下没有审计记录。\n");
            return sb.toString();
        }
        sb.append("| 时间 | 目标 | 风险 | 审批 | 状态 | 退出码 | 耗时 | 输出长度 | 命令 |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- | ---: | --- |\n");
        for (AuditRecord r : items) {
            sb.append('|').append(TIME_FORMAT.format(Instant.ofEpochMilli(r.timestamp())))
                    .append('|').append(escapeCell(display(r.connectionName())))
                    .append('|').append(escapeCell(display(r.riskLevel())))
                    .append('|').append(escapeCell(display(r.approval())))
                    .append('|').append(escapeCell(display(r.status())))
                    .append('|').append(r.exitCodeKnown() != null && r.exitCodeKnown() && r.exitCode() != null
                            ? r.exitCode() : "未知")
                    .append('|').append(r.durationMs() == null ? "-" : r.durationMs() + " ms")
                    .append('|').append(r.outputLength() == null ? "-" : r.outputLength())
                    .append('|').append(escapeCell(r.command()))
                    .append("|\n");
            if (r.errorMessage() != null && !r.errorMessage().isBlank()) {
                sb.append("\n> 错误：").append(r.errorMessage().replace("\n", " ")).append("\n");
            }
            if (r.detail() != null && !r.detail().isBlank()) {
                sb.append("\n> 详情（").append(display(r.eventType())).append("）：")
                        .append(r.detail().replace("\n", " ")).append("\n");
            }
        }
        return sb.toString();
    }

    private AuditRecord normalize(AuditRecord r) {
        long timestamp = r.timestamp() > 0 ? r.timestamp() : System.currentTimeMillis();
        String command = clip(r.command(), MAX_COMMAND_LENGTH);
        String error = clip(r.errorMessage(), MAX_ERROR_LENGTH);
        String detail = clip(r.detail(), 4_000);
        String eventType = safe(r.eventType());
        if (eventType == null || eventType.isBlank()) {
            eventType = "COMMAND";
        }
        String id = r.id() == null || r.id().isBlank()
                ? "audit_" + UUID.randomUUID().toString().replace("-", "")
                : r.id();
        return new AuditRecord(id, timestamp, r.connectionId(), safe(r.connectionName()),
                r.sessionId(), r.toolCallId(), command, safe(r.riskLevel()), safe(r.riskLabel()),
                r.riskReasons(), r.compound(), safe(r.approval()), safe(r.status()), r.exitCode(),
                r.exitCodeKnown(), r.timedOut(), r.durationMs(), r.outputLength(),
                r.outputTruncated(), error, eventType, detail);
    }

    private static boolean contains(String value, String lowerNeedle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() || "全部".equals(trimmed) || "ALL".equalsIgnoreCase(trimmed)
                ? null : trimmed;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String display(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "…[已截断]";
    }

    private static String escapeCell(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("|", "\\|").replace("\r", " ").replace("\n", "<br>");
    }

    private record AuditExport(String format, int version, String generatedAt, List<AuditRecord> records) {
    }
}
