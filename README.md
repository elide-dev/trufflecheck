<img src=".github/assets/readme-banner.jpg" alt="trufflecheck: static analysis rules and agent guidance for Truffle" width="100%">

[![CI](https://github.com/elide-dev/trufflecheck/actions/workflows/ci.yml/badge.svg)](https://github.com/elide-dev/trufflecheck/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/elide-dev/trufflecheck)](https://github.com/elide-dev/trufflecheck/releases)
[![Maven: maven.elide.dev](https://img.shields.io/badge/maven-maven.elide.dev-8A2BE2)](https://maven.elide.dev)
[![License: Apache-2.0 or MIT](https://img.shields.io/badge/license-Apache--2.0%20OR%20MIT-blue)](#license)

Static analysis rules and strictness profiles for
[Truffle](https://www.graalvm.org/latest/graalvm-as-a-platform/language-implementation-framework/) languages that ship
as **GraalVM Native Image** (SubstrateVM) binaries.

[Get it](#get-it) · [Use the rules](#use-the-rules) · [Rule catalog](#rule-catalog) · [Profiles](#profiles) ·
[Develop](#develop)

---

- **Rules:** 28 Error Prone checks for Java and a matching detekt rule set for Kotlin. They catch partial-evaluation,
  deoptimization and image-heap hazards that compile cleanly but break or slow down a native image.
- **Profiles:** shared settings for Error Prone/NullAway, detekt, CPD, cargo-deny, clippy, rustfmt, Biome and tsconfig.

Built against [Elide's GraalVM](https://graalvm.elide.dev) 25.5 line.

## Get it

- **Maven** at `https://maven.elide.dev`: `dev.elide:trufflecheck-errorprone`, `dev.elide:trufflecheck-detekt` (both
  include the policy) and `dev.elide:trufflecheck-policy`.
- **[GitHub releases](https://github.com/elide-dev/trufflecheck/releases):** the same JARs, plus
  `trufflecheck-profiles-<version>.tar.gz`.
- **git submodule:** everything, including `profiles/` to extend from.

```sh
git submodule add https://github.com/elide-dev/trufflecheck third_party/trufflecheck
```

### Verify

> [!NOTE]
> Releases are immutable once published, and every JAR and profiles tarball carries a build provenance attestation
> from the release workflow. The JARs on maven.elide.dev are byte-identical to the release assets.

To check a download:

```sh
gh attestation verify trufflecheck-errorprone-<version>.jar --repo elide-dev/trufflecheck
gh release verify v<version> --repo elide-dev/trufflecheck   # GitHub's own release attestation
```

## Use the rules

### Error Prone (Java)

Put `trufflecheck-errorprone` on the annotation-processor path next to Error Prone, then enable checks. The complete
profile is [`profiles/jvm/errorprone.args`](profiles/jvm/errorprone.args), one flag per line.

<details open>
<summary><b>Gradle</b> with <code>net.ltgt.errorprone</code></summary>
<br>

```kotlin
val trufflecheck = "0.1.1" // x-release-please-version

repositories { maven("https://maven.elide.dev") }

dependencies {
  errorprone("com.google.errorprone:error_prone_core:2.51.0")
  errorprone("dev.elide:trufflecheck-errorprone:$trufflecheck")
}

tasks.withType<JavaCompile>().configureEach {
  options.errorprone {
    error("TruffleNodeChildren", "TruffleMissingBoundary", "TruffleCompilationFinalWrite")
    option("Trufflecheck:Policy", "$rootDir/trufflecheck.properties")
  }
}
```

</details>

<details>
<summary><b>Maven</b></summary>
<br>

Error Prone also needs its `--add-exports`/`--add-opens` lines in `.mvn/jvm.config`; see the
[Error Prone install docs](https://errorprone.info/docs/installation).

```xml
<properties>
  <trufflecheck.version>0.1.1</trufflecheck.version> <!-- x-release-please-version -->
</properties>

<repositories>
  <repository><id>elide</id><url>https://maven.elide.dev</url></repository>
</repositories>

<plugin>
  <artifactId>maven-compiler-plugin</artifactId>
  <configuration>
    <compilerArgs>
      <arg>-XDcompilePolicy=simple</arg>
      <arg>--should-stop=ifError=FLOW</arg>
      <arg>-Xplugin:ErrorProne -Xep:TruffleNodeChildren:ERROR -XepOpt:Trufflecheck:Policy=${maven.multiModuleProjectDirectory}/trufflecheck.properties</arg>
    </compilerArgs>
    <annotationProcessorPaths>
      <path><groupId>com.google.errorprone</groupId><artifactId>error_prone_core</artifactId><version>2.51.0</version></path>
      <path><groupId>dev.elide</groupId><artifactId>trufflecheck-errorprone</artifactId><version>${trufflecheck.version}</version></path>
    </annotationProcessorPaths>
  </configuration>
</plugin>
```

</details>

<details>
<summary><b>Bazel</b> with <code>rules_jvm_external</code></summary>
<br>

```starlark
TRUFFLECHECK = "0.1.1"  # x-release-please-version

maven.install(
    artifacts = ["dev.elide:trufflecheck-errorprone:" + TRUFFLECHECK],
    repositories = ["https://maven.elide.dev", "https://repo1.maven.org/maven2"],
)
```

```starlark
# bazel/trufflecheck/BUILD. A plugin without a processor class is how JavaBuilder's Error Prone is reached.
java_plugin(
    name = "trufflecheck",
    deps = ["@maven//:dev_elide_trufflecheck_errorprone"],
    # javac runs sandboxed or remotely: the policy file, and every list or directory it names, must be action inputs.
    data = glob(["*.properties", "classinit/**"]),
    visibility = ["//visibility:public"],
)

# A Java target.
java_library(
    name = "lang",
    srcs = glob(["src/main/java/**/*.java"]),
    plugins = ["//bazel/trufflecheck"],
    javacopts = [
        "-Xep:TruffleNodeChildren:ERROR",
        "-Xep:TruffleMissingBoundary:ERROR",
        # Relative to the execroot, where JavaBuilder runs; paths inside the policy are relative to the policy file.
        "-XepOpt:Trufflecheck:Policy=bazel/trufflecheck/trufflecheck.properties",
        # Single keys can also be passed directly, without a file.
        "-XepOpt:Trufflecheck:language.scope=com.example.mylang",
    ],
)
```

A `classinit.native-image` directory outside `bazel/trufflecheck` must also be in `data`, or the rule that reads it
sees nothing. The flags from [`errorprone.args`](profiles/jvm/errorprone.args) go into `javacopts` the same way.

</details>

### detekt (Kotlin)

```sh
version=0.1.1  # x-release-please-version
detekt --plugins "trufflecheck-detekt-$version.jar" \
  --config third_party/trufflecheck/profiles/jvm/detekt.yaml \
  --analysis-mode full --classpath "$CLASSPATH" --input src/main/kotlin
```

With Gradle, add `detektPlugins("dev.elide:trufflecheck-detekt:<version>")`. The rules live in the `Truffle` rule
set. Point them at your policy with a `policy:` key under `Truffle:`, or with `-Dtrufflecheck.policy=…`.

> [!NOTE]
> The JAR targets detekt 2.0.0-alpha.6.

### Tell the rules about your project

Some rules need project facts: which packages hold guest code, and which classes Native Image initializes at build
time. Put them in a properties file:

```properties
# trufflecheck.properties (paths are relative to this file)
# Your language-implementation packages; rules about guest code apply there:
language.scope=com.example.mylang
# Read --initialize-at-build-time/--initialize-at-run-time from META-INF/native-image/**/native-image.properties:
classinit.native-image=src/main/resources
# ...or keep explicit lists, one class or package prefix per line:
classinit.buildtime=tools/classinit/buildtime.txt
# `key+=` appends to a default list instead of replacing it:
collections+=java.util.concurrent.CopyOnWriteArrayList
```

The rules find this file through, in order:

1. the checker's option: `-XepOpt:Trufflecheck:Policy=…` for Error Prone, `policy:` for detekt;
2. the `trufflecheck.policy` system property;
3. the `TRUFFLECHECK_POLICY` environment variable.

With Error Prone, any key can also be passed directly as `-XepOpt:Trufflecheck:<key>=<value>` (`<key>+=` appends);
these apply over the file. That suits build systems where a file path is awkward.

Keys start with each rule's short prefix (`hostinterop.exclude`, `contextstate.exclude`); the rule's own name works
as an alias (`TruffleHostInterop.exclude`). A key trufflecheck doesn't read is reported on standard error instead of
being silently ignored.

<details>
<summary>Rule name → policy prefix</summary>
<br>

| Rule | Prefix | | Rule | Prefix |
| :--- | :--- | --- | :--- | :--- |
| `TruffleNodeChildren` | `children` | | `TruffleHostValueInImageHeap` | `hostvalue` |
| `TruffleChildWriteWithoutInsert` | `insert` | | `TruffleStaticContextState` | `contextstate` |
| `TruffleChildrenLoop` | `loop` | | `TruffleBlockingInNode` | `blocking` |
| `TruffleNonConstantNodeState` | `nodestate` | | `TruffleFieldUpdaterConstant` | `updater` |
| `TruffleCompilationFinalDimensions` | `compilationfinal` | | `TruffleHostInterop` | `hostinterop` |
| `TruffleCompilationFinalWrite` | `cfwrite` | | `TruffleStackfulException` | `stackful` |
| `TruffleMissingBoundary` | `boundary` | | `TruffleForbiddenCollection` | `collections` |
| `TruffleSkippedException` | `skipped` | | `TruffleDeclaredType` | `declaredtypes` |
| `TruffleDeoptLoop` | `deopt` | | `TruffleDeprecatedApi` | `deprecated` |
| `TruffleGenericCatch` | `catch` | | `TruffleDslSuppressions` | `suppressions` |
| `TruffleFrameEscape` | `frame` | | `TruffleLegacyProfile` | `legacyprofile` |
| `TruffleGuestLoop` | `guestloop` | | `TruffleKotlinNodeHazards` | `kotlinnode` |
| `TruffleFastPathRecursion` | `recursion` | | | |
| `TruffleUncachedOnFastPath` | `uncached` | | | |
| `TruffleBoundaryExceptionPolicy` | `boundaryexception` | | | |
| `TruffleSlowPathInline` | `slowpath` | | | |
| `TruffleBytecodeSwitch` | `bytecodeswitch` | | | |
| `TrufflePeConstantQueryIgnored` | `peconstant` | | | |
| `TruffleInlinedNodeTarget` | `inlinetarget` | | | |
| `TruffleExecuteNamedHelper` | `executehelper` | | | |
| `TruffleInteropSizeNarrowing` | `interopsize` | | | |
| `TruffleSystemPropertyOption` | `sysprop` | | | |
| `TruffleCallWithoutLocation` | `calllocation` | | | |
| `TruffleRestrictedApi` | `restricted` | | | |
| `TruffleRuntimeInitConstant` | `layoutinit` | | | |
| `TruffleBuildTimeMutableStatic` | `mutablestatic` | | | |
| `TruffleMutableNodeField` | `mutablenode` | | | |

Keys shared by several rules: `compiled.metadata` (the compiled-code predicate), `cfwrite.owners`
(`TruffleCompilationFinalWrite` and `TruffleDeoptLoop`), `stackful.kotlin` (`TruffleStackfulException` and
`TruffleSkippedException`), and the `classinit.*` lists.

</details>

> [!TIP]
> Every default, including the call lists behind each rule, is in
> [`policy.properties`](policy/src/main/resources/META-INF/trufflecheck/policy.properties). Any rule can also skip
> paths with `<rule>.exclude=<regex>`.

## Rule catalog

Each rule is listed with its default severity and the languages it covers. Jump to a rule from the
[index](#rule-index), or browse by category: [Node trees](#node-trees) ·
[Compilation and deoptimization](#compilation-and-deoptimization) · [Native Image](#native-image) ·
[API hygiene](#api-hygiene) · [Kotlin only](#kotlin-only).

> [!TIP]
> Rule names in `elide-dev/runtime` started as `Elide*`; Error Prone still accepts those names, including in
> `@SuppressWarnings`.

> [!IMPORTANT]
> Many rules apply only to **compiled code**, meaning code partial evaluation reaches: methods of a `Node` (static or
> not, including Kotlin companions), `@ExportMessage` methods, and DSL `@Specialization`/`@Fallback` methods. That
> excludes:
>
> - `@TruffleBoundary` methods, and methods opening with `CompilerAsserts.neverPartOfCompilation()`;
> - constructors and initializers, and overrides of metadata methods (`toString`, `getName`, `getQualifiedName`,
>   `getDebugProperties`, `getDescription`; the list is the `compiled.metadata` policy key);
> - code after `transferToInterpreter*()`, and `catch (SlowPathException …)` handlers (including
>   `UnexpectedResultException`), which only run after a deoptimizing throw;
> - branches guarded by `inInterpreter()` or `inInterpreterFastPath()`, and the `else` of `inCompiledCode()`;
> - `shouldNotReachHere(…)` arguments and `interpreterOnly(…)` lambdas;
> - Java lambdas, and DSL-generated (`@GeneratedBy`) classes.

### Rule index

🔴 Error &nbsp;·&nbsp; 🟠 Warning &nbsp;·&nbsp; 🔵 Suggestion

| Rule | Severity | Languages |
| :--- | :--- | :--- |
| **[Node trees](#node-trees)** | | |
| [`TruffleNodeChildren`](#trufflenodechildren) | 🔴 Error | Java, Kotlin |
| [`TruffleChildWriteWithoutInsert`](#trufflechildwritewithoutinsert) | 🔴 Error | Java, Kotlin |
| [`TruffleChildrenLoop`](#trufflechildrenloop) | 🟠 Warning | Java, Kotlin |
| [`TruffleNonConstantNodeState`](#trufflenonconstantnodestate) | 🔴 Error | Java, Kotlin |
| [`TruffleMutableNodeField`](#trufflemutablenodefield) | 🟠 Warning (opt-in) | Java, Kotlin |
| **[Compilation and deoptimization](#compilation-and-deoptimization)** | | |
| [`TruffleCompilationFinalDimensions`](#trufflecompilationfinaldimensions) | 🔴 Error | Java, Kotlin |
| [`TruffleCompilationFinalWrite`](#trufflecompilationfinalwrite) | 🔴 Error | Java, Kotlin |
| [`TruffleMissingBoundary`](#trufflemissingboundary) | 🔴 Error | Java, Kotlin |
| [`TruffleSkippedException`](#truffleskippedexception) | 🔴 Error | Java, Kotlin |
| [`TruffleDeoptLoop`](#truffledeoptloop) | 🟠 Warning | Java, Kotlin |
| [`TruffleGenericCatch`](#trufflegenericcatch) | 🔴 Error | Java, Kotlin |
| [`TruffleFrameEscape`](#truffleframeescape) | 🔴 Error | Java, Kotlin |
| [`TruffleGuestLoop`](#truffleguestloop) | 🟠 Warning | Java, Kotlin |
| [`TruffleFastPathRecursion`](#trufflefastpathrecursion) | 🟠 Warning | Java, Kotlin |
| [`TruffleUncachedOnFastPath`](#truffleuncachedonfastpath) | 🟠 Warning | Java, Kotlin |
| [`TruffleBoundaryExceptionPolicy`](#truffleboundaryexceptionpolicy) | 🔵 Suggestion | Java, Kotlin |
| [`TruffleSlowPathInline`](#truffleslowpathinline) | 🔵 Suggestion | Java, Kotlin |
| [`TruffleBytecodeSwitch`](#trufflebytecodeswitch) | 🔵 Suggestion | Java, Kotlin |
| [`TruffleCallWithoutLocation`](#trufflecallwithoutlocation) | 🔵 Suggestion (opt-in) | Java, Kotlin |
| [`TrufflePeConstantQueryIgnored`](#trufflepeconstantqueryignored) | 🔴 Error | Java, Kotlin |
| [`TruffleInlinedNodeTarget`](#truffleinlinednodetarget) | 🔴 Error | Java, Kotlin |
| **[Native Image](#native-image)** | | |
| [`TruffleHostValueInImageHeap`](#trufflehostvalueinimageheap) | 🔴 Error | Java, Kotlin |
| [`TruffleStaticContextState`](#trufflestaticcontextstate) | 🔴 Error | Java, Kotlin |
| [`TruffleBlockingInNode`](#truffleblockinginnode) | 🔴 Error | Java, Kotlin |
| [`TruffleFieldUpdaterConstant`](#trufflefieldupdaterconstant) | 🟠 Warning | Java, Kotlin |
| [`TruffleRestrictedApi`](#trufflerestrictedapi) | 🟠 Warning | Java, Kotlin |
| [`TruffleRuntimeInitConstant`](#truffleruntimeinitconstant) | 🟠 Warning | Java, Kotlin |
| [`TruffleBuildTimeMutableStatic`](#trufflebuildtimemutablestatic) | 🟠 Warning | Java, Kotlin |
| **[API hygiene](#api-hygiene)** | | |
| [`TruffleHostInterop`](#trufflehostinterop) | 🔴 Error | Java, Kotlin |
| [`TruffleStackfulException`](#trufflestackfulexception) | 🔴 Error | Java, Kotlin |
| [`TruffleForbiddenCollection`](#truffleforbiddencollection) | 🔴 Error | Java, Kotlin |
| [`TruffleDeclaredType`](#truffledeclaredtype) | 🟠 Warning | Java, Kotlin |
| [`TruffleDeprecatedApi`](#truffledeprecatedapi) | 🟠 Warning | Java, Kotlin |
| [`TruffleDslSuppressions`](#truffledslsuppressions) | 🔴 Error | Java, Kotlin |
| [`TruffleLegacyProfile`](#trufflelegacyprofile) | 🟠 Warning | Java, Kotlin |
| [`TruffleExecuteNamedHelper`](#truffleexecutenamedhelper) | 🟠 Warning | Java, Kotlin |
| [`TruffleInteropSizeNarrowing`](#truffleinteropsizenarrowing) | 🟠 Warning | Java, Kotlin |
| [`TruffleSystemPropertyOption`](#trufflesystempropertyoption) | 🟠 Warning | Java, Kotlin |
| **[Kotlin only](#kotlin-only)** | | |
| [`TruffleKotlinNodeHazards`](#trufflekotlinnodehazards) | 🔴 Error | Kotlin |
| [`TruffleAnalysisError`](#truffleanalysiserror) | 🔴 Error | Kotlin |

### Node trees

---

#### `TruffleNodeChildren`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Flags node state that isn't adopted:

- a non-final node (or node-interface) field without `@Child`;
- a node array without `@Children`;
- collections or nested arrays of nodes;
- nodes captured by anonymous or local node classes.

An unadopted node isn't part of the tree. Partial evaluation can't treat it as a constant, and passing the frame into
it aborts compilation. `final` and `RootNode`-typed fields are references to nodes owned elsewhere, and are exempt.

---

#### `TruffleChildWriteWithoutInsert`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Assigning a node to a `@Child` field or a `@Children` element after construction without `insert(…)`. The node gets no
parent, so `getRootNode()`, `replace` and DSL-generated code misbehave.

---

#### `TruffleChildrenLoop`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Flags:

- a loop over `@Children` without `@ExplodeLoop`, which leaves every `children[i].execute` a virtual call;
- any loop of an `@ExplodeLoop` method (the annotation covers them all) bounded by a parameter or local that isn't
  asserted with `partialEvaluationConstant`, which can explode without bound;
- `MERGE_EXPLODE` without `CompilerDirectives.mergeExplodeKey`, which 25.5 requires;
- loops of a `MERGE_EXPLODE` method besides its dispatch loop. Move them to their own method with the kind they need,
  or mark a small helper `@CompilerDirectives.EarlyInline` (25.1+) to let it join the caller's explosion.

---

#### `TruffleNonConstantNodeState`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

An `Assumption`, profile, `CallTarget`, `Shape` or `FrameDescriptor` field in a node that's neither `final` nor
`@CompilationFinal`, or a static profile. Partial evaluation only folds final, `@CompilationFinal`, `@Child` and
`@Children` fields, so anything else is a real load and a real branch. A static profile is shared by every node and
profiles nothing.

---

#### `TruffleMutableNodeField`

🟠 **Warning (opt-in)** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Off in the profiles; enable it with `-Xep:TruffleMutableNodeField:WARN` or `active: true`. Many nodes keep a counter
or a lazily built cache in a plain field on purpose, so expect to mark some fields.

**When it applies.** A node class has instance fields that aren't children or speculation state.

**What goes wrong.** A field is none of `final`, `@CompilationFinal`, `@Child`, `@Children`; or it's a `final` array
without `@CompilationFinal(dimensions = …)`, reported at suggestion level (an Error Prone note), unless a method
writes its elements, which is reported like a mutable field.

**Why it matters.** Partial evaluation folds only final, `@CompilationFinal`, `@Child` and `@Children` fields: anything
else is a memory load on every execution, and array elements without `dimensions` never fold. A node is also shared
by every activation and, with shared contexts, by every context: invocation state stored in it (a scratch array, an
intermediate result) breaks under reentrancy and concurrency.

**How to fix it.** Keep per-execution state in locals or the frame. Annotate state that settles after
specialization (`@CompilationFinal`, `dimensions` for fixed arrays). Mark a field that is mutable on purpose with an
annotation listed in `mutablenode.marker`. Node-typed fields are `TruffleNodeChildren`'s and speculation types
`TruffleNonConstantNodeState`'s, so this rule leaves them alone.

Upstream: [`TR-EXECUTION-STATE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-invocation-state-out-of-shared-ast-nodes--tr-execution-state)

### Compilation and deoptimization

---

#### `TruffleCompilationFinalDimensions`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`@CompilationFinal` on an array without `dimensions`. Omitted, it defaults to the array's full depth, so every element
is folded as a constant, and elements written later leave stale compiled code. State the depth you mean. It honors the
DSL's own `VerifyCompilationFinal` suppression key.

---

#### `TruffleCompilationFinalWrite`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A write to a node's `@CompilationFinal` field (or an element within its `dimensions`) outside construction, not
preceded by `transferToInterpreterAndInvalidate()` or `Assumption.invalidate()`, and not in a `catch
(SlowPathException …)` handler. Compiled code folded the old value. A plain `transferToInterpreter()` deoptimizes but
doesn't invalidate. Fields of non-node objects fold only through a constant receiver and aren't checked;
`cfwrite.owners` adds types whose instances are constants.

---

#### `TruffleMissingBoundary`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

In compiled code, flags:

- calls on Native Image's runtime-compilation blocklist: collection interfaces, `HashMap`, `BigInteger`, functional
  interfaces, `Object.toString`, `String.format`, `valueOf`, `indexOf` and others;
- regex, streams, reflection and printing;
- non-constant string concatenation or interpolation.

The image build fails when blocklisted methods are reachable from runtime-compiled code. Call them from the narrowest
`@TruffleBoundary` that covers the call, a small helper rather than the whole method, so the surrounding code stays
visible to partial evaluation. The list mirrors `TruffleFeature`'s blocklist, less its temporary allowlist (`List.get`,
`Iterator.next`, …).

---

#### `TruffleSkippedException`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Throwing `IllegalArgumentException`, `IllegalStateException`, `ArithmeticException`, `IndexOutOfBoundsException`,
`ClassCastException` and the like in compiled code, including through Kotlin's `require`, `check` and `error`. Graal
never handles these in compiled code: throwing one always deoptimizes and invalidates. Throw a guest error
(`AbstractTruffleException`), or transfer to the interpreter first. `SlowPathException` and `UnexpectedResultException`,
Truffle's deliberate re-specialization and typed-read handoffs, aren't reported.

---

#### `TruffleDeoptLoop`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`transferToInterpreterAndInvalidate()` followed only by a `throw` or a plain `return`, an unbounded
`@CompilationFinal` value cache (`if (cached != v) { invalidate; cached = v; }`), or lazy initialization of a field of
a non-node object behind an invalidation (`if (obj.field == null) { invalidate; … }`). Nothing changes for the
compiled code, so it invalidates again: for the lazy field, once per new object. Since 25.0 the runtime detects these cycles and stops compiling the call target (see
[`DeoptCyclePatterns.md`](https://github.com/elide-dev/graal/blob/gvm-elide-25.5.5-elide.28/truffle/docs/DeoptCyclePatterns.md)).

---

#### `TruffleGenericCatch`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`catch (Throwable | Exception | RuntimeException | Error | StackOverflowError)` in compiled code that doesn't let
`ControlFlowException` and `AbstractTruffleException` through. It swallows returns, breaks, guest errors and
cancellation. An earlier clause that catches them, or rethrows a supertype of both (`catch (RuntimeException e) {
throw e; }`), counts.

---

#### `TruffleFrameEscape`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A `VirtualFrame` stored in a field, or captured by a lambda (in Kotlin, a non-inline one) or an inner class. An escaping
frame aborts partial evaluation. It also flags `getFrame(READ_WRITE | MATERIALIZE)` stack walks in nodes, which force
materialization and pin virtual threads in Elide's GraalVM.

---

#### `TruffleGuestLoop`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A loop in a node that executes child nodes without `LoopNode`/`RepeatingNode`, `TruffleSafepoint.poll` or OSR polling.
It gets no on-stack replacement and no loop-count profiling, and safepoints can't interrupt it.

---

#### `TruffleFastPathRecursion`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Direct self-recursion in compiled code. Partial evaluation can't inline recursion, and host inlining only takes the
first level. Recurse through the AST, or behind a boundary.

---

#### `TruffleUncachedOnFastPath`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`getUncached()` or a direct `CallTarget.call` in compiled code. Uncached variants never specialize, and a direct call
gets no inlining or splitting. Use `@Cached` nodes and `DirectCallNode`/`IndirectCallNode`.

---

#### `TruffleBoundaryExceptionPolicy`

🔵 **Suggestion** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A `@TruffleBoundary` method that throws guest exceptions without `transferToInterpreterOnException = false`. By default
the first exception out of a boundary deoptimizes the caller.

---

#### `TruffleSlowPathInline`

🔵 **Suggestion** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Message building after `transferToInterpreter*()` in a node method. It never runs compiled, but host compilation still
inlines it into the interpreter and grows the image. Move it to a separate method.

---

#### `TruffleBytecodeSwitch`

🔵 **Suggestion** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A loop that switches over elements of a `@CompilationFinal` array, without
`@HostCompilerDirectives.BytecodeInterpreterSwitch`. Host compilation optimizes annotated dispatch loops for the native
image. `@TruffleBoundary` methods and fully exploded loops (`@ExplodeLoop` other than `MERGE_EXPLODE`) aren't dispatch
loops and aren't reported.

---

#### `TruffleCallWithoutLocation`

🔵 **Suggestion (opt-in)** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Off in the profiles; enable it with `-Xep:TruffleCallWithoutLocation:WARN` or `active: true`.

**When it applies.** Code outside compiled code (a boundary, a slow path, an uncached path) calls a `CallTarget`
while a node is in scope: `this` in a node's instance method, or a `Node` parameter.

**What goes wrong.** It calls `target.call(arguments…)`, the overload without a node.

**Why it matters.** The runtime doesn't learn which node made the call, so stack traces, source locations and the
node the callee sees as current are wrong, and a guest exception can carry the wrong location.

**How to fix it.** Pass the node: `target.call(node, arguments…)`. Static helpers with no node in scope aren't
reported. In compiled code, `TruffleUncachedOnFastPath` reports the call instead.

---

#### `TrufflePeConstantQueryIgnored`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code relies on a value folding to a constant during partial evaluation: an operation kind, an
index, metadata.

**What goes wrong.** `CompilerDirectives.isPartialEvaluationConstant(value)` is called as a statement and its result
discarded, as if it asserted or requested constancy.

**Why it matters.** The directive only asks whether the compiler sees a constant. Ignoring the answer establishes
nothing, so the code silently compiles to a generic path when the value doesn't fold.

**How to fix it.** Use `CompilerAsserts.partialEvaluationConstant(value)` where compilation requires the value to
fold (it fails compilation otherwise), and make the owning metadata foldable first. Or branch on the query's result.

Upstream: [`TR-PE-ASSERTIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#assert-required-partial-evaluation-constants-instead-of-ignoring-a-query--tr-pe-assertions)

---

#### `TruffleInlinedNodeTarget`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A DSL specialization or exported message uses an inlined profile (`Inlined*Profile`) or an
inlined node.

**What goes wrong.** Java `this` is passed as the helper's node argument.

**Why it matters.** The node argument tells an inlined helper where its state lives, not just a source location. The
DSL can place that state in generated specialization data rather than the enclosing node, so `this` reads and
writes the wrong storage.

**How to fix it.** Bind the node (`@Bind Node node`) and pass that; in an inlined node, forward its own `Node`
parameter. Only helpers known to be inlined are checked: `Inlined*Profile` receivers, `@Cached(inline = true)`
parameters, and `@Cached` parameters whose type is `@GenerateInline(inlineByDefault = true)`.

Upstream: [`TR-INLINING-TARGET`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#pass-the-actual-storage-node-to-inlined-helpers--tr-inlining-target)

### Native Image

---

#### `TruffleHostValueInImageHeap`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A static initializer of a build-time-initialized class that reads build-host state: environment variables, system
properties, clocks, locale, CPU count or randomness. It also flags creating a `Random`, a `Thread` or a stream there.
The check follows one hop into constructors and methods in the same file. Native Image runs that initializer on the
build machine and freezes the result into the image heap.

Suppress it, or list the call under `hostvalue.allow` (`Type#method` entries), only where the build machine's value is
the one the image must carry: a build-time `ServiceLoader.load(…)` that seals the backends linked into the image, or a
host property that equals the target's, since `native-image` builds for the platform it runs on (`os.name`,
`os.arch`, `line.separator`). Home and working directories, environment variables, clocks, randomness and machine
sizes never qualify.

---

#### `TruffleStaticContextState`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A static field, or a Kotlin `object`, companion or top-level property, holding `Env`, `TruffleContext`, the language, a
`CallTarget`, an adoptable node, a `Thread` or a `ThreadLocal`. Statics are shared across contexts and engines, frozen
into the image heap, and break context pre-initialization. Use `ContextReference`, `LanguageReference`,
`ContextLocal`/`ContextThreadLocal`, or an `UnadoptableNode`. A field initialized with `getUncached()` holds a shared,
unadoptable singleton and is exempt.

---

#### `TruffleBlockingInNode`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`synchronized`, locks, `withLock`, `ThreadLocal`, `sleep`, `join`, `park`, `await` or `Future.get` in compiled code.
Lock methods are on the runtime-compilation blocklist, and blocking stalls safepoints. Put it behind a boundary, and use
`TruffleSafepoint.setBlocked` for guest-visible blocking.

---

#### `TruffleFieldUpdaterConstant`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`Atomic*FieldUpdater.newUpdater` or an `Unsafe` offset that doesn't directly initialize a `static final` field. Native
Image recomputes offsets only in that shape; anything else bakes in the build JVM's offset.

---

#### `TruffleRestrictedApi`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A project keeps some APIs to a few reviewed classes, or out of language code or compiled code
altogether. Each restriction is a named group in the policy (`restricted.<group>`): the APIs, where the group applies
(`.scope`: `packages`, the `.packages` list defaulting to `language.scope`; or `compiled`), the classes or packages
allowed to use them (`.allow`), annotations that exempt a declaration (`.marker`), and the message.

**What goes wrong.** Code outside the allowed places calls, constructs, reads or overrides a restricted API. Shipped
groups:

- `hostservice`, in `language.scope` packages: `java.io.File`, `Files`, `Paths`, `Path.of`, `System.getenv`,
  `System.out`/`err`/`in`, `System.exit`, `Runtime.exec`, `ProcessBuilder`, `new Thread`;
- `segment`, in compiled code: `MemorySegment` `get`/`set`/`getAtIndex`/`setAtIndex`, and accesses through
  `VarHandle`s created by `MemoryLayout`/`ValueLayout`;
- `reflection`, `unsafe`, `finalization` and `unordered` (hash-ordered collection construction): empty, with the
  suggested lists in the default policy's comments.

**Why it matters.** Host services that bypass the `TruffleLanguage.Env` escape the embedder's sandbox and I/O policy.
Native Image compiles segment accessors and layout handles through a generic method-handle path or virtual calls
(roughly 7 to 70 times slower than `byte[]` view handles in elide-dev/graal#250). Reflection needs reachability
metadata, `Unsafe` needs offsets Native Image recognizes, finalization runs outside any context, and hash order
changes between runs.

**How to fix it.** Use the `Env` equivalent: `getPublicTruffleFile` (or `getInternalTruffleFile` for language
resources), `getEnvironment`, `out`/`err`/`in`, `newProcessBuilder`, `newTruffleThreadBuilder`, and check
`isNativeAccessAllowed` before a native backend. In compiled code, use word operations or `byte[]` view handles, or
a boundary. Otherwise move the use into an allowed class, or mark the declaration.

Upstream: [`TR-FILE-PRIVILEGES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#match-file-access-to-the-operations-resource-authority--tr-file-privileges), [`TR-ENV-CAPABILITIES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#derive-host-service-availability-from-the-environment-grant--tr-env-capabilities), [`TR-NATIVE-PERMISSIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#honor-native-access-permission-when-selecting-a-backend--tr-native-permissions)

---

#### `TruffleRuntimeInitConstant`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Active only when the policy says how classes initialize (`classinit.native-image`, `classinit.buildtime` or
`classinit.runtime`).

**When it applies.** A class holds a `static final` memory layout (`MemoryLayout`, `ValueLayout`) or `VarHandle`
(the `layoutinit` policy list), and the image is built with Native Image.

**What goes wrong.** The class initializes at run time: no `--initialize-at-build-time` entry covers it.

**Why it matters.** The constant isn't in the image heap, so Native Image can't fold it, and every access goes
through the generic method-handle path. elide-dev/graal#250 measured a segment walk at 260 ms with a run-time
initialized holder, against 28 ms initialized at build time.

**How to fix it.** Initialize the holder class at build time (`--initialize-at-build-time=…` in
`native-image.properties`), and keep its static initializer free of build-host state (see
`TruffleHostValueInImageHeap`).

---

#### `TruffleBuildTimeMutableStatic`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Active only when the policy says which classes initialize at build time (`classinit.native-image` or
`classinit.buildtime`).

**When it applies.** A class that Native Image initializes at build time has static fields.

**What goes wrong.** A static field is mutable state: non-final (a Kotlin static `var`), or final but holding a
mutable collection (a concrete collection type, or a `new` collection; Kotlin `MutableCollection`/`MutableMap`) or an
`Atomic*` (the `mutablestatic` list). A static `ThreadLocal` is [`TruffleStaticContextState`](#trufflestaticcontextstate)'s
finding.

**Why it matters.** The static initializer runs on the build machine and its result is frozen into the image heap.
That state is then shared by every context and every run of the image, and whatever it held at build time ships.

**How to fix it.** Make it immutable (`List.of`, `Map.of`, unmodifiable views), keep the state in the context
(`ContextLocal` or the context object), or initialize the class at run time. A field kept mutable on purpose takes a
`mutablestatic.marker` annotation. Arrays aren't reported: most static arrays are lookup tables.

### API hygiene

---

#### `TruffleHostInterop`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Each reference to an `org.graalvm.polyglot` type in guest-implementation packages (`hostinterop.scope`, which defaults
to `language.scope`). The embedding API is for hosts; guest code should use `InteropLibrary` and `@ExportLibrary`.
Imports aren't reported, so a reviewed crossing can be suppressed on its own method. `SandboxPolicy` and
`ByteSequence` are allowed.

---

#### `TruffleStackfulException`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

In compiled code: a JDK exception created with a stack trace, a project exception type whose constructor reaches one
without opting out, or Kotlin's `require`, `check`, `error` or `TODO`. Filling in a stack trace walks the stack and is
blocklisted for compiled code. Override `fillInStackTrace`, pass `writableStackTrace = false`, or extend a Truffle
exception type. Host-side code keeps its stack traces; `stackful.scope=all` reports creations everywhere and project
exception types at their declaration, as 0.1 did. Test sources are excluded by default.

---

#### `TruffleForbiddenCollection`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`LinkedList`, `Vector`, `Hashtable`, `Stack` or `StringBuffer`. Each chases pointers or takes a lock on every operation,
and all are blocklisted for compiled code.

---

#### `TruffleDeclaredType`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`TruffleObject` as the declared type of a field, parameter, local or return value. Interop dispatches on `Object`, so
the marker type only adds casts and type checks. GraalPy enforces the same.

---

#### `TruffleDeprecatedApi`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Uses of deprecated Truffle and GraalVM API, with the migration path when the policy has one: `DynamicObjectLibrary` →
`DynamicObject.GetNode`/`PutNode`, `Env.createThread` → `newTruffleThreadBuilder`, and so on.

---

#### `TruffleDslSuppressions`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

`@SuppressWarnings("truffle")` or `("all")` in Truffle code. The DSL's warnings are performance and footprint findings;
suppress the specific `truffle-*` key instead.

---

#### `TruffleLegacyProfile`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

A `BranchProfile`, `ConditionProfile` or similar field in a DSL node. Inlined profiles (`@Cached Inlined*Profile` with
`@Bind Node`) live in the node's state bits, cutting footprint and image size.

---

#### `TruffleExecuteNamedHelper`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A node whose dispatch the Truffle DSL generates (it declares `@Specialization` or `@Fallback`
methods) has helper methods.

**What goes wrong.** A `@Specialization` is named `execute…`, or a concrete helper that generated code can override
(not private, static or final; in Kotlin, `open`) is named `execute…`.

**Why it matters.** The DSL recognizes execute methods by their prefix and signature, not by the role you intended. A
generated override can route the helper through specialization dispatch instead of running its body.

**How to fix it.** Give helpers and specializations non-execute names (`incrementValue`, `doValue`), and keep
`execute*` for the entry points the DSL generates.

Upstream: [`TR-DSL-EXECUTE-ENTRIES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-ordinary-helpers-separate-from-dsl-execute-entries--tr-dsl-execute-entries)

---

#### `TruffleInteropSizeNarrowing`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code checks a range against a foreign array, buffer or hash through `InteropLibrary`.

**What goes wrong.** `getArraySize`, `getBufferSize` or `getHashSize` is narrowed straight to `int` (or a smaller
type): `(int) arrays.getArraySize(receiver)`, `.toInt()` in Kotlin.

**Why it matters.** These sizes are `long`, and a valid foreign object can exceed the guest's `int` length. Narrowing
before the bounds check wraps the size and changes which ranges are accepted.

**How to fix it.** Keep the size and index arithmetic in `long` for validation; apply a guest-specific cap or checked
conversion (`Math.toIntExact`) only at an API that needs an `int`.

Upstream: [`TR-INTEROP-ARRAY-SIZE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-foreign-sizes-and-centralize-trait-selection--tr-interop-array-size)

---

#### `TruffleSystemPropertyOption`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Active only when `language.scope` (or `sysprop.scope`) lists the project's language packages.

**When it applies.** A language exposes a setting that callers choose when they create a context.

**What goes wrong.** The setting is read from a system property or the environment (`System.getProperty`, `getenv`,
`Boolean.getBoolean`, `Integer.getInteger`, `Long.getLong`) into a static: in a static initializer, or assigned to a
static field.

**Why it matters.** Callers can't discover the setting through the language's option descriptors, and two contexts
can't choose different values. Under build-time initialization the build machine's value is frozen in as well.

**How to fix it.** Declare an `OptionKey` with `@Option`, return the generated descriptors from
`getOptionDescriptors()`, and read the typed value from `Env.getOptions()` into context-owned state. The calls are the
`sysprop` policy list.

Upstream: [`TR-ENV-OPTIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#read-user-configuration-through-declared-language-options--tr-env-options)

### Kotlin only

---

#### `TruffleKotlinNodeHazards`

🔴 **Error** · Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

In nodes, flags:

- delegated properties such as `by lazy`, which add an object, a lock and a lambda to each read;
- `@Child val`, a final field Truffle rejects;
- spread arguments in compiled code, which copy an array per call.

---

#### `TruffleAnalysisError`

🔴 **Error** · Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Sources detekt couldn't fully resolve. Unresolved code hides findings, so fix the classpath rather than trust a clean
report.

---

## Profiles

The shared settings live under [`profiles/`](profiles).

### JVM

- [`errorprone.args`](profiles/jvm/errorprone.args): every trufflecheck check at its default severity, NullAway in
  JSpecify mode, and `DefaultCharset`, `DefaultLocale` and `ClassInitializationDeadlock` as errors for build-time
  initialization.
- [`detekt.yaml`](profiles/jvm/detekt.yaml): bug-finding rules only, with no style or naming rules. `CouldBeSequence`
  is off, since sequences add calls that partial evaluation can't devirtualize.
- [`cpd.args`](profiles/jvm/cpd.args): PMD copy-paste detection.

> [!WARNING]
> The profile turns many checks on at `WARN`, including Error Prone's opt-in checks. Under `-Werror` (common in Bazel
> `javacopts`) every one of those becomes an error. Either drop or switch to `:OFF` the `:WARN` lines you aren't ready
> to enforce, or keep `-Werror` off for the pass that runs the profile.

> [!TIP]
> For Kotlin node modules, also consider kotlinc's `-Xno-param-assertions -Xno-call-assertions
> -Xno-receiver-assertions`. The `Intrinsics.check*` calls they remove sit on fast paths and throw stackful
> exceptions.

### Rust

[`lints.toml`](profiles/rust/lints.toml) (a `[workspace.lints]` block to paste into your workspace `Cargo.toml`),
[`clippy.toml`](profiles/rust/clippy.toml), [`deny.toml`](profiles/rust/deny.toml) and
[`rustfmt.toml`](profiles/rust/rustfmt.toml). They target code behind `extern "C"` or JNI in a native image, where a
panic aborts the whole process. So `unwrap`, `expect` and `panic!` are flagged outside tests, and process-global
operations (`exit`, `set_var`, panic hooks) are disallowed.

Cargo and cargo-deny can't include other files, so copy these into your workspace and add only repo-specific entries
(git forks, advisory ignores, duplicate `skip`s), each with a reason. Every member needs `[lints] workspace = true`,
and CI must run `cargo clippy -- -D warnings` for the `warn` levels to have any effect. To check a workspace against
the baseline as-is:

```sh
cargo deny --config third_party/trufflecheck/profiles/rust/deny.toml check
```

### TypeScript

- [`biome.base.json`](profiles/typescript/biome.base.json): lint-only correctness rules, with noisy ones at `warn`.
- [`biome.guest.json`](profiles/typescript/biome.guest.json): the base plus engine-shape rules for code that runs on
  GraalJS inside the runtime: no `delete`, `arguments`, `eval`, `with`, `__proto__`, sparse arrays or `var`.
- [`tsconfig.strict.json`](profiles/typescript/tsconfig.strict.json): the portable core;
  [`tsconfig.strictest.json`](profiles/typescript/tsconfig.strictest.json) adds `exactOptionalPropertyTypes` and
  `noPropertyAccessFromIndexSignature`; [`tsconfig.runtime.json`](profiles/typescript/tsconfig.runtime.json) adds
  module-emit settings for type-stripping runtimes.

```jsonc
// biome.json for tooling and libraries
{ "root": true, "extends": ["./third_party/trufflecheck/profiles/typescript/biome.base.json"] }
// biome.json in a directory of guest builtins
{ "extends": ["./third_party/trufflecheck/profiles/typescript/biome.guest.json"] }
// tsconfig.json
{ "extends": "./third_party/trufflecheck/profiles/typescript/tsconfig.runtime.json" }
```

Formatting stays per repository. The Biome profiles target Biome 2.6.7.

## Agent skill

[`truffle-language`](plugins/trufflecheck/skills/truffle-language/SKILL.md) is an [Agent Skill](https://agentskills.io)
that teaches coding agents the principles behind these rules, so they write Truffle code that passes them. Its
[rule reference](plugins/trufflecheck/skills/truffle-language/references/rules.md) is tested against the rule set.

**Claude Code plugin** (follows releases). Commit this to your project's `.claude/settings.json`, and teammates are
offered the plugin when they trust the folder:

```json
{
  "extraKnownMarketplaces": {
    "trufflecheck": { "source": { "source": "github", "repo": "elide-dev/trufflecheck" } }
  },
  "enabledPlugins": { "elide-dev@trufflecheck": true }
}
```

Or install it for yourself with `claude plugin marketplace add elide-dev/trufflecheck` and
`claude plugin install elide-dev@trufflecheck`. The skill loads as `elide-dev:truffle-language`. The plugin's version
is bumped with each trufflecheck release, and installs update to it: turn on auto-update for the marketplace under
`/plugin` → Marketplaces, or run `claude plugin marketplace update trufflecheck`.

**Submodule** (updates with the submodule; any Agent Skills client). Link the skill into your project and commit
the link:

```sh
third_party/trufflecheck/scripts/install-skill.sh            # .claude/skills/truffle-language
third_party/trufflecheck/scripts/install-skill.sh --agents   # also .agents/skills/truffle-language
```

## Develop

```sh
mise install     # pinned Elide
mise run build   # elide build → <member>/.dev/artifacts/jar/*.jar
mise run test    # build, then run javac + Error Prone and detekt over the tests/ fixtures
```

Fixtures mark each expected finding with `// expect: RuleName`, and the test fails on any missing or extra finding.
It also compiles the fixtures with the complete shipped Error Prone profile to make sure every flag loads.
`tests/smoke.sh` needs JDK 21+ and curl, and caches its pinned analyzer JARs in `$TRUFFLECHECK_CACHE`.

Releases are automated. Commits on `main` follow
[Conventional Commits](https://www.conventionalcommits.org/), and Release Please keeps a release pull request open.
Merging it tags the release, updates `CHANGELOG.md` and the versions above, and publishes to maven.elide.dev and
GitHub releases.

## License

Licensed under [Apache-2.0](LICENSE-APACHE) or [MIT](LICENSE-MIT), at your option.
