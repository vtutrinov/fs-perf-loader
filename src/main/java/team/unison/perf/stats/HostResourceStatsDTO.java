/*
 * Copyright (C) 2024 Unison LLC - All Rights Reserved
 * You may use, distribute and modify this code under the
 * terms of the License.
 * For full text of License visit : https://www.apache.org/licenses/LICENSE-2.0
 */

package team.unison.perf.stats;

import java.io.Serializable;

/**
 * Per-host resource utilization summary collected by the agent's resource monitor over a load window
 * and transported back to the client over RMI. All percentages are 0..100.
 *
 * <p>The loader VMs in a shared lab can lose CPU / memory / network to other tenants, which makes them
 * under-drive the system under test. This DTO lets the client decide whether a run was limited by the
 * load generator (and is therefore not a valid measurement of the target cluster) - see the validity gate
 * in {@code PerfLoaderUtils.printResourceStatistics}.
 */
public class HostResourceStatsDTO implements Serializable {
  private String hostName;
  // false when /proc is not readable (e.g. non-Linux dev box) - metering is then unavailable and must be ignored
  private boolean available;
  private long windowMillis;
  private int sampleCount;

  private double cpuBusyAvgPct;
  private double cpuBusyMaxPct;
  private double cpuStealAvgPct;
  private double cpuStealMaxPct;
  private double cpuIowaitAvgPct;
  private double cpuIowaitMaxPct;
  private double loadAvg1Min;
  private double loadMax;

  private double memUsedAvgPct;
  private double memUsedMaxPct;
  private long swapUsedMaxBytes;

  private long netRxBytesPerSecAvg;
  private long netRxBytesPerSecMax;
  private long netTxBytesPerSecAvg;
  private long netTxBytesPerSecMax;
  // peak of (rx + tx) within a single sample - used as numerator of network utilization
  private long netTotalBytesPerSecMax;
  // achievable bandwidth ceiling measured by the pre-run calibration probe; 0 when unknown
  private long netCapacityBytesPerSec;

  public String getHostName() {
    return hostName;
  }

  public void setHostName(String hostName) {
    this.hostName = hostName;
  }

  public boolean isAvailable() {
    return available;
  }

  public void setAvailable(boolean available) {
    this.available = available;
  }

  public long getWindowMillis() {
    return windowMillis;
  }

  public void setWindowMillis(long windowMillis) {
    this.windowMillis = windowMillis;
  }

  public int getSampleCount() {
    return sampleCount;
  }

  public void setSampleCount(int sampleCount) {
    this.sampleCount = sampleCount;
  }

  public double getCpuBusyAvgPct() {
    return cpuBusyAvgPct;
  }

  public void setCpuBusyAvgPct(double cpuBusyAvgPct) {
    this.cpuBusyAvgPct = cpuBusyAvgPct;
  }

  public double getCpuBusyMaxPct() {
    return cpuBusyMaxPct;
  }

  public void setCpuBusyMaxPct(double cpuBusyMaxPct) {
    this.cpuBusyMaxPct = cpuBusyMaxPct;
  }

  public double getCpuStealAvgPct() {
    return cpuStealAvgPct;
  }

  public void setCpuStealAvgPct(double cpuStealAvgPct) {
    this.cpuStealAvgPct = cpuStealAvgPct;
  }

  public double getCpuStealMaxPct() {
    return cpuStealMaxPct;
  }

  public void setCpuStealMaxPct(double cpuStealMaxPct) {
    this.cpuStealMaxPct = cpuStealMaxPct;
  }

  public double getCpuIowaitAvgPct() {
    return cpuIowaitAvgPct;
  }

  public void setCpuIowaitAvgPct(double cpuIowaitAvgPct) {
    this.cpuIowaitAvgPct = cpuIowaitAvgPct;
  }

  public double getCpuIowaitMaxPct() {
    return cpuIowaitMaxPct;
  }

  public void setCpuIowaitMaxPct(double cpuIowaitMaxPct) {
    this.cpuIowaitMaxPct = cpuIowaitMaxPct;
  }

  public double getLoadAvg1Min() {
    return loadAvg1Min;
  }

  public void setLoadAvg1Min(double loadAvg1Min) {
    this.loadAvg1Min = loadAvg1Min;
  }

  public double getLoadMax() {
    return loadMax;
  }

  public void setLoadMax(double loadMax) {
    this.loadMax = loadMax;
  }

  public double getMemUsedAvgPct() {
    return memUsedAvgPct;
  }

  public void setMemUsedAvgPct(double memUsedAvgPct) {
    this.memUsedAvgPct = memUsedAvgPct;
  }

  public double getMemUsedMaxPct() {
    return memUsedMaxPct;
  }

  public void setMemUsedMaxPct(double memUsedMaxPct) {
    this.memUsedMaxPct = memUsedMaxPct;
  }

  public long getSwapUsedMaxBytes() {
    return swapUsedMaxBytes;
  }

  public void setSwapUsedMaxBytes(long swapUsedMaxBytes) {
    this.swapUsedMaxBytes = swapUsedMaxBytes;
  }

  public long getNetRxBytesPerSecAvg() {
    return netRxBytesPerSecAvg;
  }

  public void setNetRxBytesPerSecAvg(long netRxBytesPerSecAvg) {
    this.netRxBytesPerSecAvg = netRxBytesPerSecAvg;
  }

  public long getNetRxBytesPerSecMax() {
    return netRxBytesPerSecMax;
  }

  public void setNetRxBytesPerSecMax(long netRxBytesPerSecMax) {
    this.netRxBytesPerSecMax = netRxBytesPerSecMax;
  }

  public long getNetTxBytesPerSecAvg() {
    return netTxBytesPerSecAvg;
  }

  public void setNetTxBytesPerSecAvg(long netTxBytesPerSecAvg) {
    this.netTxBytesPerSecAvg = netTxBytesPerSecAvg;
  }

  public long getNetTxBytesPerSecMax() {
    return netTxBytesPerSecMax;
  }

  public void setNetTxBytesPerSecMax(long netTxBytesPerSecMax) {
    this.netTxBytesPerSecMax = netTxBytesPerSecMax;
  }

  public long getNetTotalBytesPerSecMax() {
    return netTotalBytesPerSecMax;
  }

  public void setNetTotalBytesPerSecMax(long netTotalBytesPerSecMax) {
    this.netTotalBytesPerSecMax = netTotalBytesPerSecMax;
  }

  public long getNetCapacityBytesPerSec() {
    return netCapacityBytesPerSec;
  }

  public void setNetCapacityBytesPerSec(long netCapacityBytesPerSec) {
    this.netCapacityBytesPerSec = netCapacityBytesPerSec;
  }

  /**
   * Peak network utilization as a percentage of the calibrated bandwidth ceiling, or -1 when the ceiling
   * is unknown (no calibration). A value near 100 means the run was network-bound on this host.
   */
  public double netUtilizationMaxPct() {
    if (netCapacityBytesPerSec <= 0) {
      return -1;
    }
    return 100.0 * netTotalBytesPerSecMax / netCapacityBytesPerSec;
  }
}
