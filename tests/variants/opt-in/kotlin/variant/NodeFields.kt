package variant

import com.oracle.truffle.api.CompilerDirectives.CompilationFinal
import com.oracle.truffle.api.nodes.Node

annotation class Mutable

// Issue #14.
class KLookupNode(val names: Array<String>) : Node() { // expect: TruffleMutableNodeField
  var hits = 0 // expect: TruffleMutableNodeField
  @Mutable var counter = 0
  @CompilationFinal var cached = 0
  @CompilationFinal(dimensions = 1) val folded: Array<String> = names.copyOf()
  val size = names.size
}

// TR-EXECUTION-STATE, before: invocation state in a shared AST node.
class KEvaluateNode : Node() {
  private val arguments = arrayOfNulls<Any>(2) // expect: TruffleMutableNodeField

  fun execute(first: Any?, second: Any?): Any {
    arguments[0] = first
    arguments[1] = second
    return arguments.size
  }
}

// TR-EXECUTION-STATE, after: execution-local state.
class KLocalEvaluateNode : Node() {
  fun execute(first: Any?, second: Any?): Any = arrayOf(first, second).size
}
