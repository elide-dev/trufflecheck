package variant.guest;

import org.graalvm.polyglot.Value;

/** hostinterop.scope comes from -XepOpt:Trufflecheck:hostinterop.scope. */
final class Guest {
  static Object unwrap(Value value) { // expect: TruffleHostInterop
    return value;
  }
}
