package comparison;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Runs one workload in this JVM and writes its measurements as JSON.
 *
 * <p>{@code <main> <workload> <run> <outDir> <scriptedUrl>}, workload one of {@code single},
 * {@code concurrent}, {@code soak}, {@code faults}, {@code reliability}, {@code live-anthropic},
 * {@code live-gemini}.
 */
public final class Harness {

  /** No session may take longer than this; one that does is a hang and fails the run. */
  public static final Duration SESSION_BOUND = Duration.ofMinutes(3);

  private static final Duration SOAK = Duration.ofSeconds(Long.getLong("soakSeconds", 600));
  private static final int SINGLE_SESSIONS = Integer.getInteger("singleSessions", 2500);
  private static final boolean SAMPLE_SOAK_HEAP_GC = Boolean.getBoolean("sampleSoakHeapGc");
  private static final Duration WARM_UP = Duration.ofSeconds(Long.getLong("warmUpSeconds", 10));
  private static final int WARM_UP_MIN_SESSIONS = Integer.getInteger("warmUpMinSessions", 200);
  private static final AtomicLong LOGGED_SECRETS = new AtomicLong();
  private static final AtomicLong WARNINGS = new AtomicLong();
  private static final ConcurrentLinkedQueue<String> WARNING_SAMPLES = new ConcurrentLinkedQueue<>();

  private static final Duration WATCHDOG = Duration.ofMinutes(6);
  private static final AtomicLong LAST_PROGRESS = new AtomicLong(System.nanoTime());
  private static final AtomicInteger FINISHED = new AtomicInteger();

  private record Job(String script, String session, String prompt) {}

  private Harness() {}

  public static void run(Agent.Factory factory, String[] args) throws Exception {
    var workload = args[0];
    var run = Integer.parseInt(args[1]);
    var out = Path.of(args[2]);
    var url = args.length > 3 ? args[3] : "";
    Files.createDirectories(out);
    var tag = factory.version() + "-" + workload + "-" + run;
    captureLogs();
    var probe = new Probe(out.resolve(tag + ".jfr"));
    var setup =
        switch (workload) {
          case "faults", "smoke-faults" -> Agent.Setup.FAULTS;
          default -> Agent.Setup.SCRIPTED;
        };
    var agent = factory.create(setup, url);
    var nonce = Long.toString(ProcessHandle.current().pid(), 36);
    var warmUpSessions = warmUp(agent, workload, nonce);
    Probe.retainedHeap();
    probe.startSampling();
    var before = probe.snapshot();
    var soakHeap = Collections.synchronizedList(new ArrayList<Long>());
    watchdog(out, tag);
    var jsonlPath = "soak".equals(workload) ? null : out.resolve(tag + ".sessions.jsonl");
    var stats = new RunStats(workload, jsonlPath);
    probe.begin();
    try (stats) {
      switch (workload) {
        case "single" ->
            drive(agent, SINGLE_SESSIONS, 1, i -> job(mixed(i), nonce, i), stats);
        case "concurrent" -> drive(agent, 1000, 50, i -> job(mixed(i), nonce, i), stats);
        case "soak" -> soak(agent, nonce, soakHeap, stats);
        case "faults" -> faults(agent, nonce, stats);
        case "smoke" -> drive(agent, 3, 1, i -> job(i == 2 ? Scripts.LONG : Scripts.SHORT, nonce, i), stats);
        case "smoke-faults" -> smokeFaults(agent, nonce, stats);
        case "reliability" -> drive(agent, 40, 5, i -> job(Scripts.LONG, nonce, i), stats);
        default -> throw new IllegalArgumentException("unknown workload " + workload);
      }
    }
    var window = probe.finish(stats.sessions());
    var retained = Probe.retainedHeap();
    var leaks = probe.settle(before);
    agent.close();
    var jfr = probe.jfr();
    var postGcHeap = jfr.remove("postGcHeapByMinute");

    var result = new LinkedHashMap<String, Object>();
    result.put("version", factory.version());
    result.put("workload", workload);
    result.put("run", run);
    result.put("startedAt", Instant.now().toString());
    result.put("jvm", System.getProperty("java.vm.version") + " " + ManagementArgs.inputArguments());
    result.put("sessions", stats.sessions());
    result.put("warmUpSession", warmUpSessions > 0);
    result.put("warmUpSessions", warmUpSessions);
    result.put("terminals", stats.terminals());
    result.put("unexpected", stats.unexpected());
    result.put("latencyMs", stats.latencies());
    var minutes = (double) window.get("wallSeconds") / 60.0;
    result.put("sessionsPerMinute", stats.sessions() / minutes);
    result.putAll(window);
    result.put("retainedHeapBytes", retained);
    result.put("peakRssBytes", Probe.peakRss());
    result.putAll(jfr);
    result.put("leaks", leaks);
    result.put(
        "soakHeapSamples",
        "soak".equals(workload)
            ? (SAMPLE_SOAK_HEAP_GC ? List.copyOf(soakHeap) : postGcHeap)
            : List.of());
    result.put("secretInLogs", LOGGED_SECRETS.get());
    result.put("warningsLogged", WARNINGS.get());
    result.put("warningSamples", List.copyOf(WARNING_SAMPLES));
    result.put("modelCalls", stats.modelCalls());
    result.put("toolResults", stats.toolResults());
    result.put("retriedModelCalls", stats.retriedModelCalls());
    Files.writeString(out.resolve(tag + ".json"), Json.object(result) + "\n");
    System.out.println(tag + " " + result.get("terminals") + " unexpected=" + result.get("unexpected"));
    System.exit(0);
  }

