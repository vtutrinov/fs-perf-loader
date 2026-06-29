/*
 * Copyright (C) 2024 Unison LLC - All Rights Reserved
 * You may use, distribute and modify this code under the
 * terms of the License.
 * For full text of License visit : https://www.apache.org/licenses/LICENSE-2.0
 */

package team.unison.perf;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import team.unison.perf.stats.HostResourceStatsDTO;
import team.unison.perf.stats.StatisticsDTO;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static team.unison.perf.TextFormatter.byteCountToDisplaySize;
import static team.unison.perf.TextFormatter.bytesPerSecondToSpeed;

public final class PerfLoaderUtils {
  private static final Properties GLOBAL_PROPERTIES = new Properties();

  private PerfLoaderUtils() {
  }

  /**
   * Parses list of strings from CSV string. Substrings may be either regular strings or in formats
   * - count:format - in this case 'format' string is applied to 0..count-1. if format string has several format positions, each
   * position will have 'count' variants (total count^positions strings generated)
   * - prefix{start..end}suffix - this is expanded to prefix+start+suffix, prefix+(start+1)+suffix, ..., prefix+end+suffix
   */
  public static List<String> parseTemplate(String templateString) {
    String[] partsRaw = templateString.split(",");
    List<String> partsParsed = new ArrayList<>();

    for (String s : partsRaw) {
      partsParsed.addAll(parseTemplateSingle(s));
    }

    return partsParsed;
  }

  private static List<String> parseTemplateSingle(String template) {
    String numberFormatRegex = "^(\\d+):(.*%.*)$";
    Pattern patternFormat = Pattern.compile(numberFormatRegex);
    String intervalRegex = "^(.*)\\{(\\d+)\\.\\.(\\d+)}(.*)$";
    Pattern patternInterval = Pattern.compile(intervalRegex);

    Matcher matcherFormat = patternFormat.matcher(template);
    List<String> ret = new ArrayList<>();
    if (matcherFormat.find()) {
      int countInPosition = Integer.parseInt(matcherFormat.group(1));
      String format = matcherFormat.group(2);
      int positionsCount = format.split("%").length - 1;
      int totalPaths = (int) Math.pow(countInPosition, positionsCount);

      for (int i = 0; i < totalPaths; i++) {
        ret.add(String.format(format, pathNumbers(countInPosition, positionsCount, i).toArray()));
      }
    } else {
      Matcher matcherInterval = patternInterval.matcher(template);

      if (matcherInterval.find()) {
        String prefix = matcherInterval.group(1);
        int start = Integer.parseInt(matcherInterval.group(2));
        int end = Integer.parseInt(matcherInterval.group(3));
        String suffix = matcherInterval.group(4);

        for (int i = start; i <= end; i++) {
          ret.add(prefix + i + suffix);
        }
      } else {
        ret.add(template);
      }
    }
    return ret;
  }

  private static List<Object> pathNumbers(int countInPosition, int positionsCount, int itemNoParam) {
    if (positionsCount <= 0) {
      return Collections.EMPTY_LIST;
    }
    List ret = new ArrayList(positionsCount);
    int itemNo = itemNoParam;
    for (int pos = 0; pos < countInPosition; pos++) {
      ret.add(itemNo % countInPosition);
      itemNo /= countInPosition;
    }
    return ret;
  }

  public static Properties getGlobalProperties() {
    return GLOBAL_PROPERTIES;
  }

  public static void setGlobalProperties(Properties globalProperties) {
    globalProperties.forEach((k, v) -> GLOBAL_PROPERTIES.setProperty(k.toString(), v.toString()));
  }

  public static List<Map<String, String>> parseWorkload(String workloadPath) throws IOException {
    if (workloadPath == null || workloadPath.isEmpty()) {
      return new ArrayList<>();
    }

    List<Map<String, String>> ret = new ArrayList<>();
    String workloadJson = new String(Files.readAllBytes(Paths.get(workloadPath)));
    JsonElement root = new JsonParser().parse(workloadJson);

    String workloadPropertyName = root.getAsJsonObject().has("workload") ? "workload" : "mixedWorkload";

    for (JsonElement jsonElement : root.getAsJsonObject().get(workloadPropertyName).getAsJsonArray()) {
      Map<String, Object> map = new HashMap();
      map = new Gson().fromJson(jsonElement, map.getClass());
      Map<String, String> stringMap = new HashMap();
      map.entrySet().forEach(e -> stringMap.put(e.getKey(), e.getValue().toString()));
      ret.add(stringMap);
    }

    return ret;
  }

