package fixture

import com.oracle.truffle.api.CallTarget
import com.oracle.truffle.api.ContextThreadLocal
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary
import com.oracle.truffle.api.TruffleLanguage
import com.oracle.truffle.api.frame.VirtualFrame
import com.oracle.truffle.api.interop.InteropLibrary
import com.oracle.truffle.api.nodes.Node
import com.oracle.truffle.api.nodes.UnadoptableNode
import com.oracle.truffle.api.strings.TruffleString

class KSharedNode : Node(), UnadoptableNode

class KAdoptableNode : Node()

object KStaticContextState {
  var env: TruffleLanguage.Env? = null // expect: TruffleStaticContextState
  var target: CallTarget? = null // expect: TruffleStaticContextState
  var contextLocal: ContextThreadLocal<Any>? = null
  val shared = KSharedNode()
  val adoptable = KAdoptableNode() // expect: TruffleStaticContextState
}

val topLevelLocal = ThreadLocal<Any>() // expect: TruffleStaticContextState

class KInstanceState(val env: TruffleLanguage.Env)

// Issue #10: uncached nodes are shared, unadoptable singletons already.
object KText {
  private val read: TruffleString.ReadCharUTF16Node = TruffleString.ReadCharUTF16Node.getUncached()
  private val interop: InteropLibrary = InteropLibrary.getUncached()

  @TruffleBoundary
  fun first(text: TruffleString): Char = read.execute(text, 0)
}

abstract class KAllocateNode : Node() {
  abstract fun execute(frame: VirtualFrame, size: Int): Any
}

// Stands in for the DSL's generated factory.
class KAllocateNodeGen : KAllocateNode() {
  override fun execute(frame: VirtualFrame, size: Int): Any = arrayOfNulls<Any>(size)

  companion object {
    fun create(): KAllocateNode = KAllocateNodeGen()
  }
}

// TR-ADOPTION, before: an ordinary adoptable helper in a static field.
class KReserveNode : Node() {
  fun execute(frame: VirtualFrame, size: Int): Any = allocate.execute(frame, size)

  companion object {
    private val allocate: KAllocateNode = KAllocateNodeGen.create() // expect: TruffleStaticContextState
  }
}
