#!/usr/bin/env bash
# A check that has never failed proves nothing. This plants violations in a COPY of src/ and shows
# which mechanism catches each one. It also shows the awkward fact that a normal one-shot build
# (everything compiled together, as Maven or Gradle do for a single module) accepts them.
# Exit 0 only if the source scan and jdeps behave as expected on every case.
set -uo pipefail
cd "$(dirname "$0")/.."
OUT="${OUT:-out}"
W="$OUT/violation"
FAILED=0

fresh() { rm -rf "$W"; mkdir -p "$W"; cp -R src "$W/src"; }

ring_compile() {              # same order and classpaths as build.sh
    local C="$W/rings"; rm -rf "$C"; mkdir -p "$C"/{domain,application,infrastructure,api,bootstrap}
    javac -d "$C/domain" $(find "$W/src/parking/domain" -name '*.java') &&
    javac -cp "$C/domain" -d "$C/application" $(find "$W/src/parking/application" -name '*.java') &&
    javac -cp "$C/domain:$C/application" -d "$C/infrastructure" $(find "$W/src/parking/infrastructure" -name '*.java') &&
    javac -cp "$C/domain:$C/application" -d "$C/api" $(find "$W/src/parking/api" -name '*.java') &&
    javac -cp "$C/domain:$C/application:$C/infrastructure:$C/api" -d "$C/bootstrap" $(find "$W/src/parking/bootstrap" -name '*.java')
}

one_shot_compile() { rm -rf "$W/all"; mkdir -p "$W/all"; javac -d "$W/all" $(find "$W/src" -name '*.java'); }

cell() {                      # cell <exit-code> <exit-code-that-means-violation-seen>
    if [ "$1" -eq "$2" ]; then printf '%-11s' "caught"; else printf '%-11s' "missed"; fi
}

# run_case <id> <label> <mutation-function> <expect: scan jdeps>  (1 = must catch, 0 = must stay quiet)
run_case() {
    local id="$1" label="$2" mutate="$3" want_scan="$4" want_jdeps="$5"
    fresh; "$mutate"
    ring_compile >/dev/null 2>&1;                           local ring=$?
    one_shot_compile >/dev/null 2>&1;                       local shot=$?
    java scripts/CheckDependencyRule.java "$W/src" >/dev/null 2>&1; local scan=$?
    if [ "$shot" -eq 0 ]; then scripts/check-bytecode-deps.sh "$W/all" >/dev/null 2>&1; local jd=$?; else local jd=99; fi

    printf '%-3s %-46s ' "$id" "$label"
    if [ "$want_scan" -eq 1 ]; then
        cell "$ring" 1; cell "$shot" 1; cell "$scan" 1; cell "$jd" 1
    else
        printf '%-11s' "$( [ $ring -eq 0 ] && echo quiet || echo ALARM )"; printf '%-11s' "$( [ $shot -eq 0 ] && echo quiet || echo ALARM )"
        printf '%-11s' "$( [ $scan -eq 0 ] && echo quiet || echo ALARM )"; printf '%-11s' "$( [ $jd -eq 0 ] && echo quiet || echo ALARM )"
    fi
    echo
    if [ "$want_scan" -eq 1 ]; then
        [ "$scan" -eq 1 ] || { echo "   !! source scan did not fail on $id"; FAILED=1; }
        [ "$want_jdeps" -eq 0 ] || [ "$jd" -eq 1 ] || { echo "   !! jdeps check did not fail on $id"; FAILED=1; }
    else
        [ "$scan" -eq 0 ] && [ "$jd" -eq 0 ] || { echo "   !! false alarm on $id"; FAILED=1; }
    fi
}

A() { perl -0pi -e 's/import java.util.Optional;/import java.util.Optional;\nimport parking.infrastructure.InMemoryPersistence;/; s/public boolean isOpen\(\) \{ return exitedAt == null; \}/public boolean isOpen() { new InMemoryPersistence(); return exitedAt == null; }/' "$W/src/parking/domain/Ticket.java"; }
B() { perl -0pi -e 's/import java.util.Optional;/import java.util.Optional;\nimport parking.infrastructure.InMemoryPersistence;/' "$W/src/parking/domain/Ticket.java"; }
C() { perl -0pi -e 's/private final Clock clock;/private final Clock clock;\n    private final Object leak = new parking.infrastructure.InMemoryPersistence();/' "$W/src/parking/application/ParkVehicle.java"; }
D() { perl -0pi -e 's/public SpotRepository spots\(\) \{ return new Spots\(\); \}/public SpotRepository spots() { new parking.api.ApiResponse<String>(1, "x"); return new Spots(); }/' "$W/src/parking/infrastructure/InMemoryPersistence.java"; }
E() { perl -0pi -e 's/import java.util.Objects;/import java.nio.file.Files;\nimport java.nio.file.Path;\nimport java.util.Objects;/; s/public boolean isFree\(\) \{ return occupant == null; \}/public boolean isFree() { return occupant == null \&\& Files.notExists(Path.of("x")); }/' "$W/src/parking/domain/Spot.java"; }
F() { perl -0pi -e 's/public final class Ticket \{/\/\/ note: storage lives in parking.infrastructure.InMemoryPersistence, not here\npublic final class Ticket {/' "$W/src/parking/domain/Ticket.java"; }

printf '%-3s %-46s %-11s%-11s%-11s%-11s\n' "" "planted change" "rings" "one-shot" "scan" "jdeps"
printf '%-3s %-46s %-11s%-11s%-11s%-11s\n' "" "" "(build.sh)" "(javac)" "(source)" "(bytecode)"
run_case A "domain imports AND uses infrastructure"        A 1 1
run_case B "domain imports infrastructure, never uses it"  B 1 0
run_case C "application names infrastructure inline (FQN)" C 1 1
run_case D "infrastructure uses api (siblings)"            D 1 1
run_case E "domain imports java.nio.file (JDK allow-list)" E 1 0
run_case F "comment in domain mentions infrastructure"     F 0 0
rm -rf "$W"
[ "$FAILED" -eq 0 ] && echo "OK: the checks fail when they should and stay quiet when they should" || { echo "FAIL: see !! lines above"; exit 1; }
