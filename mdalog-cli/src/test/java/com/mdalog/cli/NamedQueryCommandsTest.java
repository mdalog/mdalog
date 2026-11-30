package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mdalog.core.query.QueryEnv;
import com.mdalog.core.query.named.NamedQueryCatalogue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

/**
 * The picocli wiring of the named queries through the shipped tree ({@link MdalogCli#run}): one
 * pass-through sub-command per catalogue entry, so every flag after the name is the dispatcher's
 * to answer; {@code --list}; {@code --graph} through the environment's registry; the house exit
 * codes. Recorded {@code NamedQueryGoldenTest} cases are replayed through the command tree to show
 * the CLI passes them through unchanged.
 */
class NamedQueryCommandsTest {

    static final Path FIXTURE = CliHarness.fixtureRoot();

    private Supplier<QueryEnv> savedEnv;

    @BeforeEach
    void save() {
        savedEnv = QueryCommands.env;
    }

    @AfterEach
    void restore() {
        QueryCommands.env = savedEnv;
    }

    @Test
    void everyCatalogueQueryIsAPassThroughSubcommandUnderItsDottedName() {
        CommandLine root = new CommandLine(new MdalogCli());
        QueryCommands.register(root);
        NamedQueryCommands.register(root);
        for (String name : NamedQueryCatalogue.names()) {
            CommandLine sub = root.getSubcommands().get(name);
            assertTrue(sub != null, name);
            assertTrue(sub.getCommand() instanceof QueryCommands.Forward, name + " is a Forward");
            assertEquals(0, sub.getCommandSpec().options().size(), name + " declares no options (no help mixin either)");
        }
        assertEquals(13 + 8 + 8, root.getSubcommands().size(),
                "13 named queries and 8 query sub-commands next to build, add, bundle, identity, alias-register, validate, ingest and pr-event");
    }

    @Test
    void listPrintsTheCatalogueIndexAndReturnsZero() throws Exception {
        AddCommandTest.Run r = new AddCommandTest.Run("--list");
        assertEquals(0, r.exit, r.err);
        assertEquals(recorded("list").get("stdout").asText(), r.out);
    }

    @Test
    void aNamedQueryRunsThroughTheTreeWithEntriesAndFull() throws Exception {
        String entries = FIXTURE.resolve("index/entries.json").toString();
        AddCommandTest.Run r = new AddCommandTest.Run("entries.by-type", "type=question", "--entries", entries);
        assertEquals(0, r.exit, r.err);
        assertEquals(recorded("by-type.question").get("stdout").asText(), r.out);
        assertEquals("", r.err);

        AddCommandTest.Run full = new AddCommandTest.Run("entries.by-type", "--entries", entries, "--full", "type=finding");
        assertEquals(recorded("by-type.finding.full").get("stdout").asText(), full.out, "--full anywhere, bodies kept");

        AddCommandTest.Run clusters = new AddCommandTest.Run("clusters.members", "cluster=PD-CL-01", "--entries", FIXTURE.resolve("index/clusters.pdlc.json").toString());
        assertEquals(recorded("clusters.members").get("stdout").asText(), clusters.out);
    }

    @Test
    void commonFlagsAndHelpAfterTheNameAreQueryParamsNotPicoclis() throws Exception {
        String entries = FIXTURE.resolve("index/entries.json").toString();
        String expected = recorded("by-type.question").get("stdout").asText();
        // The dispatcher strips --count / --ids / --links / --no-links out of the line and answers the envelope.
        for (String flag : new String[] {"--count", "--ids", "--links", "--no-links"}) {
            AddCommandTest.Run r = new AddCommandTest.Run("entries.by-type", "type=question", "--entries", entries, flag);
            assertEquals(0, r.exit, flag + ": " + r.err);
            assertEquals(expected, r.out, flag);
            assertEquals("", r.err, flag);
        }
        for (String help : new String[] {"--help", "-h"}) {
            AddCommandTest.Run r = new AddCommandTest.Run("entries.by-type", help, "--entries", entries);
            assertEquals(2, r.exit, help + " is a malformed query param, not picocli's help");
            assertEquals("", r.out);
            assertEquals("{\"error\":\"malformed param (expected key=value)\",\"details\":{\"got\":\"" + help + "\"}}\n", r.err);
        }
        AddCommandTest.Run bogus = new AddCommandTest.Run("entries.by-type", "type=decision", "--bogus-flag", "--entries", entries);
        assertEquals(2, bogus.exit, "an unknown flag is a positional token: a malformed param");
        assertEquals("{\"error\":\"malformed param (expected key=value)\",\"details\":{\"got\":\"--bogus-flag\"}}\n", bogus.err);
        AddCommandTest.Run list = new AddCommandTest.Run("entries.by-type", "type=decision", "--list");
        assertEquals(0, list.exit);
        assertEquals(recorded("list").get("stdout").asText(), list.out, "--list anywhere wins, no index needed");
    }

