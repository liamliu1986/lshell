package com.lshell.model;

/**
 * Normalized representation of a {@code run_command} tool call.
 */
public record ToolCall(String id, String name, String command, String explanation) {
}
