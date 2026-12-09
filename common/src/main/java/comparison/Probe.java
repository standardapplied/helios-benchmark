package comparison;

import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

/** Measures one run: JFR (started in-process), /proc/self, and the management beans. */
final class Probe {

  private static final Duration SETTLE = Duration.ofSeconds(180);
  private static final long CLOCK_TICK_NANOS = 10_000_000L;

  private final ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
  private final OperatingSystemMXBean os =
      (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
  private final Recording recording;
  private final Path jfrFile;
  private final Map<Long, String> sandboxes = new ConcurrentHashMap<>();
  private final AtomicInteger peakChildren = new AtomicInteger();
  private final CountDownLatch stop = new CountDownLatch(1);
  private Thread sampler;
  private Instant start;
  private Instant end;
  private long cpuStart;
  private long childCpuStart;
  private long allocStart;

  /** What a leak check compares. */
  record Snapshot(
      int platformThreads, List<String> threadNames, List<String> fds, List<String> children) {

    Map<String, Object> counts() {
      return Map.of("platformThreads", platformThreads, "fds", fds.size(), "children", children.size());
    }
  }

  Probe(Path jfrFile) throws Exception {
    this.jfrFile = jfrFile;
    recording = new Recording(Configuration.getConfiguration("default"));
    if (!Boolean.getBoolean("noVirtualThreadEvents")) {
      recording.enable("jdk.VirtualThreadStart");
      recording.enable("jdk.VirtualThreadEnd");
    }
    recording.setToDisk(true);
    recording.setDestination(jfrFile);
    recording.start();
  }

  /** Starts the sampler; call once the agent is built. */
  void startSampling() {
    sampler =
        Thread.ofPlatform()
            .daemon()
            .name("probe-sampler")
            .start(
                () -> {
                  try {
                    while (!stop.await(250, TimeUnit.MILLISECONDS)) {
                      sampleChildren();
                    }
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  }
                });
  }

  /** Marks the workload's start. */
  void begin() {
    threads.resetPeakThreadCount();
    start = Instant.now();
    cpuStart = os.getProcessCpuTime();
    childCpuStart = childCpuNanos();
    allocStart = threads.getTotalThreadAllocatedBytes();
  }

  /** Marks the workload's end and returns the window's counters. */
  Map<String, Object> finish(int sessions) {
    end = Instant.now();
    var m = new LinkedHashMap<String, Object>();
    m.put("wallSeconds", Duration.between(start, end).toMillis() / 1000.0);
    m.put("cpuMsPerSession", (os.getProcessCpuTime() - cpuStart) / 1e6 / sessions);
    m.put("childCpuMsPerSession", (childCpuNanos() - childCpuStart) / 1e6 / sessions);
    m.put("allocBytesPerSession", (threads.getTotalThreadAllocatedBytes() - allocStart) / sessions);
    m.put("peakPlatformThreads", threads.getPeakThreadCount());
    m.put("peakChildren", peakChildren.get());
    m.put("sandboxesSeen", sandboxes.size());
    return m;
  }

  /** Heap used after a full collection. */
  static long retainedHeap() {
    System.gc();
    return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
  }

  /** Peak resident set size, from VmHWM. */
  static long peakRss() throws IOException {
    return Files.readAllLines(Path.of("/proc/self/status")).stream()
        .filter(l -> l.startsWith("VmHWM:"))
        .map(l -> Long.parseLong(l.replaceAll("\\D", "")) * 1024)
        .findFirst()
        .orElse(-1L);
  }

  Snapshot snapshot() {
    var names =
        Thread.getAllStackTraces().keySet().stream()
            .filter(t -> !t.isVirtual())
            .map(Thread::getName)
            .sorted()
            .toList();
    return new Snapshot(threads.getThreadCount(), names, fds(), children());
  }

  /** Waits until threads, fds and children are back to {@code before}, then returns the result. */
  Map<String, Object> settle(Snapshot before) throws InterruptedException {
    var deadline = Instant.now().plus(SETTLE);
    var now = snapshot();
    while (!returned(before, now) && Instant.now().isBefore(deadline)) {
      new CountDownLatch(1).await(1, TimeUnit.SECONDS);
      now = snapshot();
    }
    var m = new LinkedHashMap<String, Object>();
    m.put("before", before.counts());
    m.put("after", now.counts());
    m.put("returned", returned(before, now));
    m.put("settleSeconds", SETTLE.getSeconds() - Duration.between(Instant.now(), deadline).getSeconds());
    if (!returned(before, now)) {
      m.put("newThreads", newEntries(before.threadNames(), now.threadNames()));
      m.put("threadStacks", stacksOf(newEntries(before.threadNames(), now.threadNames())));
      m.put("newFds", newEntries(before.fds(), now.fds()));
      m.put("children", now.children());
    }
    m.put("liveSandboxes", sandboxes.keySet().stream().filter(pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)).count());
    return m;
  }

