package com.scterm.security;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Conservative, local heuristic risk classification for AI-proposed commands.
 *
 * <p>This is not a complete POSIX shell parser. Unknown constructs and commands
 * are upgraded to L2. The current release still requires explicit human approval
 * for every command; this classification only makes the risk visible and lays
 * the groundwork for a future opt-in read-only auto-execution policy.</p>
 */
public final class CommandRiskAnalyzer {

    public enum Level {
        L0("普通只读"),
        L1("敏感只读"),
        L2("需确认的写入或未知操作"),
        L3("高风险变更"),
        L4("破坏性风险 / 额外确认");

        private final String label;

        Level(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Assessment(Level level, List<String> reasons, List<String> matchedRules,
                             boolean compound) {
        public Assessment {
            level = level == null ? Level.L2 : level;
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
            matchedRules = matchedRules == null ? List.of() : List.copyOf(matchedRules);
        }

        public String summary() {
            return String.join("；", reasons);
        }

        public boolean requiresExtraConfirmation() {
            return level == Level.L4;
        }
    }

    private record Result(Level level, String rule, String reason) {
    }

    private static final Set<String> STATUS_COMMANDS = Set.of(
            "uname", "uptime", "df", "free", "ps", "ss", "hostname", "date", "whoami",
            "pwd", "id", "arch", "nproc", "lsblk", "lscpu", "lsmod", "stat", "file",
            "du", "wc", "md5sum", "sha1sum", "sha256sum", "ip", "ethtool"
    );
    private static final Set<String> FILE_READ_COMMANDS = Set.of(
            "cat", "head", "tail", "less", "more", "grep", "egrep", "fgrep", "rg",
            "journalctl", "dmesg", "ls", "dir", "find", "sort", "uniq", "diff", "env",
            "printenv", "ceph", "rados", "rbd"
    );
    private static final Set<String> DATABASE_CLI = Set.of(
            "mysql", "mariadb", "psql", "postgres", "redis-cli", "mongo", "mongosh",
            "sqlplus", "sqlite3", "clickhouse-client", "cqlsh"
    );
    private static final Pattern DATABASE_MUTATION = Pattern.compile(
            "(?is)\\b(insert|update|delete|drop|alter|create|truncate|replace|grant|revoke)\\b"
                    + "|\\bflushall\\b|\\bflushdb\\b|\\bset\\s+global\\b|\\bshutdown\\b");
    private static final Set<String> SHELLS = Set.of("sh", "bash", "zsh", "ksh", "dash", "fish");
    private static final Set<String> MUTATING_SYSTEMCTL = Set.of(
            "start", "stop", "restart", "reload", "force-reload", "try-restart",
            "reload-or-restart", "enable", "disable", "reenable", "mask", "unmask",
            "preset", "edit", "daemon-reload", "daemon-reexec", "kill", "clean",
            "freeze", "thaw", "reset-failed"
    );
    private static final Set<String> READ_SYSTEMCTL = Set.of(
            "status", "is-active", "is-enabled", "is-failed", "show", "list-units",
            "list-unit-files", "list-timers", "list-sockets", "list-jobs", "cat",
            "show-environment", "get-default"
    );
    private static final Set<String> MUTATING_CONTAINER = Set.of(
            "run", "exec", "start", "stop", "restart", "kill", "rm", "rmi", "pause",
            "unpause", "update", "prune", "system", "build", "pull", "push", "commit",
            "cp", "rename", "scale", "apply", "create", "delete", "patch", "edit",
            "set", "drain", "cordon", "uncordon", "taint", "label", "annotate", "rollout"
    );
    private static final Set<String> READ_CONTAINER = Set.of(
            "ps", "logs", "log", "inspect", "stats", "top", "images", "version", "info",
            "events", "port", "diff", "history", "describe", "get", "explain", "api-resources",
            "cluster-info"
    );
    private static final Set<String> READ_CEPH_PREFIXES = Set.of(
            "status", "health", "df", "fsid", "quorum_status", "mon_status", "versions",
            "osd tree", "osd dump", "osd stat", "osd df", "osd perf", "osd blocked-by",
            "pg dump", "pg stat", "pg stat sum", "mon dump", "mds stat", "mgr stat",
            "fs ls", "fs status", "pool ls", "pool get", "crush dump", "config dump",
            "config get", "device ls", "device query-daemon-health-metrics"
    );
    private static final Set<String> CRITICAL_ROOTS = Set.of(
            "/", "/*", "/etc", "/etc/*", "/var", "/var/*", "/usr", "/usr/*", "/boot",
            "/boot/*", "/home", "/home/*", "/root", "/root/*", "/bin", "/sbin", "/lib",
            "/lib64", "/opt", "/opt/*"
    );
    private static final Pattern SUBSTITUTION = Pattern.compile(
            "\\$\\(([^()]*)\\)|<\\(([^()]*)\\)|`([^`]*)`");
    private static final Pattern REMOTE_SCRIPT_PIPE = Pattern.compile(
            "(?is)\\b(curl|wget)\\b[\\s\\S]*?\\|\\s*(?:sudo\\s+)?(?:sh|bash|zsh|ksh|dash)\\b");

    private CommandRiskAnalyzer() {
    }

    public static Assessment assess(String command) {
        if (command == null || command.isBlank()) {
            return single(Level.L2, "EMPTY_OR_UNKNOWN", "空命令或无法识别的操作，需要人工确认");
        }

        // Keep quoted program text available: awk/sed shells often contain the
        // very expressions that reveal execution or file-write side effects.
        // splitCommands and tokenize still respect quoting, so quoted separators
        // do not become separate shell commands.
        String active = command;
        String compact = active.replaceAll("\\s+", "");
        if (compact.contains(":(){:|:&};:")) {
            return single(Level.L4, "FORK_BOMB", "检测到 fork 炸弹特征，可能迅速耗尽进程和系统资源");
        }

        List<String> segments = splitCommands(active);
        boolean multiline = command.contains("\n") || command.contains("\r");
        boolean compound = multiline || segments.size() > 1;
        List<Result> results = new ArrayList<>();
        if (REMOTE_SCRIPT_PIPE.matcher(active).find()) {
            results.add(new Result(Level.L3, "REMOTE_SCRIPT_EXEC",
                    "检测到下载远程内容并直接交给 shell 执行，存在供应链和脚本篡改风险"));
        }

        for (String segment : segments) {
            if (!segment.isBlank()) {
                results.add(analyzeSegment(segment));
                Result redirection = analyzeFileRedirection(segment);
                if (redirection != null) {
                    results.add(redirection);
                }
            }
        }

        Matcher substitution = SUBSTITUTION.matcher(active);
        boolean hasSubstitution = false;
        while (substitution.find()) {
            hasSubstitution = true;
            String nested = firstNonNull(substitution.group(1), substitution.group(2), substitution.group(3));
            if (nested != null && !nested.isBlank()) {
                Assessment nestedAssessment = assess(nested);
                for (String rule : nestedAssessment.matchedRules()) {
                    results.add(new Result(nestedAssessment.level(), "NESTED_" + rule,
                            "命令替换中包含：" + firstReason(nestedAssessment)));
                }
            }
        }
        if (hasSubstitution) {
            results.add(new Result(Level.L2, "COMMAND_SUBSTITUTION",
                    "包含命令或进程替换，实际执行内容可能由子命令结果决定"));
        }

        Level highest = Level.L0;
        for (Result result : results) {
            if (result.level().ordinal() > highest.ordinal()) {
                highest = result.level();
            }
        }
        if (compound) {
            // L1 already requires approval; do not relabel a read-only pipeline
            // as a write/unknown operation merely because it uses a pipe.
            if (highest == Level.L0) {
                highest = Level.L2;
            }
            results.add(new Result(highest == Level.L0 ? Level.L2 : highest, "COMPOUND_COMMAND",
                    "包含多行脚本、管道或多个命令，需要检查每个组成部分"));
        }
        if (results.isEmpty()) {
            results.add(new Result(Level.L2, "UNKNOWN_COMMAND",
                    "无法可靠解析该命令，按未知操作要求人工确认"));
            highest = Level.L2;
        }

        Set<String> rules = new LinkedHashSet<>();
        Set<String> reasons = new LinkedHashSet<>();
        for (Result result : results) {
            rules.add(result.rule());
            reasons.add(result.reason());
        }
        if (reasons.isEmpty()) {
            Result fallback = genericResult(highest);
            rules.add(fallback.rule());
            reasons.add(fallback.reason());
        }
        return new Assessment(highest, new ArrayList<>(reasons).stream().limit(8).toList(),
                new ArrayList<>(rules).stream().limit(12).toList(), compound);
    }

    private static Result analyzeSegment(String segment) {
        List<String> tokens = tokenize(segment);
        if (tokens.isEmpty()) {
            return new Result(Level.L2, "UNKNOWN_SHELL_SYNTAX", "无法解析命令片段，需要人工确认");
        }
        int index = 0;
        while (index < tokens.size() && tokens.get(index).matches("[A-Za-z_][A-Za-z0-9_]*=.*")) {
            index++;
        }
        if (index >= tokens.size()) {
            return new Result(Level.L2, "SHELL_ASSIGNMENT", "包含 shell 变量或环境设置，需要人工确认");
        }

        String rawCommand = tokens.get(index);
        String command = baseName(rawCommand);
        List<String> args = tokens.subList(Math.min(index + 1, tokens.size()), tokens.size());
        if (Set.of("if", "then", "else", "elif", "for", "while", "until", "case", "function", "{", "}")
                .contains(command)) {
            return new Result(Level.L2, "SHELL_CONTROL_FLOW", "包含条件、循环或函数等 shell 控制结构，需要检查完整脚本");
        }
        if (Set.of("sudo", "doas").contains(command)) {
            int next = index + 1;
            while (next < tokens.size()) {
                String option = tokens.get(next);
                if (Set.of("-u", "--user", "-g", "--group", "-p", "--prompt", "-C", "-r", "-t", "-U")
                        .contains(option)) {
                    next += 2;
                } else if (option.startsWith("-")) {
                    next++;
                } else {
                    break;
                }
            }
            if (next < tokens.size()) {
                return analyzeSegment(String.join(" ", tokens.subList(next, tokens.size())));
            }
            return new Result(Level.L2, "PRIVILEGED_COMMAND", "包含提权操作，需要确认实际执行命令");
        }
        if (SHELLS.contains(command)) {
            for (int i = 0; i < args.size(); i++) {
                String arg = args.get(i);
                if (arg.equals("-c") || (arg.startsWith("-") && arg.contains("c") && i + 1 < args.size())) {
                    Assessment script = assess(args.get(i + 1));
                    return new Result(max(Level.L2, script.level()), "SHELL_DASH_C",
                            "通过 " + command + " -c 执行脚本：" + firstReason(script));
                }
            }
            return new Result(Level.L2, "SHELL_INTERPRETER", "调用 shell 解释器，需确认不会执行额外脚本或参数");
        }

        if (command.startsWith("mkfs") || Set.of("fdisk", "gdisk", "sgdisk", "parted", "wipefs",
                "blkdiscard", "shred").contains(command)) {
            return new Result(Level.L4, "DISK_DESTRUCTION",
                    "涉及分区、文件系统、擦除或块设备，可能不可逆地破坏数据");
        }
        if (command.equals("dd")) {
            boolean blockOutput = args.stream().anyMatch(a -> a.startsWith("of=/dev/"));
            return blockOutput
                    ? new Result(Level.L4, "DD_BLOCK_DEVICE", "dd 直接写入块设备，可能覆盖分区或磁盘数据")
                    : new Result(Level.L3, "DD_WRITE", "dd 可能直接覆盖文件或设备数据");
        }
        if (command.equals("rm")) {
            return analyzeRm(args);
        }
        if (command.equals("find")) {
            if (args.stream().anyMatch(a -> Set.of("-delete", "-exec", "-execdir", "-ok", "-okdir",
                    "-fprint", "-fprintf", "-fls").contains(a))) {
                return new Result(Level.L3, "FIND_EXEC_OR_DELETE",
                        "find 包含删除、执行命令或写文件动作，不只是查询目录");
            }
            return new Result(Level.L1, "FILE_OR_LOG_READ", "读取目录或文件元数据，需检查查找范围和参数");
        }
        if (command.equals("xargs")) {
            boolean executesDanger = args.stream().anyMatch(a -> Set.of("rm", "sh", "bash", "dd",
                    "chmod", "chown", "systemctl", "apt", "yum", "dnf", "kubectl", "docker").contains(baseName(a)));
            return executesDanger
                    ? new Result(Level.L3, "XARGS_EXEC", "xargs 可能把查找到的内容交给变更或删除命令执行")
                    : new Result(Level.L2, "XARGS_UNKNOWN", "xargs 会构造并执行后续命令，需要检查实际参数");
        }
        if (command.equals("sed")) {
            boolean inPlace = args.stream().anyMatch(a -> a.equals("-i") || a.startsWith("-i")
                    || a.startsWith("--in-place"));
            boolean executes = args.stream().anyMatch(a -> a.matches("(?s).*(^|[;/])[eEwW](\\s|$).*"));
            return inPlace || executes
                    ? new Result(Level.L3, "SED_WRITE_OR_EXEC", "sed 可能原地修改文件、写入文件或执行外部命令")
                    : new Result(Level.L1, "FILE_OR_LOG_READ", "sed 读取或转换文本，需确认没有使用原地写入和执行表达式");
        }
        if (command.equals("awk") || command.equals("gawk") || command.equals("mawk")) {
            if (args.stream().anyMatch(a -> a.contains("system(") || a.contains("print >") || a.contains("printf >"))) {
                return new Result(Level.L3, "AWK_EXEC_OR_WRITE", "awk 程序可能执行系统命令或写入文件");
            }
            return new Result(Level.L2, "AWK_PROGRAM", "awk 程序可能包含文件写入或其他副作用，需要检查完整表达式");
        }
        if (Set.of("chmod", "chown", "chgrp", "setfacl", "chattr", "ln", "mount", "umount").contains(command)) {
            return new Result(Level.L3, "PERMISSION_OR_MOUNT_CHANGE",
                    "涉及权限、属主、链接、文件属性或挂载状态变更");
        }
        if (Set.of("iptables", "ip6tables", "nft", "firewall-cmd", "ufw", "firewalld")
                .contains(command)) {
            boolean queryOnly = args.stream().anyMatch(a -> Set.of("-L", "--list", "--list-all",
                    "--get-active-zones", "status", "show").contains(a));
            return queryOnly
                    ? new Result(Level.L1, "FIREWALL_READ", "读取防火墙规则或状态，输出可能暴露网络配置")
                    : new Result(Level.L3, "FIREWALL_CHANGE", "可能修改防火墙规则、端口开放或网络访问控制");
        }
        if (Set.of("mv", "rmdir", "reboot", "shutdown", "poweroff", "halt", "init").contains(command)) {
            return new Result(Level.L3, "SYSTEM_OR_FILE_MUTATION", "可能移动/删除文件或改变系统运行状态");
        }
        if (Set.of("apt", "apt-get", "yum", "dnf", "zypper", "pacman", "snap", "flatpak", "pip", "pip3", "npm")
                .contains(command)) {
            return new Result(Level.L3, "PACKAGE_OR_SOFTWARE_CHANGE", "可能安装、升级、卸载软件包或执行包脚本");
        }
        if (command.equals("systemctl")) {
            String action = firstNonOption(args);
            if (MUTATING_SYSTEMCTL.contains(action)) {
                return new Result(Level.L3, "SERVICE_MUTATION", "systemctl " + action + " 会改变服务或系统状态");
            }
            if (READ_SYSTEMCTL.contains(action) || args.isEmpty()) {
                return new Result(Level.L0, "SERVICE_STATUS_READ", "只读查询服务或 systemd 状态");
            }
            return new Result(Level.L2, "SYSTEMCTL_UNKNOWN", "无法确认 systemctl 子命令是否只读，需要人工检查");
        }
        if (command.equals("service")) {
            String action = args.size() > 1 ? args.get(1) : "";
            if (Set.of("start", "stop", "restart", "reload", "force-reload").contains(action)) {
                return new Result(Level.L3, "SERVICE_MUTATION", "service " + action + " 会改变服务运行状态");
            }
            return new Result(Level.L1, "SERVICE_STATUS_READ", "查询服务状态，需确认没有调用服务脚本的变更动作");
        }
        if (Set.of("docker", "podman", "kubectl", "k", "helm").contains(command)) {
            String action = firstNonOption(args);
            if (MUTATING_CONTAINER.contains(action)) {
                return new Result(Level.L3, "CONTAINER_OR_CLUSTER_MUTATION",
                        command + " " + action + " 可能改变容器、编排或集群资源");
            }
            if (READ_CONTAINER.contains(action)) {
                return new Result(Level.L1, "CONTAINER_READ", "读取容器或集群信息，输出可能包含环境变量等敏感内容");
            }
            return new Result(Level.L2, "CONTAINER_UNKNOWN", "无法确认容器/编排命令是否会改变资源，需要人工检查");
        }
        if (command.equals("ceph")) {
            String joined = String.join(" ", args).toLowerCase(Locale.ROOT).strip();
            if (args.contains("-s") || args.contains("--status") || READ_CEPH_PREFIXES.stream().anyMatch(joined::startsWith)) {
                return new Result(Level.L1, "CEPH_READ", "只读查询 Ceph 状态；输出可能包含拓扑、配置等敏感信息");
            }
            if (args.stream().anyMatch(a -> Set.of("out", "down", "destroy", "rm", "remove", "reweight",
                    "crush", "set", "unset", "apply", "injectargs").contains(a.toLowerCase(Locale.ROOT)))) {
                return new Result(Level.L3, "CEPH_MUTATION", "Ceph 命令可能改变 OSD、监视器、池或集群配置");
            }
            return new Result(Level.L2, "CEPH_UNKNOWN", "未识别的 Ceph 子命令，不能视为只读，需要人工确认");
        }
        if (DATABASE_CLI.contains(command)) {
            String joinedArgs = String.join(" ", args);
            if (DATABASE_MUTATION.matcher(joinedArgs).find()) {
                return new Result(Level.L3, "DATABASE_MUTATION",
                        "数据库客户端参数或脚本包含写入、结构变更、删除、授权或实例管理操作");
            }
            return new Result(Level.L2, "DATABASE_UNKNOWN",
                    "无法可靠确认数据库语句是否只读，需要检查完整 SQL 与目标实例");
        }
        if (isSensitiveRead(command, args)) {
            return new Result(Level.L1, "SENSITIVE_DATA_READ",
                    "可能读取私钥、凭据、认证日志或环境变量等敏感信息");
        }
        if (STATUS_COMMANDS.contains(command)) {
            if (command.equals("ip") && args.stream().anyMatch(a -> Set.of("set", "add", "del", "delete",
                    "flush", "replace", "change").contains(a))) {
                return new Result(Level.L3, "NETWORK_MUTATION", "可能修改网络地址、路由、链路或邻居状态");
            }
            return new Result(Level.L0, "READ_STATUS", "普通系统状态查询，未发现变更参数");
        }
        if (FILE_READ_COMMANDS.contains(command)) {
            if (command.equals("sort") && args.stream().anyMatch(a -> a.equals("-o") || a.startsWith("--output"))) {
                return new Result(Level.L2, "FILE_WRITE", "sort -o 会写入指定文件");
            }
            if (Set.of("rados", "rbd").contains(command)
                    && args.stream().anyMatch(a -> Set.of("rm", "remove", "delete", "create", "import",
                    "export", "snap", "trash", "purge", "set", "unset", "map", "unmap").contains(a))) {
                return new Result(Level.L3, "STORAGE_MUTATION", "rados/rbd 命令可能修改对象、镜像或快照");
            }
            return new Result(Level.L1, "FILE_OR_LOG_READ", "读取文件、日志或存储信息，可能包含敏感数据");
        }
        if (Set.of("mkdir", "touch", "cp", "scp", "rsync", "install", "truncate", "fallocate").contains(command)) {
            return new Result(Level.L2, "FILE_CREATE_OR_COPY", "可能创建、复制、覆盖或截断文件");
        }
        if (Set.of("echo", "printf", "true", "false", "test", "[", "cd", "export").contains(command)) {
            return new Result(Level.L0, "SHELL_BUILTIN", "shell 内建操作，未发现重定向或命令替换");
        }
        if (command.equals("curl") || command.equals("wget")) {
            return new Result(Level.L2, "NETWORK_DOWNLOAD", "网络下载内容尚未校验，不能直接视为安全或可执行");
        }
        return new Result(Level.L2, "UNKNOWN_COMMAND",
                "命令不在只读白名单中，且无法可靠排除写入、执行外部程序或其他副作用");
    }

    private static boolean isSensitiveRead(String command, List<String> args) {
        if (Set.of("env", "printenv").contains(command)) {
            return true;
        }
        if (command.equals("journalctl") && args.stream()
                .anyMatch(a -> {
                    String value = a.toLowerCase(Locale.ROOT);
                    return value.contains("auth") || value.contains("secure") || value.contains("sshd");
                })) {
            return true;
        }
        if (!Set.of("cat", "head", "tail", "less", "more", "grep", "egrep", "fgrep", "rg",
                "sort", "uniq", "diff", "stat", "file", "find", "sed", "awk", "gawk", "mawk")
                .contains(command)) {
            return false;
        }
        return args.stream().anyMatch(a -> {
            String value = a.toLowerCase(Locale.ROOT);
            return value.contains("id_rsa") || value.contains("id_ed25519")
                    || value.contains("id_ecdsa") || value.contains("id_dsa")
                    || value.contains(".ssh/") || value.contains("/etc/shadow")
                    || value.contains("/etc/gshadow") || value.contains("/etc/sudoers")
                    || value.contains(".scterm.json") || value.contains("scterm.json")
                    || value.contains(".env") || value.contains("credentials")
                    || value.contains(".pgpass") || value.contains(".netrc")
                    || value.contains("known_hosts");
        });
    }

    private static Result analyzeRm(List<String> args) {
        boolean recursive = false;
        boolean force = false;
        List<String> targets = new ArrayList<>();
        for (String arg : args) {
            if (arg.startsWith("-") && !arg.equals("--")) {
                if (arg.contains("r") || arg.contains("R") || arg.contains("d")) {
                    recursive = true;
                }
                if (arg.contains("f") || arg.equals("--force")) {
                    force = true;
                }
            } else if (!arg.equals("--")) {
                targets.add(arg);
            }
        }
        if (recursive && targets.stream().anyMatch(t -> CRITICAL_ROOTS.contains(trimTrailingSlash(t)))) {
            return new Result(Level.L4, "RM_CRITICAL_PATH",
                    "递归删除系统关键目录或根路径，可能导致系统不可恢复");
        }
        if (force && targets.stream().anyMatch(t -> CRITICAL_ROOTS.contains(trimTrailingSlash(t)))) {
            return new Result(Level.L4, "RM_CRITICAL_PATH",
                    "强制删除系统关键路径，可能导致系统不可恢复");
        }
        return new Result(Level.L3, "DELETE_FILES", recursive
                ? "递归删除文件或目录，需仔细核对目标路径"
                : "删除文件或目录，需确认目标路径和影响范围");
    }

    private static List<String> splitCommands(String command) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean single = false;
        boolean doubleQuote = false;
        boolean escaped = false;
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (escaped) {
                current.append(c);
                escaped = false;
                continue;
            }
            if (c == '\\' && !single) {
                current.append(c);
                escaped = true;
                continue;
            }
            if (c == '\'' && !doubleQuote) {
                single = !single;
                current.append(c);
                continue;
            }
            if (c == '"' && !single) {
                doubleQuote = !doubleQuote;
                current.append(c);
                continue;
            }
            if (!single && !doubleQuote && (c == ';' || c == '\n' || c == '\r' || c == '|' || c == '&')) {
                if (!current.toString().isBlank()) {
                    parts.add(current.toString());
                }
                current.setLength(0);
                if ((c == '&' || c == '|') && i + 1 < command.length() && command.charAt(i + 1) == c) {
                    i++;
                }
                continue;
            }
            current.append(c);
        }
        if (!current.toString().isBlank()) {
            parts.add(current.toString());
        }
        return parts;
    }

