package variant;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;

/** Issue #20. */
final class CallNode extends Node {
  @TruffleBoundary
  Object invoke(CallTarget target, Object[] args) {
    return target.call(args); // expect: TruffleCallWithoutLocation
  }

  @TruffleBoundary
  Object invokeWithLocation(CallTarget target, Object[] args) {
    return target.call(this, args);
  }
}

final class CallHelpers {
  static Object invoke(Node location, CallTarget target, Object[] args) {
    return target.call(args); // expect: TruffleCallWithoutLocation
  }

  static Object invokeWithLocation(Node location, CallTarget target, Object[] args) {
    return target.call(location, args);
  }

  /** No node in scope: nothing better to pass. */
  static Object invokeFromHost(CallTarget target, Object[] args) {
    return target.call(args);
  }
}
