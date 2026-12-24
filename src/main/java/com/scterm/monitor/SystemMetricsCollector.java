package com.scterm.monitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects Linux system resource metrics (CPU, memory, network, disk, load)
 * from a single read-only shell command and computes CPU / network rates from
 * consecutive snapshots. Shared by the Windows dashboard and the Android app.
 */
public class SystemMetricsCollector {

    public static final String COMMAND =
            "echo '#CPU'; grep '^cpu ' /proc/stat; echo '#LOAD'; cat /proc/loadavg; "
                    + "echo '#MEM'; cat /proc/meminfo; echo '#DISK'; df -Pk 2>/dev/null; "
                    + "echo '#NET'; cat /proc/net/dev";

    private static final Pattern DISK_LINE = Pattern.compile(
            "^(\\S+)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)%\\s+(.+)$");

    public record DiskMount(String filesystem, String mount, long totalKb, long usedKb,
                            long availableKb, int percent) {
    }

    public record SystemMetrics(
            long timestamp,
            double cpuPercent,
            double load1,
            double load5,
            double load15,
            long memTotalKb,
            long memUsedKb,
            long memAvailableKb,
            double memPercent,
            long swapTotalKb,
            long swapUsedKb,
            double swapPercent,
            double netRxBytesPerSec,
            double netTxBytesPerSec,
            long netRxTotalBytes,
            long netTxTotalBytes,
            long diskTotalKb,
            long diskUsedKb,
            long diskAvailableKb,
            double diskPercent,
            List<DiskMount> diskMounts
    ) {
    }

    private static final class Previous {
        long cpuTotal;
        long cpuIdle;
        long netRx;
        long netTx;
        long timeMs;
    }

    private final Map<String, Previous> previousByKey = new ConcurrentHashMap<>();

    /** Parses the output of {@link #COMMAND} and tracks rates per {@code key} (usually the session id). */
    public SystemMetrics snapshot(String key, String output) {
        Map<String, List<String>> sections = splitSections(output == null ? "" : output);
        long now = System.currentTimeMillis();

        // ---- CPU ----
        double cpuPercent = 0;
        long cpuTotal = 0;
        long cpuIdle = 0;
        List<String> cpuLines = sections.getOrDefault("CPU", List.of());
        if (!cpuLines.isEmpty()) {
            String[] parts = cpuLines.get(0).trim().split("\\s+");
            for (int i = 1; i < parts.length; i++) {
                try {
                    long value = Long.parseLong(parts[i]);
                    cpuTotal += value;
                    if (i == 4 || i == 5) { // idle + iowait
                        cpuIdle += value;
                    }
                } catch (NumberFormatException ignored) {
                    // ignore malformed columns
                }
            }
            if (cpuTotal > 0) {
                cpuPercent = 100.0 * (cpuTotal - cpuIdle) / cpuTotal;
            }
        }

        // ---- Load average ----
        double load1 = 0;
        double load5 = 0;
        double load15 = 0;
        List<String> loadLines = sections.getOrDefault("LOAD", List.of());
        if (!loadLines.isEmpty()) {
            String[] parts = loadLines.get(0).trim().split("\\s+");
            if (parts.length >= 3) {
                try {
                    load1 = Double.parseDouble(parts[0]);
                    load5 = Double.parseDouble(parts[1]);
                    load15 = Double.parseDouble(parts[2]);
                } catch (NumberFormatException ignored) {
                    // ignore
                }
            }
        }

        // ---- Memory ----
        Map<String, Long> mem = new LinkedHashMap<>();
        for (String line : sections.getOrDefault("MEM", List.of())) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim();
            String[] parts = line.substring(colon + 1).trim().split("\\s+");
            if (parts.length > 0) {
                try {
                    mem.put(name, Long.parseLong(parts[0]));
                } catch (NumberFormatException ignored) {
                    // ignore
                }
            }
        }
        long memTotal = mem.getOrDefault("MemTotal", 0L);
        long memFree = mem.getOrDefault("MemFree", 0L);
        long buffers = mem.getOrDefault("Buffers", 0L);
        long cached = mem.getOrDefault("Cached", 0L);
        long memAvailable = mem.getOrDefault("MemAvailable", memFree + buffers + cached);
        if (memAvailable > memTotal) {
            memAvailable = memTotal;
        }
        long memUsed = Math.max(0, memTotal - memAvailable);
        double memPercent = memTotal > 0 ? 100.0 * memUsed / memTotal : 0;
        long swapTotal = mem.getOrDefault("SwapTotal", 0L);
        long swapFree = mem.getOrDefault("SwapFree", 0L);
        long swapUsed = Math.max(0, swapTotal - swapFree);
        double swapPercent = swapTotal > 0 ? 100.0 * swapUsed / swapTotal : 0;

