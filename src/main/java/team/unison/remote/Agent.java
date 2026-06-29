/*
 * Copyright (C) 2024 Unison LLC - All Rights Reserved
 * You may use, distribute and modify this code under the
 * terms of the License.
 * For full text of License visit : https://www.apache.org/licenses/LICENSE-2.0
 */

package team.unison.remote;

import team.unison.perf.loader.FsLoaderOperationConf;
import team.unison.perf.snapshot.FsSnapshotterOperationConf;
import team.unison.perf.stats.HostResourceStatsDTO;
import team.unison.perf.stats.StatisticsDTO;

import java.io.IOException;
import java.rmi.Remote;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static java.rmi.registry.Registry.REGISTRY_PORT;

public interface Agent extends Remote {
  String AGENT_REGISTRY_NAME = "Agent";
  int AGENT_REGISTRY_PORT = REGISTRY_PORT;

  String info() throws IOException;

  StatisticsDTO runCommand(Map<String, String> conf, Map<String, Long> arg, Map<String, String> command,
                           FsLoaderOperationConf opConf) throws IOException;

  StatisticsDTO runMixedWorkload(Map<String, String> conf, Map<String, Long> batch, List<Map<String, String>> workload,
                                 FsLoaderOperationConf opConf) throws IOException;

  StatisticsDTO snapshot(Map<String, String> conf, List<String> paths, FsSnapshotterOperationConf opConf) throws IOException;

  StatisticsDTO clean(Map<String, String> conf, List<String> paths, List<String> suffixes, int threads) throws IOException;

  void init(Properties properties) throws IOException;

  void shutdown() throws IOException;

  StatisticsDTO getRunningStatistics() throws IOException;

  void clearStatistics() throws IOException;

  /**
   * Returns resource utilization (CPU / steal / memory / network) accumulated on this agent host since the
   * last {@link #clearResourceStatistics()}. Used by the client to decide whether the load generator was the
   * bottleneck (i.e. whether the run is a valid measurement of the target cluster).
   */
  HostResourceStatsDTO getResourceStatistics() throws IOException;

  void clearResourceStatistics() throws IOException;

  /**
   * Runs a short pre-run probe and returns the peak achievable network throughput (bytes/sec) on this host,
   * used as the denominator for network-utilization gating. {@code totalSizeBytes} is the volume to push.
   */
  long calibrateNetworkBandwidth(Map<String, String> conf, String path, FsLoaderOperationConf opConf, long totalSizeBytes)
          throws IOException;

  String jstack(String className) throws IOException;

  byte[] nextChunk(String path) throws IOException;
}