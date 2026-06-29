/*
 * Copyright (C) 2024 Unison LLC - All Rights Reserved
 * You may use, distribute and modify this code under the
 * terms of the License.
 * For full text of License visit : https://www.apache.org/licenses/LICENSE-2.0
 */

package team.unison.perf.resource;

import org.junit.jupiter.api.Test;
import team.unison.perf.stats.HostResourceStatsDTO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HostResourceMonitorTest {

  @Test
  void testReadFirstCpuLineSkipsPerCoreLines() {
    String procStat = "cpu  100 0 50 1000 20 0 10 30 0 0\n"
            + "cpu0 50 0 25 500 10 0 5 15 0 0\n"
            + "intr 12345\n";
    assertEquals("cpu  100 0 50 1000 20 0 10 30 0 0", HostResourceMonitor.readFirstCpuLine(procStat));
  }

  @Test
  void testCpuDeltaPercents() {
    HostResourceMonitor.CpuSample prev = HostResourceMonitor.parseCpu("cpu  100 0 50 1000 20 0 10 30 0 0\n");
    HostResourceMonitor.CpuSample cur = HostResourceMonitor.parseCpu("cpu  200 0 100 1900 40 0 20 60 0 0\n");
    double[] pct = HostResourceMonitor.cpuDeltaPercents(prev, cur);
    // work = 100 + 50 + 10 = 160; steal = 30; iowait = 20; idle = 900; total = 1110
    assertEquals(100.0 * 160 / 1110, pct[0], 0.001);
    assertEquals(100.0 * 30 / 1110, pct[1], 0.001);
    assertEquals(100.0 * 20 / 1110, pct[2], 0.001);
  }

  @Test
  void testCpuDeltaNoProgressIsZero() {
    HostResourceMonitor.CpuSample s = HostResourceMonitor.parseCpu("cpu  100 0 50 1000 20 0 10 30 0 0\n");
    double[] pct = HostResourceMonitor.cpuDeltaPercents(s, s);
    assertEquals(0.0, pct[0], 0.0001);
    assertEquals(0.0, pct[1], 0.0001);
    assertEquals(0.0, pct[2], 0.0001);
  }

  @Test
  void testParseCpuTruncatedLineNoSteal() {
    // older kernels may not report steal/guest columns
    HostResourceMonitor.CpuSample s = HostResourceMonitor.parseCpu("cpu 100 0 50 1000 20\n");
    assertEquals(0L, s.steal);
    assertEquals(20L, s.iowait);
  }

  @Test
  void testParseNetRxTxExcludesLoopback() {
    String procNetDev = "Inter-|   Receive                                                |  Transmit\n"
            + " face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed\n"
            + "    lo:  1000      10    0    0    0     0          0         0     1000      10    0    0    0     0       0          0\n"
            + "  eth0: 5000      50    0    0    0     0          0         0     7000      70    0    0    0     0       0          0\n";
    long[] rxTx = HostResourceMonitor.parseNetRxTx(procNetDev);
    assertEquals(5000L, rxTx[0]);
    assertEquals(7000L, rxTx[1]);
  }

  @Test
  void testParseMemInfo() {
    String procMeminfo = "MemTotal:       1000 kB\n"
            + "MemFree:         200 kB\n"
            + "MemAvailable:    400 kB\n"
            + "SwapTotal:       100 kB\n"
            + "SwapFree:         60 kB\n";
    double[] mem = HostResourceMonitor.parseMemInfo(procMeminfo);
    assertEquals(60.0, mem[0], 0.0001); // (1000-400)/1000
    assertEquals(40960.0, mem[1], 0.0001); // (100-60) kB in bytes
  }

  @Test
  void testParseLoadAvg() {
    assertEquals(0.52, HostResourceMonitor.parseLoadAvg("0.52 0.58 0.59 1/234 5678\n"), 0.0001);
  }

  @Test
  void testNetUtilization() {
    HostResourceStatsDTO dto = new HostResourceStatsDTO();
    dto.setNetTotalBytesPerSecMax(500);
    dto.setNetCapacityBytesPerSec(1000);
    assertEquals(50.0, dto.netUtilizationMaxPct(), 0.0001);
  }

  @Test
  void testNetUtilizationUnknownCapacity() {
    HostResourceStatsDTO dto = new HostResourceStatsDTO();
    dto.setNetTotalBytesPerSecMax(500);
    dto.setNetCapacityBytesPerSec(0);
    assertTrue(dto.netUtilizationMaxPct() < 0);
  }
}
