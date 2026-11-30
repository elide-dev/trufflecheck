package fixture;

import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.ExplodeLoop.LoopExplosionKind;
import com.oracle.truffle.api.nodes.Node;

final class ChildrenLoop extends Node {
  abstract static class Expression extends Node {
    abstract Object execute(VirtualFrame frame);
  }

  @Children final Expression[] arguments;

  ChildrenLoop(Expression[] arguments) {
    this.arguments = arguments;
  }

  Object[] unexploded(VirtualFrame frame) {
    var values = new Object[arguments.length];
    for (int i = 0; i < arguments.length; i++) { // expect: TruffleChildrenLoop
      values[i] = arguments[i].execute(frame);
    }
    for (Expression argument : arguments) { // expect: TruffleChildrenLoop
      argument.execute(frame);
    }
    return values;
  }

  @ExplodeLoop
  Object[] exploded(VirtualFrame frame) {
    var values = new Object[arguments.length];
    for (int i = 0; i < arguments.length; i++) {
      values[i] = arguments[i].execute(frame);
    }
    return values;
  }

  @ExplodeLoop
  int unbounded(int[] values, int count) {
    var sum = 0;
    for (int i = 0; i < count; i++) { // expect: TruffleChildrenLoop
      sum += values[i];
    }
    for (int value : values) { // expect: TruffleChildrenLoop
      sum += value;
    }
    return sum;
  }

  @ExplodeLoop
  int asserted(int[] values) {
    CompilerAsserts.partialEvaluationConstant(values.length);
    var sum = 0;
    for (int value : values) {
      sum += value;
    }
    return sum;
  }

  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  int unkeyed(int start) { // expect: TruffleChildrenLoop
    int pc = start;
    while (pc < 8) {
      pc++;
    }
    return pc;
  }

  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  int keyed(int start) {
    int pc = start;
    while (pc < 8) {
      pc = CompilerDirectives.mergeExplodeKey(pc) + 1;
    }
    return pc;
  }

  @ExplodeLoop
  int whileUnbounded(int[] values, int count) {
    int i = 0;
    int sum = 0;
    while (i < count) { // expect: TruffleChildrenLoop
      sum += values[i++];
    }
    do { // expect: TruffleChildrenLoop
      sum--;
    } while (sum > count);
    return sum;
  }

  /** The keyed dispatch loop's bound comes from the bytecode; a helper loop inside it is exploded too. */
  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  int dispatch(byte[] code, int end, int[] stack) {
    int bci = 0;
    int sp = 0;
    while (bci < end) {
      switch (code[bci]) {
        case 0 -> {
          for (int i = 0; i < sp; i++) { // expect: TruffleChildrenLoop
            stack[i] = 0;
          }
        }
        default -> sp++;
      }
      bci = CompilerDirectives.mergeExplodeKey(bci) + 1;
    }
    return sp;
  }
}

/** TR-LOOP-EXPLOSION, before: MERGE_EXPLODE also covers the runtime-sized and the helper loop. */
final class LoopExplosionBefore {
  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  static int process(int[] input, int[] components) { // expect: TruffleChildrenLoop
    int total = 0;
    for (int value : input) { // expect: TruffleChildrenLoop
      total += value;
    }
    for (int i = 0; i < 4; i++) { // expect: TruffleChildrenLoop
      total += components[i];
    }
    return total;
  }
}

/** TR-LOOP-EXPLOSION, after: the fixed-size loop gets its own method and kind. */
final class LoopExplosionAfter {
  static int process(int[] input, int[] components) {
    int total = 0;
    for (int value : input) {
      total += value;
    }
    return total + sumComponents(components);
  }

  @ExplodeLoop(kind = LoopExplosionKind.FULL_UNROLL)
  static int sumComponents(int[] components) {
    int total = 0;
    for (int i = 0; i < 4; i++) {
      total += components[i];
    }
    return total;
  }
}
