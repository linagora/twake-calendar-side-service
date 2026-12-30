# Issue 1783 benchmark lessons

These notes record setup failures and decisions that should be checked before a new run.

## Dataset and seed

- Keep one immutable provisioned index and one manifest for paired A/B measurements. Provisioning separate datasets for A and B changes more than the application query and weakens the comparison.
- Calculate the minimum and expected document count before starting. Thirty-five domains with 500 address books per domain and 170 physical documents per book creates 2,975,000 documents.
- One million documents previously took about 17.5–19.3 minutes with the original seed path. Treat this as a rough estimate, not a capacity guarantee.
- Refresh is disabled during seed and restored after the final refresh.
- The provisioner writes every contact through the service API and verifies the OpenSearch document count before writing the manifest.

## Seed concurrency

- The original seed used four concurrent writes and was stable.
- A previous attempt with concurrency 32 caused OpenSearch circuit-breaker pressure.
- Concurrency 12 is the current controlled increase. Watch rejected writes, circuit-breaker messages, heap and disk before increasing it further.
- A single bulk request per contact has substantial overhead. A future bulk provisioner can improve speed, but it must be identified separately from the service API benchmark.

## Shared A/B campaign

- The shared campaign builds only source-B. The baseline source-A does not contain the protected collapse hook and cannot compile the shared benchmark class.
- Variant A disables collapse through the benchmark subclass hook. Variant B uses the default collapse behavior.
- Both variants use the same OpenSearch container, index, manifest, collection fanout list and query mix.
- The application preflight query must be independent of a particular domain or contact number. `person0` and `person1` can miss random collections. Use the empty query and the common `person` prefix.
- Fanout `32` and `33` are mandatory because `maxRoutingKeys` changes behavior at that boundary.

## Launcher and monitoring

- Use `shared-nohup-start.sh` for the shared-index campaign. It starts `shared-campaign.sh` and the background observer.
- The observer interval is 300 seconds. It writes `checks-5min.log` and must count both `rate-*.json` and `fanout-*.json` result files.
- Do not poll the remote process continuously from Codex. The observer is the background status mechanism.
- Keep a new run root for a new dataset or profile. Do not resume a partial shared dataset with a different manifest.
- Verify the controller command and run root before sending a stop signal. A shared campaign may have a Java seed child that must receive the signal as well.

## Setup failures to avoid

- A `surefire:test` run without installing reactor SNAPSHOT artifacts fails before tests. Run the reactor install first or use the shared build script.
- A shell child in `nohup` does not inherit an unexported path variable reliably. Use absolute paths in redirections and completion markers.
- The remote Maven cache copy can fail with an I/O error. Reuse a verified run cache by symlink when the dependency snapshot is unchanged.
- The ordinary campaign builds A and B. The shared campaign must use `shared-build.sh` so the old A source does not compile current benchmark code.
- `report.sh` is a Linux run-root script because it uses `realpath -e`. Generate the shared report on Lenovo with `shared-report.sh`.
- Keep the five-minute observer and benchmark workload separate. Resource sampling may run every five seconds inside the campaign, while status checks remain every five minutes.

## Disk recovery on 2026-12-29

- A 429 during seed was caused by the disk flood-stage watermark. Inspect the response reason before attributing a 429 to rate limiting.
- Duplicate private Maven repositories consumed disk across run roots. Identical JAR/POM files were verified with SHA-256 and hard-linked to reclaim about 26.6 GiB while preserving contents and logs. Future builds must use independent copies before changing shared cache files.
- Shared seed now requires 32 GiB free, stops at 20 GiB, and runs with memory/CPU limits and a one-hour timeout.
- The shell observer records status only. AI diagnosis requires a separate verified heartbeat schedule.
