#!/usr/bin/env bash
# Runs the SAME application code (use cases, controller, queue adapter) on two storage adapters.
# Needs scripts/build.sh to have run. Output goes to $OUT (default: ./out).
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${OUT:-out}"
C="$OUT/classes"
CP="$C/domain:$C/application:$C/infrastructure:$C/api:$C/bootstrap"
mkdir -p "$OUT/demo"
DB="$OUT/demo/parking.db"
run() { java -cp "$CP" parking.bootstrap.Main "$@"; }

echo "-- one scripted day, in-memory adapter"
rm -f "$DB"
run memory demo | tee "$OUT/demo/memory.txt"
run "file:$DB" demo > "$OUT/demo/file.txt"
echo
echo "-- same day, file adapter: diff against the in-memory transcript"
if diff "$OUT/demo/memory.txt" "$OUT/demo/file.txt"; then
    echo "IDENTICAL ($(wc -l < "$OUT/demo/memory.txt" | tr -d ' ') lines). Nothing in domain/ or application/ changed between the two runs."
else
    echo "DIFFERENT: the adapters disagree"; exit 1
fi
echo
echo "-- what the file adapter stores:"
cat "$DB"

echo
echo "-- restart test: park in one JVM, exit in another"
rm -f "$DB"
parked=$(run "file:$DB" park KA01AB1234 CAR)
ticket=$(echo "$parked" | sed -E 's/.*ticketId=([^,]*),.*/\1/')
echo "JVM 1, file store:    $parked"
echo "JVM 2, file store:    $(run "file:$DB" exit "$ticket")"
echo "JVM 3, memory store:  $(run memory exit "$ticket")"
rm -f "$DB"
