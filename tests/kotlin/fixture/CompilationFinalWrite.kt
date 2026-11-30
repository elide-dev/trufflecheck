package fixture

import com.oracle.truffle.api.Assumption
import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.nodes.Node
import com.oracle.truffle.api.nodes.SlowPathException
import com.oracle.truffle.api.nodes.UnexpectedResultException

class KCompilationFinalWrite : Node() {
  @CompilationFinal var cached: Int = 0
  @CompilationFinal(dimensions = 1) val table = IntArray(4)
  @CompilationFinal(dimensions = 0) val reference = IntArray(4)
  @CompilationFinal var stable: Assumption = Assumption.create()
  var plain: Int = 0

  init {
    cached = 1
  }

  fun unguarded(value: Int) {
    cached = value // expect: TruffleCompilationFinalWrite
  }

  fun element(value: Int) {
    table[0] = value // expect: TruffleCompilationFinalWrite
  }

  fun increment() {
    cached++ // expect: TruffleCompilationFinalWrite
  }

  fun beyondDimensions(value: Int) {
    reference[0] = value
  }

  fun transferOnly(value: Int) {
    CompilerDirectives.transferToInterpreter()
    cached = value // expect: TruffleCompilationFinalWrite
  }

  fun invalidated(value: Int) {
    CompilerDirectives.transferToInterpreterAndInvalidate()
    cached = value
  }

  fun guarded(value: Int) {
    if (CompilerDirectives.isPartialEvaluationConstant(this)) {
      CompilerDirectives.transferToInterpreterAndInvalidate()
    }
    cached = value
  }

  fun viaAssumption(value: Int) {
    stable.invalidate()
    cached = value
  }

  @TruffleBoundary
  fun boundary(value: Int) {
    cached = value
  }

  fun ordinary(value: Int) {
    plain = value
  }
}

// TR-SLOW-PATH-EXCEPTIONS, after: the SlowPathException throw already deoptimized and invalidated.
class KIntegerValueNode : Node() {
  @CompilationFinal private var generic = false

  fun execute(value: Any): Long {
    if (!generic) {
      try {
        return readInt(value)
      } catch (signal: SlowPathException) {
        generic = true
      }
    }
    return (value as Number).toLong()
  }

  private fun readInt(value: Any): Long {
    if (value is Int) return value.toLong()
    throw SlowPathException()
  }
}

private class KRewriteSignal : RuntimeException()

// TR-SLOW-PATH-EXCEPTIONS, before: a private RuntimeException signal establishes no slow path.
class KRewriteValueNode : Node() {
  @CompilationFinal private var generic = false
  @CompilationFinal private var expected: Any? = null

  fun execute(value: Any): Long {
    if (!generic) {
      try {
        return readInt(value)
      } catch (signal: KRewriteSignal) {
        generic = true // expect: TruffleCompilationFinalWrite
      }
    }
    return (value as Number).toLong()
  }

  fun typed(value: Any): Any? {
    try {
      return executeLong(value)
    } catch (e: UnexpectedResultException) {
      expected = e.result
      return expected
    }
  }

  private fun executeLong(value: Any): Long {
    if (value is Long) return value
    throw UnexpectedResultException(value)
  }

  private fun readInt(value: Any): Long {
    if (value is Int) return value.toLong()
    throw KRewriteSignal() // expect: TruffleStackfulException
  }
}

// TR-COMPILATION-FINAL: replacing a folded array reference needs invalidation.
class KStorageNode : Node() {
  @CompilationFinal(dimensions = 0) private var storage = arrayOfNulls<Any>(1)

  fun grow(newSize: Int) {
    storage = storage.copyOf(newSize) // expect: TruffleCompilationFinalWrite
  }

  fun growInvalidated(newSize: Int) {
    CompilerDirectives.transferToInterpreterAndInvalidate()
    storage = storage.copyOf(newSize)
  }
}

// Not a node (issue #9): a one-time initializer of a freshly built object.
class KSchema {
  @CompilationFinal var width = 0
  @CompilationFinal(dimensions = 1) var offsets = IntArray(0)

  fun finish(width: Int, offsets: IntArray): KSchema {
    this.width = width
    this.offsets = offsets
    return this
  }
}
