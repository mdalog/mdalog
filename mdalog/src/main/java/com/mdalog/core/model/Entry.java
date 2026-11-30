package com.mdalog.core.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One entry as the index envelope carries it. Immutable; the fold produces new instances via the
 * {@code with*} copies.
 *
 * <p>A markdown row is keyed by its number or by its content-address in the id cell: {@code id}
 * carries whichever keying the row used and {@code identity} is the sidecar join.
 *
 * @param id            {@code D-NN}, {@code PD-D-NN}, {@code SAC-D-NN} or {@code entry_<12 hex>}
 * @param type          per-graph type name resolved from {@code mdalog.config.json}
 * @param status        lifecycle state; {@code reversed}/{@code resolved} may be fold-derived.
 *                      A grammar whose domain has no lifecycle leaves it absent. A
 *                      {@code supersedes} edge still flips such an entry to {@code reversed};
 *                      {@code resolves} does not, since it only fires on an {@code open} target
 * @param name          authored short name (principles only)
 * @param slug          display slug, derived, never an identity; empty when content yields none
 * @param content       body text after id + separator, escaped pipes decoded
 * @param source        file + 1-based line of the defining row
 * @param references    other entry ids mentioned in the row, in order of first mention
 * @param relationships typed edges in cell order (the order is part of the contract)
 * @param supersededBy  fold-derived
 * @param resolvedBy    fold-derived
 * @param author        input from the workflow substrate; sdlc only
 * @param identity      content-address from the identity sidecar; sdlc only
 * @param occurrences   input from the annotation extractor; sdlc only
 * @param provenance    programme graphs only: defined vs cited
 * @param retractionNote programme graphs only: curated retraction prose, set together
 *                      with {@code status: reversed}
 */
public record Entry(String id,
                  String type,
                  Optional<Status> status,
                  Optional<String> name,
                  String slug,
                  String content,
                  SourceRef source,
                  List<String> references,
                  List<Edge> relationships,
                  Optional<String> supersededBy,
                  Optional<String> resolvedBy,
                  Optional<Author> author,
                  Optional<String> identity,
                  List<Occurrence> occurrences,
                  Optional<Provenance> provenance,
                  Optional<String> retractionNote) {

    public Entry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(source, "source");
        status = status == null ? Optional.empty() : status;
        name = name == null ? Optional.empty() : name;
        slug = slug == null ? "" : slug;
        references = references == null ? List.of() : List.copyOf(references);
        relationships = relationships == null ? List.of() : List.copyOf(relationships);
        supersededBy = supersededBy == null ? Optional.empty() : supersededBy;
        resolvedBy = resolvedBy == null ? Optional.empty() : resolvedBy;
        author = author == null ? Optional.empty() : author;
        identity = identity == null ? Optional.empty() : identity;
        occurrences = occurrences == null ? List.of() : List.copyOf(occurrences);
        provenance = provenance == null ? Optional.empty() : provenance;
        retractionNote = retractionNote == null ? Optional.empty() : retractionNote;
    }

    /** A freshly parsed entry: no overlay fields, no substrate inputs. */
    public static Entry parsed(String id, String type, Status status, Optional<String> name, String slug,
                             String content, SourceRef source, List<String> references, List<Edge> relationships) {
        return parsed(id, type, Optional.of(Objects.requireNonNull(status, "status")), name, slug, content, source,
                references, relationships);
    }

    /**
     * A freshly parsed entry whose grammar's domain may have no lifecycle: {@code status}
     * is absent rather than invented to satisfy the field.
     */
    public static Entry parsed(String id, String type, Optional<Status> status, Optional<String> name, String slug,
                             String content, SourceRef source, List<String> references, List<Edge> relationships) {
        return new Entry(id, type, status, name, slug, content, source, references, relationships,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), List.of(),
                Optional.empty(), Optional.empty());
    }

    public Entry withSupersededBy(String by) {
        return new Entry(id, type, Optional.of(Status.REVERSED), name, slug, content, source, references,
                relationships, Optional.of(by), resolvedBy, author, identity, occurrences, provenance,
                retractionNote);
    }

    public Entry withResolvedBy(String by) {
        return new Entry(id, type, Optional.of(Status.RESOLVED), name, slug, content, source, references,
                relationships, supersededBy, Optional.of(by), author, identity, occurrences, provenance,
                retractionNote);
    }

    public Entry withRelationships(List<Edge> edges) {
        return new Entry(id, type, status, name, slug, content, source, references, edges,
                supersededBy, resolvedBy, author, identity, occurrences, provenance, retractionNote);
    }

    public Entry withAuthor(Author a) {
        return new Entry(id, type, status, name, slug, content, source, references, relationships,
                supersededBy, resolvedBy, Optional.of(a), identity, occurrences, provenance, retractionNote);
    }

    public Entry withIdentity(String address) {
        return new Entry(id, type, status, name, slug, content, source, references, relationships,
                supersededBy, resolvedBy, author, Optional.of(address), occurrences, provenance, retractionNote);
    }

    public Entry withOccurrences(List<Occurrence> occ) {
        return new Entry(id, type, status, name, slug, content, source, references, relationships,
                supersededBy, resolvedBy, author, identity, occ, provenance, retractionNote);
    }

    /** Programme graphs only: the head-form / cited-fallback disclosure. */
    public Entry withProvenance(Provenance p) {
        return new Entry(id, type, status, name, slug, content, source, references, relationships,
                supersededBy, resolvedBy, author, identity, occurrences, Optional.of(p), retractionNote);
    }

    /** Programme graphs only: status flips to reversed, note attached. */
    public Entry withRetraction(String note) {
        return new Entry(id, type, Optional.of(Status.REVERSED), name, slug, content, source, references,
                relationships, supersededBy, resolvedBy, author, identity, occurrences, provenance,
                Optional.of(note));
    }
}
