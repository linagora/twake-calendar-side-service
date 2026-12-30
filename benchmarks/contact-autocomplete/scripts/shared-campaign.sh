#!/usr/bin/env bash
# Provisions one mixed index, then measures A and B against that same index.
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
ATTEMPT=$(realpath -e "${2:?attempt directory}")
[[ "$ATTEMPT" = "$R/attempts/"* ]]
exec 9>"$R/campaign.lock"
flock -n 9 || exit 73
mkdir -p "$HOME/.cache"
exec 7>"$HOME/.cache/issue1783-benchmark.lock"
flock -n 7 || { echo 'Another Issue 1783 campaign owns the worker'; exit 73; }
[ "$(hostname -s)" = lenovo ]
[ "$(uname -m)" = x86_64 ]
check_stop
[ "$(df --output=avail -B1 "$R" | tail -1)" -ge 34359738368 ] || { echo 'Need at least 32 GiB free before provisioning'; exit 1; }
/usr/bin/python3 "$R/scripts/evidence.py" verify-source "$R"

PROFILE="shared-index documents=${BENCH_DOCUMENTS:-2000000} domains=${BENCH_DATASET_DOMAINS:-35} addressBooks=${BENCH_DATASET_MIN_ADDRESSBOOKS:-500}-${BENCH_DATASET_MAX_ADDRESSBOOKS:-2000} documentsPerBook=${BENCH_DATASET_MIN_DOCUMENTS:-100}-${BENCH_DATASET_MAX_DOCUMENTS:-2000} writeConcurrency=${BENCH_DATASET_WRITE_CONCURRENCY:-8} fanouts=${BENCH_FANOUTS:-1,32,33,128} rates=${BENCH_RATES:-100,200,400,800} warmup=${BENCH_WARMUP:-120} measure=${BENCH_MEASURE:-180} repetitions=${BENCH_REPETITIONS:-3} seed=${BENCH_DATASET_SEED:-1783}"
if [ -f "$R/profile.txt" ]; then
 [ "$(cat "$R/profile.txt")" = "$PROFILE" ] || { echo 'Profile drift'; exit 1; }
else
 printf '%s\n' "$PROFILE" > "$R/profile.txt"
fi
printf 'running %s\n' "$(date -Is)" > "$R/status"
OWN_CONTAINER=0
JAVA_STARTED=0
BUILD_STARTED=0
SAMPLER=''
SEED_GUARD=''
cleanup() {
 code=$?
 trap - EXIT
 [ -z "$SEED_GUARD" ] || { kill "$SEED_GUARD" 2>/dev/null || true; wait "$SEED_GUARD" 2>/dev/null || true; }
 [ -z "$SAMPLER" ] || { kill "$SAMPLER" 2>/dev/null || true; wait "$SAMPLER" 2>/dev/null || true; }
 if [ "$BUILD_STARTED" = 1 ]; then timeout 30 systemctl --user stop "$UNIT-build.scope" 2>/dev/null || true; fi
 if [ "$JAVA_STARTED" = 1 ]; then timeout 30 systemctl --user stop "$UNIT.scope" 2>/dev/null || true; fi
 if [ "$OWN_CONTAINER" = 1 ] && owned_container; then
  timeout 20 docker logs "$C" > "$ATTEMPT/opensearch-final.log" 2>&1 || true
  timeout 30 docker rm -f "$C" >/dev/null || true
 fi
 if [ -e "$R/USER_STOPPED" ]; then STATE=stopped-by-user;
 elif [ "$code" -eq 0 ]; then STATE=completed;
 else STATE=failed; fi
 printf '%s exit=%s time=%s\n' "$STATE" "$code" "$(date -Is)" > "$R/status"
}
trap cleanup EXIT
trap 'exit 143' TERM INT

BUILD_STARTED=1
systemd-run --user --scope --unit="$UNIT-build" -p MemoryMax=4G -p CPUQuota=400% bash "$R/scripts/shared-build.sh" "$R"
BUILD_STARTED=0
[ ! -e "$R/dataset-manifest.json" ] || { echo 'Shared dataset manifest already exists. Use a new experiment root.'; exit 1; }

INDEX="bench1783-shared-$(date +%s)-$RANDOM"
docker run -d --name "$C" --label issue1783.root="$R" --cpuset-cpus=6-11 --cpus=6 --memory=16g --memory-swap=16g \
  -p 127.0.0.1::9200 -e discovery.type=single-node -e DISABLE_INSTALL_DEMO_CONFIG=true -e DISABLE_SECURITY_PLUGIN=true \
  -e cluster.routing.allocation.disk.watermark.low=20gb -e cluster.routing.allocation.disk.watermark.high=15gb \
  -e cluster.routing.allocation.disk.watermark.flood_stage=10gb \
  -e 'OPENSEARCH_JAVA_OPTS=-Xms8g -Xmx8g -XX:ActiveProcessorCount=6' \
  'opensearchproject/opensearch@sha256:02d6d6e40c820ae08233b60540aa5d3d9364d64e2dc724e38d6c8c794879b2a0'
