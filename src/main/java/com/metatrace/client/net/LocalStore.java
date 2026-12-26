package com.metatrace.client.net;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.metatrace.client.model.ClientModels.QueuedSyncItem;
import com.metatrace.client.model.ClientModels.RuleSet;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Cross-platform local persistence for macOS (~/.metatrace) and Windows (%APPDATA%\MetaTrace).
 * Stores ONLY server URL, cached rule set per account, and desensitized task summary queue per account.
 * NEVER persists raw files, filenames, paths, passwords, or raw metadata values.
 */
public final class LocalStore {
    private static final ObjectMapper OM = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .enable(SerializationFeature.INDENT_OUTPUT);

    private final Path baseDir;

    public LocalStore() {
        this.baseDir = resolveBaseDir();
        try {
            Files.createDirectories(baseDir);
        } catch (IOException ignored) {
        }
    }

    public static Path resolveBaseDir() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isBlank()) {
                return Path.of(appData, "MetaTrace");
            }
        }
        return Path.of(System.getProperty("user.home"), ".metatrace");
    }

    public String loadServerUrl() {
        return loadConfig().getProperty("serverUrl", "http://127.0.0.1:8080").trim();
    }

    public void saveServerUrl(String url) {
        Properties p = loadConfig();
        p.setProperty("serverUrl", url.trim().replaceAll("/+$", ""));
        saveConfig(p);
    }

    public boolean isDarkTheme() {
        return "dark".equalsIgnoreCase(loadConfig().getProperty("theme", "light").trim());
    }

    public void saveDarkTheme(boolean dark) {
        Properties p = loadConfig();
        p.setProperty("theme", dark ? "dark" : "light");
        saveConfig(p);
    }

    private Properties loadConfig() {
        Path f = baseDir.resolve("config.properties");
        Properties p = new Properties();
        if (!Files.exists(f)) return p;
        try (var in = Files.newInputStream(f)) {
            p.load(in);
        } catch (IOException ignored) {
        }
        return p;
    }

    private void saveConfig(Properties p) {
        Path f = baseDir.resolve("config.properties");
        try (var out = Files.newOutputStream(f)) {
            p.store(out, "MetaTrace Desktop Client Config");
        } catch (IOException ignored) {
        }
    }

    public void saveCachedRules(Long accountId, RuleSet ruleSet) {
        if (accountId == null || ruleSet == null) return;
        try {
            OM.writeValue(baseDir.resolve("rules_" + accountId + ".json").toFile(), ruleSet);
        } catch (IOException ignored) {
        }
    }

    public RuleSet loadCachedRules(Long accountId) {
        if (accountId == null) return RuleSet.builtInDefault();
        Path f = baseDir.resolve("rules_" + accountId + ".json");
        if (!Files.exists(f)) return RuleSet.builtInDefault();
        try {
            return OM.readValue(f.toFile(), RuleSet.class);
        } catch (IOException e) {
            return RuleSet.builtInDefault();
        }
    }

    public List<QueuedSyncItem> loadQueue(Long accountId) {
        if (accountId == null) return new ArrayList<>();
        Path f = baseDir.resolve("queue_" + accountId + ".json");
        if (!Files.exists(f)) return new ArrayList<>();
        try {
            List<QueuedSyncItem> saved = OM.readValue(f.toFile(), new TypeReference<>() {});
            List<QueuedSyncItem> pending = new ArrayList<>();
            for (QueuedSyncItem item : saved) {
                if (!accountId.equals(item.accountId()) || "SYNCED".equals(item.status())) continue;
                // A transfer interrupted by a prior process can be retried with the original UUID.
                pending.add("SYNCING".equals(item.status()) ? new QueuedSyncItem(
                    item.taskUuid(), item.accountId(), item.username(), "PENDING", "上次同步未确认",
                    item.createdAt(), item.payload()) : item);
            }
            return pending;
        } catch (IOException e) {
            return new ArrayList<>();
        }
    }

    public void saveQueue(Long accountId, List<QueuedSyncItem> queue) {
        if (accountId == null) return;
        Path f = baseDir.resolve("queue_" + accountId + ".json");
        try {
            List<QueuedSyncItem> pending = queue.stream()
                .filter(i -> accountId.equals(i.accountId()) && !"SYNCED".equals(i.status())).toList();
            if (pending.isEmpty()) Files.deleteIfExists(f);
            else OM.writeValue(f.toFile(), pending);
        } catch (IOException ignored) {
        }
    }

    public static void revealInFileManager(Path target) {
        if (target == null) return;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("mac")) {
                new ProcessBuilder("open", "-R", target.toAbsolutePath().toString()).start();
            } else if (os.contains("win")) {
                new ProcessBuilder("explorer.exe", "/select," + target.toAbsolutePath()).start();
            } else {
                Path dir = Files.isDirectory(target) ? target : target.getParent();
                new ProcessBuilder("xdg-open", dir.toAbsolutePath().toString()).start();
            }
        } catch (IOException ignored) {
        }
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }
}