    @Test
    void graphResolvesThroughTheRegistryOfTheEnvironmentAndTheLaterFlagWins() throws Exception {
        QueryCommands.env = () -> QueryEnv.of(FIXTURE, Optional.of(FIXTURE.toString()));
        AddCommandTest.Run r = new AddCommandTest.Run("entries.by-type", "type=decision", "--graph", "pdlc");
        assertEquals(0, r.exit, r.err);
        assertEquals(recorded("by-type.pdlc").get("stdout").asText(), r.out);
        AddCommandTest.Run unknown = new AddCommandTest.Run("entries.by-type", "type=decision", "--graph", "bogus");
        assertEquals(2, unknown.exit);
        assertEquals(recorded("error.unknown-graph").get("stderr").asText(), unknown.err);
        AddCommandTest.Run unbuilt = new AddCommandTest.Run("entries.by-type", "type=decision", "--graph", "research-unbuilt");
        assertEquals(3, unbuilt.exit);
        assertEquals("{\"error\":\"entries.json not found\",\"details\":{\"path\":\"index/entries.ru.json\"}}\n", unbuilt.err);
        // Flags apply in argv order: the later of --entries / --graph names the index.
        assertEquals(recorded("by-type.pdlc").get("stdout").asText(),
                new AddCommandTest.Run("entries.by-type", "type=decision", "--entries", "index/entries.json", "--graph", "pdlc").out);
        assertEquals(recorded("by-type.decision").get("stdout").asText(),
                new AddCommandTest.Run("entries.by-type", "type=decision", "--graph", "pdlc", "--entries", "index/entries.json").out);
        assertEquals(2, new AddCommandTest.Run("entries.by-type", "type=decision", "--graph", "bogus", "--entries", "index/entries.json").exit,
                "an unknown --graph exits where it is met, before a later --entries could win");
    }

    @Test
    void houseExitCodes() throws Exception {
        String entries = FIXTURE.resolve("index/entries.json").toString();
        AddCommandTest.Run malformed = new AddCommandTest.Run("entries.by-type", "notakeyvalue", "--entries", entries);
        assertEquals(2, malformed.exit);
        assertEquals("{\"error\":\"malformed param (expected key=value)\",\"details\":{\"got\":\"notakeyvalue\"}}\n", malformed.err);
        assertEquals("", malformed.out);

        AddCommandTest.Run missing = new AddCommandTest.Run("entries.by-type", "type=decision", "--entries", "/nope/entries.json");
        assertEquals(3, missing.exit);
        assertEquals("{\"error\":\"entries.json not found\",\"details\":{\"path\":\"/nope/entries.json\"}}\n", missing.err);

        AddCommandTest.Run missingParam = new AddCommandTest.Run("entries.occurrences-of", "--entries", entries);
        assertEquals(2, missingParam.exit);
        assertTrue(missingParam.out.contains("\"ok\":false"), missingParam.out);
        assertTrue(missingParam.out.contains("$id is not defined"), missingParam.out);

        AddCommandTest.Run unknownQuery = new AddCommandTest.Run("entries.bogus", "id=1", "--entries", entries);
        assertEquals(2, unknownQuery.exit);
        assertEquals(recorded("error.unknown-query").get("stderr").asText(), unknownQuery.err,
                "a dotted name outside the catalogue is a query error, not picocli's");
        AddCommandTest.Run unknownNoIndex = new AddCommandTest.Run("entries.bogus", "--entries", "/nope/entries.json");
        assertEquals(3, unknownNoIndex.exit, "the entries-file guard comes before the catalogue lookup");
        AddCommandTest.Run legacy = new AddCommandTest.Run("bogus-legacy", "--entries", entries);
        assertEquals(2, legacy.exit);
        assertEquals("{\"error\":\"unknown sub-command\",\"details\":{\"got\":\"bogus-legacy\"}}\n", legacy.err, "an undotted unknown token is a query error too");
    }

    static JsonNode recorded(String name) throws Exception {
        for (JsonNode c : new ObjectMapper().readTree(Files.readAllBytes(FIXTURE.resolve("cases.json")))) {
            if (c.get("name").asText().equals(name)) {
                return c;
            }
        }
        throw new AssertionError("no recorded case " + name);
    }
}
