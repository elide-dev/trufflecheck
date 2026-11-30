package fixture;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.nodes.Node;

final class DeoptLoop extends Node {
  @CompilationFinal Object cached;
  @CompilationFinal boolean generic;

  static final class Failed extends ControlFlowException {}

  Object cycle(Object value) {
    if (value == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate(); // expect: TruffleDeoptLoop
      throw new Failed();
    }
    return value;
  }

  Object respecialize(Object value) {
    if (value == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      generic = true;
      return null;
    }
    return value;
  }

  Object delegates(Object value) {
    CompilerDirectives.transferToInterpreterAndInvalidate();
    return respecialize(value);
  }

  Object unbounded(Object value) {
    if (cached != value) { // expect: TruffleDeoptLoop
      CompilerDirectives.transferToInterpreterAndInvalidate();
      cached = value;
    }
    return cached;
  }

  Object bounded(Object value) {
    if (!generic && cached != value) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      if (cached == null) {
        cached = value;
      } else {
        generic = true;
      }
    }
    return generic ? value : cached;
  }

  /** The node's own field: the node is a constant, so this settles after one invalidation. */
  Object lazyOwn() {
    if (cached == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      cached = new Object();
    }
    return cached;
  }

  /** Lazily filling a field of a context object: once per context, from shared code. */
  Object lazyContext(GuestContext context) {
    if (context.table == null) { // expect: TruffleDeoptLoop
      CompilerDirectives.transferToInterpreterAndInvalidate();
      context.table = new Object();
    }
    return context.table;
  }
}

final class GuestContext {
  Object table;
}

/** TR-DEOPT-STABILITY, before: invalidates per guest object. */
final class OwnedResource {
  @CompilationFinal Object resource;

  Object getResource() {
    if (resource == null) { // expect: TruffleDeoptLoop
      CompilerDirectives.transferToInterpreterAndInvalidate();
      initializeResource();
    }
    return resource;
  }

  @TruffleBoundary
  void initializeResource() {
    resource = new Object();
  }
}

/** TR-DEOPT-STABILITY, after: invalidates only where the receiver is a compilation constant. */
final class StableResource {
  @CompilationFinal Object resource;

  Object getResource() {
    if (resource == null) {
      if (CompilerDirectives.isPartialEvaluationConstant(this)) {
        CompilerDirectives.transferToInterpreterAndInvalidate();
      }
      initializeResource();
    }
    return resource;
  }

  @TruffleBoundary
  void initializeResource() {
    resource = new Object();
  }

  private static Object shared;

  /** Static state is initialized once per process. */
  static Object shared() {
    if (shared == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      shared = new Object();
    }
    return shared;
  }
}
