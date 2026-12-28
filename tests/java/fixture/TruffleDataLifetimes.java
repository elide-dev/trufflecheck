package fixture;

import dev.elide.truffledata.csv.CsvSession;
import dev.elide.truffledata.json.JsonMessage;
import dev.elide.truffledata.json.JsonSession;
import dev.elide.truffledata.tape.TapeSnapshot;
import dev.elide.truffledata.tape.TapeValue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

final class TruffleDataLifetimes {
  static TapeValue STATIC_TAPE; // expect: TruffleDataTapeEscape
  private TapeValue savedField;
  private final JsonSession leakedField = JsonSession.open(); // expect: TruffleDataSessionScope

  // --- TruffleDataSessionScope positive cases ---

  static void unclosedJsonSession(byte[] bytes) {
    var session = JsonSession.open(); // expect: TruffleDataSessionScope
    session.validate(bytes);
  }

  static void unclosedCsvSession(byte[] bytes) {
    var session = CsvSession.open(); // expect: TruffleDataSessionScope
    session.validate(bytes);
  }

  static String chainedLeak(byte[] bytes) {
    try (var msg = JsonSession.open().decode(bytes)) { // expect: TruffleDataSessionScope
      return msg.root().stringValue();
    }
  }

  static Runnable voidLambdaLeak() {
    return () -> JsonSession.open(); // expect: TruffleDataSessionScope
  }

  // --- TruffleDataSessionScope negative cases ---

  static JsonSession factoryHelper() {
    return JsonSession.open();
  }

  static Supplier<JsonSession> supplierFactory() {
    return () -> JsonSession.open();
  }

  static void java9TryWithResources(byte[] bytes) {
    var session = JsonSession.open();
    try (session) {
      session.validate(bytes);
    }
  }

  static void explicitFinallyClose(byte[] bytes) {
    var session = JsonSession.open();
    try {
      session.validate(bytes);
    } finally {
      session.close();
    }
  }

  @SuppressWarnings("TruffleDataSessionScope")
  static JsonSession suppressedOpen() {
    var s = JsonSession.open();
    s.validate(new byte[0]);
    return s;
  }

  static final class ManagedHolder implements AutoCloseable {
    private final JsonSession owned = JsonSession.open();

    @Override
    public void close() {
      owned.close();
    }
  }

  // --- TruffleDataTapeEscape positive cases ---

  static TapeValue returnRoot(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      return msg.root(); // expect: TruffleDataTapeEscape
    }
  }

  static Object returnAliasedObject(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      Object alias = msg.root().member("id");
      return alias; // expect: TruffleDataTapeEscape
    }
  }

  static TapeValue[] returnArray(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      return new TapeValue[] {msg.root()}; // expect: TruffleDataTapeEscape
    }
  }

  static Iterable<TapeValue> returnElements(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      return msg.root().elements(); // expect: TruffleDataTapeEscape
    }
  }

  static TapeValue escapeBorrowCallback(byte[] bytes) {
    try (var session = JsonSession.open()) {
      return session.with(bytes, root -> root.member("x")); // expect: TruffleDataTapeEscape
    }
  }

  void assignFieldsAndOuter(byte[] bytes) {
    TapeValue outer = null;
    var outerArray = new TapeValue[1];
    var outerList = new ArrayList<TapeValue>();
    var outerMap = new HashMap<String, TapeValue>();
    var atomic = new AtomicReference<TapeValue>();
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      var root = msg.root();
      this.savedField = root; // expect: TruffleDataTapeEscape
      STATIC_TAPE = root; // expect: TruffleDataTapeEscape
      outer = root; // expect: TruffleDataTapeEscape
      outerArray[0] = root; // expect: TruffleDataTapeEscape
      outerList.add(root); // expect: TruffleDataTapeEscape
      outerMap.put("k", root); // expect: TruffleDataTapeEscape
      atomic.set(root); // expect: TruffleDataTapeEscape
    }
    if (outer != null) {
      outer.kind();
    }
  }

  static Supplier<String> returnCapturingLambda(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      var root = msg.root();
      return () -> root.stringValue(); // expect: TruffleDataTapeEscape
    }
  }

  static Supplier<String> returnMethodReference(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      var root = msg.root();
      return root::stringValue; // expect: TruffleDataTapeEscape
    }
  }

  static void storeAndSubmitCapturingLambda(byte[] bytes) {
    Supplier<String> deferred = null;
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      var root = msg.root();
      deferred = () -> root.stringValue(); // expect: TruffleDataTapeEscape
      CompletableFuture.supplyAsync(() -> root.stringValue()); // expect: TruffleDataTapeEscape
    }
    if (deferred != null) {
      deferred.get();
    }
  }

  // --- TruffleDataTapeEscape negative cases ---

  private static TapeValue childHelper(TapeValue parent, String key) {
    return parent.member(key);
  }

  static List<String> materializeInsideTry(byte[] bytes, List<String> keys) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      var root = msg.root();
      var localScratch = new TapeValue[] {childHelper(root, "nested")};
      var out = new ArrayList<String>();
      keys.forEach(k -> out.add(localScratch[0].member(k).stringValue()));
      return out;
    }
  }

  static long materializeInsideWith(byte[] bytes) {
    try (var session = JsonSession.open()) {
      return session.with(bytes, root -> root.longValue());
    }
  }

  static TapeSnapshot returnHeapSnapshot(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      return msg.snapshot();
    }
  }

  static TapeValue returnSnapshotRoot(byte[] bytes) {
    try (var session = JsonSession.open();
        var msg = session.decode(bytes)) {
      var snap = msg.snapshot();
      return snap.root();
    }
  }

  @SuppressWarnings("TruffleDataTapeEscape")
  static TapeValue suppressedEscape(JsonMessage external) {
    try (var session = JsonSession.open()) {
      session.validate(new byte[0]);
      return external.root();
    }
  }
}
