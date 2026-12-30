package com.github.gtexpert.blpc.common;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SafeFilesTest {

    @TempDir
    File root;

    private static NBTTagCompound value(String text) {
        var nbt = new NBTTagCompound();
        nbt.setString("v", text);
        return nbt;
    }

    private static String load(File file, File backup) {
        return SafeFiles.load(file, backup, nbt -> nbt.getString("v"));
    }

    @Test
    void saveDirReplacesFilesAndBacksUpThePreviousOnes() {
        File dir = new File(root, "data");
        File backup = new File(root, "backup");
        assertTrue(dir.mkdir());
        Map<String, NBTTagCompound> first = new HashMap<>();
        first.put("a", value("a1"));
        first.put("b", value("b1"));
        assertTrue(SafeFiles.saveDir(dir, backup, first));
        assertTrue(SafeFiles.saveDir(dir, backup, Collections.singletonMap("a", value("a2"))));

        assertFalse(new File(dir, "b.dat").exists());
        assertEquals("a2", load(new File(dir, "a.dat"), new File(backup, "a.dat")));
        assertEquals("b1", load(new File(backup, "b.dat"), new File(root, "none")));
    }

    @Test
    void failedSaveKeepsTheOldFiles() throws IOException {
        File dir = new File(root, "data");
        assertTrue(dir.mkdir());
        assertTrue(SafeFiles.saveDir(dir, new File(root, "backup"), Collections.singletonMap("a", value("a1"))));
        // A regular file where the backup directory belongs makes the backup fail.
        File blocked = new File(root, "blocked");
        Files.createFile(blocked.toPath());

        assertFalse(SafeFiles.saveDir(dir, blocked, Collections.singletonMap("b", value("b1"))));
        assertArrayEquals(new String[] { "a.dat" }, dir.list());
    }

    @Test
    void unreadableFileIsKeptAsideAndRestoredFromBackup() throws IOException {
        File file = new File(root, "a.dat");
        File backup = new File(root, "backup/a.dat");
        assertTrue(SafeFiles.save(file, backup, value("old")));
        assertTrue(SafeFiles.save(file, backup, value("new")));
        Files.write(file.toPath(), new byte[] { 1, 2, 3 });

        assertEquals("old", load(file, backup));
        assertEquals("old", load(file, backup));
        File[] aside = root.listFiles((d, name) -> name.startsWith("a.dat.corrupt-"));
        assertEquals(1, aside.length);
        assertArrayEquals(new byte[] { 1, 2, 3 }, Files.readAllBytes(aside[0].toPath()));
    }

    @Test
    void failedRestoreKeepsBothCopiesForTheNextStart() throws IOException {
        File file = new File(root, "a.dat");
        File backup = new File(root, "backup/a.dat");
        assertTrue(SafeFiles.save(file, backup, value("old")));
        assertTrue(SafeFiles.save(file, backup, value("new")));
        Files.write(file.toPath(), new byte[] { 1, 2, 3 });
        // A non-empty directory where the temporary copy belongs makes the restore fail.
        File blocker = new File(root, "a.dat.tmp/x");
        put(blocker, "x");

        assertThrows(UncheckedIOException.class, () -> load(file, backup));
        assertArrayEquals(new byte[] { 1, 2, 3 }, Files.readAllBytes(file.toPath()));

        Files.delete(blocker.toPath());
        Files.delete(blocker.getParentFile().toPath());
        assertEquals("old", load(file, backup));
        assertTrue(backup.exists());
    }

    private static void put(File file, String text) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    void moveDirCopiesEverythingAndKeepsTheOriginal() throws IOException {
        File from = new File(root, "old");
        File to = new File(root, "data/new");
        put(new File(from, "config.dat"), "c");
        put(new File(from, "backup/parties/a.dat"), "a");
        assertTrue(new File(to, "parties").mkdirs());

        SafeFiles.moveDir(from, to);
        SafeFiles.moveDir(from, to);

        assertEquals("c", text(new File(to, "config.dat")));
        assertEquals("a", text(new File(to, "backup/parties/a.dat")));
        assertFalse(from.exists());
        assertEquals("c", text(new File(root, "old.migrated/config.dat")));
    }

    @Test
    void moveDirRefusesToOverwriteDifferentData() throws IOException {
        File from = new File(root, "old");
        File to = new File(root, "new");
        put(new File(from, "config.dat"), "old");
        put(new File(to, "config.dat"), "new");

        assertThrows(UncheckedIOException.class, () -> SafeFiles.moveDir(from, to));

        assertEquals("old", text(new File(from, "config.dat")));
        assertEquals("new", text(new File(to, "config.dat")));
    }

    @Test
    void moveDirFinishesAnInterruptedMigration() throws IOException {
        File from = new File(root, "old");
        File to = new File(root, "new");
        put(new File(from, "config.dat"), "same");
        put(new File(to, "config.dat"), "same");

        SafeFiles.moveDir(from, to);

        assertFalse(from.exists());
    }

    @Test
    void failedMoveDirKeepsTheOriginal() throws IOException {
        File from = new File(root, "old");
        put(new File(from, "config.dat"), "c");
        // A regular file where the parent directory belongs makes the copy fail.
        put(new File(root, "blocked"), "x");

        assertThrows(UncheckedIOException.class, () -> SafeFiles.moveDir(from, new File(root, "blocked/new")));

        assertEquals("c", text(new File(from, "config.dat")));
    }
}
