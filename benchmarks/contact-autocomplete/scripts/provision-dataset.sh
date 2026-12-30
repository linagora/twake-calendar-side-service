#!/usr/bin/env bash
# Provisions one reusable mixed dataset and writes its provenance manifest.
set -Eeuo pipefail

BENCHMARK_DIRECTORY=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
OPENSEARCH_URL=${1:?OpenSearch URL}
INDEX_NAME=${2:?index name}
MANIFEST_PATH=${3:?manifest path}

CLASSPATH_FILE="$BENCHMARK_DIRECTORY/target/classpath.txt"
[ -f "$CLASSPATH_FILE" ] || {
  echo "Missing $CLASSPATH_FILE. Build the benchmark module first." >&2
  exit 1
}

exec java ${JAVA_OPTS:-} \
  -cp "$BENCHMARK_DIRECTORY/target/classes:$(cat "$CLASSPATH_FILE")" \
  com.linagora.calendar.benchmark.ContactAutocompleteDatasetProvisioner \
  "$OPENSEARCH_URL" "$INDEX_NAME" "$MANIFEST_PATH"
