/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Rule policy: which owners each rule matches, where it applies, and what it says.
 *
 * <p>Defaults ship in {@code META-INF/trufflecheck/policy.properties}. A project overlays them with
 * its own properties file, named (in order of precedence) by the checker's own option ({@code
 * -XepOpt:Trufflecheck:Policy=<path>} for Error Prone, {@code policy: <path>} for detekt), by the
 * {@code trufflecheck.policy} system property, or by the {@code TRUFFLECHECK_POLICY} environment
 * variable. Overlay keys replace defaults wholesale; {@code <key>+} appends to a default list. Keys
 * passed directly ({@code -XepOpt:Trufflecheck:<key>=<value>} for Error Prone) apply over the overlay.
 *
 * <p>Keys are named by each rule's short prefix ({@code hostinterop.exclude}); the rule's name works
 * as an alias for its prefix ({@code TruffleHostInterop.exclude}). An unknown key is reported on
 * standard error, since it would otherwise be silently ignored.
 *
 * <p>Native Image class-init lists are named by {@code classinit.buildtime} and {@code
 * classinit.runtime}: paths relative to the overlay file, one class or package prefix per line.
 * {@code classinit.native-image} names files or directories (relative to the overlay) to scan for
 * {@code META-INF/native-image/**}{@code /native-image.properties}; their {@code Args} contribute
 * {@code --initialize-at-build-time=} and {@code --initialize-at-run-time=} entries.
 *
 * <p>Policies are cached per overlay path and reloaded when the overlay or a list it names changes,
 * so long-lived compiler daemons pick up edits.
 */
public final class Policy {
  /** System property naming a policy overlay. */
  public static final String PROPERTY = "trufflecheck.policy";

  /** Environment variable naming a policy overlay. */
  public static final String ENVIRONMENT = "TRUFFLECHECK_POLICY";

  private static final String DEFAULTS = "/META-INF/trufflecheck/policy.properties";
  private static final Map<String, Policy> CACHE = new ConcurrentHashMap<>();

  /** Rule name to policy key prefix. Every rule's keys start with its prefix. */
  private static final Map<String, String> PREFIXES = new java.util.LinkedHashMap<>();

  static {
    String[] pairs = {
      "TruffleNodeChildren", "children",
      "TruffleChildWriteWithoutInsert", "insert",
      "TruffleChildrenLoop", "loop",
      "TruffleNonConstantNodeState", "nodestate",
      "TruffleCompilationFinalDimensions", "compilationfinal",
      "TruffleCompilationFinalWrite", "cfwrite",
      "TruffleMissingBoundary", "boundary",
      "TruffleSkippedException", "skipped",
      "TruffleDeoptLoop", "deopt",
      "TruffleGenericCatch", "catch",
      "TruffleFrameEscape", "frame",
      "TruffleGuestLoop", "guestloop",
      "TruffleFastPathRecursion", "recursion",
      "TruffleUncachedOnFastPath", "uncached",
      "TruffleBoundaryExceptionPolicy", "boundaryexception",
      "TruffleSlowPathInline", "slowpath",
      "TruffleBytecodeSwitch", "bytecodeswitch",
      "TruffleHostValueInImageHeap", "hostvalue",
      "TruffleStaticContextState", "contextstate",
      "TruffleBlockingInNode", "blocking",
      "TruffleFieldUpdaterConstant", "updater",
      "TruffleHostInterop", "hostinterop",
      "TruffleStackfulException", "stackful",
      "TruffleForbiddenCollection", "collections",
      "TruffleDeclaredType", "declaredtypes",
      "TruffleDeprecatedApi", "deprecated",
      "TruffleDslSuppressions", "suppressions",
      "TruffleLegacyProfile", "legacyprofile",
      "TruffleKotlinNodeHazards", "kotlinnode",
      "TruffleCallWithoutLocation", "calllocation",
      "TruffleSystemPropertyOption", "sysprop",
      "TruffleInteropSizeNarrowing", "interopsize",
      "TruffleExecuteNamedHelper", "executehelper",
      "TruffleInlinedNodeTarget", "inlinetarget",
      "TrufflePeConstantQueryIgnored", "peconstant",
    };
    for (int i = 0; i < pairs.length; i += 2) PREFIXES.put(pairs[i], pairs[i + 1]);
  }

  /** Key families whose members aren't listed in the defaults. */
  private static final List<String> OPEN_PREFIXES = List.of("deprecated.hint.");

  /** The rule-name to policy-prefix table ({@code TruffleHostInterop} → {@code hostinterop}). */
  public static Map<String, String> prefixes() {
    return java.util.Collections.unmodifiableMap(PREFIXES);
  }

  /** A {@code Type#method} entry; {@code method} is {@code <init>} for constructors. */
  public record Call(String owner, String method) {
    public boolean constructor() {
      return method.equals("<init>");
    }
  }

  private final Properties rules;
  private final List<String> buildTime;
  private final List<String> runTime;
  private final Map<Path, Long> inputs;

  private Policy(
      Properties rules, List<String> buildTime, List<String> runTime, Map<Path, Long> inputs) {
    this.rules = rules;
    this.buildTime = buildTime;
    this.runTime = runTime;
    this.inputs = inputs;
  }

  /** The policy for an explicit overlay path, falling back to the system property, then env. */
  public static Policy resolve(String overlay) {
    return resolve(overlay, Map.of());
  }

  /**
   * The policy for an explicit overlay path (falling back to the system property, then env), with
   * {@code overrides} (policy keys to values, {@code <key>+} appending) applied over the overlay.
   */
  public static Policy resolve(String overlay, Map<String, String> overrides) {
    var path = blankToNull(overlay);
    if (path == null) path = blankToNull(System.getProperty(PROPERTY));
    if (path == null) path = blankToNull(System.getenv(ENVIRONMENT));
    var file = path == null ? "" : path;
    var sorted = new java.util.TreeMap<>(overrides);
    var key = file + (sorted.isEmpty() ? "" : "\u0000" + sorted);
    return CACHE.compute(
        key, (k, cached) -> cached != null && cached.fresh() ? cached : load(file, sorted));
  }

  /** The policy named by the system property or environment, or the bundled defaults. */
  public static Policy current() {
    return resolve(null);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  private boolean fresh() {
    for (var input : inputs.entrySet()) {
      if (modified(input.getKey()) != input.getValue()) return false;
    }
    return true;
  }

  private static long modified(Path path) {
    try {
      return Files.getLastModifiedTime(path).toMillis();
    } catch (IOException e) {
      return -1;
    }
  }

  private static Policy load(String overlay, Map<String, String> overrides) {
    var rules = new Properties();
    try (var stream = Policy.class.getResourceAsStream(DEFAULTS)) {
      if (stream == null) throw new IllegalStateException("Missing bundled policy: " + DEFAULTS);
      read(rules, stream);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    var known = Set.copyOf(rules.stringPropertyNames());
    var inputs = new ConcurrentHashMap<Path, Long>();
    Path base = null;
    if (!overlay.isEmpty()) {
      var file = Path.of(overlay).toAbsolutePath();
      base = file.getParent();
      inputs.put(file, modified(file));
      var extra = new Properties();
      try (var stream = Files.newInputStream(file)) {
        read(extra, stream);
      } catch (IOException e) {
        throw new UncheckedIOException("Cannot read trufflecheck policy " + file, e);
      }
      for (var key : new java.util.TreeSet<>(extra.stringPropertyNames())) {
        apply(rules, known, key, extra.getProperty(key), file.toString());
      }
    }
    for (var entry : overrides.entrySet()) {
      apply(rules, known, entry.getKey(), entry.getValue(), "-XepOpt:Trufflecheck:" + entry.getKey());
    }
    var buildTime = new ArrayList<>(classInit(rules.getProperty("classinit.buildtime"), base, inputs));
    var runTime = new ArrayList<>(classInit(rules.getProperty("classinit.runtime"), base, inputs));
    for (var root : split(rules.getProperty("classinit.native-image", ""))) {
      var path = (base == null ? Path.of(root) : base.resolve(root)).toAbsolutePath();
      for (var file : nativeImageProperties(path)) {
        inputs.put(file, modified(file));
        readNativeImageArgs(file, buildTime, runTime);
      }
    }
    return new Policy(rules, List.copyOf(buildTime), List.copyOf(runTime), Map.copyOf(inputs));
  }

  /** Sets (or, for {@code <key>+}, appends to) a key, resolving rule-name aliases and warning on unknown keys. */
  private static void apply(Properties rules, Set<String> known, String key, String value, String source) {
    var append = key.endsWith("+");
    var name = canonical(append ? key.substring(0, key.length() - 1) : key);
    if (!known(name, known)) {
      System.err.println(
          "trufflecheck: policy key '" + key + "' (" + source + ") is not one trufflecheck reads; check its"
              + " spelling against policy.properties and the rule-to-prefix table in the README.");
    }
    if (append) {
      var existing = rules.getProperty(name, "");
      rules.setProperty(name, existing.isBlank() ? value : existing + "," + value);
    } else {
      rules.setProperty(name, value);
    }
  }

  /** {@code TruffleHostInterop.exclude} → {@code hostinterop.exclude}; other keys unchanged. */
  static String canonical(String key) {
    var end = key.indexOf('.');
    var rule = end < 0 ? key : key.substring(0, end);
    var prefix = PREFIXES.get(rule);
    return prefix == null ? key : prefix + key.substring(rule.length());
  }

  private static boolean known(String key, Set<String> defaults) {
    if (defaults.contains(key)) return true;
    for (var open : OPEN_PREFIXES) {
      if (key.startsWith(open)) return true;
    }
    for (var prefix : PREFIXES.values()) {
      if (key.equals(prefix + ".exclude") || key.equals(prefix + ".message") || key.equals(prefix + ".scope")) {
        return true;
      }
    }
    return false;
  }

  private static List<Path> nativeImageProperties(Path root) {
    if (Files.isRegularFile(root)) return List.of(root);
    if (!Files.isDirectory(root)) return List.of();
    try (var walk = Files.walk(root)) {
      return walk.filter(p -> p.getFileName().toString().equals("native-image.properties"))
          .filter(p -> p.toString().replace('\\', '/').contains("META-INF/native-image/"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot scan " + root + " for native-image.properties", e);
    }
  }

  /** {@code Args = --initialize-at-build-time=a,b --initialize-at-run-time=c}, with line continuations. */
  private static void readNativeImageArgs(Path file, List<String> buildTime, List<String> runTime) {
    var properties = new Properties();
    try (var stream = Files.newInputStream(file)) {
      read(properties, stream);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
    var args = properties.getProperty("Args", "");
    for (var arg : args.trim().split("\\s+")) {
      if (arg.startsWith("--initialize-at-build-time=")) {
        buildTime.addAll(split(arg.substring("--initialize-at-build-time=".length())));
      } else if (arg.startsWith("--initialize-at-run-time=")) {
        runTime.addAll(split(arg.substring("--initialize-at-run-time=".length())));
      }
    }
  }

  private static void read(Properties into, InputStream stream) throws IOException {
    into.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
  }

  private static List<String> classInit(String path, Path base, Map<Path, Long> inputs) {
    if (path == null || path.isBlank()) return List.of();
    var file = (base == null ? Path.of(path.strip()) : base.resolve(path.strip())).toAbsolutePath();
    inputs.put(file, modified(file));
    try (var lines = Files.lines(file, StandardCharsets.UTF_8)) {
      return lines.map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read class-init list " + file, e);
    }
  }

  private String required(String key) {
    var value = rules.getProperty(key);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException("Missing or blank trufflecheck policy property: " + key);
    }
    return value;
  }

  private static Set<String> split(String value) {
    var out = new LinkedHashSet<String>();
    for (var part : value.split(",")) {
      var item = part.strip();
      if (!item.isEmpty()) out.add(item);
    }
    // Unmodifiable but null-tolerant: Kotlin callers test nullable names with `in`, and Set.copyOf's
    // contains(null) throws.
    return java.util.Collections.unmodifiableSet(out);
  }

  /** Owners (types, packages or {@code Type#method} entries) the rule matches; required. */
  public Set<String> owners(String rule) {
    return split(required(rule));
  }

  /** A comma-separated list; empty when the key is unset. */
  public Set<String> list(String key) {
    return split(rules.getProperty(key, ""));
  }

  /** {@code Type#method} entries under {@code key}; a malformed entry fails loudly. */
  public List<Call> calls(String key) {
    return parseCalls(key, split(required(key)));
  }

  /** {@code Type#method} entries under {@code key}; empty when unset. */
  public List<Call> optionalCalls(String key) {
    return parseCalls(key, list(key));
  }

  private static List<Call> parseCalls(String key, Set<String> entries) {
    var out = new ArrayList<Call>();
    for (var entry : entries) {
      var split = entry.indexOf('#');
      if (split <= 0 || split == entry.length() - 1 || entry.indexOf('#', split + 1) >= 0) {
        throw new IllegalStateException(
            "Malformed trufflecheck policy entry under " + key + ": '" + entry
                + "' (expected Type#method or Type#<init>)");
      }
      out.add(new Call(entry.substring(0, split), entry.substring(split + 1)));
    }
    return List.copyOf(out);
  }

  /** A single value, stripped; {@code fallback} when the key is unset or blank. */
  public String value(String key, String fallback) {
    var value = rules.getProperty(key, "").strip();
    return value.isEmpty() ? fallback : value;
  }

  /**
   * Packages the rule applies in: {@code <rule>.scope}, or {@code language.scope} (the project's
   * language-implementation packages) when the rule's own key is absent. Empty leaves scoped rules
   * inactive.
   */
  public Set<String> scope(String rule) {
    var key = rule + ".scope";
    return rules.containsKey(key) ? list(key) : list("language.scope");
  }

  /** Source paths the rule skips ({@code <rule>.exclude}, a regex on the file path), or null. */
  public Pattern exclude(String rule) {
    var value = rules.getProperty(rule + ".exclude", "").strip();
    return value.isEmpty() ? null : Pattern.compile(value);
  }

  /** The rule's diagnostic message; required. */
  public String message(String rule) {
    return required(rule + ".message");
  }

  /** Whether {@code name} sits in one of {@code packages} or a subpackage. */
  public static boolean inPackages(String name, Set<String> packages) {
    for (var pkg : packages) {
      if (name.equals(pkg) || name.startsWith(pkg + ".")) return true;
    }
    return false;
  }

  /** Native Image class-init policy: the most specific build-time or run-time entry wins. */
  public boolean initializedAtBuildTime(String binaryName) {
    return match(buildTime, binaryName) > match(runTime, binaryName);
  }

  private static int match(List<String> entries, String binaryName) {
    var best = -1;
    for (var entry : entries) {
      if (binaryName.equals(entry) || binaryName.startsWith(entry + ".")) {
        best = Math.max(best, entry.length());
      }
    }
    return best;
  }
}
