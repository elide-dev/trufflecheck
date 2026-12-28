<img src=".github/assets/readme-banner.jpg" alt="trufflecheck: static analysis rules and agent guidance for Truffle" width="100%">

[![CI](https://github.com/elide-dev/trufflecheck/actions/workflows/ci.yml/badge.svg)](https://github.com/elide-dev/trufflecheck/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/elide-dev/trufflecheck)](https://github.com/elide-dev/trufflecheck/releases)
[![Maven: maven.elide.dev](https://img.shields.io/badge/maven-maven.elide.dev-8A2BE2)](https://maven.elide.dev)
[![License: Apache-2.0 or MIT](https://img.shields.io/badge/license-Apache--2.0%20OR%20MIT-blue)](#license)

Static analysis rules and strictness profiles for
[Truffle](https://www.graalvm.org/latest/graalvm-as-a-platform/language-implementation-framework/) languages that ship
as **GraalVM Native Image** (SubstrateVM) binaries.

[Get it](#get-it) · [Use the rules](#use-the-rules) · [Upgrading from 0.1.x](#upgrading-from-01x) ·
[Rule catalog](#rule-catalog) · [Profiles](#profiles) ·
[Develop](#develop)

---

- **Rules:** 41 Error Prone checks for Java and a matching detekt rule set for Kotlin. They catch partial-evaluation,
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
val trufflecheck = "0.2.0" // x-release-please-version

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
  <trufflecheck.version>0.2.0</trufflecheck.version> <!-- x-release-please-version -->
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
TRUFFLECHECK = "0.2.0"  # x-release-please-version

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
version=0.2.0  # x-release-please-version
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

| Rule | Prefix |
| :--- | :--- |
| `TruffleNodeChildren` | `children` |
| `TruffleChildWriteWithoutInsert` | `insert` |
| `TruffleChildrenLoop` | `loop` |
| `TruffleNonConstantNodeState` | `nodestate` |
| `TruffleCompilationFinalDimensions` | `compilationfinal` |
| `TruffleCompilationFinalWrite` | `cfwrite` |
| `TruffleMissingBoundary` | `boundary` |
| `TruffleSkippedException` | `skipped` |
| `TruffleDeoptLoop` | `deopt` |
| `TruffleGenericCatch` | `catch` |
| `TruffleFrameEscape` | `frame` |
| `TruffleGuestLoop` | `guestloop` |
| `TruffleFastPathRecursion` | `recursion` |
| `TruffleUncachedOnFastPath` | `uncached` |
| `TruffleBoundaryExceptionPolicy` | `boundaryexception` |
| `TruffleSlowPathInline` | `slowpath` |
| `TruffleBytecodeSwitch` | `bytecodeswitch` |
| `TruffleHostValueInImageHeap` | `hostvalue` |
| `TruffleStaticContextState` | `contextstate` |
| `TruffleBlockingInNode` | `blocking` |
| `TruffleFieldUpdaterConstant` | `updater` |
| `TruffleHostInterop` | `hostinterop` |
| `TruffleStackfulException` | `stackful` |
| `TruffleForbiddenCollection` | `collections` |
| `TruffleDeclaredType` | `declaredtypes` |
| `TruffleDeprecatedApi` | `deprecated` |
| `TruffleDslSuppressions` | `suppressions` |
| `TruffleLegacyProfile` | `legacyprofile` |
| `TruffleKotlinNodeHazards` | `kotlinnode` |
| `TruffleMutableNodeField` | `mutablenode` |
| `TruffleBuildTimeMutableStatic` | `mutablestatic` |
| `TruffleRuntimeInitConstant` | `layoutinit` |
| `TruffleCallWithoutLocation` | `calllocation` |
| `TruffleRestrictedApi` | `restricted` |
| `TruffleSystemPropertyOption` | `sysprop` |
| `TruffleInteropSizeNarrowing` | `interopsize` |
| `TruffleExecuteNamedHelper` | `executehelper` |
| `TruffleInlinedNodeTarget` | `inlinetarget` |
| `TrufflePeConstantQueryIgnored` | `peconstant` |
| `TruffleHostClassLoaderBypass` | `hostclassloader` |
| `TruffleDataSessionScope` | `truffledatasession` |
| `TruffleDataTapeEscape` | `truffledatatape` |

Keys shared by several rules: `language.scope` (the language packages scoped rules default to), `compiled.metadata`,
`compiled.follow` and `compiled.never` (the compiled-code predicate), `cfwrite.owners` (`TruffleCompilationFinalWrite` and `TruffleDeoptLoop`),
`stackful.kotlin` (`TruffleStackfulException` and `TruffleSkippedException`), and the `classinit.*` lists.

</details>

> [!TIP]
> Every default, including the call lists behind each rule, is in
> [`policy.properties`](policy/src/main/resources/META-INF/trufflecheck/policy.properties). Any rule can also skip
> paths with `<rule>.exclude=<regex>`.

## Upgrading from 0.1.x

Defaults changed to cut false positives; most findings that disappear were on code partial evaluation never reaches.
Where a key restores the old behavior, it's given.

**Changed defaults**

| What changed | 0.1 behavior back |
| :--- | :--- |
| `TruffleStackfulException` reports creations in compiled code only, including project exception types created there; the declaration-site finding for project types is only reported under `all`. | `stackful.scope=all` |
| `TruffleSkippedException` no longer reports `SlowPathException` and `UnexpectedResultException`. | `skipped+=com.oracle.truffle.api.nodes.SlowPathException,com.oracle.truffle.api.nodes.UnexpectedResultException` |
| Compiled code excludes constructors, overrides of metadata methods (`toString`, `getName`, `getQualifiedName`, `getDebugProperties`, `getDescription`), and `catch (SlowPathException …)` handlers. | `compiled.metadata=` (constructors and handlers have no key) |
| `TruffleCompilationFinalWrite` checks only fields of nodes, and accepts writes in `catch (SlowPathException …)` handlers. | `cfwrite.owners=java.lang.Object` |
| `TruffleStaticContextState` accepts a static field initialized with `getUncached()`. | none |
| `TruffleBytecodeSwitch` skips `@TruffleBoundary` methods and `@ExplodeLoop` methods other than `MERGE_EXPLODE`. | none |
| `TruffleGenericCatch` accepts an earlier rethrowing clause for a supertype of both pass-through types. | none |
| `TruffleChildrenLoop` checks `while`/`do` loops of `@ExplodeLoop` methods too, reports extra loops in a `MERGE_EXPLODE` method, and no longer holds the keyed dispatch loop to a constant bound. | none |
| `TruffleDeoptLoop` reports lazy initialization of non-node fields behind an invalidation, and no longer reports `if (field == null) { invalidate; field = … }` on a node. | none |
| Compiled code also covers same-file helpers that compiled methods call through static, private or final calls, so compiled-code rules now report in those helpers. | `compiled.follow=off` |
| `hostinterop.scope`, when unset, is `language.scope`. | set `hostinterop.scope` |
| Default messages say what goes wrong, why, and how to fix it. | none |

**New rules**

| Rule | Profile | Scope |
| :--- | :--- | :--- |
| `TrufflePeConstantQueryIgnored` | 🔴 Error | everywhere |
| `TruffleInlinedNodeTarget` | 🔴 Error | DSL specializations, exported messages |
| `TruffleExecuteNamedHelper` | 🟠 Warning | DSL nodes |
| `TruffleInteropSizeNarrowing` | 🟠 Warning | everywhere |
| `TruffleSystemPropertyOption` | 🟠 Warning | `language.scope` (inactive while empty) |
| `TruffleRestrictedApi` | 🟠 Warning | `hostservice`: `language.scope` (inactive while empty); `segment`: compiled code |
| `TruffleRuntimeInitConstant` | 🟠 Warning | only with `classinit.*` configured |
| `TruffleBuildTimeMutableStatic` | 🟠 Warning | only with `classinit.*` configured |
| `TruffleCallWithoutLocation` | off (opt-in) | outside compiled code |
| `TruffleMutableNodeField` | off (opt-in) | nodes |

Turn a new rule off with `-Xep:<Rule>:OFF` or `active: false` while you work through its findings.

**New policy keys:** `language.scope`, `stackful.scope`, `compiled.metadata`, `compiled.follow`, `compiled.never`,
`cfwrite.owners`, `hostvalue.allow`, `sysprop`, `restricted.<group>` and its `.scope`, `.packages`, `.allow`, `.marker`,
`.handles` and `.message`, `layoutinit`, `mutablestatic` and `mutablestatic.marker`, `mutablenode.marker`. Keys can also
be passed as `-XepOpt:Trufflecheck:<key>=<value>`, rule names work as aliases for prefixes, and unknown keys are
reported on standard error.

## Rule catalog

Each rule is listed with its default severity and the languages it covers, in the form of the upstream
[Truffle language implementation guidelines](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md):
when it applies, what goes wrong, why it matters, and how to fix it, with the matching guideline codes (`TR-…`) where
one exists. Jump to a rule from the [index](#rule-index), or browse by category: [Node trees](#node-trees) ·
[Compilation and deoptimization](#compilation-and-deoptimization) · [Native Image](#native-image) ·
[API hygiene](#api-hygiene) · [Kotlin only](#kotlin-only).

> [!TIP]
> Rule names in `elide-dev/runtime` started as `Elide*`; Error Prone still accepts those names, including in
> `@SuppressWarnings`.

> [!IMPORTANT]
> Many rules apply only to **compiled code**, meaning code partial evaluation reaches: methods of a `Node` (static or
> not, including Kotlin companions), `@ExportMessage` methods, and DSL `@Specialization`/`@Fallback` methods, plus the
> helpers they call in the same source file through calls that can't dispatch elsewhere (static, private or final
> methods, methods of final classes; in Kotlin, members that aren't `open`), from a compiled call site, up to 8 calls
> deep. Following starts from a node's instance methods, specializations and exported messages, not from its other
> static methods (in Kotlin, companion members), which are often factories that build the tree. `compiled.follow=off`
> stops following helpers, and classes annotated with a `compiled.never` annotation are never followed into. That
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
| [`TruffleDataSessionScope`](#truffledatasessionscope) | 🔴 Error | Java, Kotlin |
| [`TruffleDataTapeEscape`](#truffledatatapeescape) | 🔴 Error | Java, Kotlin |
| **[API hygiene](#api-hygiene)** | | |
| [`TruffleHostInterop`](#trufflehostinterop) | 🔴 Error | Java, Kotlin |
| [`TruffleHostClassLoaderBypass`](#trufflehostclassloaderbypass) | 🔴 Error | Java, Kotlin |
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

**When it applies.** A node holds other nodes that execute as part of it.

**What goes wrong.** The node state isn't adopted:

- a non-final node (or node-interface) field without `@Child`;
- a node array without `@Children`;
- collections or nested arrays of nodes;
- nodes captured by anonymous or local node classes.

**Why it matters.** An unadopted node isn't part of the tree. Partial evaluation can't treat it as a constant, and
passing the frame into it aborts compilation.

**How to fix it.** Annotate the field with `@Child`, or keep the nodes in a `@Children` array. `final` and
`RootNode`-typed fields are references to nodes owned elsewhere, and are exempt.

Upstream: [`TR-ADOPTION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-the-asts-parent-child-structure--tr-adoption)

---

#### `TruffleChildWriteWithoutInsert`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A node replaces or adds a child after construction.

**What goes wrong.** A node is assigned to a `@Child` field or a `@Children` element without `insert(…)`.

**Why it matters.** The node gets no parent, so `getRootNode()`, `replace` and DSL-generated code misbehave.

**How to fix it.** Assign through `insert`: `child = insert(next)`. Constructor assignments and assigning `null` aren't
reported.

Upstream: [`TR-ADOPTION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-the-asts-parent-child-structure--tr-adoption)

---

#### `TruffleChildrenLoop`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A node executes its `@Children` in a loop, or a method is annotated `@ExplodeLoop`.

**What goes wrong.** Reported:

- a loop over `@Children` without `@ExplodeLoop`;
- any loop of an `@ExplodeLoop` method (the annotation covers them all) bounded by a parameter or local that isn't
  asserted with `partialEvaluationConstant`;
- `MERGE_EXPLODE` without `CompilerDirectives.mergeExplodeKey`, which 25.5 requires;
- loops of a `MERGE_EXPLODE` method besides its dispatch loop.

**Why it matters.** Without explosion every `children[i].execute` stays a virtual call. Exploded over a bound partial
evaluation can't prove constant, a loop can explode without bound.

**How to fix it.** Annotate the method with `@ExplodeLoop` and bound its loops by constants (a `@Children final` array's
length, or a value asserted with `partialEvaluationConstant`). Move the other loops of a `MERGE_EXPLODE` method to their
own method with the kind they need, or mark a small helper `@CompilerDirectives.EarlyInline` (25.1+) to let it join the
caller's explosion.

Upstream: [`TR-LOOP-EXPLOSION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#scope-loop-explosion-to-the-intended-loops--tr-loop-explosion)

---

#### `TruffleNonConstantNodeState`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A node holds an `Assumption`, a profile, a `CallTarget`, a `Shape` or a `FrameDescriptor` in a
field.

**What goes wrong.** The field is neither `final` nor `@CompilationFinal`, or a profile field is static.

**Why it matters.** Partial evaluation only folds final, `@CompilationFinal`, `@Child` and `@Children` fields, so
anything else is a real load and a real branch. A static profile is shared by every node and profiles nothing.

**How to fix it.** Make the field `final`, or `@CompilationFinal` if it's set lazily (then see
`TruffleCompilationFinalWrite`). Give each node its own profile.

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

**When it applies.** A `@CompilationFinal` field holds an array.

**What goes wrong.** The annotation doesn't state `dimensions`.

**Why it matters.** Omitted, it defaults to the array's full depth, so every element is folded as a constant, and
elements written later leave stale compiled code.

**How to fix it.** State the depth you mean: `0` makes only the reference constant, `1` the elements of a
one-dimensional array. The rule honors the DSL's own `VerifyCompilationFinal` suppression key.

---

#### `TruffleCompilationFinalWrite`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code outside construction changes a node's `@CompilationFinal` field, or an element within its
`dimensions`.

**What goes wrong.** The write isn't preceded by `transferToInterpreterAndInvalidate()` or `Assumption.invalidate()`,
and isn't in a `catch (SlowPathException …)` handler. A plain `transferToInterpreter()` doesn't count.

**Why it matters.** Compiled code folded the old value. A plain `transferToInterpreter()` deoptimizes but doesn't
invalidate, so the stale constant stays in the compiled code.

**How to fix it.** Invalidate before the write, or hand the change to a `catch (SlowPathException …)` handler, whose
throw already deoptimized and invalidated. Fields of non-node objects fold only through a constant receiver and aren't
checked; `cfwrite.owners` adds types whose instances are constants.

Upstream: [`TR-COMPILATION-FINAL`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#invalidate-compiled-assumptions-before-changing-compilation-final-state--tr-compilation-final), [`TR-SLOW-PATH-EXCEPTIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#deoptimize-before-handing-off-interpreter-re-specialization--tr-slow-path-exceptions)

---

#### `TruffleMissingBoundary`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code calls into the JDK's large, virtual or allocation-heavy APIs.

**What goes wrong.** Reported in compiled code:

- calls on Native Image's runtime-compilation blocklist: collection interfaces, `HashMap`, `BigInteger`, functional
  interfaces, `Object.toString`, `String.format`, `valueOf`, `indexOf` and others;
- regex, streams, reflection and printing;
- non-constant string concatenation or interpolation.

**Why it matters.** The image build fails when blocklisted methods are reachable from runtime-compiled code.

**How to fix it.** Call them from the narrowest `@TruffleBoundary` that covers the call, a small helper rather than the
whole method, so the surrounding code stays visible to partial evaluation. The list mirrors `TruffleFeature`'s
blocklist, less its temporary allowlist (`List.get`, `Iterator.next`, …).

Upstream: [`TR-BOUNDARY-SCOPE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-boundaries-around-the-work-that-must-remain-opaque--tr-boundary-scope)

---

#### `TruffleSkippedException`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code reports a failure by throwing an exception.

**What goes wrong.** It throws `IllegalArgumentException`, `IllegalStateException`, `ArithmeticException`,
`IndexOutOfBoundsException`, `ClassCastException` and the like, including through Kotlin's `require`, `check` and
`error`.

**Why it matters.** Graal never handles these in compiled code: throwing one always deoptimizes and invalidates.

**How to fix it.** Throw a guest error (`AbstractTruffleException`), or transfer to the interpreter first.
`SlowPathException` and `UnexpectedResultException`, Truffle's deliberate re-specialization and typed-read handoffs,
aren't reported.

Upstream: [`TR-EXPECTED-GUEST-ERRORS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#report-specified-failures-through-the-guest-error-protocol--tr-expected-guest-errors)

---

#### `TruffleDeoptLoop`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code calls `transferToInterpreterAndInvalidate()` so that it can change state and
recompile.

**What goes wrong.** Reported:

- an invalidation followed only by a `throw` or a plain `return`;
- an unbounded `@CompilationFinal` value cache (`if (cached != v) { invalidate; cached = v; }`);
- lazy initialization of a field of a non-node object behind an invalidation
  (`if (obj.field == null) { invalidate; … }`).

**Why it matters.** Nothing changes for the compiled code, so it invalidates again: for the lazy field, once per new
object. Since 25.0 the runtime detects these cycles and stops compiling the call target (see
[`DeoptCyclePatterns.md`](https://github.com/elide-dev/graal/blob/gvm-elide-25.5.5-elide.28/truffle/docs/DeoptCyclePatterns.md)).

**How to fix it.** Record a state change (specialize, replace the node, set a generic flag) before leaving, and bound
caches. For a lazy field of a non-node object, invalidate only when the receiver is a partial-evaluation constant.

Upstream: [`TR-DEOPT-STABILITY`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#bound-invalidation-by-shared-code-state-not-by-each-new-object--tr-deopt-stability)

---

#### `TruffleGenericCatch`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code catches a broad type: `Throwable`, `Exception`, `RuntimeException`, `Error` or
`StackOverflowError`.

**What goes wrong.** The catch doesn't let `ControlFlowException` and `AbstractTruffleException` through.

**Why it matters.** It swallows returns, breaks, guest errors and cancellation.

**How to fix it.** Catch those two first and rethrow, rethrow the caught exception, or catch a specific type. An earlier
clause that catches them, or rethrows a supertype of both (`catch (RuntimeException e) { throw e; }`), counts.

---

#### `TruffleFrameEscape`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code handles a `VirtualFrame`, or a node walks the stack.

**What goes wrong.** A `VirtualFrame` is stored in a field, or captured by a lambda (in Kotlin, a non-inline one) or an
inner class. `getFrame(READ_WRITE | MATERIALIZE)` stack walks in nodes are reported too.

**Why it matters.** An escaping frame aborts partial evaluation. Materializing stack walks force materialization and pin
virtual threads in Elide's GraalVM.

**How to fix it.** Pass the frame down to child nodes as a parameter. Where a frame must outlive the call (closures,
generators), call `frame.materialize()` and store the `MaterializedFrame`.

---

#### `TruffleGuestLoop`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A node implements a guest loop: a Java loop that executes child nodes.

**What goes wrong.** The loop doesn't use `LoopNode`/`RepeatingNode`, and doesn't poll `TruffleSafepoint.poll` or OSR.

**Why it matters.** It gets no on-stack replacement and no loop-count profiling, and safepoints can't interrupt it.

**How to fix it.** Use a `LoopNode` with a `RepeatingNode`. If a hand-written loop is unavoidable, poll
`TruffleSafepoint.poll(this)` in the body. Loops that don't execute child nodes aren't reported.

Upstream: [`TR-SAFEPOINTS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#cooperate-during-long-running-and-blocking-work--tr-safepoints)

---

#### `TruffleFastPathRecursion`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A method reached by compiled code calls itself.

**What goes wrong.** Direct self-recursion in compiled code.

**Why it matters.** Partial evaluation can't inline recursion, and host inlining only takes the first level.

**How to fix it.** Recurse through the AST, or behind a boundary.

---

#### `TruffleUncachedOnFastPath`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code uses a library or helper node, or calls another call target.

**What goes wrong.** It uses `getUncached()`, or calls `CallTarget.call` directly.

**Why it matters.** Uncached variants never specialize, and a direct call gets no inlining or splitting.

**How to fix it.** Use `@Cached` nodes and `DirectCallNode`/`IndirectCallNode`.

Upstream: [`TR-UNCACHED-PE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-uncached-dispatch-off-guest-compilation-paths--tr-uncached-pe)

---

#### `TruffleBoundaryExceptionPolicy`

🔵 **Suggestion** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A `@TruffleBoundary` method throws guest exceptions.

**What goes wrong.** The boundary doesn't set `transferToInterpreterOnException = false`.

**Why it matters.** By default the first exception out of a boundary deoptimizes the caller.

**How to fix it.** Declare `@TruffleBoundary(transferToInterpreterOnException = false)`.

---

#### `TruffleSlowPathInline`

🔵 **Suggestion** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A node method leaves compiled code with `transferToInterpreter*()` and then builds an error.

**What goes wrong.** The message is built after the transfer in the node method itself.

**Why it matters.** It never runs compiled, but host compilation still inlines it into the interpreter and grows the
image.

**How to fix it.** Move it to a separate method.

---

#### `TruffleBytecodeSwitch`

🔵 **Suggestion** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A bytecode interpreter dispatches in a loop over a `@CompilationFinal` array.

**What goes wrong.** A loop that switches over elements of a `@CompilationFinal` array is in a method without
`@HostCompilerDirectives.BytecodeInterpreterSwitch`.

**Why it matters.** Host compilation optimizes annotated dispatch loops for the native image.

**How to fix it.** Annotate the dispatch method. `@TruffleBoundary` methods and fully exploded loops (`@ExplodeLoop`
other than `MERGE_EXPLODE`) aren't dispatch loops and aren't reported.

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

**When it applies.** A class is initialized at image build time, and its static initializer computes values.

**What goes wrong.** The initializer reads build-host state: environment variables, system properties, clocks, locale,
CPU count or randomness. Creating a `Random`, a `Thread` or a stream there is reported too. The check follows one hop
into constructors and methods in the same file.

**Why it matters.** Native Image runs that initializer on the build machine and freezes the result into the image heap.

**How to fix it.** Read the value lazily at run time, or initialize the class at run time.

Suppress it, or list the call under `hostvalue.allow` (`Type#method` entries), only where the build machine's value is
the one the image must carry: a build-time `ServiceLoader.load(…)` that seals the backends linked into the image, or a
host property that equals the target's, since `native-image` builds for the platform it runs on (`os.name`, `os.arch`,
`line.separator`). Home and working directories, environment variables, clocks, randomness and machine sizes never
qualify.

---

#### `TruffleStaticContextState`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Language code keeps context, language or execution state in static storage.

**What goes wrong.** A static field, or a Kotlin `object`, companion or top-level property, holds `Env`,
`TruffleContext`, the language, a `CallTarget`, an adoptable node, a `Thread` or a `ThreadLocal`.

**Why it matters.** Statics are shared across contexts and engines, frozen into the image heap, and break context
pre-initialization.

**How to fix it.** Use `ContextReference`, `LanguageReference`, `ContextLocal`/`ContextThreadLocal`, or an
`UnadoptableNode`. A field initialized with `getUncached()` holds a shared, unadoptable singleton and is exempt.

Upstream: [`TR-OWNERSHIP`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-context-owned-values-out-of-caches-shared-across-contexts--tr-ownership), [`TR-ADOPTION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-the-asts-parent-child-structure--tr-adoption)

---

#### `TruffleBlockingInNode`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code synchronizes with or waits for other threads.

**What goes wrong.** `synchronized`, locks, `withLock`, `ThreadLocal`, `sleep`, `join`, `park`, `await` or `Future.get`
in compiled code.

**Why it matters.** Lock methods are on the runtime-compilation blocklist, and blocking stalls safepoints.

**How to fix it.** Put it behind a boundary, and use `TruffleSafepoint.setBlocked` for guest-visible blocking.

Upstream: [`TR-SAFEPOINTS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#cooperate-during-long-running-and-blocking-work--tr-safepoints)

---

#### `TruffleFieldUpdaterConstant`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code creates an atomic field updater or computes an `Unsafe` field offset.

**What goes wrong.** `Atomic*FieldUpdater.newUpdater` or the `Unsafe` offset doesn't directly initialize a
`static final` field.

**Why it matters.** Native Image recomputes offsets only in that shape; anything else bakes in the build JVM's offset.

**How to fix it.** Assign it directly to a `static final` field.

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

---

#### `TruffleDataSessionScope`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code opens a native TruffleData session, stream, message or mapping (`JsonSession`, `CsvSession`,
`TapeSession`, `TapeStream`, `JsonMessage`, `CsvMapping`; the `truffledatasession` policy list).

**What goes wrong.** The resource is opened outside `try`-with-resources (`.use { … }` in Kotlin), isn't returned
directly from a factory helper, and isn't closed explicitly. Chained calls such as
`try (var msg = JsonSession.open().decode(bytes))` are reported too, because the intermediate `JsonSession` is never
closed.

**Why it matters.** Each session, stream or message owns off-heap native memory. Leaving one unclosed leaks native
arenas for the life of the process.

**How to fix it.** Open both the session and any decoded message in `try`-with-resources (`.use { … }` in Kotlin),
return the session directly from a dedicated factory helper, or close it in a `finally` block (or in `close()` when a
wrapper `AutoCloseable` owns the field).

---

#### `TruffleDataTapeEscape`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code reads borrowed `TapeValue` views inside a TruffleData `try`-with-resources block (`.use { … }`
in Kotlin) or a `TapeSession.with(…)` borrow callback.

**What goes wrong.** A borrowed `TapeValue` (or an array, collection or closure carrying one) escapes the scope:
returned from the block or callback, stored in a field or an outer local variable, added to an outer array, collection
or `AtomicReference`, or captured by a lambda or task that outlives the scope. Static `TapeValue` fields are reported
everywhere.

**Why it matters.** A borrowed `TapeValue` points directly into native session or message memory that `close()` (or the
end of `with(…)`) frees. Reading it after the scope ends accesses released native memory or fails closed-owner checks.

**How to fix it.** Materialize owned Java or Truffle values (`stringValue()`, `longValue()`, `TruffleString`) inside the
scope before returning, or call `snapshot()` to copy the tape onto the managed heap (`TapeSnapshot`) when the tree
itself must outlive the session.

### API hygiene

---

#### `TruffleHostInterop`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Guest-implementation code (packages in `hostinterop.scope`, which defaults to `language.scope`)
works with host or foreign values.

**What goes wrong.** It references an `org.graalvm.polyglot` type. Each reference is reported; imports aren't.

**Why it matters.** The embedding API is for hosts. Guest code that goes through it leaves the Truffle interop protocol.

**How to fix it.** Use `InteropLibrary` and `@ExportLibrary`. Because imports aren't reported, a reviewed crossing can
be suppressed on its own method. `SandboxPolicy` and `ByteSequence` are allowed.

Upstream: [`TR-SPI-INTEROP`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#use-the-interop-protocol-inside-guest-execution--tr-spi-interop)

---

#### `TruffleHostClassLoaderBypass`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

Active only when `language.scope` (or `hostclassloader.scope`) lists the project's language packages.

**When it applies.** Guest-implementation code resolves host or JDK classes.

**What goes wrong.** It calls `ClassLoader.getPlatformClassLoader()`, `ClassLoader.getSystemClassLoader()` or
`Class.forName(…)` directly (including method references), instead of going through `TruffleLanguage.Env`.

**Why it matters.** Direct class-loader and `Class.forName` lookups bypass `TruffleLanguage.Env`'s host-lookup
permission and class filter (`allowHostClassLookup`, `HostAccess.NONE`), exposing host and JDK classes in contexts that
forbade host access. Host embedder and CLI packages outside `language.scope` aren't reported.

**How to fix it.** Check `env.isHostLookupAllowed()` and resolve host symbols through `env.lookupHostSymbol(name)`.
Keep reviewed runtime-internal bindings in an allowlisted gateway class (`hostclassloader.allow`), mark them with a
`hostclassloader.marker` annotation, or gate them behind an explicit language option.

Upstream: [`TR-ENV-CAPABILITIES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#derive-host-service-availability-from-the-environment-grant--tr-env-capabilities)

---

#### `TruffleStackfulException`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Compiled code creates an exception.

**What goes wrong.** A JDK exception created with a stack trace, a project exception type whose constructor reaches one
without opting out, or Kotlin's `require`, `check`, `error` or `TODO`.

**Why it matters.** Filling in a stack trace walks the stack and is blocklisted for compiled code.

**How to fix it.** Override `fillInStackTrace`, pass `writableStackTrace = false`, or extend a Truffle exception type.
Host-side code keeps its stack traces; `stackful.scope=all` reports creations everywhere and project exception types at
their declaration, as 0.1 did. Test sources are excluded by default.

---

#### `TruffleForbiddenCollection`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code picks a collection or string buffer type.

**What goes wrong.** It uses `LinkedList`, `Vector`, `Hashtable`, `Stack` or `StringBuffer`.

**Why it matters.** Each chases pointers or takes a lock on every operation, and all are blocklisted for compiled code.

**How to fix it.** Use an array-backed collection (`ArrayList`, `ArrayDeque`) or `StringBuilder`.

---

#### `TruffleDeclaredType`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code declares the type of an interop value.

**What goes wrong.** `TruffleObject` is the declared type of a field, parameter, local or return value.

**Why it matters.** Interop dispatches on `Object`, so the marker type only adds casts and type checks. GraalPy enforces
the same.

**How to fix it.** Declare `Object`, or the concrete class. Implementing `TruffleObject` on a class is fine.

---

#### `TruffleDeprecatedApi`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Code calls Truffle or GraalVM API.

**What goes wrong.** It uses a deprecated Truffle or GraalVM API.

**Why it matters.** Deprecated Truffle API is removed in later releases; migrating early keeps upgrades small.

**How to fix it.** Follow the migration path the finding carries when the policy has one: `DynamicObjectLibrary` →
`DynamicObject.GetNode`/`PutNode`, `Env.createThread` → `newTruffleThreadBuilder`, and so on.

---

#### `TruffleDslSuppressions`

🔴 **Error** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** Truffle code suppresses warnings.

**What goes wrong.** `@SuppressWarnings("truffle")` or `("all")`.

**Why it matters.** The DSL's warnings are performance and footprint findings; a blanket suppression hides future ones.

**How to fix it.** Fix the warning, or suppress the specific `truffle-*` key instead.

---

#### `TruffleLegacyProfile`

🟠 **Warning** · Java, Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** A DSL node profiles branches or conditions.

**What goes wrong.** It holds a `BranchProfile`, `ConditionProfile` or similar in a field.

**Why it matters.** Inlined profiles (`@Cached Inlined*Profile` with `@Bind Node`) live in the node's state bits,
cutting footprint and image size.

**How to fix it.** Take the profile as a `@Cached Inlined*Profile` parameter of the specialization, with a `@Bind Node`
parameter to pass as the inlining target. Profile fields in hand-written (non-DSL) nodes aren't reported.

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

**When it applies.** A Kotlin class declares a node.

**What goes wrong.** Reported in nodes:

- delegated properties such as `by lazy`;
- `@Child val`;
- spread arguments in compiled code.

**Why it matters.** A delegate adds an object, a lock and a lambda to each read. `@Child val` is a final field, which
Truffle rejects. A spread copies an array per call.

**How to fix it.** Keep node state in plain fields Truffle understands (`@Child var` for children), and keep fast paths
free of hidden allocation.

---

#### `TruffleAnalysisError`

🔴 **Error** · Kotlin &nbsp;<sup>[↑ index](#rule-index)</sup>

**When it applies.** detekt analyzes Kotlin sources with type resolution.

**What goes wrong.** Sources detekt couldn't fully resolve.

**Why it matters.** Unresolved code hides findings.

**How to fix it.** Fix the classpath rather than trust a clean report.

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
