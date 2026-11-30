package fixture

import com.oracle.truffle.api.CompilerAsserts
import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.dsl.Specialization
import com.oracle.truffle.api.nodes.Node

annotation class HostOnly

// Issue #13: partial evaluation reaches helpers that compiled code calls.
abstract class KDescribeNode : Node() {
  abstract fun execute(value: Any): Any

  @Specialization
  fun run(value: Any): Any {
    KHelpers.describe(value)
    KHelpers.boundary(value)
    KHelpers.never(value)
    KHostHelpers.host(value)
    describeTopLevel(value)
    KFormatter().format(value)
    KOpenFormatter().format(value)
    if (value == 0) {
      CompilerDirectives.transferToInterpreter()
      KHelpers.afterTransfer(value)
    }
    return value
  }
}

object KHelpers {
  fun describe(value: Any): String = value.toString() + suffix(value) // expect: TruffleMissingBoundary

  // Reached through describe.
  private fun suffix(value: Any): String = "($value)" // expect: TruffleMissingBoundary

  @TruffleBoundary
  fun boundary(value: Any): String = value.toString()

  fun never(value: Any): String {
    CompilerAsserts.neverPartOfCompilation()
    return value.toString()
  }

  fun afterTransfer(value: Any): String = value.toString()
}

fun describeTopLevel(value: Any): String = value.toString() // expect: TruffleMissingBoundary

// compiled.never in the test policy: calls into it aren't followed.
@HostOnly
object KHostHelpers {
  fun host(value: Any): String = value.toString()
}

// Kotlin members are final unless open: the call is followed.
class KFormatter {
  fun format(value: Any): String = "<$value>" // expect: TruffleMissingBoundary
}

// Overridable: the call could dispatch anywhere, so it isn't followed.
open class KOpenFormatter {
  open fun format(value: Any): String = "<$value>"
}

// Not called from compiled code.
object KUnreached {
  fun describe(value: Any): String = value.toString()
}

// A companion factory on a node class builds the tree: the builders it calls don't run compiled.
class KBuiltNode : Node() {
  fun execute(value: Any): Any = value

  companion object {
    fun create(source: Any): KBuiltNode = KBuilders.build(source)
  }
}

object KBuilders {
  fun build(source: Any): KBuiltNode {
    val name = source.toString()
    return if (name.isEmpty()) KBuiltNode() else KBuiltNode()
  }
}
