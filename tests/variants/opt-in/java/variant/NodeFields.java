package variant;

import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.nodes.Node;

@interface Mutable {}

/** Issue #14. */
final class LookupNode extends Node {
  int hits; // expect: TruffleMutableNodeField
  final String[] names; // expect: TruffleMutableNodeField
  @Mutable int counter;
  @Mutable final Object[] storage = new Object[4];
  @CompilationFinal int cached;
  @CompilationFinal(dimensions = 1) final String[] folded;
  final int size;
  static int shared;

  LookupNode(String[] names) {
    this.names = names;
    this.folded = names.clone();
    this.size = names.length;
    names[0] = "constructed";
  }
}

/** TR-EXECUTION-STATE, before: invocation state in a shared AST node. */
final class EvaluateNode extends Node {
  private final Object[] arguments = new Object[2]; // expect: TruffleMutableNodeField

  Object execute(Object first, Object second) {
    arguments[0] = first;
    arguments[1] = second;
    return invokeGuest(arguments);
  }

  static Object invokeGuest(Object[] arguments) {
    return arguments.length;
  }
}

/** TR-EXECUTION-STATE, after: execution-local state. */
final class LocalEvaluateNode extends Node {
  Object execute(Object first, Object second) {
    Object[] arguments = {first, second};
    return EvaluateNode.invokeGuest(arguments);
  }
}
