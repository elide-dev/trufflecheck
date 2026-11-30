package fixture

import com.oracle.truffle.api.dsl.Specialization
import com.oracle.truffle.api.nodes.Node

// TR-DSL-EXECUTE-ENTRIES, before: the helper can dispatch back through doValue.
abstract class KIncrementNode : Node() {
  abstract fun execute(value: Int): Int

  @Specialization
  protected fun doValue(value: Int): Int = executeHelper(value)

  protected open fun executeHelper(value: Int): Int = value + 1 // expect: TruffleExecuteNamedHelper

  @Specialization // expect: TruffleExecuteNamedHelper
  protected fun executeLong(value: Long): Long = value + 1

  // Kotlin functions are final unless open.
  protected fun executeFinal(value: Int): Int = value

  private fun executePrivately(value: Int): Int = value
}

// TR-DSL-EXECUTE-ENTRIES, after.
abstract class KRenamedIncrementNode : Node() {
  abstract fun execute(value: Int): Int

  @Specialization
  protected fun doValue(value: Int): Int = incrementValue(value)

  protected open fun incrementValue(value: Int): Int = value + 1
}

// Not a DSL node: hand-written execute functions are its entry points.
open class KHandWrittenNode : Node() {
  open fun execute(value: Int): Int = executeInner(value)

  open fun executeInner(value: Int): Int = value
}
