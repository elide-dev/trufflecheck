package fixture.heap

import java.util.concurrent.atomic.AtomicInteger

annotation class Frozen

// Issue #17: initialized at build time, so all of this is frozen into the image heap.
object KRegistry {
  val cache = HashMap<String, Any>() // expect: TruffleBuildTimeMutableStatic
  val counter = AtomicInteger() // expect: TruffleBuildTimeMutableStatic
  val names = mutableListOf<String>() // expect: TruffleBuildTimeMutableStatic
  var instances = 0 // expect: TruffleBuildTimeMutableStatic

  val fixed = listOf("a", "b")
  val table = intArrayOf(1, 2, 3)
  const val NAME = "registry"
  @Frozen val backends = HashMap<String, Any>()
}
