#!/usr/bin/env bash
# End-to-end check of the built rule JARs: runs real javac + Error Prone and the detekt CLI over the fixtures and
# compares every finding against the `// expect: Rule` markers. Exits non-zero on any missing or unexpected finding.
#
# Requires: a JDK 21+ `java`/`javac` on PATH (or JAVA_HOME), curl, and `elide build` having produced the JARs.
# Analyzer JARs are pinned below and cached in $TRUFFLECHECK_CACHE (default: $XDG_CACHE_HOME/trufflecheck).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tests="$root/tests"
cache="${TRUFFLECHECK_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/trufflecheck}"
bin="${JAVA_HOME:+$JAVA_HOME/bin/}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# coordinate|sha256[|repository]: analyzers use the same pins as elide-dev/runtime
# (tools/toolchains/jvm-checkers.mts); Truffle is Elide's GraalVM fork, as the consuming projects pin it.
central=https://repo1.maven.org/maven2
graalvm=https://maven.elide.dev/gvm-elide/25.5.5-elide.28
pins=(
  "com.google.errorprone:error_prone_core:2.51.0:with-dependencies|9a6aee2aa413500ac9314bfb22a30b6a4992aeb1156ddfd5f8d5c3dc280f1af1"
  "io.github.eisop:dataflow-errorprone:3.41.0-eisop1|10434fba4e53f55fa9c76904cde414b918932548c9dfc4e2d634ac05ff7a7d10"
  "dev.detekt:detekt-cli:2.0.0-alpha.6:all|d46ca62ea4d62769b5d5c3ba94d49fa9b80ba11c7dba74ddb6df7fcc2c19c5fd"
  # The fixtures' analysis classpath needs a stdlib; matches the Kotlin the rules build with.
  "org.jetbrains.kotlin:kotlin-stdlib:2.5.0-RC|aa94e6f417847322aa58d9fbec93278b74010f3cf593cf2038bd865e1ef42c3f"
  # NullAway, for validating the full Error Prone profile.
  "com.uber.nullaway:nullaway:0.14.3|440d3217f6a74d3b8dab766b0c63dbfbb87bea36d798879865218249dc3f1604"
  "org.checkerframework:dataflow-nullaway:4.3.1|dc7b9ceddc9a68a1ffa9d66b5d62967ca3843712a671127c5a6c184f23a4f940"
  "org.jspecify:jspecify:1.0.1|070d75f261fe4c5b8202508366715f7f2d4660f88c8ef7e6d3575e48c9683b66"
)
truffle_pins=(
  "org.graalvm.truffle:truffle-api:25.5.5-elide.28|8d4a1366a2fa828bd1bc9dc7222b21d49e78961bb115417fd347cd29c0186442|$graalvm"
  "org.graalvm.polyglot:polyglot:25.5.5-elide.28|c47e0a861d8a045db7c4116d7bd62b8bc97fee5d1f0a4dbcdd02b3330094f4c4|$graalvm"
  "org.graalvm.sdk:collections:25.5.5-elide.28|a86ac0d32318395b4af7a4e445afd7af0111194c4a12fc40ae75fc56023c0164|$graalvm"
  "org.graalvm.sdk:nativeimage:25.5.5-elide.28|461477057c380d3551d004641708733722ed7e09535d75043c8122a6aa683cdd|$graalvm"
  "org.graalvm.sdk:word:25.5.5-elide.28|05261758e6a95c7e9820558fd2ac26c68c63caab844dab639140606cf4f78a4d|$graalvm"
)

fetch() {
  local coordinate sha repository group artifact version classifier
  IFS='|' read -r coordinate sha repository <<<"$1"
  repository="${repository:-$central}"
  IFS=: read -r group artifact version classifier <<<"$coordinate"
  local file="$artifact-$version${classifier:+-$classifier}.jar"
  local path="$cache/$file"
  if [[ ! -f "$path" ]]; then
    mkdir -p "$cache"
    curl -fsSL -o "$path.part" \
      "$repository/${group//.//}/$artifact/$version/$file"
    mv "$path.part" "$path"
  fi
  local ok=0
  if command -v shasum >/dev/null 2>&1; then
    echo "$sha  $path" | shasum -a 256 -c --status || ok=1
  else
    echo "$sha  $path" | sha256sum -c --status || ok=1
  fi
  if [[ "$ok" != 0 ]]; then
    echo "checksum mismatch: $path" >&2
    rm -f "$path"
    return 1
  fi
  echo "$path"
}

errorprone="$(fetch "${pins[0]}")"
dataflow="$(fetch "${pins[1]}")"
detekt="$(fetch "${pins[2]}")"
stdlib="$(fetch "${pins[3]}")"
nullaway="$(fetch "${pins[4]}"):$(fetch "${pins[5]}")"
jspecify="$(fetch "${pins[6]}")"
truffle=""
for pin in "${truffle_pins[@]}"; do truffle+="${truffle:+:}$(fetch "$pin")"; done

