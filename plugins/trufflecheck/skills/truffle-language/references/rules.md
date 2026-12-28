# trufflecheck rule reference

One section per rule: default severity and languages, then when it applies, what goes wrong, why it matters on
Native Image (SVM), and how to fix it, with the upstream guideline codes (`TR-…`) the rule enforces. Snippets are Java
unless marked; the Kotlin rules behave the same. This file is checked against the rule
implementations by `tests/skill-sync.sh` in the trufflecheck repository: every rule has a `### \`RuleName\`` heading
here, and no heading names a rule that doesn't exist.

The rules are heuristics over source and types. Where a rule's detection is narrower or broader than the principle,
the entry says so.

"Compiled code" below means code partial evaluation (PE) reaches; see the definition in `SKILL.md`.

## Contents

- [Node trees](#node-trees): `TruffleNodeChildren`, `TruffleChildWriteWithoutInsert`, `TruffleChildrenLoop`,
  `TruffleNonConstantNodeState`, `TruffleMutableNodeField`
- [Compilation and deoptimization](#compilation-and-deoptimization): `TruffleCompilationFinalDimensions`,
  `TruffleCompilationFinalWrite`, `TruffleMissingBoundary`, `TruffleSkippedException`, `TruffleDeoptLoop`,
  `TruffleGenericCatch`, `TruffleFrameEscape`, `TruffleGuestLoop`, `TruffleFastPathRecursion`,
  `TruffleUncachedOnFastPath`, `TruffleBoundaryExceptionPolicy`, `TruffleSlowPathInline`, `TruffleBytecodeSwitch`,
  `TruffleCallWithoutLocation`, `TrufflePeConstantQueryIgnored`, `TruffleInlinedNodeTarget`
- [Native Image](#native-image): `TruffleHostValueInImageHeap`, `TruffleStaticContextState`, `TruffleBlockingInNode`,
  `TruffleFieldUpdaterConstant`, `TruffleRestrictedApi`, `TruffleRuntimeInitConstant`, `TruffleBuildTimeMutableStatic`,
  `TruffleDataSessionScope`, `TruffleDataTapeEscape`
- [API hygiene](#api-hygiene): `TruffleHostInterop`, `TruffleHostClassLoaderBypass`, `TruffleStackfulException`,
  `TruffleForbiddenCollection`, `TruffleDeclaredType`, `TruffleDeprecatedApi`, `TruffleDslSuppressions`,
  `TruffleLegacyProfile`, `TruffleExecuteNamedHelper`, `TruffleInteropSizeNarrowing`, `TruffleSystemPropertyOption`
- [Kotlin only](#kotlin-only): `TruffleKotlinNodeHazards`, `TruffleAnalysisError`

## Node trees

### `TruffleNodeChildren`

*Error · Java, Kotlin.*

**When it applies.** A node holds other nodes that execute as part of it. They must be adopted into the tree: `@Child`
on a non-final field, `@Children` on a node array.

**What goes wrong.** A non-final node (or node-interface) field without `@Child`, a node array without `@Children`,
collections or nested arrays of nodes, or nodes captured by anonymous or local node classes.

**Why it matters.** An unadopted node isn't part of the tree. PE can't treat it as a constant, and passing the frame
into it aborts compilation.

**How to fix it.** Annotate the field. If it's a reference to a node owned elsewhere, make it `final`; `final` and
`RootNode`-typed fields are exempt. Replace a `List<Node>` with a `@Children final T[]`.

```java
// bad
Leaf child;
Leaf[] children;
List<Leaf> list;

// good
@Child Leaf adopted;
@Children Leaf[] adoptedAll;
final Leaf reference;          // owned by another node
```

Upstream: [`TR-ADOPTION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-the-asts-parent-child-structure--tr-adoption)

### `TruffleChildWriteWithoutInsert`

*Error · Java, Kotlin.*

**When it applies.** A node assigns a child after construction, to a `@Child` field or a `@Children` element.

**What goes wrong.** The assignment doesn't go through `insert(…)`. Constructor assignments and assigning `null` are
fine.

**Why it matters.** A bare assignment leaves the node without a parent, so `getRootNode()`, `replace` and DSL-generated
code misbehave.

**How to fix it.** Adopt the node with `insert` as you assign it.

```java
void swap(Leaf next)  { child = next; }           // bad
void adopt(Leaf next) { child = insert(next); }   // good
children[1] = insert(next);                        // good
```

Upstream: [`TR-ADOPTION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-the-asts-parent-child-structure--tr-adoption)

### `TruffleChildrenLoop`

*Warning · Java, Kotlin.*

**When it applies.** A node executes its `@Children` in a loop, or a method is annotated `@ExplodeLoop`. `@ExplodeLoop`
covers every loop that starts in the annotated method, not just the one you meant.

**What goes wrong.** A loop over `@Children` without `@ExplodeLoop`; any loop (`for`, `while`, `do`) of an
`@ExplodeLoop` method bounded by a parameter or local that isn't asserted with
`CompilerAsserts.partialEvaluationConstant`; `MERGE_EXPLODE` without `CompilerDirectives.mergeExplodeKey`, which 25.5
requires; and every loop of a `MERGE_EXPLODE` method besides its dispatch loop (the one calling `mergeExplodeKey`, else
the first), since the bytecode strategy applies to helper loops too.

**Why it matters.** Unexploded, every `children[i].execute` stays a virtual call. Exploded over a non-constant bound,
the loop can unroll without limit.

**How to fix it.** Explode loops over `@Children`, and give every exploded loop a bound PE can prove constant. Give a
fixed-size helper loop its own method with the kind it needs (`FULL_UNROLL`) instead of sharing a `MERGE_EXPLODE`
method. A small helper that must take part in the caller's explosion can be marked `@CompilerDirectives.EarlyInline`
(25.1+), which requests early inlining of eligible direct calls.

```java
@ExplodeLoop
Object[] exploded(VirtualFrame frame) {
  var values = new Object[arguments.length];        // @Children final: length is constant
  for (int i = 0; i < arguments.length; i++) {
    values[i] = arguments[i].execute(frame);
  }
  return values;
}

@ExplodeLoop
int asserted(int[] values) {
  CompilerAsserts.partialEvaluationConstant(values.length);
  …
}
```

Upstream: [`TR-LOOP-EXPLOSION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#scope-loop-explosion-to-the-intended-loops--tr-loop-explosion)

### `TruffleNonConstantNodeState`

*Error · Java, Kotlin.*

**When it applies.** A node holds an `Assumption`, a profile, a `CallTarget`, a `Shape` or a `FrameDescriptor` in a
field.

**What goes wrong.** The field is neither `final` nor `@CompilationFinal`, or a profile is static.

**Why it matters.** PE folds only `final`, `@CompilationFinal`, `@Child` and `@Children` fields. Anything else is a real
load and its guards are real branches. A static profile is shared by every node and profiles nothing.

**How to fix it.** Make the field `final`, or `@CompilationFinal` if it's set lazily (then see
`TruffleCompilationFinalWrite`). Give each node its own profile.

### `TruffleMutableNodeField`

*Opt-in warning · Java, Kotlin.*

Off in the profiles; projects opt in.

**When it applies.** A node has instance fields that aren't children or speculation state.

**What goes wrong.** A field is mutable without `@CompilationFinal`; or a `final` array has no
`@CompilationFinal(dimensions = …)` (a suggestion), or its elements are written per execution.

**Why it matters.** Such fields are loads in compiled code, and a node is shared by every activation: invocation
state kept in it breaks under reentrancy and concurrent contexts.

**How to fix it.** Use locals or the frame for per-execution state, annotate state that settles, and mark fields
kept mutable on purpose with the policy's `mutablenode.marker` annotation.

```java
final class EvaluateNode extends Node {
  private final Object[] arguments = new Object[2];      // bad: written per execution
  Object execute(Object a, Object b) { arguments[0] = a; arguments[1] = b; return invokeGuest(arguments); }
}
Object execute(Object a, Object b) { return invokeGuest(new Object[] {a, b}); }   // good
```

Upstream: [`TR-EXECUTION-STATE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-invocation-state-out-of-shared-ast-nodes--tr-execution-state)

## Compilation and deoptimization

### `TruffleCompilationFinalDimensions`

*Error · Java, Kotlin.*

**When it applies.** A `@CompilationFinal` field holds an array.

**What goes wrong.** The annotation doesn't state `dimensions`.

**Why it matters.** Omitted, it defaults to the array's full depth: every element is folded as a constant, and elements
written later without invalidation leave stale compiled code.

**How to fix it.** State the depth you mean: `0` makes only the reference constant, `1` the elements of a
one-dimensional array. The rule honors the DSL's own `VerifyCompilationFinal` suppression key.

```java
@CompilationFinal int[] table;                    // bad
@CompilationFinal(dimensions = 1) int[] table;    // good: elements constant
@CompilationFinal(dimensions = 0) int[] buffer;   // good: only the reference
```

### `TruffleCompilationFinalWrite`

*Error · Java, Kotlin.*

**When it applies.** Code outside construction writes a node's `@CompilationFinal` field (or an element within its
`dimensions`). Fields of other objects (contexts, guest objects, builders) aren't checked: they fold only through a
constant receiver, and invalidating shared code once per object is its own bug (see `TruffleDeoptLoop`).
`cfwrite.owners` adds types whose instances are partial-evaluation constants, such as the project's `TruffleLanguage`
subclass.

**What goes wrong.** The write isn't preceded by `transferToInterpreterAndInvalidate()` or `Assumption.invalidate()`.
Writes in a `catch (SlowPathException …)` handler (including `UnexpectedResultException`) count as invalidated: that
throw already deoptimized and invalidated the compiled caller.

**Why it matters.** Compiled code folded the old value. A plain `transferToInterpreter()` deoptimizes this activation
but doesn't invalidate the code, so other activations keep the stale constant.

**How to fix it.** Call `transferToInterpreterAndInvalidate()` (or invalidate the assumption) before the write.

```java
void unguarded(int value) { cached = value; }     // bad

void transferOnly(int value) {                    // bad: no invalidation
  CompilerDirectives.transferToInterpreter();
  cached = value;
}

void invalidated(int value) {                     // good
  CompilerDirectives.transferToInterpreterAndInvalidate();
  cached = value;
}
```

Writes inside a `@TruffleBoundary` method aren't flagged, since the rule only looks at compiled code. That is a limit of
the heuristic: the stale-constant problem still exists if compiled code read the field, so invalidate there too.

Upstream: [`TR-COMPILATION-FINAL`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#invalidate-compiled-assumptions-before-changing-compilation-final-state--tr-compilation-final), [`TR-SLOW-PATH-EXCEPTIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#deoptimize-before-handing-off-interpreter-re-specialization--tr-slow-path-exceptions)

### `TruffleMissingBoundary`

*Error · Java, Kotlin.*

**When it applies.** Compiled code calls into the JDK's large, virtual, allocation-heavy APIs.

**What goes wrong.** Flagged in compiled code: calls on Native Image's runtime-compilation blocklist (collection
interfaces, `HashMap`, `BigInteger`, functional interfaces, `Object.toString`, `String.format`, `valueOf`, `indexOf` and
others); regex, streams, reflection and printing; non-constant string concatenation or interpolation.

**Why it matters.** The image build fails when blocklisted methods are reachable from runtime-compiled code, and PE
can't inline them usefully anyway.

**How to fix it.** Move the call into a `@TruffleBoundary` method (or after `transferToInterpreter`). Make the boundary
as narrow as the opaque operation (TR-BOUNDARY-SCOPE): a small helper around just that call, passed plain values, not
the frame, rather than a boundary on the whole method. Wrapper allocation, checks and data flow around the call stay
visible to partial evaluation that way. The rule's list mirrors the blocklist less its temporary allowlist, so calls
such as `List.get` and `Iterator.next` are not flagged; that reflects what the build accepts, not that they're fast.

```java
@Specialization
Object lookup(String key) { return table.get(key); }          // bad: Map.get in compiled code

@Specialization
Object lookup(String key) { return slowLookup(key); }         // good

@TruffleBoundary
private Object slowLookup(String key) { return table.get(key); }
```

Upstream: [`TR-BOUNDARY-SCOPE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-boundaries-around-the-work-that-must-remain-opaque--tr-boundary-scope)

### `TruffleSkippedException`

*Error · Java, Kotlin.*

**When it applies.** Compiled code reports a failure by throwing an exception.

**What goes wrong.** It throws `IllegalArgumentException`, `IllegalStateException`, `ArithmeticException`,
`IndexOutOfBoundsException`, `ClassCastException` and the like, including through Kotlin's `require`, `check` and
`error`.

**Why it matters.** Graal never handles these in compiled code: throwing one always deoptimizes and invalidates, and
catching it doesn't help.

**How to fix it.** For a failure guest input can cause, throw the language's guest error (a subclass of
`AbstractTruffleException`); use a `ControlFlowException` for control flow, or `transferToInterpreter` first when it
really is an internal error. `SlowPathException` and `UnexpectedResultException` aren't reported: they deoptimize too,
but on purpose, as the re-specialization handoff and the typed execute/read protocol.

Upstream: [`TR-EXPECTED-GUEST-ERRORS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#report-specified-failures-through-the-guest-error-protocol--tr-expected-guest-errors)

### `TruffleDeoptLoop`

*Warning · Java, Kotlin.*

**When it applies.** Compiled code calls `transferToInterpreterAndInvalidate()`. Every invalidation must be followed by
a state change that makes the recompiled code take a different path, so it stops recurring.

**What goes wrong.** An invalidation followed only by a `throw` or a plain `return`; an unbounded `@CompilationFinal`
value cache (`if (cached != v) { invalidate; cached = v; }`); or lazy initialization of a field of an object that isn't
a node (a context, a guest object) behind an invalidation (`if (obj.field == null) { invalidate; … }`), which
invalidates the shared compiled code once per new object.

**Why it matters.** Nothing changes, so the recompiled code invalidates again. Since 25.0 the runtime detects these
cycles and stops compiling the call target, leaving it in the interpreter.

**How to fix it.** Record the new state (specialize, replace the node, set a generic flag) before leaving, and bound
caches. In an object that isn't a node, invalidate only for a constant receiver.

```java
Object unbounded(Object value) {                  // bad: invalidates for every new value
  if (cached != value) {
    CompilerDirectives.transferToInterpreterAndInvalidate();
    cached = value;
  }
  return cached;
}

Object bounded(Object value) {                    // good: one cached value, then generic
  if (!generic && cached != value) {
    CompilerDirectives.transferToInterpreterAndInvalidate();
    if (cached == null) {
      cached = value;
    } else {
      generic = true;
    }
  }
  return generic ? value : cached;
}

Object getResource() {                            // in a guest object: invalidate only for a constant receiver
  if (resource == null) {
    if (CompilerDirectives.isPartialEvaluationConstant(this)) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
    }
    initializeResource();                         // @TruffleBoundary
  }
  return resource;
}
```

Upstream: [`TR-DEOPT-STABILITY`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#bound-invalidation-by-shared-code-state-not-by-each-new-object--tr-deopt-stability)

### `TruffleGenericCatch`

*Error · Java, Kotlin.*

**When it applies.** Compiled code catches `Throwable`, `Exception`, `RuntimeException`, `Error` or
`StackOverflowError`.

**What goes wrong.** The catch doesn't let `ControlFlowException` and `AbstractTruffleException` through.

**Why it matters.** A broad catch swallows guest returns, breaks, guest errors and cancellation.

**How to fix it.** Catch those two first and rethrow, rethrow the caught exception, or catch a specific type. An earlier
`catch (RuntimeException e) { throw e; }` (any rethrowing clause for a supertype of both) also lets them through.

```java
try {
  body.run();
} catch (ControlFlowException | AbstractTruffleException e) {
  throw e;
} catch (RuntimeException e) {
  return null;
}
```

### `TruffleFrameEscape`

*Error · Java, Kotlin.*

**When it applies.** Code handles a `VirtualFrame`, which must stay on the stack, or a node walks the stack.

**What goes wrong.** Storing the frame in a field, capturing it in a lambda (in Kotlin, a non-inline one) or an inner
class, and `getFrame(READ_WRITE | MATERIALIZE)` stack walks in nodes.

**Why it matters.** An escaping frame aborts partial evaluation. Materializing stack walks force materialization and pin
virtual threads in Elide's GraalVM.

**How to fix it.** Pass the frame down to child nodes as a parameter. Where a frame must outlive the call (closures,
generators), call `frame.materialize()` deliberately and store the `MaterializedFrame`.

### `TruffleGuestLoop`

*Warning · Java, Kotlin.*

**When it applies.** A node implements a guest loop: a Java loop that executes child nodes.

**What goes wrong.** The loop doesn't run through `LoopNode`/`RepeatingNode`, and doesn't poll `TruffleSafepoint.poll`
or OSR.

**Why it matters.** A hand-written loop gets no on-stack replacement and no loop-count profiling, and safepoints can't
interrupt it, so a long guest loop stays in the interpreter and can't be cancelled.

**How to fix it.** Use a `LoopNode` with a `RepeatingNode`. If a hand-written loop is unavoidable, poll
`TruffleSafepoint.poll(this)` in the body and report the count with `LoopNode.reportLoopCount`. Loops that don't execute
child nodes aren't flagged.

```java
while (condition.executeBoolean(frame)) {         // bad
  body.executeBoolean(frame);
}

while (condition.executeBoolean(frame)) {         // accepted
  body.executeBoolean(frame);
  TruffleSafepoint.poll(this);
}
```

Upstream: [`TR-SAFEPOINTS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#cooperate-during-long-running-and-blocking-work--tr-safepoints)

### `TruffleFastPathRecursion`

*Warning · Java, Kotlin.*

**When it applies.** A method reached by compiled code calls itself.

**What goes wrong.** Direct self-recursion in compiled code. Only direct self-calls are detected; mutual recursion has
the same problem.

**Why it matters.** PE can't inline recursion, and host inlining only takes the first level.

**How to fix it.** Recurse through the AST (child nodes or call targets), or put the recursive helper behind
`@TruffleBoundary`.

### `TruffleUncachedOnFastPath`

*Warning · Java, Kotlin.*

**When it applies.** Compiled code uses a library or helper node, or calls another call target.

**What goes wrong.** It uses `getUncached()`, or calls `CallTarget.call` directly.

**Why it matters.** Uncached variants never specialize, and a direct call gets no inlining or splitting.

**How to fix it.** Use `@Cached` nodes and libraries, and `DirectCallNode`/`IndirectCallNode` children.

```java
if (InteropLibrary.getUncached().isNull(value)) { … }   // bad, in a @Specialization
return target.call();                                   // bad, in a node method
```

Upstream: [`TR-UNCACHED-PE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-uncached-dispatch-off-guest-compilation-paths--tr-uncached-pe)

### `TruffleBoundaryExceptionPolicy`

*Suggestion · Java, Kotlin.*

**When it applies.** A `@TruffleBoundary` method throws guest exceptions.

**What goes wrong.** The boundary doesn't set `transferToInterpreterOnException = false`.

**Why it matters.** By default the first exception out of a boundary deoptimizes the caller, which is wasteful when
exceptions are an expected outcome.

**How to fix it.** Set the attribute on the boundary.

```java
@TruffleBoundary(transferToInterpreterOnException = false)
static Object parse(String text) {
  if (text.isEmpty()) {
    throw new GuestError("empty");
  }
  return text;
}
```

### `TruffleSlowPathInline`

*Suggestion · Java, Kotlin.*

**When it applies.** A node method leaves compiled code with `transferToInterpreter*()` and then builds an error.

**What goes wrong.** The message is built after the transfer in the node method itself.

**Why it matters.** It never runs compiled, but host compilation still inlines it into the interpreter and grows the
image.

**How to fix it.** Build the message in a separate method.

```java
if (value < 0) {
  CompilerDirectives.transferToInterpreter();
  throw new Failure("negative: " + value);        // flagged
}

if (value < 0) {
  CompilerDirectives.transferToInterpreter();
  throw failure(value);                           // good
}

@TruffleBoundary
static Failure failure(int value) { return new Failure("negative: " + value); }
```

### `TruffleBytecodeSwitch`

*Suggestion · Java, Kotlin.*

**When it applies.** A bytecode interpreter dispatches in a loop over a `@CompilationFinal` array.

**What goes wrong.** A loop that switches over elements of a `@CompilationFinal` array (a bytecode dispatch loop) is in
a method without `@HostCompilerDirectives.BytecodeInterpreterSwitch`.

**Why it matters.** Host compilation optimizes annotated dispatch loops for the native image's interpreter.

**How to fix it.** Annotate the dispatch method. The rule recognizes the loop by shape, so an unusual dispatch loop may
not be flagged. A switch in a `@TruffleBoundary` method, or in a fully exploded loop (`@ExplodeLoop` other than
`MERGE_EXPLODE`, which partial evaluation unrolls into straight-line code), isn't dispatch and isn't reported.

### `TruffleCallWithoutLocation`

*Opt-in suggestion · Java, Kotlin.*

Off in the profiles; enable it explicitly.

**When it applies.** Outside compiled code, a `CallTarget` is called while a node is in scope (`this` in a node, or
a `Node` parameter).

**What goes wrong.** `target.call(args)` is used instead of `target.call(node, args)`.

**Why it matters.** The callee gets the wrong location: stack traces, source sections and guest exception locations
are off.

**How to fix it.** Pass the calling node.

```java
@TruffleBoundary
Object invoke(CallTarget target, Object[] args) { return target.call(args); }         // bad
@TruffleBoundary
Object invoke(CallTarget target, Object[] args) { return target.call(this, args); }   // good
```

### `TrufflePeConstantQueryIgnored`

*Error · Java, Kotlin.*

**When it applies.** Code relies on a value folding during partial evaluation (an operation kind, an index).

**What goes wrong.** `CompilerDirectives.isPartialEvaluationConstant(value)` is used as a statement, its result
discarded.

**Why it matters.** The directive is a query, not an assertion: ignoring its answer establishes nothing, and the code
quietly compiles generically when the value doesn't fold.

**How to fix it.** Assert with `CompilerAsserts.partialEvaluationConstant(value)` where compilation requires the
value to fold, or branch on the query's result.

```java
CompilerDirectives.isPartialEvaluationConstant(fieldKind);   // bad: result discarded
CompilerAsserts.partialEvaluationConstant(fieldKind);        // good: compilation fails if it doesn't fold
```

Upstream: [`TR-PE-ASSERTIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#assert-required-partial-evaluation-constants-instead-of-ignoring-a-query--tr-pe-assertions)

### `TruffleInlinedNodeTarget`

*Error · Java, Kotlin.*

**When it applies.** A DSL specialization or exported message uses an inlined profile or an inlined node.

**What goes wrong.** Java `this` is passed as the helper's node argument.

**Why it matters.** The node argument selects the storage of the inlined helper's state, and the DSL may keep that
state in generated specialization data rather than the enclosing node.

**How to fix it.** Bind the node with `@Bind Node node` (or forward an inlined node's own `Node` parameter) and pass
that. Only helpers known to be inlined are checked: `Inlined*Profile` receivers, `@Cached(inline = true)` parameters,
and `@Cached` parameters whose type is `@GenerateInline(inlineByDefault = true)`.

```java
@Specialization(guards = "key == cachedKey", limit = "3")
Object lookup(Object key, @Cached("key") Object cachedKey, @Cached InlinedBranchProfile missing) {
  missing.enter(this);                                          // bad
  …
}

@Specialization(guards = "key == cachedKey", limit = "3")
static Object lookup(Object key, @Bind Node node, @Cached("key") Object cachedKey,
    @Cached InlinedBranchProfile missing) {
  missing.enter(node);                                          // good
  …
}
```

Upstream: [`TR-INLINING-TARGET`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#pass-the-actual-storage-node-to-inlined-helpers--tr-inlining-target)

## Native Image

### `TruffleHostValueInImageHeap`

*Error · Java, Kotlin.* Active only when the policy says which classes initialize at build time
(`classinit.native-image` or `classinit.buildtime`).

**When it applies.** A class is initialized at image build time, and its static initializer computes values.

**What goes wrong.** The initializer reads build-host state: environment variables, system properties, clocks, locale,
time zone, CPU count or randomness. Creating a `Random`, a `Thread` or a file stream there is flagged too. The check
follows one hop into constructors and methods in the same file, so a host read hidden deeper is not reported; trace
those by hand.

**Why it matters.** Native Image runs that initializer on the build machine and freezes the result into the image heap,
so every user gets the build machine's value.

**How to fix it.** Read the value lazily at run time, or initialize the class at run time.

```java
static final String HOME = System.getenv("HOME");                 // bad in a build-time class
static String home() { return System.getenv("HOME"); }            // good: read at run time
```

Sealing a value at build time is sometimes the point. Suppress (or list the call in `hostvalue.allow`) only when the
build machine's value is the one the image must have: a build-time `ServiceLoader.load(…)` in a holder that seals the
backends linked into the image, or a host property that equals the target's because `native-image` builds for the
platform it runs on (`os.name`, `os.arch`, `line.separator`, `file.separator`). Never for user, machine or moment state:
home and working directories, environment variables, clocks, randomness, CPU counts, memory sizes.

### `TruffleStaticContextState`

*Error · Java, Kotlin.*

**When it applies.** Language code keeps context, language or execution state in static storage.

**What goes wrong.** A static field, Kotlin `object`, companion or top-level property holds an `Env`, `TruffleContext`,
the language instance, a `CallTarget`, an adoptable node, a `Thread` or a `ThreadLocal`.

**Why it matters.** Statics are shared across contexts and engines, frozen into the image heap under build-time
initialization, and break context pre-initialization.

**How to fix it.** Use `ContextReference`, `LanguageReference`, `ContextLocal`/`ContextThreadLocal`. Give each AST its
own `@Child` helper; a node shared on purpose must be unadoptable: an `UnadoptableNode`, or the uncached instance from
`getUncached()`, which the rule accepts as a static field's initializer.

Upstream: [`TR-OWNERSHIP`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-context-owned-values-out-of-caches-shared-across-contexts--tr-ownership), [`TR-ADOPTION`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-the-asts-parent-child-structure--tr-adoption)

### `TruffleBlockingInNode`

*Error · Java, Kotlin.*

**When it applies.** Compiled code synchronizes with or waits for other threads.

**What goes wrong.** `synchronized`, locks, `withLock`, `ThreadLocal`, `sleep`, `join`, `park`, `await` or `Future.get`
in compiled code.

**Why it matters.** Lock methods are on the runtime-compilation blocklist, and blocking stalls safepoints.

**How to fix it.** Put it behind a `@TruffleBoundary`, and use `TruffleSafepoint.setBlocked` for guest-visible blocking.

Upstream: [`TR-SAFEPOINTS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#cooperate-during-long-running-and-blocking-work--tr-safepoints)

### `TruffleFieldUpdaterConstant`

*Warning · Java, Kotlin.*

**When it applies.** Code creates an atomic field updater or computes an `Unsafe` field offset.

**What goes wrong.** `Atomic*FieldUpdater.newUpdater` or the `Unsafe` offset doesn't directly initialize a
`static final` field.

**Why it matters.** Native Image recomputes offsets only in that shape; anything else bakes in the build JVM's offset.
PE also needs the updater to be a constant.

**How to fix it.** Assign it directly to a `static final` field.

```java
static final AtomicIntegerFieldUpdater<Counter> COUNT =
    AtomicIntegerFieldUpdater.newUpdater(Counter.class, "count");            // good

var updater = AtomicIntegerFieldUpdater.newUpdater(Counter.class, "count");  // bad: local
```

### `TruffleRestrictedApi`

*Warning · Java, Kotlin.*

**When it applies.** The policy names groups of restricted APIs (`restricted.<group>`), each with where it applies
(language packages or compiled code), allowed classes, and marker annotations.

**What goes wrong.** A restricted API is used outside the allowed classes: by default, host services that bypass the
`Env` in `language.scope` packages (`hostservice`: `File`, `Files`, `Paths`, `System.getenv`, `System.out`/`err`/`in`,
`System.exit`, `Runtime.exec`, `ProcessBuilder`, `new Thread`), and `MemorySegment` accessors or layout `VarHandle`s
in compiled code (`segment`). `reflection`, `unsafe`, `finalization` and `unordered` ship empty, as examples.

**Why it matters.** Host services outside the `Env` ignore the embedder's sandbox; segment accessors compile poorly
on Native Image; reflection and `Unsafe` need image metadata; finalization runs outside any context; hash order
isn't reproducible.

**How to fix it.** Use the `Env`: `getPublicTruffleFile`, `getEnvironment`, `out()`/`err()`/`in()`,
`newProcessBuilder`, `newTruffleThreadBuilder`, `isNativeAccessAllowed`. In compiled code use word operations or
`byte[]` view `VarHandle`s. Otherwise move the use into an allowed class or mark the declaration.

```java
var file = new File(path);                        // bad, in language code
var file = env.getPublicTruffleFile(path);        // good
```

Upstream: [`TR-FILE-PRIVILEGES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#match-file-access-to-the-operations-resource-authority--tr-file-privileges), [`TR-ENV-CAPABILITIES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#derive-host-service-availability-from-the-environment-grant--tr-env-capabilities), [`TR-NATIVE-PERMISSIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#honor-native-access-permission-when-selecting-a-backend--tr-native-permissions)

### `TruffleRuntimeInitConstant`

*Warning · Java, Kotlin.*

Active only when the policy's class-init lists are configured.

**When it applies.** A `static final` `MemoryLayout`, `ValueLayout` or `VarHandle` lives in a class Native Image
initializes at run time.

**What goes wrong.** The constant isn't in the image heap, so accesses through it can't fold.

**Why it matters.** Every access takes the generic method-handle path: several times slower than the same code with
build-time initialization.

**How to fix it.** Initialize the holder class at build time, with a static initializer free of host state.

```properties
# META-INF/native-image/…/native-image.properties
Args = --initialize-at-build-time=com.example.lang.memory.Layouts
```

### `TruffleBuildTimeMutableStatic`

*Warning · Java, Kotlin.*

Active only when the policy's build-time class list is configured.

**When it applies.** A class initialized at image build time has static fields.

**What goes wrong.** One is mutable: non-final, or holding a mutable collection or an `Atomic*`. A static `ThreadLocal` is `TruffleStaticContextState`'s finding.

**Why it matters.** Build-time state is frozen into the image heap and shared by every context and every run.

**How to fix it.** Make it immutable, move it into the context, or initialize the class at run time; mark deliberate
cases with the policy's `mutablestatic.marker` annotation.

```java
static final Map<String, Entry> CACHE = new HashMap<>();   // bad in a build-time class
static final Map<String, Entry> TABLE = Map.of(…);          // good
```

### `TruffleDataSessionScope`

*Error · Java, Kotlin.*

**When it applies.** Code opens a native TruffleData session, stream, message or mapping (`JsonSession`, `CsvSession`,
`TapeSession`, `TapeStream`, `JsonMessage`, `CsvMapping`).

**What goes wrong.** The session or message is opened outside `try`-with-resources (`.use { … }` in Kotlin), isn't
returned directly from a factory helper, and isn't closed explicitly. Chaining `JsonSession.open().decode(bytes)` inside
`try` is flagged too, because the temporary `JsonSession` is leaked.

**Why it matters.** Native sessions and messages hold off-heap arenas that the garbage collector does not reclaim.

**How to fix it.** Bind each native resource in `try`-with-resources (`.use { … }` in Kotlin), return it directly from
a factory helper, or close it in `finally` (or in `close()` of an owning `AutoCloseable`).

```java
try (var msg = JsonSession.open().decode(bytes)) { … }    // bad: JsonSession is never closed

try (var session = JsonSession.open();                    // good: both close deterministically
    var msg = session.decode(bytes)) {
  …
}
```

### `TruffleDataTapeEscape`

*Error · Java, Kotlin.*

**When it applies.** Code reads borrowed `TapeValue` views inside a TruffleData `try`-with-resources block (`.use { … }`
in Kotlin) or a `TapeSession.with(…)` borrow callback.

**What goes wrong.** A borrowed `TapeValue` escapes the scope: returned from the block or `with(…)` callback, assigned
to a field or an outer variable, written into an outer array, collection or `AtomicReference`, or captured by a lambda
or asynchronous task that outlives the scope.

**Why it matters.** A borrowed `TapeValue` reads directly from native memory freed when the session, message or borrow
callback ends. Using it afterwards reads freed memory or fails closed-owner checks.

**How to fix it.** Materialize owned Java or Truffle values (`stringValue()`, `longValue()`, `TruffleString`) while the
scope is open, or call `snapshot()` to copy the tape onto a heap `TapeSnapshot` before returning or storing it.

```java
try (var session = JsonSession.open(); var msg = session.decode(bytes)) {
  return msg.root();                                      // bad: msg closes on return
}

try (var session = JsonSession.open(); var msg = session.decode(bytes)) {
  return msg.root().stringValue();                        // good: owned String
}

try (var session = JsonSession.open(); var msg = session.decode(bytes)) {
  return msg.snapshot();                                  // good: heap copy outlives session
}
```

## API hygiene

### `TruffleHostInterop`

*Error · Java, Kotlin.* Active only when the policy sets `language.scope` (or `hostinterop.scope`) to the guest-implementation packages.

**When it applies.** Guest-implementation code works with host or foreign values.

**What goes wrong.** It references `org.graalvm.polyglot` types (`Value`, `Context`, `Proxy*`).

**Why it matters.** The embedding API is for hosts. Guest code that goes through it leaves the Truffle interop protocol.

**How to fix it.** Use `InteropLibrary`, and export a `TruffleObject` with `@ExportLibrary`; or move the call to the
embedding boundary. Imports aren't reported, so a reviewed crossing can be suppressed on its own method. `SandboxPolicy`
and `ByteSequence` are allowed.

Upstream: [`TR-SPI-INTEROP`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#use-the-interop-protocol-inside-guest-execution--tr-spi-interop)

### `TruffleHostClassLoaderBypass`

*Error · Java, Kotlin.* Active only when the policy sets `language.scope` (or `hostclassloader.scope`) to the
guest-implementation packages.

**When it applies.** Guest-implementation code resolves host or JDK classes.

**What goes wrong.** It calls `ClassLoader.getPlatformClassLoader()`, `ClassLoader.getSystemClassLoader()` or
`Class.forName(…)` directly, or takes a method reference to one.

**Why it matters.** Those calls bypass `TruffleLanguage.Env`, exposing host and platform classes even when the embedder
disabled host lookup (`allowHostClassLookup(false)` / `HostAccess.NONE`). Host embedder and CLI packages outside
`language.scope` aren't flagged.

**How to fix it.** Check `env.isHostLookupAllowed()` and resolve host classes with `env.lookupHostSymbol(name)`, or
gate internal runtime bindings behind an explicit language option in an allowlisted gateway class
(`hostclassloader.allow`).

```java
var type = Class.forName(name, false, ClassLoader.getPlatformClassLoader());   // bad: ignores HostAccess.NONE

if (!env.isHostLookupAllowed()) {                                              // good: honors Env policy
  throw guestHostLookupDenied(name);
}
var symbol = env.lookupHostSymbol(name);
```

Upstream: [`TR-ENV-CAPABILITIES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#derive-host-service-availability-from-the-environment-grant--tr-env-capabilities)

### `TruffleStackfulException`

*Error · Java, Kotlin.* Test sources are excluded by default.

**When it applies.** Compiled code creates an exception. Host-side code (constructors, builders, option parsing) keeps
its stack traces.

**What goes wrong.** The exception fills in a stack trace: a JDK exception created with a stack trace, a project
exception type whose constructor reaches one without opting out, or Kotlin's `require`, `check`, `error` or `TODO`.
`stackful.scope=all` restores the 0.1 behavior: creations everywhere, and project exception types at their declaration.

**Why it matters.** Filling in a stack trace walks the stack, and `Throwable.fillInStackTrace` is blocklisted for
compiled code.

**How to fix it.** Extend a Truffle exception type (`AbstractTruffleException`, `ControlFlowException`), override
`fillInStackTrace`, or pass `writableStackTrace = false`. Suppress on a genuine diagnostic path where the trace is the
point.

```java
static final class Mine extends RuntimeException {          // bad
  Mine() { super("x"); }
}

static final class Stackless extends RuntimeException {     // good
  Stackless() { super("x", null, false, false); }
}
```

### `TruffleForbiddenCollection`

*Error · Java, Kotlin.*

**When it applies.** Code picks a collection or string buffer type.

**What goes wrong.** It uses `LinkedList`, `Vector`, `Hashtable`, `Stack` or `StringBuffer`.

**Why it matters.** Each chases pointers or takes a lock on every operation, and all are blocklisted for compiled code.

**How to fix it.** Use an array-backed collection (`ArrayList`, `ArrayDeque`) or `StringBuilder`. Projects can extend
the list in the policy (`collections+=…`).

### `TruffleDeclaredType`

*Warning · Java, Kotlin.*

**When it applies.** Code declares the type of an interop value.

**What goes wrong.** `TruffleObject` is the declared type of a field, parameter, local or return value.

**Why it matters.** Interop dispatches through libraries on `Object`, so the marker type only adds casts and type checks
in compiled code.

**How to fix it.** Declare `Object`, or the concrete class. Implementing `TruffleObject` on a class is fine.

### `TruffleDeprecatedApi`

*Warning · Java, Kotlin.*

**When it applies.** Code calls Truffle or GraalVM API.

**What goes wrong.** It uses a deprecated Truffle or GraalVM API.

**Why it matters.** Deprecated Truffle API is removed in later releases; migrating early keeps upgrades small.

**How to fix it.** The finding carries the migration when the policy has one, for example `DynamicObjectLibrary` to the
`DynamicObject.GetNode`/`PutNode` nodes, `Env.createThread` to `newTruffleThreadBuilder`, and `Env.isHostObject` to
`InteropLibrary.isHostObject`.

### `TruffleDslSuppressions`

*Error · Java, Kotlin.*

**When it applies.** Truffle code suppresses warnings.

**What goes wrong.** `@SuppressWarnings("truffle")` or `("all")`.

**Why it matters.** The DSL's warnings are performance and footprint findings; a blanket suppression hides future ones.

**How to fix it.** Fix the warning, or suppress the specific key (`truffle-sharing`, `truffle-inlining`,
`truffle-neverdefault`, `truffle-limit`, `truffle-guard`, …).

### `TruffleLegacyProfile`

*Warning · Java, Kotlin.*

**When it applies.** A DSL node profiles branches or conditions.

**What goes wrong.** It holds a `BranchProfile`, `ConditionProfile` or similar in a field.

**Why it matters.** Inlined profiles live in the node's state bits rather than separate objects, cutting footprint and
image size.

**How to fix it.** Take the profile as a `@Cached Inlined*Profile` parameter of the specialization, with a `@Bind Node`
parameter to pass as the inlining target. Profile fields in hand-written (non-DSL) nodes aren't flagged.

### `TruffleExecuteNamedHelper`

*Warning · Java, Kotlin.*

**When it applies.** A DSL node (one declaring `@Specialization` or `@Fallback`) has helper methods.

**What goes wrong.** A specialization, or an overridable helper with a body, is named `execute…`.

**Why it matters.** The DSL takes `execute*` methods for execute entry points; a generated override can route the
helper through specialization dispatch instead of running its body.

**How to fix it.** Use non-execute names for helpers and specializations (`doValue`, `incrementValue`).

```java
@Specialization
protected int doValue(int value) { return executeHelper(value); }
protected int executeHelper(int value) { return value + 1; }      // bad: can dispatch back through doValue
protected int incrementValue(int value) { return value + 1; }     // good
```

Upstream: [`TR-DSL-EXECUTE-ENTRIES`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#keep-ordinary-helpers-separate-from-dsl-execute-entries--tr-dsl-execute-entries)

### `TruffleInteropSizeNarrowing`

*Warning · Java, Kotlin.*

**When it applies.** Code validates a range against a foreign array, buffer or hash through `InteropLibrary`.

**What goes wrong.** The `long` from `getArraySize`/`getBufferSize`/`getHashSize` is narrowed directly (`(int)`,
`.toInt()`).

**Why it matters.** A valid foreign object can be larger than `Integer.MAX_VALUE`; narrowing first wraps the size and
accepts or rejects the wrong ranges.

**How to fix it.** Validate in `long`, and convert with a checked conversion only where an `int` is required.

```java
int size = (int) arrays.getArraySize(receiver);                         // bad
long size = arrays.getArraySize(receiver);                               // good
if (start < 0 || count < 0 || (long) start + count > size) { … }
```

Upstream: [`TR-INTEROP-ARRAY-SIZE`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#preserve-foreign-sizes-and-centralize-trait-selection--tr-interop-array-size)

### `TruffleSystemPropertyOption`

*Warning · Java, Kotlin.*

Active only when `language.scope` (or `sysprop.scope`) lists the language packages.

**When it applies.** A language exposes a setting callers choose when creating a context.

**What goes wrong.** It's read from a system property or environment variable into a static field or a static
initializer.

**Why it matters.** The option descriptors don't show it, and every context gets the same value.

**How to fix it.** Declare an `OptionKey`, return the generated descriptors, and read `env.getOptions().get(key)`
into context state.

```java
static final boolean STRICT = Boolean.getBoolean("example.StrictInput");          // bad

@Option(help = "…", category = OptionCategory.USER, stability = OptionStability.STABLE)
static final OptionKey<Boolean> StrictInput = new OptionKey<>(false);              // good
… new LanguageState(env, env.getOptions().get(StrictInput)) …
```

Upstream: [`TR-ENV-OPTIONS`](https://github.com/oracle/graal/blob/5af550902a02cb4b9cab6a632d406f72c03cfc5f/truffle/docs/TruffleGuidelines.md#read-user-configuration-through-declared-language-options--tr-env-options)

## Kotlin only

### `TruffleKotlinNodeHazards`

*Error · Kotlin.*

**When it applies.** A Kotlin class declares a node. Node state belongs in plain fields Truffle understands, and fast
paths should be free of hidden allocation.

**What goes wrong.** In nodes: delegated properties such as `by lazy`; `@Child val`; spread arguments in compiled code.

**Why it matters.** A delegate adds an object, a lock and a lambda to each read. `@Child val` is a final field, which
Truffle rejects. A spread copies an array per call.

**How to fix it.** Use plain properties, declare children as `@Child var`, and pass arrays without spreading.

```kotlin
class Bad(@Child val fixed: Leaf) : Node() {       // flagged: @Child val
  val computed: Int by lazy { 42 }                 // flagged: delegate
  fun spread(values: IntArray) = sum(*values)      // flagged: spread
}

class Good : Node() {
  @Child var adopted: Leaf? = null
}
```

### `TruffleAnalysisError`

*Error · Kotlin.*

**When it applies.** detekt analyzes Kotlin sources with type resolution, and must fully resolve them.

**What goes wrong.** Sources detekt couldn't fully resolve.

**Why it matters.** Unresolved code hides findings, so a clean report over unresolved sources means nothing.

**How to fix it.** Fix the analysis classpath (`--classpath`, `--analysis-mode full`) rather than suppressing the rule.
