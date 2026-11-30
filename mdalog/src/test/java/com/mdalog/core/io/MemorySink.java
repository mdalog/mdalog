package com.mdalog.core.io;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@link Sink} over strings: the write path's files, directories and an operation log, so a test
 * can assert what was written, in what order, and nothing else.
 */
public final class MemorySink implements Sink {

    public final Map<String, String> files = new LinkedHashMap<>();
    public final Set<String> dirs = new LinkedHashSet<>();
    /** {@code <op>:<path>} in call order. */
    public final List<String> ops = new ArrayList<>();

    @Override
    public boolean exists(String path) {
        return files.containsKey(path) || dirs.contains(path);
    }

    @Override
    public Optional<String> read(String path) {
        return Optional.ofNullable(files.get(path));
    }

    @Override
    public void mkdirs(String dir) {
        ops.add("mkdirs:" + dir);
        dirs.add(dir);
    }

    @Override
    public void write(String path, String content) {
        ops.add("write:" + path);
        files.put(path, content);
    }

    @Override
    public void appendLine(String path, String line) {
        ops.add("appendLine:" + path);
        files.merge(path, line + "\n", String::concat);
    }

    @Override
    public void appendRow(String path, String row) {
        ops.add("appendRow:" + path);
        stage(path, List.of(row));
    }

    @Override
    public void appendRows(String path, List<String> rows) {
        ops.add("appendRows:" + path);
        stage(path, rows);
    }

    private void stage(String path, List<String> rows) {
        StringBuilder staged = new StringBuilder(files.getOrDefault(path, ""));
        if (staged.length() > 0 && staged.charAt(staged.length() - 1) != '\n') {
            staged.append('\n');
        }
        for (String row : rows) {
            staged.append(row).append('\n');
        }
        files.put(path, staged.toString());
    }

    @Override
    public long size(String path) {
        String content = files.get(path);
        return content == null ? 0 : content.getBytes(StandardCharsets.UTF_8).length;
    }

    @Override
    public void truncate(String path, long bytes) {
        ops.add("truncate:" + path);
        String content = files.get(path);
        if (content == null) {
            return;
        }
        byte[] raw = content.getBytes(StandardCharsets.UTF_8);
        if (raw.length <= bytes) {
            return;
        }
        files.put(path, new String(raw, 0, (int) bytes, StandardCharsets.UTF_8));
    }

    @Override
    public void delete(String path) {
        ops.add("delete:" + path);
        files.remove(path);
    }

    @Override
    public String absolute(String path) {
        return path.startsWith("/") ? path : "/mem/" + path;
    }
}
