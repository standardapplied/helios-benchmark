# Brief: write one framework's agent for the Java agent-SDK benchmark

Project: `/home/dev/workspace/helios-benchmark`. It benchmarks Java agent frameworks on one
identical task against a scripted Anthropic Messages API server on localhost, so the numbers
measure the framework only. Read these first:

- `common/src/main/java/comparison/Agent.java`: the contract you implement.
- `common/src/main/java/comparison/Scripts.java`, `ScriptServer.java`, `Profiles.java`: the
  workload, the scripted server (it answers both streaming and non-streaming requests at
  `/v1/messages`), and the data the two tools read.
- `app-helios/` (pom and `comparison/helios/MatchAgent.java`): the reference implementation.
- `run-one.sh`: how a run is started. The agent's `main` gets the full URL
  `http://127.0.0.1:<port>/v1/messages`; derive the base URL your client wants from it.

## What to build

A Maven module `app-<name>/` (name given in your task) with parent `comparison:helios-benchmark:1`,
a dependency on `comparison:common:1`, and one class `comparison.<name>.MatchAgent` with a `main`
that calls `Harness.run(factory, args)`, `version()` returning `<name>`. Java 25, plain `java -cp`
(no fat jar, no web server). Do NOT edit the root `pom.xml`, `common/`, `app-helios/` or another
agent's module. Build only your module:

    mvn -B -q -Dmaven.repo.local=/home/dev/workspace/helios-benchmark/m2 -f app-<name>/pom.xml clean package

The parent pom writes `target/classpath.txt`, which `run-one.sh` uses. Other agents build other
modules in the same `m2/` at the same time; if a download fails oddly, retry.

## The agent (same in every framework)

- System prompt: `You are Light Grid's matchmaking agent. Use the tools to find and read candidates.`
- Model: Anthropic, id `claude-sonnet-5-5`, API key `scripted`, max output tokens 4096, no
  thinking/reasoning, no prompt-caching extras unless they are the framework's default.
- Two tools, same names, descriptions and parameters as the reference: `search_profiles(query)`
  returning `Profiles.search(query)`, blocking forever (interruptibly) when the query equals
  `Scripts.HANG_QUERY`; `get_profile(id)` returning `Profiles.render(id)`.
- The framework's OWN agent loop runs the tool calls (up to 40 model turns). Do not hand-write
  the loop if the framework has one; if it truly has none, say so and write the smallest loop.
- Streaming: use the framework's streaming API if its agent loop supports streaming together
  with tool calls. If it does not, use the blocking API and report that.
- Structured output: the final answer is the JSON text
  `{"shortlist":[...],"reasons":[...]}`; return it as a typed `Recommendation(List<String>
  shortlist, List<String> reasons)` through the framework's structured-output mechanism. The
  scripted server always answers with that JSON as plain text, so choose the mechanism that parses
  text (not one that needs the model to obey a forced tool or a schema field). If the framework
  has no such mechanism, parse with Jackson and report that.
- Each `run` is a fresh conversation. One `MatchAgent` instance is shared by up to 50 concurrent
  `run` calls from virtual threads; share the model client, nothing per conversation.
- `Setup.FAULTS`: apply, where the framework offers them, a stream idle or read timeout of 2 s, a
  per-tool timeout of 5 s, and its normal retry policy for an HTTP 529. Do not hand-build a
  mechanism the framework lacks; the benchmark is meant to show what happens without it.
  `Setup.SCRIPTED`: generous timeouts (60 s or more), framework defaults otherwise.
- The `cancel` script: cancel the run as soon as the first streamed text arrives, with the
  framework's own cancellation mechanism, and report `Cancelled`. If it has none, report that.
- `Outcome.terminal`: `Success`, `Cancelled`, or `Error:<short type>`. `run` must not throw for a
  session failure and must not leak threads after it returns where the framework lets you clean up.
- Use the framework idiomatically, the way its own docs show for a tool-calling agent. Keep it
  small and fair: no tuning tricks, no disabling of default features to look faster, and no
  unnecessary extras either (no vector stores, no web starter, no actuator).

Do not guess APIs. Read the framework's sources or docs for the pinned version (source jars from
Maven Central, the GitHub repo, the reference docs). Web access is allowed for public docs only;
do not send anything about this project to outside services.

## Done means

1. `O=/home/dev/workspace/helios-benchmark/raw/smoke; ./run-one.sh <name> smoke 1 $O` prints
   `{long:Success+parsed=1, short:Success+parsed=2} unexpected=0`.
2. `./run-one.sh <name> smoke-faults 1 $O` completes (each fault session may take up to 3
   minutes if the framework has no timeout for it). Report each fault script's terminal, time and
   detail from `$O/<name>-smoke-faults-1.sessions.jsonl`. A HANG or an error there is a finding to
   report, not something to work around.
3. Do not run the `single`, `concurrent` or `soak` workloads; those are run later, one at a time.

## Final report (your last message)

- Exact versions used (framework, model client module, Spring Boot if any), and jar count and total
  size of `target/classpath.txt`.
- How the agent is built: loop, streaming or blocking and why, structured-output mechanism,
  cancellation mechanism, what FAULTS configures.
- Smoke and smoke-faults results.
- A feature table for this framework at this version, each row `yes` / `no` / `partial` with a
  one-line note and where you verified it (class name or doc URL): built-in agent loop; streaming
  with tool calls; typed structured output; cancel a running agent; per-tool timeout; stream idle
  timeout; retry on 429/529; hooks before and after a tool call; permission rules or approvals for
  tools; cost or token budget limit; max-turns limit; wall-clock limit; context compaction;
  conversation persistence and resume; subagents; sandboxed code execution; OpenTelemetry
  tracing; secret redaction in tool results; uses virtual threads; minimum JDK.
- Anything that surprised you or that makes the comparison unfair in either direction.