OWN_CONTAINER=1
mkdir -p "$ATTEMPT/provision"
PORT=$(docker inspect -f '{{(index (index .NetworkSettings.Ports "9200/tcp") 0).HostPort}}' "$C")
READY=0
for n in $(seq 1 120); do
 check_stop
 if curl --max-time 3 -fsS "http://127.0.0.1:$PORT/_cluster/health?wait_for_status=yellow&timeout=1s" >/dev/null 2>&1; then READY=1; break; fi
 sleep 1
done
[ "$READY" = 1 ]

S=$R/source-B/benchmarks/contact-autocomplete
/usr/bin/python3 "$R/scripts/evidence.py" verify-runtime "$R" B
CP="$S/target/classes:$(cat "$S/target/classpath.txt")"
JAVA_OPTS="-Dbench.dataset.seed=${BENCH_DATASET_SEED:-1783} -Dbench.dataset.domains=${BENCH_DATASET_DOMAINS:-35} \
-Dbench.dataset.minAddressBooks=${BENCH_DATASET_MIN_ADDRESSBOOKS:-500} -Dbench.dataset.maxAddressBooks=${BENCH_DATASET_MAX_ADDRESSBOOKS:-2000} \
-Dbench.dataset.minDocuments=${BENCH_DATASET_MIN_DOCUMENTS:-100} -Dbench.dataset.maxDocuments=${BENCH_DATASET_MAX_DOCUMENTS:-2000} \
-Dbench.dataset.writeConcurrency=${BENCH_DATASET_WRITE_CONCURRENCY:-8} \
-Dbench.dataset.maxPhysicalDocuments=${BENCH_DOCUMENTS:-2000000}"
(
 while true; do
  if [ "$(df --output=avail -B1 "$R" | tail -1)" -lt 21474836480 ]; then
   touch "$ATTEMPT/RESOURCE_STOP"
   systemctl --user stop "$UNIT.scope" || true
   exit 1
  fi
  sleep 5
 done
) > "$ATTEMPT/provision/resource-guard.log" 2>&1 9>&- 7>&- &
SEED_GUARD=$!
JAVA_STARTED=1
systemd-run --user --scope --unit="$UNIT" -p MemoryMax=4G -p CPUQuota=400% -p AllowedCPUs=0-5 \
 timeout --signal=TERM --kill-after=30s 3600 \
 java -Xms1g -Xmx2g -XX:ActiveProcessorCount=4 $JAVA_OPTS -cp "$CP" com.linagora.calendar.benchmark.ContactAutocompleteDatasetProvisioner \
  "http://127.0.0.1:$PORT" "$INDEX" "$R/dataset-manifest.json" > "$ATTEMPT/provision/java.log" 2>&1
JAVA_STARTED=0
kill "$SEED_GUARD" 2>/dev/null || true
wait "$SEED_GUARD" 2>/dev/null || true
SEED_GUARD=''
[ ! -e "$ATTEMPT/RESOURCE_STOP" ]

for V in A B; do
 check_stop
 KEY=shared-$V
 [ ! -f "$R/results/$KEY/complete" ] || continue
 D=$ATTEMPT/$KEY
 mkdir -p "$D" "$R/results/$KEY"
 (
  while true; do
   date -Is
   timeout 10 docker stats --no-stream --format '{{json .}}' "$C" 2>/dev/null || true
   systemctl --user show "$UNIT.scope" -p CPUUsageNSec -p MemoryCurrent 2>/dev/null || true
   cat /proc/pressure/{cpu,memory,io}
   sleep 5
  done
 ) > "$D/resources.log" 2>&1 9>&- 7>&- &
 SAMPLER=$!
 JAVA_STARTED=1
 systemd-run --user --scope --unit="$UNIT" -p MemoryMax=4G -p CPUQuota=400% -p AllowedCPUs=0-5 \
   -p CPUAccounting=yes -p MemoryAccounting=yes \
   java -Xms2g -Xmx2g -XX:ActiveProcessorCount=4 \
   -Dbench.variant="$V" -Dbench.fanouts="${BENCH_FANOUTS:-1,32,33,128}" \
   -Dbench.rates="${BENCH_RATES:-100,200,400,800}" -Dbench.warmup="${BENCH_WARMUP:-120}" \
   -Dbench.measure="${BENCH_MEASURE:-180}" -Dbench.repetitions="${BENCH_REPETITIONS:-3}" \
   -Dbench.attempt="$D" -cp "$CP" com.linagora.calendar.benchmark.DirectAutocompleteSharedCampaign \
   "http://127.0.0.1:$PORT" "$R/results/$KEY" "$R/dataset-manifest.json" > "$D/java.log" 2>&1
 JAVA_STARTED=0
 kill "$SAMPLER" 2>/dev/null || true
 wait "$SAMPLER" 2>/dev/null || true
 SAMPLER=''
 done
printf 'shared campaign completed %s\n' "$(date -Is)" > "$R/shared-complete"
