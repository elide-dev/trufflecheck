package fixture.heap;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;

/** Initialized at build time (tests/buildtime.txt): its layout constants are in the image heap. */
final class Layouts {
  static final MemoryLayout POINT = MemoryLayout.structLayout(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
  static final VarHandle X = ValueLayout.JAVA_INT.varHandle();
}
