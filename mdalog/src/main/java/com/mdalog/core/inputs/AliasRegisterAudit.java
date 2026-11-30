package com.mdalog.core.inputs;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Read-only audit of the alias register: its internal consistency and its agreement with the
 * identity sidecars. An identity with no alias yet is normal and is only counted under
 * {@code --coverage}.
 *
 * <p>Problem kinds, in report order:
 * <ol>
 *   <li>{@code malformed_record}: not an object with four string fields;</li>
 *   <li>{@code malformed_identity}: an identity that is not {@code entry_<12 hex>};</li>
 *   <li>{@code identity_assigned_twice}: one identity, two aliases;</li>
 *   <li>{@code alias_claimed_twice}: one alias, two identities;</li>
 *   <li>{@code alias_does_not_mirror_sidecar}: a {@code mirrored} record whose alias differs from
 *       the sidecar's id;</li>
 *   <li>{@code identity_not_in_sidecars}: an identity no sidecar records.</li>
 * </ol>
 */
public final class AliasRegisterAudit {

    /** A well-formed content address: {@code entry_} followed by twelve lower-case hex digits. */
    public static final Pattern ADDRESS = Pattern.compile("^entry_[0-9a-f]{12}$");

    private AliasRegisterAudit() {
    }

    /**
     * The repo-relative identity sidecar dir of a graph, {@code dirname(shardDir)/entry-identity}.
     * Graphs whose shard dirs share a parent share it, so {@link #identities} filters by graph.
     */
    public static String identityDirFor(GraphDef graph) {
        return parentOf(graph.shardDir()) + "entry-identity";
    }

    static String parentOf(String dir) {
        int slash = dir.lastIndexOf('/');
        return slash < 0 ? "" : dir.substring(0, slash) + "/";
    }

    /**
     * Every identity record of {@code graph}, from {@code <identityDir>/*.jsonl} in C order.
     *
     * <p>A numbered record belongs to the graph when its id matches {@code <idPrefix>(<letters>)-<n>};
     * a hash-keyed record has no id, so its type decides. A hash-keyed record with no type is kept,
     * so no identity disappears silently.
     */
    public static List<Map<String, Object>> identities(Corpus corpus, String identityDir, GraphDef graph) {
        Pattern idShape = Pattern.compile("^" + Pattern.quote(graph.idPrefix())
                + "(" + String.join("|", graph.types().values()) + ")-[0-9]+$");
        List<Map<String, Object>> out = new ArrayList<>();
        for (String file : corpus.filesIn(identityDir, ".jsonl")) {
            for (String line : corpus.lines(file)) {
                if (line.isBlank()) {
                    continue;
                }
                Object parsed;
                try {
                    parsed = Json.parse(line);
                } catch (IllegalArgumentException e) {
                    continue; // broken sidecar lines are skipped
                }
                if (!(parsed instanceof Map<?, ?> m) || !(m.get("hash") instanceof String)) {
                    continue;
                }
                Map<String, Object> rec = Json.asObject(parsed, "identity record");
                String id = str(rec.get("id"));
                boolean mine = id.isEmpty()
                        ? str(rec.get("type")).isEmpty() || graph.types().containsKey(str(rec.get("type")))
                        : idShape.matcher(id).matches();
                if (mine) {
                    out.add(rec);
                }
            }
        }
        return out;
    }

    /** {@code hash -> record}, last one wins. */
    public static Map<String, Map<String, Object>> byHash(List<Map<String, Object>> identities) {
        Map<String, Map<String, Object>> byHash = new LinkedHashMap<>();
        for (Map<String, Object> rec : identities) {
            byHash.put(str(rec.get("hash")), rec);
        }
        return byHash;
    }

