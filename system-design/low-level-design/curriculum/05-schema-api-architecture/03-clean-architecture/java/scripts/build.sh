#!/usr/bin/env bash
# Compile ring by ring. Each ring is compiled with ONLY the rings inside it on the classpath,
# so an import that points outward cannot resolve and the build stops with "package ... does not exist".
# Needs a JDK 17+ on PATH. Output goes to $OUT (default: ./out).
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${OUT:-out}"
C="$OUT/classes"
LINT=(-Xlint:all -Werror)

rm -rf "$C"
mkdir -p "$C"/{domain,application,infrastructure,api,bootstrap}

echo "1. domain          (classpath: nothing)"
javac "${LINT[@]}" -d "$C/domain" $(find src/parking/domain -name '*.java')
echo "2. application     (classpath: domain)"
javac "${LINT[@]}" -cp "$C/domain" -d "$C/application" $(find src/parking/application -name '*.java')
echo "3. infrastructure  (classpath: domain, application)"
javac "${LINT[@]}" -cp "$C/domain:$C/application" -d "$C/infrastructure" $(find src/parking/infrastructure -name '*.java')
echo "4. api             (classpath: domain, application)"
javac "${LINT[@]}" -cp "$C/domain:$C/application" -d "$C/api" $(find src/parking/api -name '*.java')
echo "5. bootstrap       (classpath: all four)"
javac "${LINT[@]}" -cp "$C/domain:$C/application:$C/infrastructure:$C/api" -d "$C/bootstrap" $(find src/parking/bootstrap -name '*.java')
echo "build OK (-Xlint:all -Werror)"
