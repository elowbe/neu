package com.loom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Offline coverage of competing desktop/npm installations. */
public final class CliChatUtilDiscoveryTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("codex-discovery-test-");
        try {
            File old = script(root.resolve("old/codex"), "echo codex-cli 0.99.9\n");
            File current = rawScript(root.resolve("current/codex"), "#!/usr/bin/env fake-node\n");
            script(root.resolve("current/fake-node"), "echo codex-cli 0.153.4\n");
            File broken = script(root.resolve("broken/codex"), "exit 1\n");
            check(CliChatUtil.newestCodex(List.of(old, broken, current)).equals(current),
                    "must select newer npm version and locate its sibling interpreter");
            check(CliChatUtil.newestCodex(List.of(current, old)).equals(current),
                    "must retain newer PATH entry");
            check(CliChatUtil.newestCodex(List.of(broken)).equals(broken),
                    "unknown version retains original fallback");
            System.out.println("CliChatUtilDiscoveryTest passed");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static File script(Path path, String body) throws Exception {
        return rawScript(path, "#!/bin/sh\n" + body);
    }

    private static File rawScript(Path path, String body) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, body);
        if (!path.toFile().setExecutable(true)) throw new AssertionError("cannot make fixture executable");
        return path.toFile();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
