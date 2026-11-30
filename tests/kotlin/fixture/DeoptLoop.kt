package fixture

import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.nodes.ControlFlowException
import com.oracle.truffle.api.nodes.Node

class KFailed : ControlFlowException()

class KDeoptLoop : Node() {
  @CompilationFinal var cached: Any? = null
  @CompilationFinal var generic: Boolean = false

  fun cycle(value: Any?): Any {
    if (value == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate() // expect: TruffleDeoptLoop
      throw KFailed()
    }
    return value
  }

  fun respecialize(value: Any?): Any? {
    if (value == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate()
      generic = true
      return null
    }
    return value
  }

  fun unbounded(value: Any?): Any? {
    if (cached !== value) { // expect: TruffleDeoptLoop
      CompilerDirectives.transferToInterpreterAndInvalidate()
      cached = value
    }
    return cached
  }

  // The node's own property: the node is a constant, so this settles after one invalidation.
  fun lazyOwn(): Any? {
    if (cached == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate()
      cached = Any()
    }
    return cached
  }

  // Lazily filling a property of a context object: once per context, from shared code.
  fun lazyContext(context: KGuestContext): Any? {
    if (context.table == null) { // expect: TruffleDeoptLoop
      CompilerDirectives.transferToInterpreterAndInvalidate()
      context.table = Any()
    }
    return context.table
  }
}

class KGuestContext {
  var table: Any? = null
}

// TR-DEOPT-STABILITY, before: invalidates per guest object.
class KOwnedResource {
  @CompilationFinal var resource: Any? = null

  fun getResource(): Any? {
    if (resource == null) { // expect: TruffleDeoptLoop
      CompilerDirectives.transferToInterpreterAndInvalidate()
      initializeResource()
    }
    return resource
  }

  @TruffleBoundary
  fun initializeResource() {
    resource = Any()
  }
}

// TR-DEOPT-STABILITY, after: invalidates only where the receiver is a compilation constant.
class KStableResource {
  @CompilationFinal var resource: Any? = null

  fun getResource(): Any? {
    if (resource == null) {
      if (CompilerDirectives.isPartialEvaluationConstant(this)) {
        CompilerDirectives.transferToInterpreterAndInvalidate()
      }
      initializeResource()
    }
    return resource
  }

  @TruffleBoundary
  fun initializeResource() {
    resource = Any()
  }
}

// Object state is initialized once per process.
object KSharedResource {
  private var shared: Any? = null

  fun shared(): Any? {
    if (shared == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate()
      shared = Any()
    }
    return shared
  }
}
