package variant;

import java.util.ArrayDeque;
import java.util.LinkedList;

final class Deque {
  static Object appended() {
    return new ArrayDeque<Object>(); // expect: TruffleForbiddenCollection
  }

  static Object kept() {
    return new LinkedList<Object>(); // expect: TruffleForbiddenCollection
  }
}
