package fixture

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.nodes.Node
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.VarHandle
import java.nio.ByteOrder

// Issue #12: MemorySegment accessors and layout VarHandles in compiled code.
class KSegmentNode : Node() {
  fun read(segment: MemorySegment, offset: Long): Int = segment.get(ValueLayout.JAVA_INT, offset) // expect: TruffleRestrictedApi

  fun handle(segment: MemorySegment): Int = INT.get(segment, 0L) as Int // expect: TruffleRestrictedApi

  fun view(bytes: ByteArray): Int = BYTES.get(bytes, 0) as Int

  @TruffleBoundary
  fun boundary(segment: MemorySegment): Int = segment.get(ValueLayout.JAVA_INT, 0L)

  // Issue #12 check 2: KSegmentNode initializes at run time.
  companion object {
    val INT: VarHandle = ValueLayout.JAVA_INT.varHandle() // expect: TruffleRuntimeInitConstant
    val BYTES: VarHandle = MethodHandles.byteArrayViewVarHandle(IntArray::class.java, ByteOrder.LITTLE_ENDIAN) // expect: TruffleRuntimeInitConstant
  }
}
