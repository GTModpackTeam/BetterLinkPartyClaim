package com.github.gtexpert.blpc.common;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;

/** NBT file I/O that never leaves a save without a readable copy of the previous data. */
final class SafeFiles {

    private SafeFiles() {}

    /**
     * Replaces {@code file}, keeping the previous version at {@code backup}.
     *
     * @return {@code false} if nothing was replaced
     */
    static boolean save(File file, File backup, NBTTagCompound nbt) {
        File tmp = new File(file.getPath() + ".tmp");
        try {
            write(tmp, nbt);
            if (file.exists()) copy(file, backup);
            replace(tmp, file);
            return true;
        } catch (IOException e) {
            ModLog.IO.error("Failed to save {}; old file preserved", file.getName(), e);
            tmp.delete();
            return false;
        }
    }

    /**
     * Makes the {@code .dat} files of {@code dir} match {@code files} (keyed by base name). Old files are only
     * removed once every new one is in place.
     *
     * @return {@code false} if the save is incomplete and has to be retried
     */
    static boolean saveDir(File dir, File backupDir, Map<String, NBTTagCompound> files) {
        List<File> tmpFiles = new ArrayList<>();
        try {
            for (Map.Entry<String, NBTTagCompound> entry : files.entrySet()) {
                File tmp = new File(dir, entry.getKey() + ".dat.tmp");
                tmpFiles.add(tmp);
                write(tmp, entry.getValue());
            }
            backupDir(dir, backupDir);
            for (String name : files.keySet()) {
                replace(new File(dir, name + ".dat.tmp"), new File(dir, name + ".dat"));
            }
        } catch (IOException e) {
            ModLog.IO.error("Failed to save {}; will retry", dir.getName(), e);
            tmpFiles.forEach(File::delete);
            return false;
        }
        boolean clean = true;
        for (File old : datFiles(dir)) {
            String name = old.getName().substring(0, old.getName().length() - ".dat".length());
            if (!files.containsKey(name)) clean &= old.delete();
        }
        return clean;
    }

    /**
     * Reads {@code file}. An unreadable one is renamed to {@code *.corrupt-<time>}, so no later save can overwrite
     * it, and {@code backup} is restored in its place.
     *
     * @param parser returns {@code null} to reject the content
     * @return {@code null} if neither copy is readable
     * @throws UncheckedIOException if the unreadable file cannot be moved aside, to stop the server before a save
     */
    @Nullable
    static <T> T load(File file, File backup, Function<NBTTagCompound, T> parser) {
        try {
            return read(file, parser);
        } catch (IOException | RuntimeException e) {
            File aside = new File(file.getPath() + ".corrupt-" + System.currentTimeMillis());
            ModLog.IO.error("Failed to load {}; keeping it as {}", file.getName(), aside.getName(), e);
            try {
                Files.move(file.toPath(), aside.toPath());
            } catch (IOException moveError) {
                throw new UncheckedIOException("Cannot protect unreadable file " + file, moveError);
            }
        }
        if (!backup.exists()) return null;
        try {
            T value = read(backup, parser);
            copy(backup, file);
            ModLog.IO.warn("Restored {} from backup", file.getName());
            return value;
        } catch (IOException | RuntimeException e) {
            ModLog.IO.error("Failed to restore {} from backup", file.getName(), e);
            return null;
        }
    }

    static File[] datFiles(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".dat"));
        return files != null ? files : new File[0];
    }

    private static <T> T read(File file, Function<NBTTagCompound, T> parser) throws IOException {
        try (var in = new FileInputStream(file)) {
            T value = parser.apply(CompressedStreamTools.readCompressed(in));
            if (value == null) throw new IOException("Invalid content");
            return value;
        }
    }

    private static void write(File file, NBTTagCompound nbt) throws IOException {
        // writeCompressed closes its stream, which would make a later fsync impossible.
        var bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(nbt, bytes);
        try (var out = new FileOutputStream(file)) {
            bytes.writeTo(out);
            out.getFD().sync();
        }
    }

    private static void backupDir(File source, File backup) throws IOException {
        Files.createDirectories(backup.toPath());
        for (File file : datFiles(source)) {
            copy(file, new File(backup, file.getName()));
        }
        for (File file : datFiles(backup)) {
            if (!new File(source, file.getName()).exists()) file.delete();
        }
    }

    private static void copy(File from, File to) throws IOException {
        Files.createDirectories(to.getParentFile().toPath());
        File tmp = new File(to.getPath() + ".tmp");
        Files.copy(from.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
        replace(tmp, to);
    }

    private static void replace(File from, File to) throws IOException {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