jar() {
  local path="$root/$1/.dev/artifacts/jar/trufflecheck-$1/trufflecheck-$1.jar"
  [[ -f "$path" ]] || { echo "missing $path; run \`elide build\` first" >&2; exit 1; }
  echo "$path"
}
ep_rules="$(jar errorprone)"
detekt_rules="$(jar detekt)"

# API stubs for optional libraries (e.g. TruffleData) referenced by fixtures across Java and Kotlin.
stubs="$work/stubs"
mkdir -p "$stubs"
if [[ -d "$tests/stubs" ]]; then
  "${bin}javac" -proc:none -cp "$truffle" -d "$stubs" $(find "$tests/stubs" -name '*.java' | sort)
fi
truffle_with_stubs="$truffle:$stubs"


# Expected findings: "<file>:<line>:<rule>" for each marker under <base>/<dir> (base defaults to tests/).
expected() {
  (cd "${3:-$tests}" && grep -rn --include="*.$1" -o 'expect: [A-Za-z]*' "$2" || true) |
    sed -E 's/^([^:]*):([0-9]+):expect: (.*)$/\1:\2:\3/' | sort
}

compare() {
  local label="$1" want="$2" got="$3"
  if diff -u "$want" "$got" >"$work/diff"; then
    echo "ok   $label ($(wc -l <"$got") findings)"
  else
    echo "FAIL $label (- expected, + actual)"
    sed '1,2d' "$work/diff"
    failed=1
  fi
}
failed=0

# Error Prone: only trufflecheck rules, with the overlay passed as an Error Prone option.
exports=()
for part in api code comp file main model parser processing tree util; do
  exports+=("-J--add-exports=jdk.compiler/com.sun.tools.javac.$part=ALL-UNNAMED")
done
exports+=("-J--add-opens=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED"
  "-J--add-opens=jdk.compiler/com.sun.tools.javac.comp=ALL-UNNAMED")
checks="-XepDisableAllChecks"
for rule in $(sed 's/.*\.//' "$root/errorprone/src/main/resources/META-INF/services/com.google.errorprone.bugpatterns.BugChecker"); do
  checks+=" -Xep:$rule:ERROR"
done
# Opt-in rules (OFF in the shipped profile) stay off unless a variant's errorprone.flags turns them on.
for rule in $(sed -n 's/^-Xep:\(Truffle[A-Za-z]*\):OFF$/\1/p' "$root/profiles/jvm/errorprone.args"); do
  checks+=" -Xep:$rule:OFF"
done

# run_errorprone <base> <policy> <label> [extra Error Prone flags]: compiles <base>/java, compares with its markers.
run_errorprone() {
  local base="$1" policy="$2" label="$3" extra="${4:-}" out="$work/ep-${3// /-}"
  mkdir -p "$out"
  (
    cd "$base"
    "${bin}javac" "${exports[@]}" -XDcompilePolicy=simple --should-stop=ifError=FLOW \
      -processorpath "$errorprone:$dataflow:$ep_rules" \
      "-Xplugin:ErrorProne $checks -XepOpt:Trufflecheck:Policy=$policy $extra" \
      -proc:none -cp "$truffle_with_stubs" -d "$out/classes" -Xmaxerrs 1000 $(find java -name '*.java' | sort) \
      >"$out/log" 2>&1 || true
  )
  # Suggestion-level findings (a severity a rule sets per finding) print as notes.
  grep -oE '^[^ :]+\.java:[0-9]+: (error|warning|Note): \[[A-Za-z]+\]' "$out/log" |
    sed -E 's/^([^:]+):([0-9]+): (error|warning|Note): \[(.*)\]$/\1:\2:\4/' | sort >"$out/got" || true
  expected java java "$base" >"$out/want"
  # Fixtures must compile: an error that isn't a rule finding means the fixture (or the classpath) is broken.
  if grep -qE '\.java:[0-9]+: error: [^[]' "$out/log"; then
    echo "FAIL $label: fixtures don't compile"
    grep -E '\.java:[0-9]+: error: [^[]' "$out/log" | head -5
    failed=1
    return
  fi
  # A policy key the run reads must not be reported as unknown; only a variant with an expect-log may warn.
  if [[ ! -f "$base/expect-log" ]] && grep -F 'is not one trufflecheck reads' "$out/log"; then
    echo "FAIL $label: policy warns about a key it reads"
    failed=1
    return
  fi
  compare "$label" "$out/want" "$out/got"
}
run_errorprone "$tests" "$tests/policy.properties" "error prone"

