package com.scterm.audit;

import java.util.List;

/**
 * One auditable AI command decision or execution result.
 *
 * <p>The remote command text is retained because it is the action under audit.
 * Remote stdout/stderr are intentionally not stored here: only their length and
 * truncation status are recorded, so routine logs and sensitive command output
 * do not get duplicated into an additional plain-text file.</p>
 */
public record AuditRecord(
        String id,
        long timestamp,
        String connectionId,
        String connectionName,
        String sessionId,
        String toolCallId,
        String command,
        String riskLevel,
        String riskLabel,
        List<String> riskReasons,
        boolean compound,
        String approval,
        String status,
        Integer exitCode,
        Boolean exitCodeKnown,
        Boolean timedOut,
        Long durationMs,
        Integer outputLength,
        Boolean outputTruncated,
        String errorMessage
) {
    public AuditRecord {
        riskReasons = riskReasons == null ? List.of() : List.copyOf(riskReasons);
    }
}
