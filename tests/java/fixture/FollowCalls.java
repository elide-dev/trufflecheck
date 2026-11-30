package fixture;

import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.Node;
import java.util.List;
import java.util.function.Supplier;

@interface HostOnly {}

/** Issue #13: partial evaluation reaches helpers that compiled code calls. */
abstract class DescribeNode extends Node {
  abstract Object execute(Object value);

  @Specialization
  Object run(Object value) {
    Helpers.describe(value);
    Helpers.boundary(value);
    Helpers.never(value);
    HostHelpers.host(value);
    new Formatter().format(value);
    new OpenFormatter().format(value);
    Supplier<Object> later = () -> Helpers.lambdaOnly(value);
    if (value == null) {
      CompilerDirectives.transferToInterpreter();
      Helpers.afterTransfer(value);
    }
    return later;
  }
}

final class Helpers {
  static String describe(Object value) {
    return value.toString() + suffix(value); // expect: TruffleMissingBoundary expect: TruffleMissingBoundary
  }

  /** Reached through describe. */
  private static String suffix(Object value) {
    return List.of(value).toString(); // expect: TruffleMissingBoundary expect: TruffleMissingBoundary
  }

  @TruffleBoundary
  static String boundary(Object value) {
    return value.toString();
  }

  static String never(Object value) {
    CompilerAsserts.neverPartOfCompilation();
    return value.toString();
  }

  static String lambdaOnly(Object value) {
    return value.toString();
  }

  static String afterTransfer(Object value) {
    return value.toString();
  }
}

/** compiled.never in the test policy: calls into it aren't followed. */
@HostOnly
final class HostHelpers {
  static String host(Object value) {
    return value.toString();
  }
}

/** A final class: its instance methods can't be overridden, so the call is followed. */
final class Formatter {
  String format(Object value) {
    return String.valueOf(value); // expect: TruffleMissingBoundary
  }
}

/** Overridable: the call could dispatch anywhere, so it isn't followed. */
class OpenFormatter {
  String format(Object value) {
    return String.valueOf(value);
  }
}

/** Not called from compiled code. */
final class Unreached {
  static String describe(Object value) {
    return value.toString();
  }
}

/** A static factory on a node class builds the tree: the builders it calls don't run compiled. */
final class BuiltNode extends Node {
  static BuiltNode create(Object source) {
    return Builders.build(source);
  }

  Object execute(Object value) {
    return value;
  }
}

final class Builders {
  static BuiltNode build(Object source) {
    String name = List.of(source).toString();
    return name.isEmpty() ? new BuiltNode() : new BuiltNode();
  }
}