        // ---- Network ----
        long netRx = 0;
        long netTx = 0;
        for (String line : sections.getOrDefault("NET", List.of())) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String iface = line.substring(0, colon).trim();
            if (iface.isEmpty() || "lo".equals(iface)) {
                continue;
            }
            String[] parts = line.substring(colon + 1).trim().split("\\s+");
            if (parts.length >= 9) {
                try {
                    netRx += Long.parseLong(parts[0]);
                    netTx += Long.parseLong(parts[8]);
                } catch (NumberFormatException ignored) {
                    // ignore malformed rows
                }
            }
        }

        // ---- Disk ----
        List<DiskMount> mounts = new ArrayList<>();
        for (String line : sections.getOrDefault("DISK", List.of())) {
            Matcher matcher = DISK_LINE.matcher(line.trim());
            if (!matcher.matches()) {
                continue;
            }
            String fs = matcher.group(1);
            String mount = matcher.group(6).trim();
            if (fs.startsWith("tmpfs") || fs.startsWith("devtmpfs") || fs.startsWith("udev")
                    || mount.startsWith("/snap") || mount.startsWith("/run") || mount.startsWith("/sys")
                    || mount.startsWith("/proc") || mount.startsWith("/dev")) {
                continue;
            }
            long total = parseLong(matcher.group(2));
            long used = parseLong(matcher.group(3));
            long avail = parseLong(matcher.group(4));
            int percent = (int) parseLong(matcher.group(5));
            if (total <= 0) {
                continue;
            }
            mounts.add(new DiskMount(fs, mount, total, used, avail, percent));
        }
        mounts.sort((a, b) -> {
            if ("/".equals(a.mount())) {
                return "/".equals(b.mount()) ? 0 : -1;
            }
            if ("/".equals(b.mount())) {
                return 1;
            }
            return a.mount().compareTo(b.mount());
        });
        DiskMount root = null;
        for (DiskMount m : mounts) {
            if ("/".equals(m.mount())) {
                root = m;
                break;
            }
        }
        if (root == null && !mounts.isEmpty()) {
            root = mounts.get(0);
        }
        long diskTotal = root == null ? 0 : root.totalKb();
        long diskUsed = root == null ? 0 : root.usedKb();
        long diskAvail = root == null ? 0 : root.availableKb();
        double diskPercent = root == null ? 0 : root.percent();

        // ---- Rate calculation ----
        double cpuRate = cpuPercent;
        double rxRate = 0;
        double txRate = 0;
        Previous prev = previousByKey.computeIfAbsent(key == null ? "default" : key, k -> new Previous());
        synchronized (prev) {
            if (prev.timeMs > 0 && prev.cpuTotal > 0 && cpuTotal > prev.cpuTotal) {
                long totalDelta = cpuTotal - prev.cpuTotal;
                long idleDelta = Math.max(0, cpuIdle - prev.cpuIdle);
                cpuRate = clampPercent(100.0 * (totalDelta - idleDelta) / totalDelta);
            }
            long elapsed = now - prev.timeMs;
            if (prev.timeMs > 0 && elapsed > 0 && prev.netRx >= 0 && prev.netTx >= 0) {
                long rxDelta = netRx >= prev.netRx ? netRx - prev.netRx : 0;
                long txDelta = netTx >= prev.netTx ? netTx - prev.netTx : 0;
                rxRate = rxDelta * 1000.0 / elapsed;
                txRate = txDelta * 1000.0 / elapsed;
            }
            prev.cpuTotal = cpuTotal;
            prev.cpuIdle = cpuIdle;
            prev.netRx = netRx;
            prev.netTx = netTx;
            prev.timeMs = now;
        }

        return new SystemMetrics(now, round1(clampPercent(cpuRate)), load1, load5, load15,
                memTotal, memUsed, memAvailable, round1(memPercent),
                swapTotal, swapUsed, round1(swapPercent),
                round1(rxRate), round1(txRate), netRx, netTx,
                diskTotal, diskUsed, diskAvail, diskPercent,
                List.copyOf(mounts));
    }

    private static Map<String, List<String>> splitSections(String output) {
        Map<String, List<String>> sections = new LinkedHashMap<>();
        String current = "";
        for (String raw : output.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String line = raw.trim();
            if (line.equals("#CPU") || line.equals("#LOAD") || line.equals("#MEM")
                    || line.equals("#DISK") || line.equals("#NET")) {
                current = line.substring(1);
                sections.computeIfAbsent(current, k -> new ArrayList<>());
            } else if (!current.isEmpty()) {
                sections.get(current).add(raw);
            }
        }
        return sections;
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static double clampPercent(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return 0;
        }
        return Math.max(0, Math.min(100, value));
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /** Human-readable byte size (e.g. "1.2 MB"). */
    public static String formatBytes(double bytes) {
        if (bytes < 0) {
            bytes = 0;
        }
        if (bytes < 1024) {
            return String.format(Locale.ROOT, "%.0f B", bytes);
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        double gb = mb / 1024.0;
        if (gb < 1024) {
            return String.format(Locale.ROOT, "%.2f GB", gb);
        }
        return String.format(Locale.ROOT, "%.2f TB", gb / 1024.0);
    }
}
