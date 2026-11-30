package variant

import com.oracle.truffle.api.CallTarget
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.nodes.Node

// Issue #20.
class KCallNode : Node() {
  @TruffleBoundary
  fun invoke(target: CallTarget, args: Array<Any?>): Any? = target.call(*args) // expect: TruffleCallWithoutLocation

  @TruffleBoundary
  fun invokeWithLocation(target: CallTarget, args: Array<Any?>): Any? = target.call(this, *args)
}

object KCallHelpers {
  fun invoke(location: Node, target: CallTarget, args: Array<Any?>): Any? = target.call(*args) // expect: TruffleCallWithoutLocation

  fun invokeWithLocation(location: Node, target: CallTarget, args: Array<Any?>): Any? = target.call(location, *args)

  // No node in scope: nothing better to pass.
  fun invokeFromHost(target: CallTarget, args: Array<Any?>): Any? = target.call(*args)
}
