package fixture;

import com.oracle.truffle.api.Assumption;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.SlowPathException;
import com.oracle.truffle.api.nodes.UnexpectedResultException;
import java.util.Arrays;

final class CompilationFinalWrite extends Node {
  @CompilationFinal int cached;
  @CompilationFinal(dimensions = 1) int[] table = new int[4];
  @CompilationFinal(dimensions = 0) int[] reference = new int[4];
  @CompilationFinal Assumption stable = Assumption.create();
  int plain;

  CompilationFinalWrite() {
    cached = 1;
  }

  void unguarded(int value) {
    cached = value; // expect: TruffleCompilationFinalWrite
  }

  void element(int value) {
    table[0] = value; // expect: TruffleCompilationFinalWrite
  }

  void increment() {
    cached++; // expect: TruffleCompilationFinalWrite
  }

  void beyondDimensions(int value) {
    reference[0] = value;
  }

  void transferOnly(int value) {
    CompilerDirectives.transferToInterpreter();
    cached = value; // expect: TruffleCompilationFinalWrite
  }

  void invalidated(int value) {
    CompilerDirectives.transferToInterpreterAndInvalidate();
    cached = value;
  }

  void guarded(int value) {
    if (CompilerDirectives.isPartialEvaluationConstant(this)) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
    }
    cached = value;
  }

  void viaAssumption(int value) {
    stable.invalidate();
    cached = value;
  }

  @TruffleBoundary
  void boundary(int value) {
    cached = value;
  }

  void ordinary(int value) {
    plain = value;
  }
}

/** TR-SLOW-PATH-EXCEPTIONS, after: the SlowPathException throw already deoptimized and invalidated. */
final class IntegerValueNode extends Node {
  @CompilationFinal private boolean generic;

  long execute(Object value) {
    if (!generic) {
      try {
        return readInt(value);
      } catch (SlowPathException signal) {
        generic = true;
      }
    }
    return ((Number) value).longValue();
  }

  private static long readInt(Object value) throws SlowPathException {
    if (value instanceof Integer integer) {
      return integer.longValue();
    }
    throw new SlowPathException();
  }
}

/** TR-SLOW-PATH-EXCEPTIONS, before: a private RuntimeException signal establishes no slow path. */
final class RewriteValueNode extends Node {
  @CompilationFinal private boolean generic;
  @CompilationFinal private Object expected;

  long execute(Object value) {
    if (!generic) {
      try {
        return readInt(value);
      } catch (RewriteSignal signal) {
        generic = true; // expect: TruffleCompilationFinalWrite
      }
    }
    return ((Number) value).longValue();
  }

  Object typed(Object value) {
    try {
      return executeLong(value);
    } catch (UnexpectedResultException e) {
      expected = e.getResult();
      return expected;
    }
  }

  private static long executeLong(Object value) throws UnexpectedResultException {
    if (value instanceof Long l) {
      return l;
    }
    throw new UnexpectedResultException(value);
  }

  private static long readInt(Object value) {
    if (value instanceof Integer integer) {
      return integer.longValue();
    }
    throw new RewriteSignal(); // expect: TruffleStackfulException
  }

  private static final class RewriteSignal extends RuntimeException {}
}

/** TR-COMPILATION-FINAL: replacing a folded array reference needs invalidation. */
final class StorageNode extends Node {
  @CompilationFinal(dimensions = 0) private Object[] storage = new Object[1];

  void grow(int newSize) {
    storage = Arrays.copyOf(storage, newSize); // expect: TruffleCompilationFinalWrite
  }

  void growInvalidated(int newSize) {
    CompilerDirectives.transferToInterpreterAndInvalidate();
    storage = Arrays.copyOf(storage, newSize);
  }
}

/**
 * Not a node (issue #9): a one-time initializer of a freshly built object. Its fields fold only
 * through a constant receiver, and invalidating per object would be the bug (TR-DEOPT-STABILITY).
 */
final class Schema {
  @CompilationFinal int width;
  @CompilationFinal(dimensions = 1) int[] offsets;

  Schema finish(int width, int[] offsets) {
    this.width = width;
    this.offsets = offsets;
    return this;
  }
}
