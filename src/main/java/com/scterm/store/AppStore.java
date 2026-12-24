package com.scterm.store;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scterm.common.FileIo;
import com.scterm.config.AppProperties;
import com.scterm.model.AppState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

/**
 * Thread-safe JSON document store. Callers must only return detached DTOs from
 * the functions passed to {@link #read(Function)} / {@link #update(Function)}.
 */
public class AppStore {

    private static final Logger log = LoggerFactory.getLogger(AppStore.class);

    private final ObjectMapper mapper;
    private final Path file;
    private final Path tempFile;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private AppState state;

    public AppStore(AppProperties properties, ObjectMapper mapper) {
        this.mapper = mapper;
        Path dataDir = properties.getDataDir();
        migrateLegacyDataIfNeeded(dataDir);
        this.file = resolveDataFile(dataDir);
        this.tempFile = dataDir.resolve(file.getFileName() + ".tmp");
        this.state = load(dataDir);
    }

    private static Path resolveDataFile(Path dataDir) {
        Path newFile = dataDir.resolve("scterm.json");
        if (Files.exists(newFile)) {
            return newFile;
        }
        Path legacyFile = dataDir.resolve("lshell.json");
        return Files.exists(legacyFile) ? legacyFile : newFile;
    }

    /**
     * Copies the most important files from the old {@code ~/.lshell} directory
     * into {@code ~/.scterm}. The old directory is intentionally left untouched
     * so downgrades and backups keep working.
     */
    private static void migrateLegacyDataIfNeeded(Path dataDir) {
        Path legacyDir = dataDir.resolveSibling(".lshell");
        if (!Files.isDirectory(legacyDir) || legacyDir.equals(dataDir)) {
            return;
        }
        try {
            Files.createDirectories(dataDir);
            if (Files.exists(dataDir.resolve("scterm.json"))
                    || !Files.exists(legacyDir.resolve("lshell.json"))) {
                return;
            }
            copyIfExists(legacyDir.resolve("lshell.json"), dataDir.resolve("scterm.json"));
            copyIfExists(legacyDir.resolve("master.key"), dataDir.resolve("master.key"));
            copyIfExists(legacyDir.resolve("known_hosts"), dataDir.resolve("known_hosts"));
            Path auditSrc = legacyDir.resolve("audit");
            if (Files.isDirectory(auditSrc)) {
                Path auditDst = dataDir.resolve("audit");
                Files.createDirectories(auditDst);
                try (var paths = Files.list(auditSrc)) {
                    paths.filter(Files::isRegularFile).forEach(src ->
                            copyIfExists(src, auditDst.resolve(src.getFileName().toString())));
                }
            }
        } catch (IOException ex) {
            // Migration is best-effort; the old directory remains available and the
            // user can still start with a fresh workspace or manually copy data.
            LoggerFactory.getLogger(AppStore.class)
                    .warn("旧版数据迁移失败，将继续使用当前数据目录：{}", dataDir, ex);
        }
    }

    private static void copyIfExists(Path source, Path target) {
        try {
            if (Files.isRegularFile(source) && !Files.exists(target)) {
                Files.copy(source, target);
            }
        } catch (IOException ex) {
            LoggerFactory.getLogger(AppStore.class)
                    .warn("复制旧版数据文件失败：{} -> {}", source, target, ex);
        }
    }

    public static ObjectMapper createMapper() {
        return com.fasterxml.jackson.databind.json.JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
    }

    private AppState load(Path dataDir) {
        try {
            Files.createDirectories(dataDir);
            if (!Files.exists(file)) {
                AppState fresh = new AppState();
                write(fresh);
                return fresh;
            }
            String json = FileIo.readString(file, StandardCharsets.UTF_8);
            if (json.isBlank()) {
                return new AppState();
            }
            return mapper.readValue(json, AppState.class);
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取工作区数据文件：" + file + "。文件可能已损坏。", ex);
        }
    }

    public <T> T read(Function<AppState, T> reader) {
        lock.readLock().lock();
        try {
            return reader.apply(state);
        } finally {
            lock.readLock().unlock();
        }
    }

    public <T> T update(Function<AppState, T> updater) {
        lock.writeLock().lock();
        try {
            AppState backup = mapper.convertValue(state, AppState.class);
            try {
                T result = updater.apply(state);
                write(state);
                return result;
            } catch (RuntimeException ex) {
                state = backup;
                throw ex;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void write(AppState value) {
        try {
            Files.createDirectories(file.getParent());
            String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
            FileIo.writeString(tempFile, json, StandardCharsets.UTF_8);
            try {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("无法保存工作区数据：" + ex.getMessage(), ex);
        }
    }

    public Path dataDir() {
        return file.getParent();
    }

    public Path file() {
        return file;
    }

    public void logLocation() {
        log.info("Workspace data directory: {}", file.getParent());
    }
}
