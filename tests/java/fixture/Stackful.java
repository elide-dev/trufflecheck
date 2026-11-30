package fixture;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.nodes.Node;

/** Host-side code: validation in constructors and builders keeps its stack traces (issue #9). */
final class Stackful {
  final int limit;

  Stackful(int limit) {
    if (limit < 0) {
      throw new IllegalArgumentException("negative limit");
    }
    this.limit = limit;
  }

  static RuntimeException plain() {
    return new RuntimeException("x");
  }

  static ArithmeticException arithmetic() {
    return new ArithmeticException();
  }

  static RuntimeException anonymousStackless() {
    return new RuntimeException("x") {
      @Override
      public synchronized Throwable fillInStackTrace() {
        return this;
      }
    };
  }

  static final class Mine extends RuntimeException {
    Mine() {
      super("x");
    }
  }

  static final class Implicit extends IllegalStateException {}

  static final class Stackless extends RuntimeException {
    Stackless() {
      super("x", null, false, false);
    }

    Stackless(String message) {
      this();
    }
  }

  static class Overrides extends RuntimeException {
    @Override
    public synchronized Throwable fillInStackTrace() {
      return this;
    }
  }

  static final class Inherits extends Overrides {}

  static final class Control extends ControlFlowException {}

  static RuntimeException project() {
    return new Mine();
  }

  static RuntimeException exempt() {
    return new Stackless();
  }
}

/** Compiled code: every creation that fills in a stack trace. */
final class StackfulNode extends Node {
  Object execute(int value) {
    if (value < 0) {
      throw new ArithmeticException(); // expect: TruffleStackfulException expect: TruffleSkippedException
    }
    if (value == 0) {
      throw new Stackful.Mine(); // expect: TruffleStackfulException
    }
    if (value == 1) {
      throw new Stackful.Implicit(); // expect: TruffleStackfulException expect: TruffleSkippedException
    }
    if (value == 2) {
      throw new Stackful.Stackless("x");
    }
    if (value == 3) {
      throw new Stackful.Inherits();
    }
    if (value == 4) {
      throw new Stackful.Control();
    }
    if (value == 5) {
      throw new RuntimeException("x") {
        @Override
        public synchronized Throwable fillInStackTrace() {
          return this;
        }
      };
    }
    return value;
  }

  Object slowPath(int value) {
    CompilerDirectives.transferToInterpreter();
    return new IllegalStateException("x");
  }

  @TruffleBoundary
  Object boundary(int value) {
    return new IllegalStateException("x");
  }
}