  public static synchronized void printStatistics(String header, String endpoint, int concurrency, long averageObjectSize,
                                                  StatisticsDTO stats, Duration duration) {
    for (String operation : stats.getOperations()) {
      printStatistics(header, operation, endpoint, concurrency, averageObjectSize, stats.getResults(operation), duration);
    }
  }

  public static synchronized void printStatistics(String header, String operation, String endpoint, int concurrency, long averageObjectSize,
                                                  List<Long> results, Duration duration) {
    long durationInSeconds = duration.toMillis() / 1000;
    long failedRequests = results.stream().filter(l -> l <= 0).count();
    results.replaceAll(Math::abs);
    results.sort(Long::compare);
    System.out.printf("%s%n", header);
    System.out.printf("            --- Total Results ---%n");
    System.out.printf("Operation: %s%n", operation);
    if (endpoint != null) {
      System.out.printf("Endpoint: %s%n", endpoint);
    }
    System.out.printf("Concurrency: %d%n", concurrency);
    System.out.printf("Total number of requests: %d%n", results.size());
    System.out.printf("Failed requests: %d%n", failedRequests);
    System.out.printf("Total elapsed time: %fs%n", ((double) results.stream().mapToLong(l -> l).sum()) / 1_000_000_000);
    if (durationInSeconds != 0) {
      System.out.printf("Duration: %ds%n", durationInSeconds);
      System.out.printf("Requests/sec: %d%n", results.size() / durationInSeconds);
    }
    System.out.printf("Average request time: %fms%n", (results.stream().mapToLong(l -> l).average().orElse(0)) / 1_000_000);
    System.out.printf("Minimum request time: %.2fms%n", ((double) results.stream().mapToLong(l -> l).filter(l -> l > 0).min().orElse(0))
            / 1_000_000);
    System.out.printf("Maximum request time: %.2fms%n", ((double) results.stream().mapToLong(l -> l).max().orElse(0)) / 1_000_000);

    if (averageObjectSize != 0) {
      long totalObjectSize = averageObjectSize * results.size();
      System.out.printf("Average Object Size: %d%n", averageObjectSize);
      System.out.printf("Total Object Size: %d%n", totalObjectSize);
      System.out.printf(" - binary units: %s%n", byteCountToDisplaySize(totalObjectSize));
      if (durationInSeconds != 0) {
        System.out.printf("Speed (bytes/sec): %d%n", totalObjectSize / durationInSeconds);

        System.out.printf(" - binary units: %s%n", bytesPerSecondToSpeed(totalObjectSize / durationInSeconds));
      }
    }

    System.out.printf("Response Time Percentiles%n");

    long[] parr = new long[]{500,
            750,
            900,
            950,
            990,
            999};
    for (long l : parr) {
      System.out.printf("  %.1f : %.2f ms %n", (float) l / 10, getPercentile(results, ((double) l) / 1000) / 1_000_000);
    }
  }

  private static double getPercentile(List<Long> arr, double percentile) {
    int index = (int) Math.ceil(percentile * (double) arr.size());
    return arr.get(index - 1);
  }

