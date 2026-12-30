# Direct Java smoke for issue 1783

The branch `feat/issue-1783-collapse-core` contains the collapse implementation and its correctness tests. The branch `test/issue-1783-collapse-benchmark` is based on it and adds this provisioner, benchmark harness, launch scripts and reports. The protected service hooks on the benchmark branch only allow the harness to select the no-collapse variant.

This optional module calls Calendar's `index` and `autocomplete` service APIs with real OpenSearch. It is outside the production reactor. The smoke entry point is `com.linagora.calendar.benchmark.DirectAutocompleteSmoke`, with arguments `OPENSEARCH_URL OUTPUT_DIRECTORY`.

Install `storage-opensearch` and its reactor dependencies before compiling this module. Build a runtime classpath with Maven `dependency:build-classpath` and run the entry point in a separate JVM. Use a dedicated OpenSearch instance. The smoke creates randomly named indices starting with `bench1783-smoke-` and deletes its indices on exit.

Each scenario indexes 2,000 contacts using the service API, with 200 visible contacts and either one or ten copies per suggestion. It validates physical document count and ten returned suggestions before loading an empty-text query over the visible collection. Each scenario uses 100 arrivals/s, 10 seconds warmup and 30 seconds measurement.

HdrHistogram uses microseconds and three significant digits. `p95Micros` and `p99Micros` include delay from scheduled arrival to successful completion. `serviceP95Micros` and `serviceP99Micros` measure invocation through full Publisher consumption. Errors and dropped arrivals are counted separately. Each operation has a ten-second timeout. Percentiles cover successful operations only.

These smoke figures validate the harness and collapse path. A capacity campaign still needs the paired baseline build, a representative query mix, driver/resource time series and repeated load levels. Existing production indices require key backfill before enabling collapse.

## Reusable mixed dataset

`ContactAutocompleteDatasetProvisioner` creates one deterministic mixed dataset for paired A/B runs. It keeps the same OpenSearch index for the no-collapse and collapse variants, so the application query is the only changed variable. The generated manifest records the seed, domain count, address-book count, configured ranges, physical document count, logical contact count and observed duplicate ratio.

Build the benchmark module and provision an index once:

```sh
mvn package dependency:build-classpath \
  -Dmdep.includeScope=runtime \
  -Dmdep.outputFile=target/classpath.txt

benchmarks/contact-autocomplete/scripts/provision-dataset.sh \
  http://127.0.0.1:9200 \
  bench1783-mixed-001 \
  /path/to/provision-manifest.json
```

The topology is controlled with system properties. The defaults are 35 domains, 500–2,000 address books per domain, 100–2,000 physical email documents per address book and a deterministic seed of 1783. The default 2,000,000 document safety cap is deliberately strict. With the minimum ranges, the profile already has 1,750,000 documents, and a random draw from the full ranges will usually exceed the cap. The provisioner stops before writing when that happens.

```sh
JAVA_OPTS='-Dbench.dataset.seed=1783 \
  -Dbench.dataset.domains=35 \
  -Dbench.dataset.minAddressBooks=500 \
  -Dbench.dataset.maxAddressBooks=2000 \
  -Dbench.dataset.minDocuments=100 \
  -Dbench.dataset.maxDocuments=2000 \
  -Dbench.dataset.maxPhysicalDocuments=2000000' \
  benchmarks/contact-autocomplete/scripts/provision-dataset.sh \
  http://127.0.0.1:9200 bench1783-mixed-001 /path/to/provision-manifest.json
```

The provisioner rejects a profile whose minimum size already exceeds the document cap. A fixed seed makes the topology reproducible and lets a PR reference the manifest used for the measurements.

`shared-nohup-start.sh` runs the paired campaign against the provisioned index. It starts one OpenSearch container, provisions one index and manifest, then runs the no-collapse and collapse JVM variants against that same index. `shared-campaign.sh` reads the manifest, uses the same collection fanout list and query mix for both variants, and writes results under `results/shared-A` and `results/shared-B`. The observer keeps the existing five-minute status interval.

Check the prepared run without starting anything:

```sh
scripts/shared-nohup-start.sh --check /home/tungtv/workplace/2CALENDAR/.codex-test-runs/<run-id>
```

The explicit start command is:

```sh
scripts/shared-nohup-start.sh --start /home/tungtv/workplace/2CALENDAR/.codex-test-runs/<run-id>
```

The shared campaign does not resume a partial dataset. A failed or interrupted shared run needs a new run root so A and B cannot accidentally use different indexes or manifests.

After completion, run `scripts/shared-report.sh <run-root>` to create `shared-summary.csv` and `shared-index.html` from the fanout results.

## Prepared campaign

Current state is preparation only. No benchmark, observer or AI schedule is active. Older gate/full roots remain stopped and preserve their evidence. Use a new experiment root for this revised harness.

