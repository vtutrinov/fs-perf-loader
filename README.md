Performance loader
=========

Tool to create a distributed workload on Hadoop and Ozone clusters.

### How to run

In the project root directory

```
cp src/main/resources/loader.properties.template loader.properties
```

edit `loader.properties`

```
./gradlew clean build
java -jar ./build/libs/fat-perf-loader-1.0.29-fat.jar
```

### Stable results on shared loader hosts (resource metering)

When the load-generator (agent) VMs share CPU / memory / network with other tenants, a starved loader
*under-drives* the target cluster, so the same scenario produces different numbers run to run — even though a
dedicated Ozone cluster's real performance is constant. The fix is not to "correct" a starved result (that only
tells you what the *loader* could do, not the cluster) but to **identify and keep only the runs the loader did
not bottleneck**.

Enable resource metering (opt-in) in `loader.properties`:

```
resource.metering.enabled=true
```

During each run the agents sample Linux `/proc` (CPU busy / **steal** / iowait, memory / swap, network rx+tx)
on every loader host, and a **pre-run calibration probe** measures the achievable network ceiling per VM
(more reliable than `/sys/class/net/*/speed` on cloud VMs). After the run the client prints a per-host resource
section and a verdict:

- `VERDICT: OK` — every loader host had headroom → the result reflects the (dedicated) cluster.
- `VERDICT: !!! RESULT SUSPECT - loader-limited !!!` — a host saturated CPU / network / memory or lost cycles to
  a noisy neighbor (steal). Exclude such runs when comparing results.

Thresholds (`resource.metering.cpu.max.percent`, `.steal.max.percent`, `.net.max.percent`, `.mem.max.percent`)
and the calibration size are configurable — see the template for all keys.

To pin the cluster's true ceiling rigorously, run a **load sweep**: raise the offered load (threads / loader VMs)
until throughput plateaus while the loaders still report headroom — the plateau is the real cluster performance.
