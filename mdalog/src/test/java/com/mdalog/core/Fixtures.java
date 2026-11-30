package com.mdalog.core;

import com.mdalog.core.io.Corpus;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Test helpers: fixture paths and an in-memory corpus. */
public final class Fixtures {

    private Fixtures() {
    }

    /** A fixture directory resolved from the test classpath ({@code src/test/resources/fixtures/<name>}). */
    public static Path dir(String name) {
        java.net.URL url = Fixtures.class.getResource("/fixtures/" + name);
        if (url == null) {
            throw new IllegalStateException("fixture not on the test classpath: " + name);
        }
        try {
            return Path.of(url.toURI());
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A {@link Corpus} over strings, driving the same parser the CLI drives over files. */
    public static final class MemoryCorpus implements Corpus {
        private final Map<String, String> files = new LinkedHashMap<>();

        public MemoryCorpus put(String relPath, String content) {
            files.put(relPath, content);
            return this;
        }

        @Override
        public boolean isFile(String relPath) {
            return files.containsKey(relPath);
        }

        @Override
        public List<String> lines(String relPath) {
            String text = files.get(relPath);
            if (text == null || text.isEmpty()) {
                return List.of();
            }
            String[] parts = text.split("\n", -1);
            int n = parts.length;
            if (parts[n - 1].isEmpty()) {
                n--;
            }
            return Arrays.asList(parts).subList(0, n);
        }

        /** An absolute path is served from the map when present, else from disk (the annotations file is a real file). */
        @Override
        public Optional<List<String>> linesAt(Path absolute) {
            String key = absolute.toString();
            if (files.containsKey(key)) {
                return Optional.of(lines(key));
            }
            return new com.mdalog.core.io.FileCorpus(absolute.toAbsolutePath().getParent()).linesAt(absolute);
        }

        @Override
        public List<String> filesIn(String relDir, String suffix) {
            List<String> out = new ArrayList<>();
            for (String f : files.keySet()) {
                if (f.startsWith(relDir + "/") && f.endsWith(suffix)) {
                    String rest = f.substring(relDir.length() + 1);
                    if (!rest.contains("/") && !rest.startsWith(".")) {
                        out.add(f);
                    }
                }
            }
            out.sort(String::compareTo);
            return out;
        }

        @Override
        public List<String> dirsIn(String relDir) {
            java.util.TreeSet<String> out = new java.util.TreeSet<>();
            for (String f : files.keySet()) {
                if (f.startsWith(relDir + "/")) {
                    String rest = f.substring(relDir.length() + 1);
                    int slash = rest.indexOf('/');
                    if (slash > 0) {
                        out.add(rest.substring(0, slash));
                    }
                }
            }
            return new ArrayList<>(out);
        }

        @Override
        public Optional<List<String>> gitTracked(String pathspec) {
            return Optional.empty(); // never a git work tree: exercises the glob fallback
        }

        @Override
        public List<String> findNamed(String fileName) {
            List<String> out = new ArrayList<>();
            for (String f : files.keySet()) {
                if (f.equals(fileName) || f.endsWith("/" + fileName)) {
                    out.add(f);
                }
            }
            out.sort(String::compareTo);
            return out;
        }
    }
}
