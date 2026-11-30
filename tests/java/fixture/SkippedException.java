package fixture;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.SlowPathException;
import com.oracle.truffle.api.nodes.UnexpectedResultException;

final class SkippedException extends Node {
  int checked(int value) {
    if (value < 0) {
      throw new IllegalArgumentException("negative"); // expect: TruffleSkippedException expect: TruffleStackfulException
    }
    return value;
  }

  int executeInt(Object value) throws UnexpectedResultException {
    if (value instanceof Integer i) {
      return i;
    }
    throw new UnexpectedResultException(value);
  }

  int slowPath(int value) {
    if (value < 0) {
      CompilerDirectives.transferToInterpreter();
      throw new IllegalStateException("negative");
    }
    return value;
  }

  static int host(int value) {
    return value;
  }

  /** Typed reads declare UnexpectedResultException as their protocol (issue #9). */
  int readInt(Object value) throws UnexpectedResultException {
    if (value instanceof Integer i) {
      return i;
    }
    throw new UnexpectedResultException(value);
  }
}

/** TR-SLOW-PATH-EXCEPTIONS: SlowPathException is the re-specialization handoff. */
final class SlowPathHandoff extends Node {
  static long readInt(Object value) throws SlowPathException {
    if (value instanceof Integer integer) {
      return integer.longValue();
    }
    throw new SlowPathException();
  }
}

/** The typed-read protocol of an exported library (issue #9). */
@ExportLibrary(InteropLibrary.class)
final class TypedRecord implements TruffleObject {
  final Object value;

  TypedRecord(Object value) {
    this.value = value;
  }

  @ExportMessage
  long readLong() throws UnexpectedResultException {
    if (value instanceof Long l) {
      return l;
    }
    throw new UnexpectedResultException(value);
  }
}
