package fixture;

import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives;

/** TR-PE-ASSERTIONS. */
final class PeConstant {
  static final int INT_KIND = 0;

  interface RecordValue {
    Object readInt(int index);

    Object readObject(int index);
  }

  /** Before: the query's answer is thrown away. */
  static Object readField(RecordValue value, int fieldKind, int fieldIndex) {
    CompilerDirectives.isPartialEvaluationConstant(fieldKind); // expect: TrufflePeConstantQueryIgnored
    return switch (fieldKind) {
      case INT_KIND -> value.readInt(fieldIndex);
      default -> value.readObject(fieldIndex);
    };
  }

  /** After: assert what compilation requires. */
  static Object readFieldAsserted(RecordValue value, int fieldKind, int fieldIndex) {
    CompilerAsserts.partialEvaluationConstant(fieldKind);
    CompilerAsserts.partialEvaluationConstant(fieldIndex);
    return switch (fieldKind) {
      case INT_KIND -> value.readInt(fieldIndex);
      default -> value.readObject(fieldIndex);
    };
  }

  /** Using the answer is fine. */
  static boolean branches(Object receiver) {
    if (CompilerDirectives.isPartialEvaluationConstant(receiver)) {
      return true;
    }
    boolean constant = CompilerDirectives.isPartialEvaluationConstant(receiver);
    return constant;
  }
}
