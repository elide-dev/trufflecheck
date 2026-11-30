package fixture

import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.nodes.ControlFlowException
import com.oracle.truffle.api.nodes.Node

// Host-side code: validation in constructors and builders keeps its stack traces (issue #9).
class KLimits(val limit: Int) {
  init {
    require(limit >= 0) { "negative limit" }
  }
}

fun plainException(): RuntimeException = RuntimeException("x")

fun arithmetic(): ArithmeticException = ArithmeticException()

fun validated(value: Int): Int {
  require(value > 0)
  return value
}

fun failing(): Nothing = error("x")

fun anonymousStackless(): RuntimeException =
  object : RuntimeException("x") {
    override fun fillInStackTrace(): Throwable = this
  }

fun anonymousStackful(): RuntimeException = object : RuntimeException("x") {}

class KMine : RuntimeException("x")

class KStackless : RuntimeException("x", null, false, false)

open class KOverrides : RuntimeException() {
  override fun fillInStackTrace(): Throwable = this
}

class KInherits : KOverrides()

class KControl : ControlFlowException()

fun project(): RuntimeException = KMine()

// Compiled code: every creation that fills in a stack trace.
class KStackfulNode : Node() {
  fun execute(value: Int): Any {
    when (value) {
      0 -> throw ArithmeticException() // expect: TruffleStackfulException expect: TruffleSkippedException
      1 -> throw KMine() // expect: TruffleStackfulException
      2 -> throw KStackless()
      3 -> throw KInherits()
      4 -> throw KControl()
      5 -> throw object : RuntimeException("x") {} // expect: TruffleStackfulException
      6 -> throw object : RuntimeException("x") { override fun fillInStackTrace(): Throwable = this }
      7 -> error("x") // expect: TruffleStackfulException expect: TruffleSkippedException
    }
    return value
  }

  fun slowPath(): Any {
    CompilerDirectives.transferToInterpreter()
    return IllegalStateException("x")
  }

  @TruffleBoundary
  fun boundary(): Any = IllegalStateException("x")
}
