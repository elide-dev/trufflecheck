package fixture

import com.oracle.truffle.api.CompilerAsserts
import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.frame.VirtualFrame
import com.oracle.truffle.api.nodes.ExplodeLoop
import com.oracle.truffle.api.nodes.ExplodeLoop.LoopExplosionKind
import com.oracle.truffle.api.nodes.Node

abstract class KExpressionNode : Node() {
  abstract fun execute(frame: VirtualFrame): Any
}

class KChildrenLoop(@Children private val arguments: Array<KExpressionNode>) : Node() {
  fun unexploded(frame: VirtualFrame): Array<Any?> {
    val values = arrayOfNulls<Any>(arguments.size)
    for (i in arguments.indices) { // expect: TruffleChildrenLoop
      values[i] = arguments[i].execute(frame)
    }
    arguments.forEach { it.execute(frame) } // expect: TruffleChildrenLoop
    return values
  }

  @ExplodeLoop
  fun exploded(frame: VirtualFrame): Array<Any?> {
    val values = arrayOfNulls<Any>(arguments.size)
    for (i in arguments.indices) {
      values[i] = arguments[i].execute(frame)
    }
    return values
  }

  @ExplodeLoop
  fun unbounded(values: IntArray): Int {
    var sum = 0
    for (value in values) { // expect: TruffleChildrenLoop
      sum += value
    }
    return sum
  }

  @ExplodeLoop
  fun asserted(values: IntArray): Int {
    CompilerAsserts.partialEvaluationConstant<Any>(values.size)
    var sum = 0
    for (value in values) {
      sum += value
    }
    return sum
  }

  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE) // expect: TruffleChildrenLoop
  fun unkeyed(start: Int): Int {
    var pc = start
    while (pc < 8) pc++
    return pc
  }

  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  fun keyed(start: Int): Int {
    var pc = start
    while (pc < 8) pc = CompilerDirectives.mergeExplodeKey(pc) + 1
    return pc
  }

  @ExplodeLoop
  fun whileUnbounded(values: IntArray, count: Int): Int {
    var i = 0
    var sum = 0
    while (i < count) { // expect: TruffleChildrenLoop
      sum += values[i++]
    }
    return sum
  }

  // The keyed dispatch loop's bound comes from the bytecode; a helper loop inside it is exploded too.
  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  fun dispatch(code: ByteArray, end: Int, stack: IntArray): Int {
    var bci = 0
    var sp = 0
    while (bci < end) {
      when (code[bci].toInt()) {
        0 -> for (i in 0 until sp) stack[i] = 0 // expect: TruffleChildrenLoop
        else -> sp++
      }
      bci = CompilerDirectives.mergeExplodeKey(bci) + 1
    }
    return sp
  }
}

// TR-LOOP-EXPLOSION, before: MERGE_EXPLODE also covers the runtime-sized and the helper loop.
object KLoopExplosionBefore {
  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE) // expect: TruffleChildrenLoop
  fun process(input: IntArray, components: IntArray): Int {
    var total = 0
    for (value in input) { // expect: TruffleChildrenLoop
      total += value
    }
    for (i in 0 until 4) { // expect: TruffleChildrenLoop
      total += components[i]
    }
    return total
  }
}

// TR-LOOP-EXPLOSION, after: the fixed-size loop gets its own function and kind.
object KLoopExplosionAfter {
  fun process(input: IntArray, components: IntArray): Int {
    var total = 0
    for (value in input) total += value
    return total + sumComponents(components)
  }

  @ExplodeLoop(kind = LoopExplosionKind.FULL_UNROLL)
  fun sumComponents(components: IntArray): Int {
    var total = 0
    for (i in 0 until 4) total += components[i]
    return total
  }
}
