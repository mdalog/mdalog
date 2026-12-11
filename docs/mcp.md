# MCP server

`mdalog-mcp` serves a repository's log to coding agents over the
[Model Context Protocol](https://modelcontextprotocol.io). An agent can look up
entries, follow their links, find where they are cited, and append new entries
through the same write path as `mdalog add`.

The server speaks Streamable HTTP at `http://127.0.0.1:3737/mcp`. It is a
long-running process you start yourself, one per repository; agents connect to
the URL.

## Start the server

From the [latest release](https://github.com/mdalog/mdalog/releases/latest),
use the native binary or the jar:

```
cd /path/to/your/repo
mdalog-mcp                     # native binary on PATH
java -jar mdalog-mcp.jar       # or the jar, Java 21+
```

It serves the working directory. To serve another directory, pass
`--mdalog.mcp.repo-root=/path/to/repo`. The repository needs a log and, ideally,
an `mdalog.config.json` (see [Configuration](./configuration.md)); the server
watches the log files and picks up changes as they are saved.

| Option | Default | Meaning |
|--------|---------|---------|
| `--mdalog.mcp.repo-root=<dir>` | working directory | Repository to serve. |
| `--server.port=<n>` | `3737` | Port. Use a different one for each repository you serve at the same time. |
| `--mdalog.mcp.allowed-origins=<origin>` | none | Extra browser origins allowed to call the endpoint. Only needed for browser-based clients. |

## Connect a client

Each client needs the URL. Replace the port if you changed it.

**Claude Code**, shared with everyone who works in the repository (writes
`.mcp.json`):

```
claude mcp add --transport http --scope project mdalog http://127.0.0.1:3737/mcp
```

or by hand, `.mcp.json` at the repository root:

```json
{
  "mcpServers": {
    "mdalog": { "type": "http", "url": "http://127.0.0.1:3737/mcp" }
  }
}
```

**Cursor**, `.cursor/mcp.json`:

```json
{
  "mcpServers": {
    "mdalog": { "url": "http://127.0.0.1:3737/mcp" }
  }
}
```

**VS Code** (Copilot agent mode), `.vscode/mcp.json`:

```json
{
  "servers": {
    "mdalog": { "type": "http", "url": "http://127.0.0.1:3737/mcp" }
  }
}
```

Any other client that supports Streamable HTTP works the same way. Clients that
only launch servers over stdio cannot connect yet.

## Tools

| Tool | What it does |
|------|--------------|
| `entries.query` | Look entries up. Either `subcommand` (`by-id`, `by-type`, `by-status`, `referencing`, `referenced-by`, `relationships`, `relating-to`) with `id`, `type`, `status` or `edge_type`; or `name`, a named query such as `entries.open-questions` or `entries.supersession-chain`, with `params`. |
| `entries.fold` | The neighbourhood of one entry (`root`), following its edges up to `depth` steps (0–5, default 2). |
| `entries.occurrences` | Every place in the repository that cites an entry `id`. |
| `entries.referenced_in` | Which entries the given `paths` cite, optionally as of a git `ref`. |
| `entries.add` | Append one entry: `workflow_id`, `type`, `content`, optional `section` and `relationships`. Same checks as `mdalog add`. |
| `entries.commit_bundle` | Append several entries at once, all or none. |
| `entries.ask` | Ask a question about one entry. The server builds a grounding pack from the entry's neighbourhood and hands it to the connected agent, which answers through `entries.ask.complete`. |
| `entries.ingest`, `entries.ingest_pending`, `entries.ingest_confirm`, `entries.ingest_reject` | Turn a free-text document into entries, with a review queue for uncertain segments. Needs `ANTHROPIC_API_KEY` in the server's environment. |

Arguments and results of the `entries.*` tools are validated against
[`entries-api-spec.json`](../mdalog-mcp/src/main/resources/com/mdalog/mcp/entries-api-spec.json),
which is the reference for every field.

Writing tools need a workflow id (`<slug>-<6 Crockford base-32 chars>`, see
[Getting started](./getting-started.md#5-append-from-a-tool-or-an-agent)).
Give each agent run its own.

The tools serve the `sdlc` graph by default (and the built-in `pdlc` graph when
asked); other graphs from `mdalog.config.json` are available through the CLI
only.

### Example: what an agent sends

```json
{ "name": "entries.query", "arguments": { "subcommand": "by-id", "id": "D-03" } }
{ "name": "entries.query", "arguments": { "name": "entries.open-questions" } }
{ "name": "entries.add", "arguments": {
    "workflow_id": "pricing-7K2M9Q",
    "type": "decision",
    "content": "Invoices show prices with two decimals.",
    "relationships": [ { "type": "references", "target": "D-01" } ] } }
```

### Telling your agent about the log

Agents use the tools more reliably when the repository says what the log is
for. A few lines in your `AGENTS.md` or `CLAUDE.md` are enough, for example:

```markdown
Project decisions live in docs/log.md and are served by the `mdalog` MCP server.
Before changing behaviour, check the relevant entries with `entries.query`.
Record new decisions with `entries.add` instead of editing docs/log.md, and
use a superseding entry to change an earlier decision.
```

## Security

The endpoint has **no authentication**. Any process on the machine that can
reach it can read the log and append entries. The server binds to `127.0.0.1`
only, refuses any other address, and rejects requests whose `Origin` or `Host`
is not loopback, which blocks web pages from reaching it through your browser.
Do not run it on a shared machine or forward its port. See
[SECURITY.md](../SECURITY.md).