  /** Stops JFR and reads GC, pinning and virtual-thread figures for the workload window. */
  Map<String, Object> jfr() throws IOException {
    stop.countDown();
    recording.stop();
    recording.close();
    var gcCount = 0;
    var gcPause = Duration.ZERO;
    var pinned = 0;
    var pinnedTime = Duration.ZERO;
    var vthreadDeltas = new TreeMap<Long, long[]>();
    var postGcHeapByMinute = new TreeMap<Long, Long>();
    long started = 0;
    var pinnedStacks = new TreeMap<String, Integer>();
    try (var file = new RecordingFile(jfrFile)) {
      while (file.hasMoreEvents()) {
        var e = file.readEvent();
        var t = e.getStartTime();
        if (t.isBefore(start) || t.isAfter(end)) {
          continue;
        }
        switch (e.getEventType().getName()) {
          case "jdk.GarbageCollection" -> {
            if (!"System.gc()".equals(e.getString("cause"))) {
              gcCount++;
              gcPause = gcPause.plus(e.getDuration("sumOfPauses"));
            }
          }
          case "jdk.GCHeapSummary" -> {
            if ("After GC".equals(e.getString("when"))) {
              var minute = Duration.between(start, t).toSeconds() / 60;
              var used = e.getLong("heapUsed");
              postGcHeapByMinute.merge(minute, used, Math::min);
            }
          }
          case "jdk.VirtualThreadPinned" -> {
            pinned++;
            pinnedTime = pinnedTime.plus(e.getDuration());
            pinnedStacks.merge(topFrames(e), 1, Integer::sum);
          }
          case "jdk.VirtualThreadStart" -> {
            started++;
            vthreadDeltas.computeIfAbsent(nanos(t) / 1_000_000, k -> new long[1])[0]++;
          }
          case "jdk.VirtualThreadEnd" -> vthreadDeltas.computeIfAbsent(nanos(t) / 1_000_000, k -> new long[1])[0]--;
          default -> {}
        }
      }
    }
    long live = 0;
    long peak = 0;
    for (var delta : vthreadDeltas.values()) {
      live += delta[0];
      peak = Math.max(peak, live);
    }
    var m = new LinkedHashMap<String, Object>();
    m.put("gcCount", gcCount);
    m.put("gcPauseMs", gcPause.toNanos() / 1e6);
    m.put("pinnedEvents", pinned);
    m.put("pinnedMs", pinnedTime.toNanos() / 1e6);
    m.put("pinnedStacks", pinnedStacks);
    m.put("peakVirtualThreads", peak);
    m.put("virtualThreadsStarted", started);
    m.put("postGcHeapByMinute", List.copyOf(postGcHeapByMinute.values()));
    return m;
  }

  private static String topFrames(RecordedEvent e) {
    var stack = e.getStackTrace();
    if (stack == null) {
      return "?";
    }
    return stack.getFrames().stream()
        .limit(4)
        .map(f -> f.getMethod().getType().getName() + "." + f.getMethod().getName())
        .collect(Collectors.joining(" < "));
  }

  private static long nanos(Instant t) {
    return t.getEpochSecond() * 1_000_000_000L + t.getNano();
  }

  private void sampleChildren() {
    var live = 0;
    for (var child : ProcessHandle.current().children().toList()) {
      live++;
      sandboxes.putIfAbsent(child.pid(), child.info().commandLine().orElse("?"));
    }
    peakChildren.accumulateAndGet(live, Math::max);
  }

  private static boolean returned(Snapshot before, Snapshot now) {
    return now.platformThreads() <= before.platformThreads()
        && now.fds().size() <= before.fds().size()
        && now.children().isEmpty();
  }

  private static List<String> newEntries(List<String> before, List<String> now) {
    var remaining = new ArrayList<>(before);
    var added = new ArrayList<String>();
    for (var entry : now) {
      if (!remaining.remove(entry)) {
        added.add(entry);
      }
    }
    return added;
  }

  private static Map<String, String> stacksOf(List<String> names) {
    Set<String> wanted = Set.copyOf(names);
    var m = new TreeMap<String, String>();
    Thread.getAllStackTraces()
        .forEach(
            (t, stack) -> {
              if (wanted.contains(t.getName())) {
                m.put(
                    t.getName() + "#" + t.threadId(),
                    java.util.Arrays.stream(stack).limit(12).map(Object::toString).collect(Collectors.joining(" | ")));
              }
            });
    return m;
  }

  private static List<String> fds() {
    try (var entries = Files.list(Path.of("/proc/self/fd"))) {
      return entries
          .map(
              p -> {
                try {
                  return Files.readSymbolicLink(p).toString();
                } catch (IOException gone) {
                  return null;
                }
              })
          .filter(t -> t != null && !t.startsWith("/proc/") )
          .map(t -> t.replaceAll("\\[\\d+\\]", "[]"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> children() {
    return ProcessHandle.current().children()
        .map(p -> p.pid() + " " + p.info().commandLine().orElse("?"))
        .toList();
  }

  private static long childCpuNanos() {
    try {
      var stat = Files.readString(Path.of("/proc/self/stat"));
      var fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
      return (Long.parseLong(fields[13]) + Long.parseLong(fields[14])) * CLOCK_TICK_NANOS;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
