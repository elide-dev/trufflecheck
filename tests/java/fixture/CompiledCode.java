package fixture;

import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RootNode;
import java.util.Map;

/** What the compiled-code predicate leaves out (issue #9): construction and metadata. */
final class DescribedNode extends Node {
  final String label;

  DescribedNode(String name) {
    if (name.isEmpty()) {
      throw new IllegalArgumentException("empty name: " + name);
    }
    this.label = "node " + name;
  }

  @Override
  public String toString() {
    return "DescribedNode(" + label + ")";
  }

  @Override
  public Map<String, Object> getDebugProperties() {
    return Map.of("label", label);
  }

  @Override
  public String getDescription() {
    return "described " + label;
  }

  /** Not an override: an ordinary method that compiled code may call. */
  String getName() {
    return "name " + label; // expect: TruffleMissingBoundary
  }
}

final class DescribedRoot extends RootNode {
  private final String name;

  DescribedRoot(String name) {
    super(null, new FrameDescriptor());
    this.name = "root " + name;
  }

  @Override
  public Object execute(VirtualFrame frame) {
    return name;
  }

  @Override
  public String getName() {
    return "fn " + name;
  }

  @Override
  public String getQualifiedName() {
    return "module." + name;
  }
}