    /** The checks, in the order listed on the class; empty means the register is consistent. */
    public static List<Map<String, Object>> problems(List<Object> register, List<Map<String, Object>> identities) {
        Map<String, Map<String, Object>> byHash = byHash(identities);
        List<Map<String, Object>> problems = new ArrayList<>();

        for (int i = 0; i < register.size(); i++) {
            Object value = register.get(i);
            Map<String, Object> rec = value instanceof Map<?, ?> ? Json.asObject(value, "register record") : null;
            if (rec == null || !(rec.get("identity") instanceof String) || !(rec.get("alias") instanceof String)
                    || !(rec.get("type") instanceof String) || !(rec.get("source") instanceof String)) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("kind", "malformed_record");
                p.put("line", i + 1);
                p.put("record", value);
                problems.add(p);
            }
        }
        for (Object value : register) {
            Map<String, Object> rec = objectOrNull(value);
            if (rec != null && rec.get("identity") instanceof String identity && !ADDRESS.matcher(identity).matches()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("kind", "malformed_identity");
                p.put("identity", identity);
                p.put("alias", rec.get("alias"));
                problems.add(p);
            }
        }
        // The groups are sorted by key, so the duplicate reports come out in key order.
        for (Map.Entry<String, List<Map<String, Object>>> group : groupBy(register, "identity").entrySet()) {
            if (group.getValue().size() > 1) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("kind", "identity_assigned_twice");
                p.put("identity", group.getValue().get(0).get("identity"));
                p.put("aliases", unique(group.getValue(), "alias"));
                problems.add(p);
            }
        }
        for (Map.Entry<String, List<Map<String, Object>>> group : groupBy(register, "alias").entrySet()) {
            if (group.getValue().size() > 1) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("kind", "alias_claimed_twice");
                p.put("alias", group.getValue().get(0).get("alias"));
                p.put("identities", unique(group.getValue(), "identity"));
                problems.add(p);
            }
        }
        for (Object value : register) {
            Map<String, Object> rec = objectOrNull(value);
            if (rec == null || !"mirrored".equals(rec.get("source"))) {
                continue;
            }
            Map<String, Object> sidecar = byHash.get(str(rec.get("identity")));
            if (sidecar == null || java.util.Objects.equals(sidecar.get("id"), rec.get("alias"))) {
                continue;
            }
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("kind", "alias_does_not_mirror_sidecar");
            p.put("identity", rec.get("identity"));
            p.put("alias", rec.get("alias"));
            p.put("sidecar_id", sidecar.get("id"));
            problems.add(p);
        }
        for (Object value : register) {
            Map<String, Object> rec = objectOrNull(value);
            if (rec != null && !byHash.containsKey(str(rec.get("identity")))) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("kind", "identity_not_in_sidecars");
                p.put("identity", rec.get("identity"));
                p.put("alias", rec.get("alias"));
                problems.add(p);
            }
        }
        return problems;
    }

    /**
     * {@code --coverage}: the identities the register has no row for, in sidecar order. These are
     * reported but never fail the audit.
     */
    public static List<Map<String, Object>> unassigned(List<Object> register, List<Map<String, Object>> identities) {
        LinkedHashSet<String> have = new LinkedHashSet<>();
        for (Object value : register) {
            Map<String, Object> rec = objectOrNull(value);
            if (rec != null && rec.get("identity") instanceof String identity) {
                have.add(identity);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> rec : identities) {
            if (!have.contains(str(rec.get("hash")))) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("identity", rec.get("hash"));
                row.put("id", rec.get("id"));
                out.add(row);
            }
        }
        return out;
    }

    private static Map<String, Object> objectOrNull(Object value) {
        return value instanceof Map<?, ?> ? Json.asObject(value, "register record") : null;
    }

    /** Groups the object records by a field, in key order; a record with no such string field groups under null, first. */
    private static TreeMap<String, List<Map<String, Object>>> groupBy(List<Object> register, String field) {
        TreeMap<String, List<Map<String, Object>>> groups = new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder()));
        for (Object value : register) {
            Map<String, Object> rec = objectOrNull(value);
            if (rec == null) {
                continue;
            }
            String key = rec.get(field) instanceof String s ? s : null;
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(rec);
        }
        return groups;
    }

    /** The values of a field, sorted and deduplicated, null first. */
    private static List<Object> unique(List<Map<String, Object>> records, String field) {
        java.util.TreeSet<String> values = new java.util.TreeSet<>();
        boolean nullSeen = false;
        for (Map<String, Object> rec : records) {
            if (rec.get(field) instanceof String s) {
                values.add(s);
            } else {
                nullSeen = true;
            }
        }
        List<Object> out = new ArrayList<>();
        if (nullSeen) {
            out.add(null);
        }
        out.addAll(values);
        return out;
    }

    private static String str(Object value) {
        return value instanceof String s ? s : "";
    }
}
