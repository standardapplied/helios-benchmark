package comparison;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Constant-memory streaming aggregator for finished benchmark sessions.
 *
 * <p>Replaces retaining every {@code Done} record in an {@code ArrayList} (which grew to ~385 MiB
 * over a 10-minute soak and contaminated {@code retainedHeapBytes} and {@code soakHeapSamples}).
 * Uses a fixed-size log-linear latency histogram per script (~45 KiB each, zero heap growth over
 * arbitrary session counts) and optionally streams per-session JSONL to disk for non-soak runs.
 */
final class RunStats implements AutoCloseable {

  private final String workload;
  private final BufferedWriter jsonl;
  private final LatencyHistogram all = new LatencyHistogram();
  private final Map<String, LatencyHistogram> byScript = new TreeMap<>();
  private final Map<String, Integer> terminals = new TreeMap<>();
  private int sessions;
  private long unexpected;
  private long modelCalls;
  private long toolResults;
  private long retriedModelCalls;

  RunStats(String workload, Path jsonlPath) throws IOException {
    this.workload = workload;
    this.jsonl = jsonlPath == null ? null : Files.newBufferedWriter(jsonlPath);
  }

  synchronized void record(String script, String session, Agent.Outcome outcome, long nanos) {
    sessions++;
    modelCalls += outcome.modelCalls();
    toolResults += outcome.toolResults();
    if (!workload.contains("faults")) {
      var expectedCalls = Scripts.modelCalls(script);
      if (outcome.modelCalls() > expectedCalls) {
        retriedModelCalls += outcome.modelCalls() - expectedCalls;
      }
    }
    var terminalKey = script + ":" + outcome.terminal() + (outcome.parsed() ? "+parsed" : "");
    terminals.merge(terminalKey, 1, Integer::sum);
    if (isUnexpected(script, outcome)) {
      unexpected++;
    }
    all.record(nanos);
    byScript.computeIfAbsent(script, k -> new LatencyHistogram()).record(nanos);
    if (jsonl != null) {
      try {
        jsonl.write(Json.object(outcomeMap(script, session, outcome, nanos)));
        jsonl.newLine();
      } catch (IOException e) {
        throw new IllegalStateException("failed to write sessions jsonl", e);
      }
    }
  }

  private boolean isUnexpected(String script, Agent.Outcome outcome) {
    if (workload.contains("faults")) {
      return outcome.terminal().startsWith("HANG") || outcome.terminal().startsWith("Exception");
    }
    return !(outcome.terminal().equals("Success")
        && outcome.parsed()
        && Scripts.EXPECTED_SHORTLIST.equals(outcome.shortlistIds())
        && outcome.toolResults() == Scripts.toolCalls(script)
        && outcome.modelCalls() >= Scripts.modelCalls(script));
  }

  int sessions() {
    return sessions;
  }

  long unexpected() {
    return unexpected;
  }

  long modelCalls() {
    return modelCalls;
  }

  long toolResults() {
    return toolResults;
  }

  long retriedModelCalls() {
    return retriedModelCalls;
  }

  Map<String, Object> terminals() {
    return new TreeMap<>(terminals);
  }

  Map<String, Object> latencies() {
    var m = new LinkedHashMap<String, Object>();
    m.put("all", all.percentiles());
    for (var entry : byScript.entrySet()) {
      m.put(entry.getKey(), entry.getValue().percentiles());
    }
    return m;
  }

  @Override
  public synchronized void close() throws IOException {
    if (jsonl != null) {
      jsonl.close();
    }
  }

  private static Map<String, Object> outcomeMap(
      String script, String session, Agent.Outcome o, long nanos) {
    var m = new LinkedHashMap<String, Object>();
    m.put("script", script);
    m.put("session", session);
    m.put("ms", nanos / 1e6);
    m.put("terminal", o.terminal());
    m.put("parsed", o.parsed());
    m.put("shortlist", o.shortlist());
    m.put("toolResults", o.toolResults());
    m.put("modelCalls", o.modelCalls());
    m.put("detail", o.detail() == null ? "" : o.detail());
    return m;
  }

  /**
   * Fixed-memory log-linear histogram covering 0–200 s:
   *
   * <ul>
   *   <li>[0, 10 ms): 10 µs buckets (1,000)
   *   <li>[10, 100 ms): 100 µs buckets (900)
   *   <li>[100, 1,000 ms): 1 ms buckets (900)
   *   <li>[1,000, 10,000 ms): 10 ms buckets (900)
   *   <li>[10,000, 200,000 ms): 100 ms buckets (1,900)
   *   <li>[200,000 ms, +inf): 1 overflow bucket
   * </ul>
   */
  static final class LatencyHistogram {
    private static final int B0 = 1_000;
    private static final int B1 = B0 + 900;
    private static final int B2 = B1 + 900;
    private static final int B3 = B2 + 900;
    private static final int B4 = B3 + 1_900;
    private static final int TOTAL = B4 + 1;

    private final long[] counts = new long[TOTAL];
    private long total;
    private long maxNanos;

    void record(long nanos) {
      var n = Math.max(0L, nanos);
      counts[bucket(n)]++;
      total++;
      if (n > maxNanos) {
        maxNanos = n;
      }
    }

    Map<String, Object> percentiles() {
      var m = new LinkedHashMap<String, Object>();
      m.put("n", total);
      for (var p : List.of(50, 95, 99)) {
        m.put("p" + p, quantileMs(p));
      }
      return m;
    }

    private double quantileMs(int p) {
      if (total == 0) {
        return 0.0;
      }
      long target = (long) Math.ceil(p / 100.0 * total);
      long seen = 0;
      for (int i = 0; i < TOTAL; i++) {
        seen += counts[i];
        if (seen >= target) {
          return Math.min(upperBoundMs(i), maxNanos / 1e6);
        }
      }
      return maxNanos / 1e6;
    }

    private static int bucket(long nanos) {
      long micros = nanos / 1_000L;
      if (micros < 10_000L) {
        return (int) (micros / 10L);
      }
      if (micros < 100_000L) {
        return B0 + (int) ((micros - 10_000L) / 100L);
      }
      long millis = micros / 1_000L;
      if (millis < 1_000L) {
        return B1 + (int) (millis - 100L);
      }
      if (millis < 10_000L) {
        return B2 + (int) ((millis - 1_000L) / 10L);
      }
      if (millis < 200_000L) {
        return B3 + (int) ((millis - 10_000L) / 100L);
      }
      return B4;
    }

    private static double upperBoundMs(int idx) {
      if (idx < B0) {
        return (idx + 1) * 0.01;
      }
      if (idx < B1) {
        return 10.0 + (idx - B0 + 1) * 0.1;
      }
      if (idx < B2) {
        return 100.0 + (idx - B1 + 1);
      }
      if (idx < B3) {
        return 1_000.0 + (idx - B2 + 1) * 10.0;
      }
      if (idx < B4) {
        return 10_000.0 + (idx - B3 + 1) * 100.0;
      }
      return Double.POSITIVE_INFINITY;
    }
  }
}
