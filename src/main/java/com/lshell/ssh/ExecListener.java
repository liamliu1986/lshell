package com.lshell.ssh;

import com.lshell.dto.SshDtos.ExecResult;

/**
 * Receives live progress from an AI command executed through a separate SSH
 * exec channel. The callbacks are invoked on the background execution thread;
 * UI implementations must switch to the Swing Event Dispatch Thread.
 */
public interface ExecListener {
    default void onStart(String command) {
    }

    default void onOutput(String chunk, boolean stderr) {
    }

    default void onFinish(ExecResult result) {
    }
}
