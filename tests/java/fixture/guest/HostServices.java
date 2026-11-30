package fixture.guest;

import java.io.File;
import java.io.IOException;
import java.lang.ref.Cleaner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@interface HostAccess {}

@interface LookupOnly {}

/** TR-FILE-PRIVILEGES, TR-ENV-CAPABILITIES: host services that bypass the Env. */
final class HostServices {
  static Object services(Runnable task) throws IOException {
    var file = new File("guest.txt"); // expect: TruffleRestrictedApi
    var text = Files.readString(Path.of("guest.txt")); // expect: TruffleRestrictedApi expect: TruffleRestrictedApi
    var path = Paths.get("guest.txt"); // expect: TruffleRestrictedApi
    var home = System.getenv("HOME"); // expect: TruffleRestrictedApi
    System.out.println(text); // expect: TruffleRestrictedApi
    Runtime.getRuntime().exec(new String[] {"ls"}); // expect: TruffleRestrictedApi
    var process = new ProcessBuilder("ls"); // expect: TruffleRestrictedApi
    var thread = new Thread(task); // expect: TruffleRestrictedApi
    var worker = new Worker(); // expect: TruffleRestrictedApi
    if (home == null) {
      System.exit(1); // expect: TruffleRestrictedApi
    }
    return new Object[] {file, path, process, thread, worker};
  }

  @HostAccess
  static void marked(String message) {
    System.err.println(message);
  }

  static final class Worker extends Thread {}
}

/** The launcher is the embedding side: allowed by the policy. */
final class Launcher {
  static void main(String[] args) {
    System.out.println(String.join(" ", args));
    System.exit(0);
  }
}

/** Example groups switched on by the test policy (#18 finalization, #15 unordered construction). */
final class Resources {
  @LookupOnly final Map<String, Object> index = new HashMap<>();
  final Map<String, Object> ordered = new LinkedHashMap<>();
  final Map<String, Object> unordered = new HashMap<>(); // expect: TruffleRestrictedApi
  final Map<String, Object> literal = Map.of(); // expect: TruffleRestrictedApi
  final Cleaner cleaner = Cleaner.create(); // expect: TruffleRestrictedApi

  @Override
  @SuppressWarnings("removal")
  protected void finalize() { // expect: TruffleRestrictedApi
  }
}
