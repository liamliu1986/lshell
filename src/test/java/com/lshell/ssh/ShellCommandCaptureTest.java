package com.lshell.ssh;

import com.lshell.dto.SshDtos.ExecResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShellCommandCaptureTest {

    private static String feed(ShellCommandCapture capture, String stream, int chunkSize) {
        StringBuilder displayed = new StringBuilder();
        char[] drainBuf = new char[16];
        for (int offset = 0; offset < stream.length(); offset += chunkSize) {
            int len = Math.min(chunkSize, stream.length() - offset);
            char[] chunk = stream.substring(offset, offset + len).toCharArray();
            capture.accept(chunk, 0, chunk.length);
            int n;
            while ((n = capture.drain(drainBuf, 0, drainBuf.length)) > 0) {
                displayed.append(drainBuf, 0, n);
            }
        }
        return displayed.toString();
    }

    private static String simpleStream(ShellCommandCapture capture, String output, int exitCode) {
        String wire = capture.wireInput();
        String echo = wire.substring(0, wire.length() - 1) + "\r\n";
        return echo
                + "\r\n"
                + "\u001b]1;echo\u0007" + capture.beginToken() + "\r\n"
                + output
                + "\r\n" + capture.endToken() + ":" + exitCode + "\r\n"
                + "$ ";
    }

    @Test
    void wireInputContainsHiddenWrapperAndCommand() {
        ShellCommandCapture capture = new ShellCommandCapture("uname -a", 30_000);
        String wire = capture.wireInput();
        assertTrue(wire.startsWith(capture.hiddenPrefix()));
        assertTrue(wire.contains("uname -a"));
        assertTrue(wire.contains(capture.hiddenSuffix()));
        assertTrue(wire.endsWith("\r"));
        assertTrue(capture.beginToken().matches("_B_[0-9a-f]{8}_"));
        assertTrue(capture.endToken().matches("_E_[0-9a-f]{8}_"));
        assertFalse(capture.isCompleted());
    }

    @Test
    void streamsCleanDisplayAndCapturesOutputAndExitCode() {
        ShellCommandCapture capture = new ShellCommandCapture("echo hi", 30_000);
        String displayed = feed(capture, simpleStream(capture, "hi\r\n", 0), 7);

        assertTrue(capture.isCompleted());
        assertEquals(0, capture.exitCode());
        assertFalse(displayed.contains(capture.beginToken()));
        assertFalse(displayed.contains(capture.endToken()));
        assertFalse(displayed.contains(capture.hiddenPrefix()));
        assertFalse(displayed.contains(capture.hiddenSuffix()));
        assertTrue(displayed.contains("echo hi"));
        assertTrue(displayed.contains("hi"));
        assertTrue(displayed.endsWith("$ "));

        ExecResult result = capture.toResult(false, 42);
        assertEquals(0, result.exitCode());
        assertEquals("hi", result.output());
        assertFalse(result.timedOut());
        assertFalse(result.truncated());
        assertEquals(42, result.durationMs());
    }

    @Test
    void capturesNonZeroExitAndOutputWithoutTrailingNewline() {
        ShellCommandCapture capture = new ShellCommandCapture("ls /nope", 30_000);
        feed(capture, simpleStream(capture, "ls: cannot access '/nope'", 2), 5);
        assertTrue(capture.isCompleted());
        assertEquals(2, capture.exitCode());
        ExecResult result = capture.toResult(false, 5);
        assertEquals(2, result.exitCode());
        assertEquals("ls: cannot access '/nope'", result.output());
    }

    @Test
    void stripsAnsiEscapesFromOutputButKeepsPlainText() {
        ShellCommandCapture capture = new ShellCommandCapture("printf color", 30_000);
        feed(capture, simpleStream(capture, "\u001b[31mred\u001b[0m", 3), 4);
        ExecResult result = capture.toResult(false, 1);
        assertEquals("red", result.output());
    }

    @Test
    void handlesEmptyOutput() {
        ShellCommandCapture capture = new ShellCommandCapture("true", 30_000);
        String displayed = feed(capture, simpleStream(capture, "", 0), 9);
        ExecResult result = capture.toResult(false, 1);
        assertEquals(0, result.exitCode());
        assertEquals("", result.output());
        assertFalse(displayed.contains("_B_"));
        assertFalse(displayed.contains("_E_"));
    }

    @Test
    void truncatesVeryLongOutputAndKeepsFirstPart() {
        ShellCommandCapture capture = new ShellCommandCapture("big", 1024);
        String big = "x".repeat(5000);
        feed(capture, simpleStream(capture, big, 0), 64);
        ExecResult result = capture.toResult(false, 10);
        assertTrue(result.truncated());
        assertTrue(result.output().startsWith("x".repeat(1024)));
        assertTrue(result.output().contains("输出过长，已截断"));
        assertTrue(result.output().length() < 1200);
    }

    @Test
    void timeoutResultKeepsPartialOutputAndMarksTimedOut() {
        ShellCommandCapture capture = new ShellCommandCapture("sleep 60", 30_000);
        String wire = capture.wireInput();
        String stream = wire.substring(0, wire.length() - 1) + "\r\n"
                + "\r\n" + capture.beginToken() + "\r\n"
                + "partial output";
        String displayed = feed(capture, stream, 6);
        assertFalse(capture.isCompleted());
        assertTrue(displayed.contains("partial output"));
        ExecResult result = capture.toResult(true, 2000);
        assertTrue(result.timedOut());
        assertEquals(-1, result.exitCode());
        assertEquals("partial output", result.output());
    }

    @Test
    void awaitsAndWakesOnAbortOrCompletion() throws Exception {
        ShellCommandCapture capture = new ShellCommandCapture("cmd", 30_000);
        assertFalse(capture.awaitDone(20));
        feed(capture, simpleStream(capture, "ok", 0), 32);
        assertTrue(capture.awaitDone(20));

        ShellCommandCapture aborted = new ShellCommandCapture("cmd", 30_000);
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(80);
            } catch (InterruptedException ignored) {
            }
            aborted.abort();
        });
        t.start();
        assertFalse(aborted.awaitDone(3000));
        assertTrue(aborted.isAborted());
    }

    @Test
    void hiddenWrapperSplitAcrossReadChunksIsStillSuppressed() {
        ShellCommandCapture capture = new ShellCommandCapture("echo split", 30_000);
        String stream = simpleStream(capture, "split\r\n", 0);
        for (int chunk : new int[]{1, 2, 3, 17, 64, 256}) {
            ShellCommandCapture fresh = new ShellCommandCapture("echo split", 30_000);
            String shown = feed(fresh, stream.replace(capture.hiddenPrefix(), fresh.hiddenPrefix())
                    .replace(capture.hiddenSuffix(), fresh.hiddenSuffix())
                    .replace(capture.beginToken(), fresh.beginToken())
                    .replace(capture.endToken(), fresh.endToken()), chunk);
            assertFalse(shown.contains(fresh.hiddenPrefix()), "chunk=" + chunk);
            assertFalse(shown.contains(fresh.hiddenSuffix()), "chunk=" + chunk);
            assertTrue(shown.contains("echo split"), "chunk=" + chunk);
            assertTrue(shown.contains("split"), "chunk=" + chunk);
            assertEquals("split", fresh.toResult(false, 1).output(), "chunk=" + chunk);
        }
    }

    @Test
    void multilineCommandsArePreservedInWireInput() {
        ShellCommandCapture capture = new ShellCommandCapture("echo a\necho b\n", 30_000);
        String wire = capture.wireInput();
        assertTrue(wire.contains("echo a\recho b"));
        assertFalse(wire.contains("\n"));
    }

    @Test
    void displayedChunksAreOrderedWithoutLoss() {
        ShellCommandCapture capture = new ShellCommandCapture("seq", 30_000);
        String wire = capture.wireInput();
        StringBuilder expected = new StringBuilder();
        List<String> chunks = new ArrayList<>();
        chunks.add(wire.substring(0, wire.length() - 1) + "\r\n");
        chunks.add("\r\n" + capture.beginToken() + "\r\n");
        chunks.add("line1\r\nline2\r\n");
        chunks.add("\r\n" + capture.endToken() + ":0\r\n");
        chunks.add("prompt$ ");
        char[] buf = new char[5];
        for (String c : chunks) {
            char[] chars = c.toCharArray();
            capture.accept(chars, 0, chars.length);
            int n;
            while ((n = capture.drain(buf, 0, buf.length)) > 0) {
                expected.append(buf, 0, n);
            }
        }
        String shown = expected.toString();
        assertTrue(shown.indexOf("seq") < shown.indexOf("line1"));
        assertTrue(shown.indexOf("line1") < shown.indexOf("line2"));
        assertTrue(shown.indexOf("line2") < shown.indexOf("prompt$ "));
        assertEquals("line1\nline2", capture.toResult(false, 1).output());
    }
}
