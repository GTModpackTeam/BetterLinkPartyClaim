package com.github.gtexpert.blpc.common;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;

import org.apache.commons.io.FileUtils;

/** NBT file I/O that never leaves a save without a readable copy of the previous data. */
final class SafeFiles {

    private SafeFiles() {}

    /**
     * Replaces {@code file}, keeping the previous version at {@code backup}.
     *
     * @return {@code false} if nothing was replaced
     */
    static boolean save(File file, File backup, NBTTagCompound nbt) {
        var tmp = new File(file.getPath() + ".tmp");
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
     * removed once every new one is in place. While a save is unfinished, {@code backupDir} is not refreshed,
     * so it keeps the last complete set even across retries and restarts.
     *
     * @return {@code false} if the save is incomplete and has to be retried
     */
    static boolean saveDir(File dir, File backupDir, Map<String, NBTTagCompound> files) {
        var unfinished = new File(dir, ".saving");
        List<File> tmpFiles = new ArrayList<>();
        try {
            for (Map.Entry<String, NBTTagCompound> entry : files.entrySet()) {
                var tmp = new File(dir, entry.getKey() + ".dat.tmp");
                tmpFiles.add(tmp);
                write(tmp, entry.getValue());
            }
            if (!unfinished.exists()) {
                backupDir(dir, backupDir);
                Files.createFile(unfinished.toPath());
            }
            for (String name : files.keySet()) {
                replace(new File(dir, name + ".dat.tmp"), new File(dir, name + ".dat"));
            }
            for (File old : datFiles(dir)) {
                String name = old.getName().substring(0, old.getName().length() - ".dat".length());
                if (!files.containsKey(name)) Files.delete(old.toPath());
            }
            Files.delete(unfinished.toPath());
            return true;
        } catch (IOException | UncheckedIOException e) {
            ModLog.IO.error("Failed to save {}; will retry", dir.getName(), e);
            tmpFiles.forEach(File::delete);
            return false;
        }
    }

    /**
     * Reads {@code file}. An unreadable one is kept as {@code *.corrupt-<time>} and replaced with {@code backup}.
     * It stays in place until the replacement is published, so an interrupted recovery is retried on the next
     * start. Without a readable backup it is moved away, so no later save can overwrite it.
     *
     * @param parser returns {@code null} to reject the content
     * @return {@code null} if neither copy is readable
     * @throws UncheckedIOException if the file cannot be preserved or restored, to stop the server before a save
     */
    @Nullable
    static <T> T load(File file, File backup, Function<NBTTagCompound, T> parser) {
        try {
            return read(file, parser);
        } catch (IOException | RuntimeException e) {
            ModLog.IO.error("Failed to load {}", file.getName(), e);
        }
        T value = null;
        if (backup.exists()) {
            try {
                value = read(backup, parser);
            } catch (IOException | RuntimeException e) {
                ModLog.IO.error("Backup of {} is unreadable too", file.getName(), e);
            }
        }
        var aside = new File(file.getPath() + ".corrupt-" + System.currentTimeMillis());
        try {
            if (value == null) {
                Files.move(file.toPath(), aside.toPath());
            } else {
                Files.copy(file.toPath(), aside.toPath());
                copy(backup, file);
                ModLog.IO.warn("Restored {} from backup", file.getName());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot recover unreadable file " + file, e);
        }
        ModLog.IO.warn("Kept the unreadable file as {}", aside.getName());
        return value;
    }

    /**
     * Moves the content of {@code from} to {@code to}. The copy is verified before it is published, and the
     * original is kept as {@code <from>.migrated}. Does nothing if {@code from} holds no files.
     *
     * @throws UncheckedIOException if the move fails or both directories hold different data
     */
    static void moveDir(File from, File to) {
        try {
            if (!hasFiles(from.toPath())) return;
            Path target = to.toPath();
            if (!hasFiles(target)) {
                Path staging = new File(to.getPath() + ".migrating").toPath();
                deleteTree(staging);
                copyTree(from.toPath(), staging);
                if (!containsAll(staging, from.toPath())) throw new IOException("Copy differs from " + from);
                deleteTree(target);
                Files.move(staging, target);
            } else if (!containsAll(target, from.toPath()) || !containsAll(from.toPath(), target)) {
                // Identical content means an earlier migration stopped before retiring the original.
                throw new IOException("Both " + from + " and " + to + " hold data; move one of them away");
            }
            var retired = new File(from.getPath() + ".migrated");
            if (retired.exists()) retired = new File(retired.getPath() + "-" + System.currentTimeMillis());
            Files.move(from.toPath(), retired.toPath());
            ModLog.MIGRATION.info("Moved data from {} to {}; the original is kept as {}", from, to, retired);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot migrate BLPC data: " + e.getMessage(), e);
        }
    }

    private static boolean hasFiles(Path dir) throws IOException {
        if (!Files.exists(dir)) return false;
        try (var paths = Files.walk(dir)) {
            return paths.anyMatch(Files::isRegularFile);
        }
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (var paths = Files.walk(from)) {
            for (Path source : (Iterable<Path>) paths::iterator) {
                Path copy = to.resolve(from.relativize(source));
                if (Files.isDirectory(source)) {
                    Files.createDirectories(copy);
                } else {
                    Files.copy(source, copy);
                }
            }
        }
    }

    private static boolean containsAll(Path dir, Path expected) throws IOException {
        try (var paths = Files.walk(expected)) {
            for (Path source : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                Path other = dir.resolve(expected.relativize(source));
                if (!Files.isRegularFile(other) || !FileUtils.contentEquals(source.toFile(), other.toFile())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (var paths = Files.walk(dir)) {
            for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) {
                Files.delete(path);
            }
        }
    }

    /** @throws UncheckedIOException if the directory exists but cannot be listed, which must not read as empty */
    static File[] datFiles(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".dat"));
        if (files != null) return files;
        if (Files.notExists(dir.toPath())) return new File[0];
        throw new UncheckedIOException(new IOException("Cannot list " + dir));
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
        var tmp = new File(to.getPath() + ".tmp");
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
