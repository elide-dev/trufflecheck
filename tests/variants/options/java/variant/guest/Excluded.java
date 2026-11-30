package variant.guest;

import org.graalvm.polyglot.Value;

/** Excluded by -XepOpt:Trufflecheck:TruffleHostInterop.exclude, an alias for hostinterop.exclude. */
final class Excluded {
  static Object unwrap(Value value) {
    return value;
  }
}
