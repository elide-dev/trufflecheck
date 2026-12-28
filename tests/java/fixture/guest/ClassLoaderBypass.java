package fixture.guest;

import com.oracle.truffle.api.TruffleLanguage.Env;
import java.util.function.Function;
import java.util.function.Supplier;

final class ClassLoaderBypass {
  static ClassLoader platform() {
    return ClassLoader.getPlatformClassLoader(); // expect: TruffleHostClassLoaderBypass
  }

  static ClassLoader system() {
    return ClassLoader.getSystemClassLoader(); // expect: TruffleHostClassLoaderBypass
  }

  static Class<?> loadByName(String name) throws ClassNotFoundException {
    return Class.forName(name); // expect: TruffleHostClassLoaderBypass
  }

  static Class<?> loadWithLoader(String name, ClassLoader loader) throws ClassNotFoundException {
    return Class.forName(name, false, loader); // expect: TruffleHostClassLoaderBypass
  }

  static Supplier<ClassLoader> platformRef() {
    return ClassLoader::getPlatformClassLoader; // expect: TruffleHostClassLoaderBypass
  }

  static Function<String, Class<?>> forNameRef() {
    return name -> {
      try {
        return Class.forName(name); // expect: TruffleHostClassLoaderBypass
      } catch (ClassNotFoundException e) {
        return Object.class;
      }
    };
  }

  /** Proper Truffle host lookup: honors allowHostClassLookup and HostAccess.NONE. */
  static Object viaEnv(Env env, String name) {
    if (!env.isHostLookupAllowed()) {
      throw new SecurityException("Host class lookup is disabled");
    }
    return env.lookupHostSymbol(name);
  }

  /** Reviewed option-gated crossing: marked or suppressed explicitly. */
  @HostAccess
  static ClassLoader markedPlatform() {
    return ClassLoader.getPlatformClassLoader();
  }

  @SuppressWarnings("TruffleHostClassLoaderBypass")
  static Class<?> suppressedInternal(String name) throws ClassNotFoundException {
    return Class.forName(name, false, ClassLoaderBypass.class.getClassLoader());
  }
}

/** Allowlisted gateway class (hostclassloader.allow in policy.properties). */
final class HostGateway {
  static Class<?> prebuilt(String name) throws ClassNotFoundException {
    return Class.forName(name, false, HostGateway.class.getClassLoader());
  }
}
