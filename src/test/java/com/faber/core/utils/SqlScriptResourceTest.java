package com.faber.core.utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.UrlResource;
import static org.junit.jupiter.api.Assertions.*;

class SqlScriptResourceTest {
    @TempDir Path directory;

    @Test void expandsRelativeScriptsInOrderAndPreservesPlainSql() throws Exception {
        Files.createDirectories(directory.resolve("parts"));
        Files.writeString(directory.resolve("main.sql"), "-- header\n@@parts/a.sql\n@@parts/b.sql\n");
        Files.writeString(directory.resolve("parts/a.sql"), "CREATE TABLE a (id NUMBER);\n");
        Files.writeString(directory.resolve("parts/b.sql"), "INSERT INTO a VALUES (1);\n");
        String sql = SqlUtils.readSqlScript(new FileSystemResource(directory.resolve("main.sql")));
        assertEquals(2, SqlUtils.splitSqlStatements(sql).size());
        assertTrue(sql.indexOf("CREATE TABLE") < sql.indexOf("INSERT INTO"));
        assertEquals("SELECT 1;", read("SELECT 1;"));
    }

    @Test void loadsRelativeResourcesFromPackagedJar() throws Exception {
        Path jar = directory.resolve("scripts.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String[] entry : new String[][]{{"sql/main.sql", "@@parts/a.sql\n"}, {"sql/parts/a.sql", "SELECT 1;"}}) {
                out.putNextEntry(new JarEntry(entry[0]));
                out.write(entry[1].getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        assertEquals("SELECT 1;\n", SqlUtils.readSqlScript(new UrlResource("jar:" + jar.toUri() + "!/sql/main.sql")));
    }

    @Test void rejectsMissingDuplicateCyclicAndEscapingReferencesBeforeExecution() throws Exception {
        assertThrows(IOException.class, () -> read("@@missing.sql\n"));
        Files.writeString(directory.resolve("a.sql"), "SELECT 1;");
        assertThrows(IOException.class, () -> read("@@a.sql\n@@a.sql\n"));
        Files.writeString(directory.resolve("a.sql"), "@@main.sql\n");
        assertThrows(IOException.class, () -> read("@@a.sql\n"));
        assertThrows(IOException.class, () -> read("@@../a.sql\n"));
    }

    @Test void includedContentChangesExpandedScript() throws Exception {
        Files.writeString(directory.resolve("a.sql"), "SELECT 1;");
        String first = read("@@a.sql\n");
        Files.writeString(directory.resolve("a.sql"), "SELECT 2;");
        assertNotEquals(first, read("@@a.sql\n"));
    }

    private String read(String source) throws IOException {
        Path file = directory.resolve("main.sql");
        Files.writeString(file, source);
        return SqlUtils.readSqlScript(new FileSystemResource(file));
    }
}
