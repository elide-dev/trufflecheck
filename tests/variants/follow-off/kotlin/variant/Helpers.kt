package variant

import com.oracle.truffle.api.dsl.Specialization
import com.oracle.truffle.api.nodes.Node

abstract class KDescribeNode : Node() {
  abstract fun execute(value: Any): Any

  @Specialization
  fun run(value: Any): Any = KHelpers.describe(value)
}

// Not followed under compiled.follow=off.
object KHelpers {
  fun describe(value: Any): String = value.toString() + listOf(value)
}
