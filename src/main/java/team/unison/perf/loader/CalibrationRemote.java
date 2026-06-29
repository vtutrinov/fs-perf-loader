/*
 * Copyright (C) 2024 Unison LLC - All Rights Reserved
 * You may use, distribute and modify this code under the
 * terms of the License.
 * For full text of License visit : https://www.apache.org/licenses/LICENSE-2.0
 */

package team.unison.perf.loader;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import team.unison.perf.fswrapper.FsWrapper;
import team.unison.perf.fswrapper.FsWrapperFactory;
import team.unison.perf.resource.HostResourceMonitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Pre-run network bandwidth calibration probe. Runs a short, high-intensity burst of large writes to a
 * temporary {@code .calibration} sub-path (then deletes it) while sampling {@code /proc/net/dev} at a fine
 * interval, and returns the peak achievable network throughput (bytes/sec) on this agent host.
 *
 * <p>This denominator is measured just before each run, so it already reflects whatever bandwidth noisy
 * neighbors are currently leaving available - far more reliable on a virtio/cloud VM than the nominal NIC
 * speed from {@code /sys/class/net/<if>/speed}.
 */
public final class CalibrationRemote {
  private static final Logger log = LoggerFactory.getLogger(CalibrationRemote.class);

  private static final int DATA_ARRAY_SIZE = 1024 * 1024; // 1M write buffer, like FsLoaderBatchRemote
  private static final long PER_FILE_SIZE = 64L * 1024 * 1024; // 64M files - large enough to exercise the link
  private static final String CALIBRATION_DIR = ".calibration";
  private static final long SAMPLE_INTERVAL_MILLIS = 100;

  private CalibrationRemote() {
  }

  /**
   * @param totalSizeBytes approximate total volume to push during the burst (e.g. 1G)
   * @return peak network throughput in bytes/sec, or 0 when metering is unavailable on this host
   */
  public static long calibrateNetworkBandwidth(Map<String, String> conf, String path, FsLoaderOperationConf opConf,
                                               long totalSizeBytes) {
    HostResourceMonitor monitor = HostResourceMonitor.getInstance();
    long baseline = monitor.readNetTotalBytes();
    if (baseline < 0) {
      log.info("Network calibration skipped - resource metering unavailable on this host");
      return 0;
    }

    long perFile = Math.min(totalSizeBytes <= 0 ? PER_FILE_SIZE : totalSizeBytes, PER_FILE_SIZE);
    if (perFile <= 0) {
      perFile = PER_FILE_SIZE;
    }
    int fileCount = (int) Math.max(opConf.getThreadCount(), (totalSizeBytes + perFile - 1) / perFile);
    String baseDir = (path.endsWith("/") ? path : path + "/") + CALIBRATION_DIR;

    byte[] data = new byte[DATA_ARRAY_SIZE];
    ThreadLocalRandom.current().nextBytes(data);

    List<FsWrapper> fsWrappers = FsWrapperFactory.get(baseDir + "/probe", conf);
    List<String> createdFiles = new ArrayList<>();
    for (int i = 0; i < fileCount; i++) {
      createdFiles.add(baseDir + "/cal-" + i);
    }

    long peak;
    AtomicLong peakHolder = new AtomicLong();
    long startNanos = System.nanoTime();
    Thread samplerThread = new Thread(() -> {
      long prev = monitor.readNetTotalBytes();
      long prevNanos = System.nanoTime();
      while (!Thread.currentThread().isInterrupted()) {
        try {
          Thread.sleep(SAMPLE_INTERVAL_MILLIS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          break;
        }
        long cur = monitor.readNetTotalBytes();
        long now = System.nanoTime();
        double sec = (now - prevNanos) / 1_000_000_000.0;
        if (cur >= 0 && prev >= 0 && sec > 0 && cur >= prev) {
          long perSec = (long) ((cur - prev) / sec);
          peakHolder.accumulateAndGet(perSec, Math::max);
        }
        prev = cur;
        prevNanos = now;
      }
    }, "calibration-net-peak");
    samplerThread.setDaemon(true);
    samplerThread.start();

    AtomicInteger wrapperCounter = new AtomicInteger();
    ExecutorService pool = Executors.newFixedThreadPool(opConf.getThreadCount());
    final long fileSize = perFile;
    try {
      List<Callable<Object>> writes = IntStream.range(0, fileCount)
              .mapToObj(i -> (Callable<Object>) () -> {
                FsWrapper w = fsWrappers.get(wrapperCounter.getAndIncrement() % fsWrappers.size());
                w.create(null, createdFiles.get(i), fileSize, data, false);
                return null;
              })
              .collect(Collectors.toList());
      pool.invokeAll(writes);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      pool.shutdownNow();
      samplerThread.interrupt();
    }

    long totalBytes = Math.max(0, monitor.readNetTotalBytes() - baseline);
    double burstSec = (System.nanoTime() - startNanos) / 1_000_000_000.0;
    long avgOverBurst = burstSec > 0 ? (long) (totalBytes / burstSec) : 0;
    // peak per-interval is the headline number; fall back to the burst average if the burst was too short to sample
    peak = Math.max(peakHolder.get(), avgOverBurst);

    // best-effort cleanup of the calibration objects (and the dir on HDFS)
    AtomicInteger cleanupCounter = new AtomicInteger();
    for (String file : createdFiles) {
      try {
        fsWrappers.get(cleanupCounter.getAndIncrement() % fsWrappers.size()).delete(null, file);
      } catch (Exception e) {
        log.debug("Calibration cleanup failed for {}", file, e);
      }
    }
    try {
      fsWrappers.get(0).delete(null, baseDir);
    } catch (Exception e) {
      log.debug("Calibration dir cleanup failed for {}", baseDir, e);
    }

    log.info("Network calibration: peak {} bytes/sec ({} files x {} bytes)", peak, fileCount, perFile);
    return peak;
  }
}
