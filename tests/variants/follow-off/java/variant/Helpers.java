package variant;

import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.Node;

abstract class DescribeNode extends Node {
  abstract Object execute(Object value);

  @Specialization
  Object run(Object value) {
    return Helpers.describe(value);
  }
}

/** Not followed under compiled.follow=off. */
final class Helpers {
  static String describe(Object value) {
    return value.toString() + java.util.List.of(value);
  }
}
