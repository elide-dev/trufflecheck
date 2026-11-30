package fixture;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.UnsupportedMessageException;

/** TR-INTEROP-ARRAY-SIZE. */
final class InteropSize {
  /** Before: the foreign size is narrowed before the bounds check. */
  static boolean inRange(InteropLibrary arrays, Object receiver, int start, int count)
      throws UnsupportedMessageException {
    int size = (int) arrays.getArraySize(receiver); // expect: TruffleInteropSizeNarrowing
    return start + count <= size;
  }

  /** After: long arithmetic for validation. */
  static boolean checkArrayRange(InteropLibrary arrays, Object receiver, int start, int count)
      throws UnsupportedMessageException {
    long size = arrays.getArraySize(receiver);
    return start >= 0 && count >= 0 && (long) start + count <= size;
  }

  static short buffer(InteropLibrary buffers, Object receiver) throws UnsupportedMessageException {
    return (short) (buffers.getBufferSize(receiver)); // expect: TruffleInteropSizeNarrowing
  }

  static double widened(InteropLibrary hashes, Object receiver) throws UnsupportedMessageException {
    return (double) hashes.getHashSize(receiver);
  }

  /** A checked conversion at an int-only API is the fix, not a finding. */
  static int checked(InteropLibrary arrays, Object receiver) throws UnsupportedMessageException {
    return Math.toIntExact(arrays.getArraySize(receiver));
  }
}
