package fixture

import com.oracle.truffle.api.CompilerAsserts
import com.oracle.truffle.api.CompilerDirectives

// TR-PE-ASSERTIONS.
object KPeConstant {
  // Before: the query's answer is thrown away.
  fun readField(values: IntArray, fieldKind: Int, fieldIndex: Int): Int {
    CompilerDirectives.isPartialEvaluationConstant(fieldKind) // expect: TrufflePeConstantQueryIgnored
    return if (fieldKind == 0) values[fieldIndex] else -1
  }

  // After: assert what compilation requires.
  fun readFieldAsserted(values: IntArray, fieldKind: Int, fieldIndex: Int): Int {
    CompilerAsserts.partialEvaluationConstant<Int>(fieldKind)
    return if (fieldKind == 0) values[fieldIndex] else -1
  }

  // Using the answer is fine, including as a lambda's result.
  fun branches(receiver: Any): Boolean {
    if (CompilerDirectives.isPartialEvaluationConstant(receiver)) return true
    val check: () -> Boolean = { CompilerDirectives.isPartialEvaluationConstant(receiver) }
    return check()
  }
}