- `scripts/prepare-lenovo.sh ROOT` exports A at `b94d5f7bb76d3883f6ac62ce29583ca99c3a2dc9` and the current collapse working tree as B, with the same driver. Python tarfile excludes AppleDouble metadata. Source hashes include uncommitted edits. Maven caches are private and start from the same worker-cache snapshot.
- `scripts/build.sh ROOT` compiles A/B, runs driver and evidence unit tests, freezes runtime hashes and compares non-Calendar dependency bytes. It starts no OpenSearch or load phase.
- `scripts/nohup-start.sh --check ROOT` verifies source and checks the controller lock without starting anything.
- After the user explicitly starts the benchmark, `scripts/nohup-start.sh --start ROOT` starts the workload and the five-minute shell observer. AI corrective check-ins must be enabled separately at that time.
- `scripts/stop.sh ROOT` sets USER_STOPPED, verifies process identities using pidfd, stops the controller and waits for teardown. `--resume ROOT` explicitly clears that marker and resumes finalized stages with the same source, runtime and profile.
- `scripts/recover.sh ROOT` cleans up only owned resources after verifying the controller and scopes are inactive. It never starts a campaign.
- `scripts/after-gate.sh GATE_ROOT` only validates the four unique A/B gate results. It cannot start another campaign.

The default profile has 1M physical EMAIL documents, 100k visible, 0/90% duplicate ratios, limit 10, five shards and no replicas. An equal query mix uses empty text, `person` and `person1`. All fixture rows are indexed through the Calendar Java service, with concurrency 4 and refresh after each 1,000 rows to bound seed memory pressure. The fixture has one visible collection and one off-scope collection; routing therefore does not represent a broad collection/shard fan-out. Index refresh is restored to 1s after seeding. Search warmup finishes before each measurement. Preflight checks count, key coverage for B, raw collapse uniqueness, one-search behavior, scope and no-hit behavior.

Rates are 100, 200, 400 and 800 arrivals/s. Each rate has three repetitions of 120s warmup and 180s measurement. Escalation stops at the first failing rate. Provisional SLO is scheduled p95 <=100ms, p99 <=250ms and errors <=0.1%. Missing arrivals, dropped work, driver CPU >=3.6 cores or p99 scheduling delay >10ms mark a stage INCONCLUSIVE_DRIVER. Warmup errors are retained separately and do not prevent recording the measured overload result. Percentiles cover successful calls. Partial shard failures prevent PASS. Quality is mean suggestions/10 for this all-matching query mix. It is conditional on successful responses.

OpenSearch uses CPU set 6-11, quota 6 CPU, 16 GiB memory and 8 GiB heap. Runner uses CPU set 0-5, quota 4 CPU, 4 GiB memory and 2 GiB heap. These sets occupy different physical cores on the recorded Lenovo topology. OpenSearch disk watermarks use 20/15/10 GiB free for low/high/flood. Preparation requires 32 GiB disk free and about 22 GiB available memory. Workload resource guards stop at 20 GiB free disk or 2 GiB available memory. Limits belong only to the experiment resources.

A/B configuration JVMs are separate. Each configuration reuses its seeded index/JVM across rates and repetitions. A fresh resume attempt reseeds and records a new index ID, preserving completed JSON. This first campaign has fixed A-then-B order and a limited query mix. Report paired per-repetition values and median/range, without pooling percentiles or claiming production capacity.

Source and runtime drift block reuse. Logs, raw HdrHistogram distributions, before/after OpenSearch node stats, resource samples and prep evidence are retained in per-launch attempt directories. Every finalized JSON includes its attempt/index identity. Known SLO failures are never retried merely to improve results. Infrastructure cleanup verifies resource ownership and never prunes global Docker resources.

The remote workload survives closing the Mac. AI diagnosis requires Codex on the local device. `scripts/status.sh ROOT` reads progress. `scripts/report.sh ROOT` generates CSV/HTML from finalized JSON only. No script creates an AI schedule. Metrics sampling every five seconds is independent of five-minute status checks.

Worker process control uses `/usr/bin/python3` with pidfd support. This avoids the worker's alternate Python installation, which lacks pidfd. Bash syntax, evidence/launcher tests and Java driver unit tests are verified without starting a benchmark.

The screenshot-friendly shared report uses a Gatling-style layout with HdrHistogram measurements. It includes A/B throughput, p95/p99, collapse overhead, separate per-repetition percentile curves, dropped arrivals and raw stage statistics. It does not infer a per-second latency trace. Generate it from a collected run directory on macOS or Linux with `scripts/shared-report.sh <run-root>`. Use the fanout selector and **Screenshot view** for PR captures. The current template describes the 35-domain, 5.95M-document campaign and should be reviewed when changing the workload.
