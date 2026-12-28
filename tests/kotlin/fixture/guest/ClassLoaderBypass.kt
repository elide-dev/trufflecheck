package fixture.guest

import com.oracle.truffle.api.TruffleLanguage.Env
import java.util.function.Supplier

object KClassLoaderBypass {
  fun platform(): ClassLoader = ClassLoader.getPlatformClassLoader() // expect: TruffleHostClassLoaderBypass

  fun system(): ClassLoader = ClassLoader.getSystemClassLoader() // expect: TruffleHostClassLoaderBypass

  fun loadByName(name: String): Class<*> = Class.forName(name) // expect: TruffleHostClassLoaderBypass

  fun loadWithLoader(name: String, loader: ClassLoader): Class<*> =
    Class.forName(name, false, loader) // expect: TruffleHostClassLoaderBypass

  fun platformRef(): Supplier<ClassLoader> = Supplier(ClassLoader::getPlatformClassLoader) // expect: TruffleHostClassLoaderBypass

  fun viaEnv(env: Env, name: String): Any {
    if (!env.isHostLookupAllowed) {
      throw SecurityException("Host class lookup is disabled")
    }
    return env.lookupHostSymbol(name)
  }

  @HostAccess
  fun markedPlatform(): ClassLoader = ClassLoader.getPlatformClassLoader()

  @Suppress("TruffleHostClassLoaderBypass")
  fun suppressedInternal(name: String): Class<*> =
    Class.forName(name, false, KClassLoaderBypass::class.java.classLoader)
}

object HostGateway {
  fun prebuilt(name: String): Class<*> = Class.forName(name, false, HostGateway::class.java.classLoader)
}
