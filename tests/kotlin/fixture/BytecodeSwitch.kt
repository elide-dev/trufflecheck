package fixture

import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.HostCompilerDirectives.BytecodeInterpreterSwitch
import com.oracle.truffle.api.nodes.ExplodeLoop
import com.oracle.truffle.api.nodes.ExplodeLoop.LoopExplosionKind
import com.oracle.truffle.api.nodes.Node

class KBytecodeSwitch : Node() {
  @CompilationFinal(dimensions = 1) private val code = byteArrayOf(0, 1, 2)

  fun interpret(): Int { // expect: TruffleBytecodeSwitch
    var bci = 0
    var acc = 0
    while (bci < code.size) {
      val op = code[bci]
      when (op.toInt()) {
        0 -> acc++
        else -> acc = 0
      }
      when (code[bci]) {
        1.toByte() -> acc--
        else -> {}
      }
      bci++
    }
    return acc
  }

  @BytecodeInterpreterSwitch
  fun annotated(): Int {
    var bci = 0
    var acc = 0
    while (bci < code.size) {
      when (code[bci]) {
        0.toByte() -> acc++
        else -> acc = 0
      }
      bci++
    }
    return acc
  }

  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE) // expect: TruffleBytecodeSwitch
  fun merged(): Int {
    var bci = 0
    var acc = 0
    while (bci < code.size) {
      when (code[bci]) {
        0.toByte() -> acc++
        else -> acc = 0
      }
      bci = CompilerDirectives.mergeExplodeKey(bci) + 1
    }
    return acc
  }
}

// Issue #9: neither of these is bytecode dispatch.
class KRecordNode : Node() {
  @CompilationFinal(dimensions = 1) private val kinds = byteArrayOf(0, 1, 2)

  @TruffleBoundary
  fun fill(row: Array<Any?>, longs: LongArray, doubles: DoubleArray) {
    for (i in kinds.indices) {
      when (kinds[i]) {
        0.toByte() -> longs[i] = row[i] as Long
        1.toByte() -> doubles[i] = row[i] as Double
        else -> row[i] = null
      }
    }
  }

  @ExplodeLoop
  fun length(parts: Array<Any?>): Int {
    var length = 0
    for (i in kinds.indices) {
      length +=
        when (kinds[i]) {
          0.toByte() -> (parts[i] as String).length
          1.toByte() -> digits(parts[i] as Int)
          else -> 1
        }
    }
    return length
  }

  private fun digits(value: Int): Int = if (value < 10) 1 else 2
}
