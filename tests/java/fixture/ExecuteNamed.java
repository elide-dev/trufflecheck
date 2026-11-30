package fixture;

import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.Node;

/** TR-DSL-EXECUTE-ENTRIES, before: the helper can dispatch back through doValue. */
abstract class IncrementNode extends Node {
  public abstract int execute(int value);

  @Specialization
  protected int doValue(int value) {
    return executeHelper(value);
  }

  protected int executeHelper(int value) { // expect: TruffleExecuteNamedHelper
    return value + 1;
  }

  @Specialization
  protected long executeLong(long value) { // expect: TruffleExecuteNamedHelper
    return value + 1;
  }

  private int executePrivately(int value) {
    return value;
  }

  static int executeStatic(int value) {
    return value;
  }

  protected final int executeFinal(int value) {
    return value;
  }
}

/** TR-DSL-EXECUTE-ENTRIES, after. */
abstract class RenamedIncrementNode extends Node {
  public abstract int execute(int value);

  public abstract Object executeGeneric(Object value);

  @Specialization
  protected int doValue(int value) {
    return incrementValue(value);
  }

  protected int incrementValue(int value) {
    return value + 1;
  }
}

/** Not a DSL node: hand-written execute methods are its entry points. */
final class HandWrittenNode extends Node {
  int execute(int value) {
    return executeInner(value);
  }

  int executeInner(int value) {
    return value;
  }
}
