package com.mdalog.core;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/** First differing key path between two plain JSON trees. */
public final class TreeDiff {

    private TreeDiff() {
    }

    /** Null when equal; else a one-line description naming the path and both values. */
    public static String firstDiff(Object a, Object b, String path) {
        if (Objects.equals(a, b)) {
            return null;
        }
        if (a instanceof Map<?, ?> ma && b instanceof Map<?, ?> mb) {
            TreeSet<Object> keys = new TreeSet<>();
            keys.addAll(ma.keySet());
            keys.addAll(mb.keySet());
            for (Object k : keys) {
                String kp = path.isEmpty() ? k.toString() : path + "." + k;
                if (!ma.containsKey(k) || !mb.containsKey(k)) {
                    return kp + ": expected=" + show(ma.get(k)) + " actual=" + show(mb.get(k));
                }
                String d = firstDiff(ma.get(k), mb.get(k), kp);
                if (d != null) {
                    return d;
                }
            }
            return null;
        }
        if (a instanceof List<?> la && b instanceof List<?> lb) {
            int n = Math.max(la.size(), lb.size());
            for (int i = 0; i < n; i++) {
                String ip = path + "[" + i + "]";
                if (i >= la.size() || i >= lb.size()) {
                    return ip + ": expected=" + (i < la.size() ? show(la.get(i)) : "(absent)")
                            + " actual=" + (i < lb.size() ? show(lb.get(i)) : "(absent)");
                }
                String d = firstDiff(la.get(i), lb.get(i), ip);
                if (d != null) {
                    return d;
                }
            }
            return null;
        }
        return (path.isEmpty() ? "(root)" : path) + ": expected=" + show(a) + " actual=" + show(b);
    }

    private static String show(Object v) {
        if (v == null) {
            return "(absent)";
        }
        String s = com.mdalog.core.io.Json.compact(v);
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }
}
