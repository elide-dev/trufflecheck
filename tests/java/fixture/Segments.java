package fixture;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Issue #12: MemorySegment accessors and layout VarHandles in compiled code. */
final class SegmentNode extends Node {
  // Issue #12 check 2: SegmentNode initializes at run time.
  static final VarHandle INT = ValueLayout.JAVA_INT.varHandle(); // expect: TruffleRuntimeInitConstant
  static final VarHandle BYTES = // expect: TruffleRuntimeInitConstant
      MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
  static VarHandle mutable;

  int read(MemorySegment segment, long offset) {
    return segment.get(ValueLayout.JAVA_INT, offset); // expect: TruffleRestrictedApi
  }

  void write(MemorySegment segment, long index, long value) {
    segment.setAtIndex(ValueLayout.JAVA_LONG, index, value); // expect: TruffleRestrictedApi
  }

  int handle(MemorySegment segment) {
    return (int) INT.get(segment, 0L); // expect: TruffleRestrictedApi
  }

  int view(byte[] bytes) {
    return (int) BYTES.get(bytes, 0);
  }

  @TruffleBoundary
  int boundary(MemorySegment segment) {
    return segment.get(ValueLayout.JAVA_INT, 0);
  }
}

/** Not compiled code: host-side segment access is fine. */
final class SegmentHost {
  static int read(MemorySegment segment) {
    return segment.get(ValueLayout.JAVA_INT, 0);
  }
}
