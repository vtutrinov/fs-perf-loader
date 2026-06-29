/*
 * Copyright (C) 2024 Unison LLC - All Rights Reserved
 * You may use, distribute and modify this code under the
 * terms of the License.
 * For full text of License visit : https://www.apache.org/licenses/LICENSE-2.0
 */

package team.unison.perf.resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import team.unison.perf.stats.HostResourceStatsDTO;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Agent-side singleton that samples Linux {@code /proc} at a fixed interval to measure how loaded the
 * load-generator host is during a run: CPU busy / steal / iowait, memory / swap, and network throughput.
 *
 * <p>Reads are "close to the hardware" (plain {@code /proc} files, no native code or extra dependencies)
 * and cheap (a handful of small files once per second). On a non-Linux host where {@code /proc} is not
 * available the monitor degrades gracefully: it marks itself unavailable and produces empty snapshots,
 * so unit tests and local runs are unaffected.
 *
 * <p>Parsing is intentionally split into static, string-input helpers ({@link #parseCpu}, {@link #parseNetRxTx},
 * {@link #parseMemInfo}, {@link #parseLoadAvg}) so it can be unit-tested without touching the real filesystem.
 */
public final class HostResourceMonitor {
  private static final Logger log = LoggerFactory.getLogger(HostResourceMonitor.class);

  private static final Path PROC_STAT = Paths.get("/proc/stat");
  private static final Path PROC_MEMINFO = Paths.get("/proc/meminfo");
  private static final Path PROC_NET_DEV = Paths.get("/proc/net/dev");
  private static final Path PROC_LOADAVG = Paths.get("/proc/loadavg");

  private static final HostResourceMonitor INSTANCE = new HostResourceMonitor();

  private final AtomicBoolean started = new AtomicBoolean(false);
  private volatile boolean available;
  private volatile ScheduledExecutorService executor;
  private final String hostName;

  // previous raw samples used to compute deltas between ticks
  private final Object lock = new Object();
  private CpuSample prevCpu;
  private long[] prevNet; // {rxBytes, txBytes}
  private long prevNanos;

  private final Accumulator acc = new Accumulator();
  private long windowStartNanos;

  private HostResourceMonitor() {
    String name;
    try {
      name = InetAddress.getLocalHost().getHostName();
    } catch (Exception e) {
      name = "unknown";
    }
    hostName = name;
  }

  public static HostResourceMonitor getInstance() {
    return INSTANCE;
  }

  /**
   * Start background sampling at the given interval. Idempotent - repeated calls are ignored. If {@code /proc}
   * is not readable the monitor stays unavailable and nothing is scheduled.
   */
  public void start(long intervalMillis) {
    if (!started.compareAndSet(false, true)) {
      return;
    }
    try {
      readFirstCpuLine(new String(Files.readAllBytes(PROC_STAT)));
    } catch (Exception e) {
      log.warn("Resource metering unavailable - cannot read {} ({}). Metering disabled on this host.", PROC_STAT, e.toString());
      available = false;
      return;
    }
    available = true;
    long now = System.nanoTime();
    synchronized (lock) {
      windowStartNanos = now;
      prevNanos = now;
      prevCpu = null;
      prevNet = null;
    }
    executor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "host-resource-monitor");
      t.setDaemon(true);
      return t;
    });
    executor.scheduleAtFixedRate(this::sample, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    log.info("Host resource metering started, interval {} ms", intervalMillis);
  }

  private void sample() {
    try {
      long now = System.nanoTime();
      CpuSample cpu = parseCpu(new String(Files.readAllBytes(PROC_STAT)));
      long[] net = parseNetRxTx(new String(Files.readAllBytes(PROC_NET_DEV)));
      double[] mem = parseMemInfo(new String(Files.readAllBytes(PROC_MEMINFO)));
      double load = parseLoadAvg(new String(Files.readAllBytes(PROC_LOADAVG)));

      synchronized (lock) {
        double elapsedSec = (now - prevNanos) / 1_000_000_000.0;
        prevNanos = now;
        if (prevCpu != null && prevNet != null && elapsedSec > 0) {
          double[] cpuPct = cpuDeltaPercents(prevCpu, cpu); // {busy, steal, iowait}
          long rxPerSec = (long) ((net[0] - prevNet[0]) / elapsedSec);
          long txPerSec = (long) ((net[1] - prevNet[1]) / elapsedSec);
          // counters can wrap or reset (e.g. interface reconfigured) - ignore negative deltas
          if (rxPerSec < 0) {
            rxPerSec = 0;
          }
          if (txPerSec < 0) {
            txPerSec = 0;
          }
          acc.add(cpuPct[0], cpuPct[1], cpuPct[2], load, mem[0], (long) mem[1], rxPerSec, txPerSec);
        }
        prevCpu = cpu;
        prevNet = net;
      }
    } catch (Exception e) {
      log.debug("Resource sample failed", e);
    }
  }

  /**
   * Returns a snapshot of the accumulated resource usage since the last {@link #clear()} (or since start).
   */
  public HostResourceStatsDTO snapshot() {
    HostResourceStatsDTO dto = new HostResourceStatsDTO();
    dto.setHostName(hostName);
    dto.setAvailable(available);
    if (!available) {
      return dto;
    }
    synchronized (lock) {
      dto.setWindowMillis((System.nanoTime() - windowStartNanos) / 1_000_000);
      acc.fill(dto);
    }
    return dto;
  }

  /**
   * Reads the current total network bytes (rx + tx) across non-loopback interfaces, or -1 when {@code /proc}
   * is not readable. Used by the calibration probe to measure peak throughput at a fine interval.
   */
  public long readNetTotalBytes() {
    try {
      long[] net = parseNetRxTx(new String(Files.readAllBytes(PROC_NET_DEV)));
      return net[0] + net[1];
    } catch (Exception e) {
      return -1;
    }
  }

  /**
   * Resets the accumulated window. Previous raw {@code /proc} samples are intentionally kept so the next tick
   * still produces a valid delta over a single interval.
   */
  public void clear() {
    synchronized (lock) {
      acc.reset();
      windowStartNanos = System.nanoTime();
    }
  }

  // ---------------------------------------------------------------------------------------------------------
  // Static, testable parsing helpers
  // ---------------------------------------------------------------------------------------------------------

  static String readFirstCpuLine(String procStat) {
    for (String line : procStat.split("\n")) {
      if (line.startsWith("cpu ") || line.startsWith("cpu\t")) {
        return line;
      }
    }
    throw new IllegalArgumentException("no aggregate cpu line in /proc/stat");
  }

  /**
   * Parses the aggregate {@code cpu} line of {@code /proc/stat}:
   * {@code cpu user nice system idle iowait irq softirq steal guest guest_nice}.
   */
  static CpuSample parseCpu(String procStat) {
    String line = readFirstCpuLine(procStat);
    String[] t = line.trim().split("\\s+");
    // t[0] = "cpu"; fields may be truncated on older kernels (no steal/guest)
    CpuSample s = new CpuSample();
    s.user = field(t, 1);
    s.nice = field(t, 2);
    s.system = field(t, 3);
    s.idle = field(t, 4);
    s.iowait = field(t, 5);
    s.irq = field(t, 6);
    s.softirq = field(t, 7);
    s.steal = field(t, 8);
    return s;
  }

  private static long field(String[] t, int i) {
    return i < t.length ? Long.parseLong(t[i]) : 0L;
  }

  /**
   * Computes utilization percentages {busy, steal, iowait} from two cpu samples. "busy" is the host doing
   * actual work (user+nice+system+irq+softirq); steal is time the hypervisor gave to other tenants.
   */
  static double[] cpuDeltaPercents(CpuSample prev, CpuSample cur) {
    long work = (cur.user - prev.user) + (cur.nice - prev.nice) + (cur.system - prev.system)
            + (cur.irq - prev.irq) + (cur.softirq - prev.softirq);
    long steal = cur.steal - prev.steal;
    long iowait = cur.iowait - prev.iowait;
    long idle = cur.idle - prev.idle;
    long total = work + steal + iowait + idle;
    if (total <= 0) {
      return new double[]{0, 0, 0};
    }
    return new double[]{100.0 * work / total, 100.0 * steal / total, 100.0 * iowait / total};
  }

  /**
   * Sums receive and transmit byte counters across all non-loopback interfaces in {@code /proc/net/dev}.
   * Returns {@code {rxBytes, txBytes}}.
   */
  static long[] parseNetRxTx(String procNetDev) {
    long rx = 0;
    long tx = 0;
    String[] lines = procNetDev.split("\n");
    for (String line : lines) {
      int colon = line.indexOf(':');
      if (colon < 0) {
        continue; // header lines have no colon
      }
      String iface = line.substring(0, colon).trim();
      if (iface.isEmpty() || "lo".equals(iface)) {
        continue;
      }
      String[] f = line.substring(colon + 1).trim().split("\\s+");
      // receive: bytes packets errs drop fifo frame compressed multicast (8 fields), then transmit bytes
      if (f.length >= 9) {
        rx += Long.parseLong(f[0]);
        tx += Long.parseLong(f[8]);
      }
    }
    return new long[]{rx, tx};
  }

  /**
   * Parses {@code /proc/meminfo}. Returns {@code {memUsedPct, swapUsedBytes}}.
   */
  static double[] parseMemInfo(String procMeminfo) {
    long memTotal = 0;
    long memAvailable = 0;
    long swapTotal = 0;
    long swapFree = 0;
    for (String line : procMeminfo.split("\n")) {
      if (line.startsWith("MemTotal:")) {
        memTotal = kbValue(line);
      } else if (line.startsWith("MemAvailable:")) {
        memAvailable = kbValue(line);
      } else if (line.startsWith("SwapTotal:")) {
        swapTotal = kbValue(line);
      } else if (line.startsWith("SwapFree:")) {
        swapFree = kbValue(line);
      }
    }
    double usedPct = memTotal > 0 ? 100.0 * (memTotal - memAvailable) / memTotal : 0;
    long swapUsedBytes = Math.max(0, swapTotal - swapFree) * 1024L;
    return new double[]{usedPct, swapUsedBytes};
  }

  private static long kbValue(String line) {
    String[] t = line.trim().split("\\s+");
    // format: "MemTotal:       16384000 kB"
    return t.length >= 2 ? Long.parseLong(t[1]) : 0L;
  }

  /**
   * Parses the 1-minute load average (first token of {@code /proc/loadavg}).
   */
  static double parseLoadAvg(String procLoadavg) {
    String[] t = procLoadavg.trim().split("\\s+");
    return t.length >= 1 ? Double.parseDouble(t[0]) : 0;
  }

  static final class CpuSample {
    long user;
    long nice;
    long system;
    long idle;
    long iowait;
    long irq;
    long softirq;
    long steal;
  }

  /**
   * Thread-safe (guarded by the monitor's lock) accumulator of per-sample values, producing avg/max on demand.
   */
  private static final class Accumulator {
    private int count;
    private double cpuBusySum;
    private double cpuBusyMax;
    private double cpuStealSum;
    private double cpuStealMax;
    private double cpuIowaitSum;
    private double cpuIowaitMax;
    private double loadSum;
    private double loadMax;
    private double memSum;
    private double memMax;
    private long swapMax;
    private long rxSum;
    private long rxMax;
    private long txSum;
    private long txMax;
    private long totalMax;

    void add(double cpuBusy, double cpuSteal, double cpuIowait, double load, double mem, long swap,
             long rx, long tx) {
      count++;
      cpuBusySum += cpuBusy;
      cpuBusyMax = Math.max(cpuBusyMax, cpuBusy);
      cpuStealSum += cpuSteal;
      cpuStealMax = Math.max(cpuStealMax, cpuSteal);
      cpuIowaitSum += cpuIowait;
      cpuIowaitMax = Math.max(cpuIowaitMax, cpuIowait);
      loadSum += load;
      loadMax = Math.max(loadMax, load);
      memSum += mem;
      memMax = Math.max(memMax, mem);
      swapMax = Math.max(swapMax, swap);
      rxSum += rx;
      rxMax = Math.max(rxMax, rx);
      txSum += tx;
      txMax = Math.max(txMax, tx);
      totalMax = Math.max(totalMax, rx + tx);
    }

    void fill(HostResourceStatsDTO dto) {
      dto.setSampleCount(count);
      int n = Math.max(1, count);
      dto.setCpuBusyAvgPct(cpuBusySum / n);
      dto.setCpuBusyMaxPct(cpuBusyMax);
      dto.setCpuStealAvgPct(cpuStealSum / n);
      dto.setCpuStealMaxPct(cpuStealMax);
      dto.setCpuIowaitAvgPct(cpuIowaitSum / n);
      dto.setCpuIowaitMaxPct(cpuIowaitMax);
      dto.setLoadAvg1Min(loadSum / n);
      dto.setLoadMax(loadMax);
      dto.setMemUsedAvgPct(memSum / n);
      dto.setMemUsedMaxPct(memMax);
      dto.setSwapUsedMaxBytes(swapMax);
      dto.setNetRxBytesPerSecAvg(rxSum / n);
      dto.setNetRxBytesPerSecMax(rxMax);
      dto.setNetTxBytesPerSecAvg(txSum / n);
      dto.setNetTxBytesPerSecMax(txMax);
      dto.setNetTotalBytesPerSecMax(totalMax);
    }

    void reset() {
      count = 0;
      cpuBusySum = cpuBusyMax = 0;
      cpuStealSum = cpuStealMax = 0;
      cpuIowaitSum = cpuIowaitMax = 0;
      loadSum = loadMax = 0;
      memSum = memMax = 0;
      swapMax = 0;
      rxSum = rxMax = 0;
      txSum = txMax = 0;
      totalMax = 0;
    }
  }
}
