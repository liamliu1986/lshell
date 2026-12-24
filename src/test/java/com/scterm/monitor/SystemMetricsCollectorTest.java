package com.scterm.monitor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemMetricsCollectorTest {

    private static String sample(long user, long system, long idle, long rx, long tx) {
        return """
                #CPU
                cpu  %d 0 %d %d 0 0 0 0 0 0
                #LOAD
                0.50 0.40 0.30 1/123 4567
                #MEM
                MemTotal:        8000000 kB
                MemFree:         1000000 kB
                MemAvailable:    3000000 kB
                Buffers:          200000 kB
                Cached:          1000000 kB
                SwapTotal:       2000000 kB
                SwapFree:        1500000 kB
                #DISK
                Filesystem     1024-blocks     Used Available Capacity Mounted on
                /dev/sda1         50000000 20000000  27500000      43%% /
                tmpfs              4000000        0   4000000       0%% /dev/shm
                /dev/sdb1         10000000  1000000   8500000      11%% /data
                #NET
                Inter-|   Receive                                                |  Transmit
                 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                    lo: 999999 10 0 0 0 0 0 0 999999 10 0 0 0 0 0 0
                  eth0: %d 100 0 0 0 0 0 0 %d 200 0 0 0 0 0 0
                  eth1: 1000 10 0 0 0 0 0 0 2000 20 0 0 0 0 0 0
                """.formatted(user, system, idle, rx, tx);
    }

    @Test
    void parsesResourcesAndComputesRates() throws Exception {
        SystemMetricsCollector collector = new SystemMetricsCollector();
        long t0 = System.currentTimeMillis();
        long rx1 = 100_000;
        long tx1 = 50_000;
        SystemMetricsCollector.SystemMetrics first = collector.snapshot("s1", sample(100, 50, 850, rx1, tx1));
        assertEquals(15.0, first.cpuPercent(), 0.01); // 150 busy / 1000 total
        assertEquals(0.5, first.load1(), 0.001);
        assertEquals(0.4, first.load5(), 0.001);
        assertEquals(0.3, first.load15(), 0.001);
        assertEquals(8_000_000, first.memTotalKb());
        assertEquals(5_000_000, first.memUsedKb());
        assertEquals(62.5, first.memPercent(), 0.01);
        assertEquals(2_000_000, first.swapTotalKb());
        assertEquals(500_000, first.swapUsedKb());
        assertEquals(25.0, first.swapPercent(), 0.01);
        assertEquals(50_000_000, first.diskTotalKb());
        assertEquals(20_000_000, first.diskUsedKb());
        assertEquals(43.0, first.diskPercent(), 0.01);
        assertEquals(2, first.diskMounts().size());
        assertEquals("/", first.diskMounts().get(0).mount());
        assertEquals("/data", first.diskMounts().get(1).mount());
        assertFalse(first.diskMounts().stream().anyMatch(m -> m.mount().equals("/dev/shm")));
        assertEquals(rx1 + 1000, first.netRxTotalBytes());
        assertEquals(tx1 + 2000, first.netTxTotalBytes());
        assertEquals(0.0, first.netRxBytesPerSec(), 0.0001);
        assertEquals(0.0, first.netTxBytesPerSec(), 0.0001);

        Thread.sleep(1100);
        SystemMetricsCollector.SystemMetrics second = collector.snapshot("s1", sample(300, 100, 1600, rx1 + 400_000, tx1 + 100_000));
        // Delta: busy 250, total 1000 -> 25%
        assertEquals(25.0, second.cpuPercent(), 0.01);
        assertTrue(second.netRxBytesPerSec() > 200_000 && second.netRxBytesPerSec() < 450_000,
                "rx rate was " + second.netRxBytesPerSec());
        assertTrue(second.netTxBytesPerSec() > 50_000 && second.netTxBytesPerSec() < 120_000,
                "tx rate was " + second.netTxBytesPerSec());
        assertTrue(second.timestamp() >= t0);
    }

    @Test
    void handlesEmptyOrMalformedOutputGracefully() {
        SystemMetricsCollector collector = new SystemMetricsCollector();
        SystemMetricsCollector.SystemMetrics metrics = collector.snapshot("bad", "#CPU\ncpu\n#LOAD\n#MEM\n#DISK\n#NET\n");
        assertEquals(0.0, metrics.cpuPercent(), 0.001);
        assertEquals(0.0, metrics.memPercent(), 0.001);
        assertEquals(0.0, metrics.diskPercent(), 0.001);
        assertTrue(metrics.diskMounts().isEmpty());
        SystemMetricsCollector.SystemMetrics none = collector.snapshot("none", null);
        assertEquals(0, none.memTotalKb());
    }

    @Test
    void formatsByteSizes() {
        assertEquals("512 B", SystemMetricsCollector.formatBytes(512));
        assertEquals("1.5 KB", SystemMetricsCollector.formatBytes(1536));
        assertEquals("2.0 MB", SystemMetricsCollector.formatBytes(2 * 1024 * 1024));
        assertEquals("1.50 GB", SystemMetricsCollector.formatBytes(1.5 * 1024 * 1024 * 1024));
    }
}
