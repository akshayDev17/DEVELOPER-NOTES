#!/usr/bin/env bash
# Second opinion on the dependency rule, read from COMPILED classes with jdeps (part of the JDK).
# Unlike the source scan it sees every reference the compiler resolved, however it was written.
# Still blind to reflection (Class.forName). Usage: check-bytecode-deps.sh <classes-dir>...
set -euo pipefail
[ $# -ge 1 ] || { echo "usage: check-bytecode-deps.sh <classes-dir>..." >&2; exit 2; }

raw=$(jdeps -verbose:class -filter:none "$@" | awk '
BEGIN { rank["domain"]=0; rank["application"]=1; rank["infrastructure"]=2; rank["api"]=2; rank["bootstrap"]=3 }
$1 ~ /^parking\./ && $2 == "->" {
    split($1, f, "."); from = f[2]
    if ($3 ~ /^parking\./) {
        split($3, t, "."); to = t[2]
        if (from != to) {
            print "EDGE " from " -> " to
            if (rank[to] >= rank[from]) print "BAD  " $1 " -> " $3
        }
    } else if (from == "domain" || from == "application") {
        pkg = $3; sub(/\.[^.]*$/, "", pkg); print "JDK  " from " " pkg
    }
}')

echo "bytecode dependencies (jdeps):"
echo "$raw" | grep '^EDGE' | sort -u | sed 's/^EDGE /  /'
for layer in domain application; do
    echo "  JDK packages used by $layer: $(echo "$raw" | grep "^JDK  $layer " | awk '{print $3}' | sort -u | tr '\n' ' ')"
done
if echo "$raw" | grep -q '^BAD'; then
    echo "$raw" | grep '^BAD' | sort -u | sed 's/^BAD  /VIOLATION /'
    echo "FAIL: bytecode has an outward or sideways dependency"
    exit 1
fi
echo "OK: bytecode agrees, no outward or sideways dependency"
