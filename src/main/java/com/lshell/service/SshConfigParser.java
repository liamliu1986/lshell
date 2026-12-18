package com.lshell.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Small, dependency-free parser for OpenSSH client config files. It extracts
 * concrete {@code Host} blocks; wildcard/default blocks and {@code Match}
 * blocks are ignored because they cannot be turned into direct connections.
 */
public final class SshConfigParser {

    private SshConfigParser() {
    }

    public record ParsedHost(String alias, String hostName, int port, String user, String identityFile) {
    }

    public static List<ParsedHost> parse(String content) {
        List<ParsedHost> result = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return result;
        }
        Block current = null;
        for (String rawLine : content.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int split = firstSeparator(line);
            if (split < 0) {
                continue;
            }
            String keyword = line.substring(0, split).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(split + 1).trim();
            if (value.startsWith("=")) {
                value = value.substring(1).trim();
            }
            if (keyword.equals("host")) {
                flush(current, result);
                List<String> patterns = tokenize(value);
                String concreteAlias = null;
                for (String pattern : patterns) {
                    if (isConcrete(pattern)) {
                        concreteAlias = pattern;
                        break;
                    }
                }
                current = concreteAlias == null ? null : new Block(concreteAlias);
                continue;
            }
            if (keyword.equals("match")) {
                flush(current, result);
                current = null;
                continue;
            }
            if (current == null) {
                continue;
            }
            String cleanValue = stripInlineComment(value);
            if (cleanValue.isEmpty()) {
                continue;
            }
            switch (keyword) {
                case "hostname" -> current.hostName = unquote(cleanValue);
                case "user" -> current.user = unquote(cleanValue);
                case "port" -> {
                    try {
                        int parsed = Integer.parseInt(unquote(cleanValue));
                        if (parsed >= 1 && parsed <= 65535) {
                            current.port = parsed;
                        }
                    } catch (NumberFormatException ignored) {
                        // keep default port
                    }
                }
                case "identityfile" -> {
                    if (current.identityFile == null) {
                        current.identityFile = unquote(cleanValue);
                    }
                }
                default -> {
                    // other directives are not needed for connection profiles
                }
            }
        }
        flush(current, result);
        return result;
    }

    private static void flush(Block block, List<ParsedHost> result) {
        if (block == null || block.alias == null || block.alias.isBlank()) {
            return;
        }
        String hostName = block.hostName == null || block.hostName.isBlank() ? block.alias : block.hostName;
        result.add(new ParsedHost(block.alias, hostName, block.port,
                block.user == null || block.user.isBlank() ? null : block.user,
                block.identityFile));
    }

    private static boolean isConcrete(String pattern) {
        if (pattern == null || pattern.isBlank()) {
            return false;
        }
        return !pattern.startsWith("!") && !pattern.contains("*") && !pattern.contains("?");
    }

    private static int firstSeparator(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (Character.isWhitespace(c) || c == '=') {
                return i;
            }
        }
        return -1;
    }

    private static List<String> tokenize(String value) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (Character.isWhitespace(c) && !inSingle && !inDouble) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private static String stripInlineComment(String value) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble && (i == 0 || Character.isWhitespace(value.charAt(i - 1)))) {
                return value.substring(0, i).trim();
            }
        }
        return value;
    }

    private static String unquote(String value) {
        String trimmed = value.trim();
        if (trimmed.length() >= 2) {
            char first = trimmed.charAt(0);
            char last = trimmed.charAt(trimmed.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return trimmed.substring(1, trimmed.length() - 1);
            }
        }
        return trimmed;
    }

    private static final class Block {
        private final String alias;
        private String hostName;
        private int port = 22;
        private String user;
        private String identityFile;

        private Block(String alias) {
            this.alias = alias;
        }
    }
}
