package fixture

import com.oracle.truffle.api.dsl.Bind
import com.oracle.truffle.api.dsl.Cached
import com.oracle.truffle.api.dsl.GenerateInline
import com.oracle.truffle.api.dsl.Specialization
import com.oracle.truffle.api.nodes.Node
import com.oracle.truffle.api.profiles.InlinedBranchProfile

// TR-INLINING-TARGET, before: `this` isn't necessarily the profile's storage.
abstract class KLookupNode : Node() {
  abstract fun execute(key: Any): Any

  @Specialization(guards = ["key == cachedKey"], limit = "3")
  fun lookup(key: Any, @Cached("key") cachedKey: Any, @Cached missing: InlinedBranchProfile): Any {
    if (key == cachedKey) missing.enter(this) // expect: TruffleInlinedNodeTarget
    return key
  }
}

// TR-INLINING-TARGET, after: the bound node.
abstract class KBoundLookupNode : Node() {
  abstract fun execute(key: Any): Any

  @Specialization(guards = ["key == cachedKey"], limit = "3")
  fun lookup(key: Any, @Bind("this") node: Node, @Cached("key") cachedKey: Any, @Cached missing: InlinedBranchProfile): Any {
    if (key == cachedKey) missing.enter(node)
    return key
  }
}

@GenerateInline(inlineByDefault = true)
abstract class KInlinedByDefaultNode : Node() {
  abstract fun execute(node: Node, value: Any): Any
}

@GenerateInline
abstract class KInlinableNode : Node() {
  abstract fun execute(node: Node, value: Any): Any
}

abstract class KCachedNodes : Node() {
  abstract fun execute(value: Any): Any

  @Specialization
  fun explicit(value: Any, @Cached(inline = true) inlined: KInlinableNode): Any =
    inlined.execute(this, value) // expect: TruffleInlinedNodeTarget

  @Specialization
  fun implicit(value: Int, @Cached helper: KInlinedByDefaultNode): Any =
    helper.execute(this, value) // expect: TruffleInlinedNodeTarget

  // Neither explicitly inline nor inlined by default: left alone.
  @Specialization
  fun notInlined(value: Long, @Cached(inline = false) cached: KInlinedByDefaultNode, @Cached maybe: KInlinableNode): Any {
    cached.execute(this, value)
    return maybe.execute(this, value)
  }
}
