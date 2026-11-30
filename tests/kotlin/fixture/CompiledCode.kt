package fixture

import com.oracle.truffle.api.frame.FrameDescriptor
import com.oracle.truffle.api.frame.VirtualFrame
import com.oracle.truffle.api.nodes.Node
import com.oracle.truffle.api.nodes.RootNode

// What the compiled-code predicate leaves out (issue #9): construction and metadata.
class KDescribedNode(name: String) : Node() {
  private val label = "node $name"

  init {
    require(name.isNotEmpty()) { "empty name: $name" }
  }

  constructor(name: String, suffix: String) : this("$name$suffix") {
    check(suffix.isNotEmpty()) { "empty suffix: $suffix" }
  }

  override fun toString(): String = "KDescribedNode($label)"

  override fun getDebugProperties(): Map<String, Any> = mapOf("label" to label)

  override fun getDescription(): String = "described $label"

  // Not an override: an ordinary function that compiled code may call.
  fun getName(): String = "name $label" // expect: TruffleMissingBoundary
}

class KDescribedRoot(name: String) : RootNode(null, FrameDescriptor()) {
  private val name = "root $name"

  override fun execute(frame: VirtualFrame): Any = name

  override fun getName(): String = "fn $name"

  override fun getQualifiedName(): String = "module.$name"
}