  private static int warmUp(Agent agent, String workload, String nonce) throws InterruptedException {
    var w = job(Scripts.SHORT, nonce + "w", 0);
    var first = agent.run(w.script(), w.session(), w.prompt());
    if (!first.terminal().equals("Success")) {
      throw new IllegalStateException("warm-up session ended " + first);
    }
    if (workload.startsWith("smoke") || workload.contains("faults") || WARM_UP.isZero()) {
      return 1;
    }
    var deadline = Instant.now().plus(WARM_UP);
    var next = new AtomicInteger(1);
    var completed = new AtomicInteger(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor();
        var sessions = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new ArrayList<Future<?>>();
      for (var t = 0; t < 10; t++) {
        futures.add(
            workers.submit(
                () -> {
                  while (true) {
                    var i = next.getAndIncrement();
                    if (i > WARM_UP_MIN_SESSIONS && Instant.now().isAfter(deadline)) {
                      return null;
                    }
                    var job = job(mixed(i), nonce + "w", i);
                    var o = runOne(agent, sessions, job);
                    if (!o.terminal().equals("Success")) {
                      throw new IllegalStateException("warm-up session ended " + o);
                    }
                    completed.incrementAndGet();
                  }
                }));
      }
      for (var f : futures) {
        try {
          f.get();
        } catch (ExecutionException e) {
          throw new IllegalStateException("warm-up failed", e.getCause());
        }
      }
    }
    return completed.get();
  }

