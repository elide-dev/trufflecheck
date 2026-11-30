package fixture.guest

import java.io.File
import java.lang.ref.Cleaner
import java.nio.file.Files
import java.nio.file.Path

annotation class HostAccess

annotation class LookupOnly

// TR-FILE-PRIVILEGES, TR-ENV-CAPABILITIES: host services that bypass the Env.
object KHostServices {
  fun services(task: Runnable): Any {
    val file = File("guest.txt") // expect: TruffleRestrictedApi
    val text = Files.readString(Path.of("guest.txt")) // expect: TruffleRestrictedApi expect: TruffleRestrictedApi
    val home = System.getenv("HOME") // expect: TruffleRestrictedApi
    System.out.println(text) // expect: TruffleRestrictedApi
    val process = ProcessBuilder("ls") // expect: TruffleRestrictedApi
    val thread = Thread(task) // expect: TruffleRestrictedApi
    if (home == null) System.exit(1) // expect: TruffleRestrictedApi
    return listOf(file, process, thread)
  }

  @HostAccess
  fun marked(message: String) {
    System.err.println(message)
  }
}

// Example groups switched on by the test policy (#18 finalization, #15 unordered construction).
class KResources {
  @LookupOnly val index = HashMap<String, Any>()
  val ordered = LinkedHashMap<String, Any>()
  val unordered = java.util.HashMap<String, Any>() // expect: TruffleRestrictedApi
  val cleaner: Cleaner = Cleaner.create() // expect: TruffleRestrictedApi

  protected fun finalize() { // expect: TruffleRestrictedApi
  }
}
