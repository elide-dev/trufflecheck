package fixture.heap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

@interface Frozen {}

/** Issue #17: initialized at build time, so all of this is frozen into the image heap. */
final class Registry {
  static final Map<String, Object> CACHE = new HashMap<>(); // expect: TruffleBuildTimeMutableStatic
  static final AtomicInteger COUNTER = new AtomicInteger(); // expect: TruffleBuildTimeMutableStatic
  static final ArrayList<String> NAMES = new ArrayList<>(); // expect: TruffleBuildTimeMutableStatic
  static final ThreadLocal<Object> CURRENT = new ThreadLocal<>(); // expect: TruffleStaticContextState
  static int instances; // expect: TruffleBuildTimeMutableStatic

  static final List<String> FIXED = List.of("a", "b");
  static final Map<String, Object> READ_ONLY = Collections.unmodifiableMap(new HashMap<>());
  static final int[] TABLE = {1, 2, 3};
  static final String NAME = "registry";
  @Frozen static final Map<String, Object> BACKENDS = new HashMap<>();
}
