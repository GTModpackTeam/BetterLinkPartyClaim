package com.github.gtexpert.blpc.common;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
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
}
