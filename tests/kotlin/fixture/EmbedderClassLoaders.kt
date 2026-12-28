package fixture

object KEmbedderClassLoaders {
  fun platform(): ClassLoader = ClassLoader.getPlatformClassLoader()

  fun system(): ClassLoader = ClassLoader.getSystemClassLoader()

  fun load(name: String): Class<*> = Class.forName(name)
}
