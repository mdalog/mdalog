package com.mdalog.core.ingest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Confidence-gated review for {@code ingest}. An {@code AUTO_ACCEPT} payload goes to
 * {@link #ready()} at once; {@code NEEDS_REVIEW} waits in {@link #pending()} until it is approved
 * or rejected. Generic over the payload. In-memory and single-threaded; persistence belongs to the
 * write path.
 */
public final class ConfirmQueue<T> {

    public enum Status { AUTO_ACCEPTED, PENDING_REVIEW, APPROVED, REJECTED }

    /** @param notes appended by {@link #approve}/{@link #reject}, oldest first; empty until then */
    public record Entry<T>(String id, T payload, Status status, List<String> notes) {
    }

    private final Map<String, Entry<T>> entries = new LinkedHashMap<>();
    private long seq = 0;

    /** Routes {@code payload} per {@code routing}: {@code AUTO_ACCEPTED} or {@code PENDING_REVIEW}. */
    public Entry<T> submit(T payload, Confidence.Decision routing) {
        String id = "q-" + ++seq;
        Status status = routing == Confidence.Decision.AUTO_ACCEPT ? Status.AUTO_ACCEPTED : Status.PENDING_REVIEW;
        Entry<T> entry = new Entry<>(id, payload, status, List.of());
        entries.put(id, entry);
        return entry;
    }

    public Optional<Entry<T>> find(String id) {
        return Optional.ofNullable(entries.get(id));
    }

    /** Entries still awaiting a human decision, submission order. */
    public List<Entry<T>> pending() {
        return byStatus(Status.PENDING_REVIEW);
    }

    /** Entries a writer may act on: auto-accepted or human-approved, submission order. */
    public List<Entry<T>> ready() {
        List<Entry<T>> out = new ArrayList<>();
        for (Entry<T> e : entries.values()) {
            if (e.status() == Status.AUTO_ACCEPTED || e.status() == Status.APPROVED) {
                out.add(e);
            }
        }
        return out;
    }

    public Entry<T> approve(String id, String note) {
        return transition(id, Status.APPROVED, note);
    }

    public Entry<T> reject(String id, String note) {
        return transition(id, Status.REJECTED, note);
    }

    private Entry<T> transition(String id, Status to, String note) {
        Entry<T> current = entries.get(id);
        if (current == null) {
            throw new NoSuchElementException(id);
        }
        if (current.status() != Status.PENDING_REVIEW) {
            throw new IllegalStateException(
                    id + " is " + current.status() + ", not pending review — only a pending entry can be " + to);
        }
        List<String> notes = new ArrayList<>(current.notes());
        notes.add(note);
        Entry<T> updated = new Entry<>(id, current.payload(), to, List.copyOf(notes));
        entries.put(id, updated);
        return updated;
    }

    private List<Entry<T>> byStatus(Status status) {
        List<Entry<T>> out = new ArrayList<>();
        for (Entry<T> e : entries.values()) {
            if (e.status() == status) {
                out.add(e);
            }
        }
        return out;
    }
}
