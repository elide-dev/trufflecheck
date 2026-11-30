package fixture;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.ContextThreadLocal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.UnadoptableNode;
import com.oracle.truffle.api.strings.TruffleString;

final class StaticContextState {
  static TruffleLanguage.Env env; // expect: TruffleStaticContextState
  static CallTarget target; // expect: TruffleStaticContextState
  static final ThreadLocal<Object> LOCAL = new ThreadLocal<>(); // expect: TruffleStaticContextState
  static ContextThreadLocal<Object> contextLocal;
  static final TruffleLanguage.ContextReference<Object> CONTEXT = null;
  static final Shared SHARED = new Shared();
  static final Adoptable ADOPTABLE = new Adoptable(); // expect: TruffleStaticContextState
  TruffleLanguage.Env instanceEnv;

  static final class Shared extends Node implements UnadoptableNode {}

  static final class Adoptable extends Node {}
}

/** Issue #10: uncached nodes are shared, unadoptable singletons already. */
final class Text {
  private static final TruffleString.ReadCharUTF16Node READ =
      TruffleString.ReadCharUTF16Node.getUncached();
  private static final InteropLibrary INTEROP = InteropLibrary.getUncached();

  @TruffleBoundary
  static char first(TruffleString text) {
    return READ.execute(text, 0);
  }
}

/** TR-ADOPTION, before: an ordinary adoptable helper in a static field. */
final class ReserveNode extends Node {
  private static final AllocateNode allocate = AllocateNodeGen.create(); // expect: TruffleStaticContextState

  Object execute(VirtualFrame frame, int size) {
    return allocate.execute(frame, size);
  }
}

/** TR-ADOPTION, after: each AST owns its helper as a child. */
final class AdoptingReserveNode extends Node {
  @Child private AllocateNode allocate = AllocateNodeGen.create();

  Object execute(VirtualFrame frame, int size) {
    return allocate.execute(frame, size);
  }
}

abstract class AllocateNode extends Node {
  abstract Object execute(VirtualFrame frame, int size);
}

/** Stands in for the DSL's generated factory. */
final class AllocateNodeGen extends AllocateNode {
  static AllocateNode create() {
    return new AllocateNodeGen();
  }

  @Override
  Object execute(VirtualFrame frame, int size) {
    return new Object[size];
  }
}