  /**
   * Prints the per-loader-host resource utilization collected during the run and a validity verdict. Because the
   * Ozone cluster is dedicated, a run reflects the cluster's real performance only when no loader agent was the
   * bottleneck. When any host saturated CPU / network / memory or lost cycles to a noisy neighbor (steal time),
   * the run is tagged as loader-limited and should be excluded when comparing results.
   */
  public static synchronized void printResourceStatistics(String header, Map<String, HostResourceStatsDTO> byHost) {
    Properties props = getGlobalProperties();
    double cpuMax = Double.parseDouble(props.getProperty("resource.metering.cpu.max.percent", "80"));
    double stealMax = Double.parseDouble(props.getProperty("resource.metering.steal.max.percent", "5"));
    double netMax = Double.parseDouble(props.getProperty("resource.metering.net.max.percent", "80"));
    double memMax = Double.parseDouble(props.getProperty("resource.metering.mem.max.percent", "90"));

    System.out.printf("%s%n", header);
    System.out.printf("            --- Loader Host Resources ---%n");

    List<String> suspectReasons = new ArrayList<>();
    for (Map.Entry<String, HostResourceStatsDTO> entry : byHost.entrySet()) {
      String host = entry.getKey();
      HostResourceStatsDTO s = entry.getValue();
      System.out.printf("Host: %s (samples: %d, window: %ds)%n", host, s.getSampleCount(), s.getWindowMillis() / 1000);
      System.out.printf("  CPU busy   : avg %.1f%%  max %.1f%%%n", s.getCpuBusyAvgPct(), s.getCpuBusyMaxPct());
      System.out.printf("  CPU steal  : avg %.1f%%  max %.1f%%  (noisy-neighbor signal)%n", s.getCpuStealAvgPct(),
              s.getCpuStealMaxPct());
      System.out.printf("  CPU iowait : avg %.1f%%  max %.1f%%%n", s.getCpuIowaitAvgPct(), s.getCpuIowaitMaxPct());
      System.out.printf("  Load (1m)  : avg %.2f   max %.2f%n", s.getLoadAvg1Min(), s.getLoadMax());
      System.out.printf("  Memory     : avg %.1f%%  max %.1f%%  swap max: %s%n", s.getMemUsedAvgPct(), s.getMemUsedMaxPct(),
              byteCountToDisplaySize(s.getSwapUsedMaxBytes()));
      System.out.printf("  Net rx     : avg %s  max %s%n", bytesPerSecondToSpeed(s.getNetRxBytesPerSecAvg()),
              bytesPerSecondToSpeed(s.getNetRxBytesPerSecMax()));
      System.out.printf("  Net tx     : avg %s  max %s%n", bytesPerSecondToSpeed(s.getNetTxBytesPerSecAvg()),
              bytesPerSecondToSpeed(s.getNetTxBytesPerSecMax()));
      double netUtil = s.netUtilizationMaxPct();
      if (netUtil >= 0) {
        System.out.printf("  Net peak   : %s of calibrated %s (%.1f%% utilization)%n",
                bytesPerSecondToSpeed(s.getNetTotalBytesPerSecMax()), bytesPerSecondToSpeed(s.getNetCapacityBytesPerSec()),
                netUtil);
      } else {
        System.out.printf("  Net peak   : %s (calibrated capacity unknown)%n",
                bytesPerSecondToSpeed(s.getNetTotalBytesPerSecMax()));
      }

      if (s.getCpuBusyMaxPct() >= cpuMax) {
        suspectReasons.add(String.format("%s: CPU busy %.1f%% >= %.1f%%", host, s.getCpuBusyMaxPct(), cpuMax));
      }
      if (s.getCpuStealMaxPct() >= stealMax) {
        suspectReasons.add(String.format("%s: CPU steal %.1f%% >= %.1f%%", host, s.getCpuStealMaxPct(), stealMax));
      }
      if (netUtil >= netMax) {
        suspectReasons.add(String.format("%s: network %.1f%% >= %.1f%%", host, netUtil, netMax));
      }
      if (s.getMemUsedMaxPct() >= memMax) {
        suspectReasons.add(String.format("%s: memory %.1f%% >= %.1f%%", host, s.getMemUsedMaxPct(), memMax));
      }
      if (s.getSwapUsedMaxBytes() > 0) {
        suspectReasons.add(String.format("%s: swap in use (%s)", host, byteCountToDisplaySize(s.getSwapUsedMaxBytes())));
      }
    }

    if (suspectReasons.isEmpty()) {
      System.out.printf("VERDICT: OK - loader had headroom on all hosts; result reflects the target cluster.%n");
    } else {
      System.out.printf("VERDICT: !!! RESULT SUSPECT - loader-limited; exclude from comparisons !!!%n");
      for (String reason : suspectReasons) {
        System.out.printf("  - %s%n", reason);
      }
    }
  }

  public static List<String> initSubdirs(List<String> paths, int subdirsWidth, int subdirsDepth, String subdirsFormat) {
    if (subdirsDepth <= 0) {
      return paths;
    }

    List<String> subdirs = new ArrayList<>();
    for (String path : paths) {
      for (int i = 0; i < subdirsWidth; i++) {
        subdirs.add(path + "/" + String.format(subdirsFormat, i));
      }
    }

    return initSubdirs(subdirs, subdirsWidth, subdirsDepth - 1, subdirsFormat);
  }

  public static long toSize(String s) {
    long unit = 1;
    switch (s.charAt(s.length() - 1)) {
      case 'K':
      case 'k':
        unit = 1024;
        break;
      case 'M':
      case 'm':
        unit = 1024 * 1024;
        break;
      case 'G':
      case 'g':
        unit = 1024 * 1024 * 1024;
        break;
      default:
    }

    return unit * Long.parseLong(unit == 1 ? s : s.substring(0, s.length() - 1));
  }

  static String getProperty(Properties props, String prefix, String key) {
    return getProperty(props, prefix, key, null);
  }

  static String getProperty(Properties props, String prefix, String key, String defaultValue) {
    if (props.containsKey(prefix + key)) {
      return props.getProperty(prefix + key);
    }
    String value = null;
    if (props.containsKey(prefix + "defaults")) {
      value = getProperty(props, props.getProperty(prefix + "defaults") + ".", key, defaultValue);
    }
    return value != null ? value : defaultValue;
  }
}