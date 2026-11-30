package fixture.heap

import java.lang.foreign.MemoryLayout
import java.lang.foreign.ValueLayout
import java.lang.invoke.VarHandle

// Initialized at build time (tests/buildtime.txt): its layout constants are in the image heap.
object KLayouts {
  val point: MemoryLayout = MemoryLayout.structLayout(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
  val x: VarHandle = ValueLayout.JAVA_INT.varHandle()
}
