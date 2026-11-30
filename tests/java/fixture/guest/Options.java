package fixture.guest;

import com.oracle.truffle.api.Option;
import com.oracle.truffle.api.TruffleLanguage.Env;
import org.graalvm.options.OptionCategory;
import org.graalvm.options.OptionKey;
import org.graalvm.options.OptionStability;

/** TR-ENV-OPTIONS, before: read once from the process, the same for every context. */
final class SystemPropertyOptions {
  static final boolean STRICT_INPUT = Boolean.getBoolean("example.StrictInput"); // expect: TruffleSystemPropertyOption
  static final String HOME = System.getenv("EXAMPLE_HOME"); // expect: TruffleSystemPropertyOption expect: TruffleRestrictedApi
  static int depth;

  static {
    depth = Integer.getInteger("example.depth", 8); // expect: TruffleSystemPropertyOption
  }

  static void configure() {
    depth = Integer.getInteger("example.depth", 8); // expect: TruffleSystemPropertyOption
  }

  /** Read when needed, not stored in a static: not this rule's concern. */
  static String lookup() {
    return System.getProperty("example.lookup");
  }
}

/** TR-ENV-OPTIONS, after: a declared option, read per context. */
final class DeclaredOptions {
  @Option(
      help = "Reject input outside the strict language subset.",
      category = OptionCategory.USER,
      stability = OptionStability.STABLE)
  static final OptionKey<Boolean> StrictInput = new OptionKey<>(false);

  static boolean strict(Env env) {
    return env.getOptions().get(StrictInput);
  }
}
