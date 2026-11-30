package com.mdalog.core.query;

import java.nio.file.Path;
import java.util.Optional;

/**
 * What a query reads from its environment: the working directory (the default
 * {@code index/entries.json} and every relative {@code --entries} / {@code --graph} path resolve
 * against it) and the registry root ({@code $MDALOG_REPO_ROOT} when set, else the working
 * directory) that {@code mdalog.config.json} and each graph's declared index path hang off.
 *
 * @param registryRootText the root as text ({@code $MDALOG_REPO_ROOT} as given, else the working
 *                         directory), the form {@code registry.path} is built from
 */
public record QueryEnv(Path cwd, Path registryRoot, String registryRootText) {

    public static QueryEnv of(Path cwd, Optional<String> entriesRepoRoot) {
        Path c = cwd.toAbsolutePath();
        if (entriesRepoRoot.isPresent()) {
            String text = entriesRepoRoot.get();
            return new QueryEnv(c, c.resolve(text), text);
        }
        return new QueryEnv(c, c, c.toString());
    }

    /** {@code $MDALOG_REPO_ROOT} and {@code $PWD} of this process. */
    public static QueryEnv fromSystem() {
        String root = System.getenv("MDALOG_REPO_ROOT");
        return of(Path.of(System.getProperty("user.dir")), Optional.ofNullable(root).filter(s -> !s.isEmpty()));
    }

    /** A relative path is resolved against the working directory. */
    public Path resolve(String path) {
        return cwd.resolve(path);
    }
}
