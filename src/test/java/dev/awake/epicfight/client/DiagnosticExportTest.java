// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticExportTest {
    @TempDir Path directory;
    @Test void createsDirectoryAndAvoidsCollision() throws Exception {
        Path first = ClientDiagnostics.export(directory, "one");
        Path second = ClientDiagnostics.export(directory, "two");
        assertNotEquals(first, second);
        assertEquals("one", Files.readString(first));
        assertEquals("two", Files.readString(second));
    }
    @Test void invalidDestinationFails() throws Exception {
        Path file = Files.writeString(directory.resolve("file"), "keep");
        assertThrows(java.io.IOException.class, () -> ClientDiagnostics.export(file, "report"));
        assertEquals("keep", Files.readString(file));
    }
    @Test void retainsTenOwnedReportsWithoutDeletingOtherFiles() throws Exception {
        Path dir = directory.resolve("logs/epicfight-awake");
        Files.createDirectories(dir);
        Path unrelated = Files.writeString(dir.resolve("diagnostics-2000-01-01-000000-0.txt"), "personal file");
        for (int i = 0; i < 12; i++) ClientDiagnostics.export(directory, "Epic Fight: Awake Edition diagnostics\nexample");
        try (var files = Files.list(dir)) { assertEquals(11, files.count()); }
        assertTrue(Files.exists(unrelated));
    }

    @Test void snapshotAndRendererFailuresLeaveNoPrivateText() {
        assertEquals("unavailable", ClientDiagnostics.safe(null));
        assertEquals("unavailable", ClientDiagnostics.safe("C:/Users/private/GPU"));
        assertEquals("unavailable", ClientDiagnostics.safe("/home/private/gpu"));
        assertFalse(ClientDiagnostics.safe("GPU\nInjected").contains("\n"));
        assertEquals(120, ClientDiagnostics.safe("x".repeat(400)).length());
        assertEquals("Awake diagnostics unavailable", ClientDiagnostics.crashSnapshot(() -> {
            throw new NoClassDefFoundError("private failure");
        }));
        assertEquals("Awake diagnostics unavailable", ClientDiagnostics.crashSnapshot(() -> {
            throw new IllegalStateException("private failure");
        }));
        assertEquals("ok", ClientDiagnostics.crashSnapshot(() -> "ok"));
    }
}
