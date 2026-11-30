package fixture

import com.oracle.truffle.api.CompilerDirectives
import com.oracle.truffle.api.interop.InteropLibrary
import com.oracle.truffle.api.interop.TruffleObject
import com.oracle.truffle.api.library.ExportLibrary
import com.oracle.truffle.api.library.ExportMessage
import com.oracle.truffle.api.nodes.Node
import com.oracle.truffle.api.nodes.SlowPathException
import com.oracle.truffle.api.nodes.UnexpectedResultException

class KSkippedException : Node() {
  fun checked(value: Int): Int {
    if (value < 0) {
      throw IllegalArgumentException("negative") // expect: TruffleSkippedException expect: TruffleStackfulException
    }
    return value
  }

  fun validated(value: Int): Int {
    require(value >= 0) // expect: TruffleSkippedException expect: TruffleStackfulException
    return value
  }

  fun executeInt(value: Any): Int {
    if (value is Int) return value
    throw UnexpectedResultException(value)
  }

  fun slowPath(value: Int): Int {
    if (value < 0) {
      CompilerDirectives.transferToInterpreter()
      throw IllegalStateException("negative")
    }
    return value
  }

  // Typed reads use UnexpectedResultException as their protocol (issue #9).
  fun readInt(value: Any): Int {
    if (value is Int) return value
    throw UnexpectedResultException(value)
  }

  // TR-SLOW-PATH-EXCEPTIONS: SlowPathException is the re-specialization handoff.
  fun readLong(value: Any): Long {
    if (value is Long) return value
    throw SlowPathException()
  }
}

// The typed-read protocol of an exported library (issue #9).
@ExportLibrary(InteropLibrary::class)
class KTypedRecord(val value: Any) : TruffleObject {
  @ExportMessage
  fun readLong(): Long {
    if (value is Long) return value
    throw UnexpectedResultException(value)
  }
}