    private static List<String> tokenize(String segment) {
        List<String> tokens = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        boolean started = false;
        boolean single = false;
        boolean doubleQuote = false;
        boolean escaped = false;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (escaped) {
                token.append(c);
                started = true;
                escaped = false;
                continue;
            }
            if (c == '\\' && !single) {
                escaped = true;
                started = true;
                continue;
            }
            if (c == '\'' && !doubleQuote) {
                single = !single;
                started = true;
                continue;
            }
            if (c == '"' && !single) {
                doubleQuote = !doubleQuote;
                started = true;
                continue;
            }
            if (Character.isWhitespace(c) && !single && !doubleQuote) {
                if (started) {
                    tokens.add(token.toString());
                    token.setLength(0);
                    started = false;
                }
                continue;
            }
            token.append(c);
            started = true;
        }
        if (started) {
            tokens.add(token.toString());
        }
        return tokens;
    }

    private static Result analyzeFileRedirection(String segment) {
        boolean single = false;
        boolean doubleQuote = false;
        boolean escaped = false;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && !single) {
                escaped = true;
                continue;
            }
            if (c == '\'' && !doubleQuote) {
                single = !single;
                continue;
            }
            if (c == '"' && !single) {
                doubleQuote = !doubleQuote;
                continue;
            }
            if (c != '>' || single || doubleQuote) {
                continue;
            }
            char next = i + 1 < segment.length() ? segment.charAt(i + 1) : ' ';
            if (next == '&' || next == '(') {
                continue;
            }
            int targetStart = i + 1;
            if (next == '>') {
                targetStart++;
            }
            while (targetStart < segment.length()
                    && Character.isWhitespace(segment.charAt(targetStart))) {
                targetStart++;
            }
            int targetEnd = targetStart;
            while (targetEnd < segment.length()
                    && !Character.isWhitespace(segment.charAt(targetEnd))) {
                targetEnd++;
            }
            String target = trimTrailingSlash(unquote(segment.substring(targetStart, targetEnd)));
            if (isSystemConfigTarget(target)) {
                return new Result(Level.L3, "SYSTEM_CONFIG_OVERWRITE",
                        "输出重定向可能覆盖系统或服务配置文件：" + target);
            }
            return new Result(Level.L2, "FILE_REDIRECTION",
                    "包含输出重定向，可能创建、追加或覆盖文件"
                            + (target.isBlank() ? "" : "：" + target));
        }
        return null;
    }

    private static boolean isSystemConfigTarget(String target) {
        String value = target.toLowerCase(Locale.ROOT);
        return value.startsWith("/etc/") || value.startsWith("/boot/")
                || value.startsWith("/usr/lib/systemd/") || value.startsWith("/lib/systemd/")
                || value.startsWith("/root/.ssh/") || value.startsWith("/home/")
                && value.contains("/.ssh/");
    }

    private static String unquote(String value) {
        return value == null ? "" : value.replace("'", "").replace("\"", "").strip();
    }

    private static String firstNonOption(List<String> args) {
        for (String arg : args) {
            if (!arg.startsWith("-")) {
                return arg.toLowerCase(Locale.ROOT);
            }
        }
        return "";
    }

    private static String baseName(String command) {
        if (command == null) {
            return "";
        }
        int slash = Math.max(command.lastIndexOf('/'), command.lastIndexOf('\\'));
        return (slash >= 0 ? command.substring(slash + 1) : command).toLowerCase(Locale.ROOT);
    }

    private static String trimTrailingSlash(String path) {
        if (path == null) {
            return "";
        }
        String value = path.strip();
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static Level max(Level a, Level b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    private static Result genericResult(Level level) {
        return switch (level) {
            case L0 -> new Result(level, "READ_STATUS", "普通只读操作");
            case L1 -> new Result(level, "FILE_OR_LOG_READ", "只读读取，可能包含敏感信息");
            case L2 -> new Result(level, "UNKNOWN_COMMAND", "需要人工确认的未知或写入操作");
            case L3 -> new Result(level, "HIGH_RISK_CHANGE", "可能改变文件、服务或系统状态");
            case L4 -> new Result(level, "DESTRUCTIVE_ACTION", "可能造成不可逆的数据或系统破坏");
        };
    }

    private static Assessment single(Level level, String rule, String reason) {
        return new Assessment(level, List.of(reason), List.of(rule), false);
    }

    private static String firstReason(Assessment assessment) {
        return assessment.reasons().isEmpty() ? assessment.level().label() : assessment.reasons().get(0);
    }

    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return "";
    }
}
