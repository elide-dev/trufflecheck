package fixture.guest

import com.oracle.truffle.api.TruffleLanguage.Env
import org.graalvm.options.OptionKey

// TR-ENV-OPTIONS, before: read once from the process, the same for every context.
object KSystemPropertyOptions {
  val strictInput: Boolean = java.lang.Boolean.getBoolean("example.StrictInput") // expect: TruffleSystemPropertyOption
  var depth: Int = 0

  init {
    depth = Integer.getInteger("example.depth", 8) // expect: TruffleSystemPropertyOption
  }

  fun configure() {
    depth = Integer.getInteger("example.depth", 8) // expect: TruffleSystemPropertyOption
  }

  // Read when needed, not stored in a static: not this rule's concern.
  fun lookup(): String? = System.getProperty("example.lookup")
}

val home: String? = System.getenv("EXAMPLE_HOME") // expect: TruffleSystemPropertyOption expect: TruffleRestrictedApi

// TR-ENV-OPTIONS, after: a declared option, read per context.
object KDeclaredOptions {
  val strictInput = OptionKey(false)

  fun strict(env: Env): Boolean = env.options.get(strictInput)
}
