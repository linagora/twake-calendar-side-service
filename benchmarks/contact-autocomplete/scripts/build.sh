#!/usr/bin/env bash
# Compile and test driver logic only. Never starts OpenSearch or a load phase.
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
[ "$(hostname -s)" = lenovo ]
exec 6>"$R/build.lock"
flock -n 6 || { echo 'Build already active'; exit 73; }
/usr/bin/python3 "$R/scripts/evidence.py" verify-source "$R"
/usr/bin/python3 -m unittest discover -s "$R/source-B/benchmarks/contact-autocomplete/tests" -v
for V in A B; do
 if [ -f "$R/runtime-$V.json" ]; then
  /usr/bin/python3 "$R/scripts/evidence.py" verify-runtime "$R" "$V"
  continue
 fi
 S=$R/source-$V
 mkdir -p "$R/build-attempts"
 LOG=$(mktemp "$R/build-attempts/$V-XXXXXXXX.log")
 (
  cd "$S"
  export MAVEN_OPTS='-Xmx1536m -XX:ActiveProcessorCount=4'
  mvn -B -ntp -Dmaven.repo.local="$R/m2-$V" -pl storage-opensearch -am clean install -DskipTests
  mvn -B -ntp -Dmaven.repo.local="$R/m2-$V" -f benchmarks/contact-autocomplete/pom.xml clean test dependency:build-classpath -Dmdep.includeScope=runtime -Dmdep.outputFile=target/classpath.txt
 ) > "$LOG" 2>&1
 /usr/bin/python3 "$R/scripts/evidence.py" freeze-runtime "$R" "$V"
done
/usr/bin/python3 "$R/scripts/evidence.py" compare-dependencies "$R"
printf 'build-verified %s\n' "$(date -Is)" > "$R/build-status"
