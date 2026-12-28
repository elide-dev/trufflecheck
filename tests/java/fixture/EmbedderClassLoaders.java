package fixture;

/** Host/embedder/CLI code outside language.scope may use ClassLoader and Class.forName directly. */
final class EmbedderClassLoaders {
  static ClassLoader platform() {
    return ClassLoader.getPlatformClassLoader();
  }

  static ClassLoader system() {
    return ClassLoader.getSystemClassLoader();
  }

  static Class<?> load(String name) throws ClassNotFoundException {
    return Class.forName(name);
  }
}
