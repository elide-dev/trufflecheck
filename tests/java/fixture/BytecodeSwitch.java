package fixture;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.BytecodeInterpreterSwitch;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.ExplodeLoop.LoopExplosionKind;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.strings.TruffleString;

final class BytecodeSwitch extends Node {
  @CompilationFinal(dimensions = 1) final byte[] code = {0, 1, 2};

  int interpret() { // expect: TruffleBytecodeSwitch
    int bci = 0;
    int acc = 0;
    while (bci < code.length) {
      int op = code[bci];
      switch (op) {
        case 0 -> acc++;
        case 1 -> acc--;
        default -> acc = 0;
      }
      bci++;
    }
    return acc;
  }

  @BytecodeInterpreterSwitch
  int annotated() {
    int bci = 0;
    int acc = 0;
    while (bci < code.length) {
      switch (code[bci]) {
        case 0 -> acc++;
        default -> acc = 0;
      }
      bci++;
    }
    return acc;
  }

  @ExplodeLoop(kind = LoopExplosionKind.MERGE_EXPLODE)
  int merged() { // expect: TruffleBytecodeSwitch
    int bci = 0;
    int acc = 0;
    while (bci < code.length) {
      switch (code[bci]) {
        case 0 -> acc++;
        default -> acc = 0;
      }
      bci = CompilerDirectives.mergeExplodeKey(bci) + 1;
    }
    return acc;
  }
}

/** Issue #9: neither of these is bytecode dispatch. */
final class RecordNode extends Node {
  @CompilationFinal(dimensions = 1) private final byte[] kinds = {0, 1, 2};

  /** A record fill switching on storage kinds, in a boundary. */
  @TruffleBoundary
  void fill(Object[] row, long[] longs, double[] doubles) {
    for (int i = 0; i < kinds.length; i++) {
      switch (kinds[i]) {
        case 0 -> longs[i] = (Long) row[i];
        case 1 -> doubles[i] = (Double) row[i];
        default -> row[i] = null;
      }
    }
  }

  /** Partial evaluation unrolls the loop completely: one switch per element, no dispatch. */
  @ExplodeLoop
  int length(Object[] parts) {
    int length = 0;
    for (int i = 0; i < kinds.length; i++) {
      length +=
          switch (kinds[i]) {
            case 0 -> ((TruffleString) parts[i]).byteLength(TruffleString.Encoding.UTF_16) >> 1;
            case 1 -> digits((Integer) parts[i]);
            default -> 1;
          };
    }
    return length;
  }

  private static int digits(int value) {
    return value < 10 ? 1 : 2;
  }
}