# The full shipped Error Prone profile must load: every check name and flag valid. Findings aren't compared.
profile=()
while IFS= read -r line; do
  line="${line%%#*}"
  line="${line#"${line%%[![:space:]]*}"}"
  line="${line%"${line##*[![:space:]]}"}"
  [[ -n "$line" ]] && profile+=("$line")
done <"$root/profiles/jvm/errorprone.args"
(
  cd "$tests"
  "${bin}javac" "${exports[@]}" -XDcompilePolicy=simple --should-stop=ifError=FLOW \
    -processorpath "$errorprone:$dataflow:$nullaway:$ep_rules" \
    "-Xplugin:ErrorProne ${profile[*]} -XepOpt:Trufflecheck:Policy=$tests/policy.properties" \
    -proc:none -cp "$truffle_with_stubs:$jspecify" -d "$work/profile" -Xmaxerrs 1000 $(find java -name '*.java' | sort) \
    >"$work/profile.log" 2>&1 || true
)
if grep -qiE 'InvalidCommandLineOption|unknown check|invalid flag|error: plug-in not found|An exception has occurred' "$work/profile.log"; then
  echo "FAIL error prone profile doesn't load"
  grep -iE 'InvalidCommandLineOption|unknown check|invalid flag|plug-in not found|exception' "$work/profile.log" | head -5
  failed=1
else
  echo "ok   error prone profile ($((${#profile[@]})) flags)"
fi

# detekt: the shipped profile, with the overlay passed as a system property.
# run_detekt <base> <policy> <label>: analyzes <base>/kotlin, compares with its markers. A <base>/detekt.yaml is
# layered over the shipped profile (to switch opt-in rules on).
run_detekt() {
  local base="$1" policy="$2" label="$3" out="$work/detekt-${3// /-}"
  local config="$root/profiles/jvm/detekt.yaml"
  [[ -f "$base/detekt.yaml" ]] && config+=":$base/detekt.yaml"
  mkdir -p "$out"
  (
    cd "$base"
    "${bin}java" -Dtrufflecheck.policy="$policy" \
      --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow \
      -jar "$detekt" --analysis-mode full --base-path "$base" \
      --config "$config" --plugins "$detekt_rules" \
      --input kotlin --classpath "$truffle_with_stubs:$stdlib" --jvm-target 21 \
      --report "sarif:$out/detekt.sarif" >"$out/log" 2>&1 || true
  )
  if [[ ! -f "$out/detekt.sarif" ]]; then
    cat "$out/log" >&2
    echo "FAIL $label: detekt produced no report" >&2
    failed=1
    return
  fi
  # SARIF results to "<file>:<line>:<rule>", trufflecheck rules only (rule ids are `detekt.<RuleSet>.<Rule>`).
  python3 -I -c '
import json, sys
for run in json.load(open(sys.argv[1]))["runs"]:
    for result in run.get("results", []):
        rule = result["ruleId"].rsplit(".", 1)[-1]
        if not rule.startswith("Truffle"):
            continue
        location = result["locations"][0]["physicalLocation"]
        uri = location["artifactLocation"]["uri"].removeprefix("file://").removeprefix(sys.argv[2] + "/")
        line = location["region"]["startLine"]
        print(f"{uri}:{line}:{rule}")
' "$out/detekt.sarif" "$base" | sort >"$out/got"
  expected kt kotlin "$base" >"$out/want"
  compare "$label" "$out/want" "$out/got"
}
run_detekt "$tests" "$tests/policy.properties" "detekt"

# Policy variants: tests/variants/<name>/ holds policy.properties (its own overlay over the bundled defaults),
# optional errorprone.flags (extra Error Prone options), optional expect-log (lines the Error Prone run must print),
# optional detekt.yaml (layered over the shipped detekt profile), and java/ and kotlin/ fixtures checked under that
# policy. Error Prone runs every trufflecheck rule at ERROR except the profile's opt-in (OFF) ones, which a variant
# switches on in its errorprone.flags.
for variant in "$tests"/variants/*/; do
  [[ -d "$variant" ]] || continue
  variant="${variant%/}"
  name="$(basename "$variant")"
  flags=""
  [[ -f "$variant/errorprone.flags" ]] && flags="$(tr '\n' ' ' <"$variant/errorprone.flags")"
  if [[ -d "$variant/java" ]]; then
    run_errorprone "$variant" "$variant/policy.properties" "error prone ($name)" "$flags"
    # expect-log: lines the Error Prone run must print (e.g. policy warnings).
    if [[ -f "$variant/expect-log" ]]; then
      while IFS= read -r line; do
        [[ -z "$line" ]] && continue
        grep -qF -- "$line" "$work/ep-error-prone-($name)/log" ||
          { echo "FAIL error prone ($name): log lacks: $line"; failed=1; }
      done <"$variant/expect-log"
    fi
  fi
  [[ -d "$variant/kotlin" ]] && run_detekt "$variant" "$variant/policy.properties" "detekt ($name)"
done

# The agent skill must cover exactly the rules that exist.
"$tests/skill-sync.sh" || failed=1

exit "$failed"
