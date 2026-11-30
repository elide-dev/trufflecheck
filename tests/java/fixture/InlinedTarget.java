package fixture;

import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.GenerateInline;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;

/** TR-INLINING-TARGET, before: `this` isn't necessarily the profile's storage. */
abstract class LookupNode extends Node {
  abstract Object execute(Object key);

  @Specialization(guards = "key == cachedKey", limit = "3")
  Object lookup(
      Object key, @Cached("key") Object cachedKey, @Cached InlinedBranchProfile missing) {
    Object value = find(key);
    if (value == null) {
      missing.enter(this); // expect: TruffleInlinedNodeTarget
      throw new IllegalStateException(); // expect: TruffleSkippedException expect: TruffleStackfulException
    }
    return value;
  }

  static Object find(Object key) {
    return key;
  }
}

/** TR-INLINING-TARGET, after: the bound node. */
abstract class BoundLookupNode extends Node {
  abstract Object execute(Object key);

  @Specialization(guards = "key == cachedKey", limit = "3")
  static Object lookup(
      Object key,
      @Bind("this") Node node,
      @Cached("key") Object cachedKey,
      @Cached InlinedBranchProfile missing) {
    if (key == null) {
      missing.enter(node);
    }
    return key;
  }
}

@GenerateInline(inlineByDefault = true)
abstract class InlinedByDefaultNode extends Node {
  abstract Object execute(Node node, Object value);
}

@GenerateInline
abstract class InlinableNode extends Node {
  abstract Object execute(Node node, Object value);
}

abstract class CachedNodes extends Node {
  abstract Object execute(Object value);

  @Specialization
  Object explicit(Object value, @Cached(inline = true) InlinableNode inlined) {
    return inlined.execute(this, value); // expect: TruffleInlinedNodeTarget
  }

  Object byDefault(Object value, InlinedByDefaultNode helper) {
    return helper.execute(this, value);
  }

  @Specialization(replaces = "explicit")
  Object implicit(Object value, @Cached InlinedByDefaultNode helper) {
    return helper.execute(this, value); // expect: TruffleInlinedNodeTarget
  }

  /** Neither explicitly inline nor inlined by default: left alone. */
  Object notInlined(Object value, @Cached(inline = false) InlinedByDefaultNode cached, @Cached InlinableNode maybe) {
    cached.execute(this, value);
    return maybe.execute(this, value);
  }
}