  /**
   * A platform thread that ends the run when no session has finished for {@link #WATCHDOG}: it
   * writes a thread dump (virtual threads included) and a hang record, then exits. It is a platform
   * thread because a run whose virtual-thread scheduler is starved cannot time itself out.
   */
  private static void watchdog(Path out, String tag) {
    Thread.ofPlatform()
        .daemon()
        .name("harness-watchdog")
        .start(
            () -> {
              try {
                while (true) {
                  Thread.sleep(Duration.ofSeconds(10));
                  if (System.nanoTime() - LAST_PROGRESS.get() > WATCHDOG.toNanos()) {
                    var dump = out.resolve(tag + ".hang-threads.txt");
                    java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class)
                        .dumpThreads(dump.toString(), com.sun.management.HotSpotDiagnosticMXBean.ThreadDumpFormat.TEXT_PLAIN);
                    Files.writeString(out.resolve(tag + ".hang.json"), Json.object(Map.of("hang", true, "finishedSessions", FINISHED.get(), "noProgressFor", WATCHDOG.toString(), "threadDump", dump.toString())) + "\n");
                    System.out.println(tag + " HANG after " + FINISHED.get() + " sessions; dump " + dump);
                    System.exit(3);
                  }
                }
              } catch (Exception e) {
                e.printStackTrace();
                System.exit(4);
              }
            });
  }

  private static String mixed(int i) {
    return i % 5 == 4 ? Scripts.LONG : Scripts.SHORT;
  }

  private static Job job(String script, String nonce, int i) {
    var session = nonce + "n" + i;
    return new Job(script, session, Scripts.prompt(script, session));
  }

  private static void drive(Agent agent, int count, int width, IntFunction<Job> jobs, RunStats stats)
      throws InterruptedException {
    var next = new AtomicInteger();
    pool(
        agent,
        width,
        () -> {
          var i = next.getAndIncrement();
          return i < count ? jobs.apply(i) : null;
        },
        stats);
  }

  private static void soak(Agent agent, String nonce, List<Long> heap, RunStats stats)
      throws InterruptedException {
    var deadline = Instant.now().plus(SOAK);
    var next = new AtomicInteger();
    var done = new CountDownLatch(1);
    Thread sampler = null;
    if (SAMPLE_SOAK_HEAP_GC) {
      sampler =
          Thread.ofPlatform()
              .daemon()
              .name("soak-heap")
              .start(
                  () -> {
                    try {
                      while (!done.await(60, TimeUnit.SECONDS)) {
                        heap.add(Probe.retainedHeap());
                      }
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    }
                  });
    }
    pool(
        agent,
        50,
        () -> {
          if (Instant.now().isAfter(deadline)) {
            return null;
          }
          var i = next.getAndIncrement();
          return job(mixed(i), nonce, i);
        },
        stats);
    done.countDown();
    if (sampler != null) {
      sampler.join();
    }
  }

  private static void faults(Agent agent, String nonce, RunStats stats) throws InterruptedException {
    for (var script : Scripts.FAULTS) {
      drive(agent, 20, 5, i -> job(script, nonce + script.substring(0, 2), i), stats);
    }
  }

  private static void smokeFaults(Agent agent, String nonce, RunStats stats)
      throws InterruptedException {
    for (var script : Scripts.FAULTS) {
      drive(agent, 1, 1, i -> job(script, nonce + script.substring(0, 2), i), stats);
    }
  }

  private interface Jobs {
    Job next();
  }

  private static void pool(Agent agent, int width, Jobs jobs, RunStats stats)
      throws InterruptedException {
    try (var workers = Executors.newVirtualThreadPerTaskExecutor();
        var sessions = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new ArrayList<Future<?>>();
      for (var w = 0; w < width; w++) {
        futures.add(
            workers.submit(
                () -> {
                  for (var job = jobs.next(); job != null; job = jobs.next()) {
                    var t0 = System.nanoTime();
                    var outcome = runOne(agent, sessions, job);
                    stats.record(job.script(), job.session(), outcome, System.nanoTime() - t0);
                    FINISHED.incrementAndGet();
                    LAST_PROGRESS.set(System.nanoTime());
                  }
                  return null;
                }));
      }
      for (var f : futures) {
        try {
          f.get();
        } catch (ExecutionException e) {
          throw new IllegalStateException("worker failed", e.getCause());
        }
      }
    }
  }

  private static Agent.Outcome runOne(
      Agent agent, java.util.concurrent.ExecutorService sessions, Job job)
      throws InterruptedException {
    var future = sessions.submit(() -> agent.run(job.script(), job.session(), job.prompt()));
    try {
      return future.get(SESSION_BOUND.toSeconds(), TimeUnit.SECONDS);
    } catch (TimeoutException hang) {
      future.cancel(true);
      return failed("HANG", "no terminal within " + SESSION_BOUND);
    } catch (ExecutionException e) {
      return failed(
          "Exception:" + e.getCause().getClass().getName(), String.valueOf(e.getCause()));
    }
  }

  private static Agent.Outcome failed(String terminal, String detail) {
    return new Agent.Outcome(terminal, false, 0, 0, 0, detail);
  }

  private static void captureLogs() {
    Logger.getLogger("").addHandler(
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            var text = String.valueOf(record.getMessage());
            if (record.getParameters() != null) {
              text += " " + java.util.Arrays.toString(record.getParameters());
            }
            if (record.getThrown() != null) {
              var sw = new java.io.StringWriter();
              record.getThrown().printStackTrace(new java.io.PrintWriter(sw));
              text += " " + sw;
            }
            if (text.contains(Profiles.SECRET)) {
              LOGGED_SECRETS.incrementAndGet();
            }
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
              WARNINGS.incrementAndGet();
              if (WARNING_SAMPLES.size() < 20) {
                WARNING_SAMPLES.add(record.getLoggerName() + ": " + text.lines().findFirst().orElse(""));
              }
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        });
  }

  /** The JVM's input arguments, for the record. */
  static final class ManagementArgs {
    static List<String> inputArguments() {
      return java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments();
    }
  }
}
