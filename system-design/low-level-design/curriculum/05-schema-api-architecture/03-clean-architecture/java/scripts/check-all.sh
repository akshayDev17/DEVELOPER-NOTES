#!/usr/bin/env bash
# Everything this module claims, in one run. Needs a JDK 17+ and perl on PATH.
# Usage: scripts/check-all.sh            (writes build output to ./out, which is git-ignored)
#        OUT=/some/dir scripts/check-all.sh
set -euo pipefail
cd "$(dirname "$0")/.."
export OUT="${OUT:-out}"
command -v javac >/dev/null || { echo "javac not found: put a JDK 17+ on PATH" >&2; exit 2; }
step() { printf '\n== %s ==\n' "$1"; }
CP="$OUT/classes/domain:$OUT/classes/application:$OUT/classes/infrastructure:$OUT/classes/api:$OUT/classes/bootstrap"
rm -rf "$OUT/tmp" "$OUT/test" "$OUT/smells" "$OUT/scripts"; mkdir -p "$OUT/tmp" "$OUT/test" "$OUT/smells" "$OUT/scripts"

step "1. build ring by ring (domain compiled ALONE first, then outward)"
scripts/build.sh

step "2. dependency rule, from source (java scripts/CheckDependencyRule.java src)"
java scripts/CheckDependencyRule.java src

step "3. dependency rule, from bytecode (jdeps)"
scripts/check-bytecode-deps.sh "$OUT"/classes/*

step "4. do the checks actually fail? (planted violations in a copy)"
scripts/prove-checks-catch-violations.sh

step "5. tests (domain, repository contract on both adapters, use cases, api)"
javac -Xlint:all -Werror -cp "$CP" -d "$OUT/test" test/parking/*.java
java -Djava.io.tmpdir="$OUT/tmp" -cp "$CP:$OUT/test" parking.AllTests

step "6. smells demo (anemic model, entity on the wire)"
javac -Xlint:all -Werror -d "$OUT/smells" smells/Main.java
java -cp "$OUT/smells" Main

step "7. the scanner itself compiles cleanly"
javac -Xlint:all -Werror -d "$OUT/scripts" scripts/CheckDependencyRule.java && echo "CheckDependencyRule.java: -Xlint:all clean"

step "8. one application, two adapters"
scripts/run-demo.sh

printf '\nALL CHECKS PASSED\n'
