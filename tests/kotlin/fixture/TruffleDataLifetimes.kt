package fixture

import dev.elide.truffledata.csv.CsvSession
import dev.elide.truffledata.json.JsonMessage
import dev.elide.truffledata.json.JsonSession
import dev.elide.truffledata.tape.TapeSnapshot
import dev.elide.truffledata.tape.TapeValue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier

object KTruffleDataStatic {
  var staticTape: TapeValue? = null // expect: TruffleDataTapeEscape
}

class KTruffleDataLifetimes {
  private var savedField: TapeValue? = null
  private val leakedField: JsonSession = JsonSession.open() // expect: TruffleDataSessionScope

  // --- TruffleDataSessionScope positive cases ---

  fun unclosedJsonSession(bytes: ByteArray) {
    val session = JsonSession.open() // expect: TruffleDataSessionScope
    session.validate(bytes)
  }

  fun unclosedCsvSession(bytes: ByteArray) {
    val session = CsvSession.open() // expect: TruffleDataSessionScope
    session.validate(bytes)
  }

  fun chainedLeak(bytes: ByteArray): String =
    JsonSession.open().decode(bytes).use { msg -> // expect: TruffleDataSessionScope
      msg.root().stringValue()
    }

  fun voidLambdaLeak(): Runnable = Runnable { JsonSession.open() } // expect: TruffleDataSessionScope

  // --- TruffleDataSessionScope negative cases ---

  fun factoryHelper(): JsonSession = JsonSession.open()

  fun supplierFactory(): Supplier<JsonSession> = Supplier { JsonSession.open() }

  fun localUse(bytes: ByteArray) {
    val session = JsonSession.open()
    session.use { it.validate(bytes) }
  }

  fun explicitFinallyClose(bytes: ByteArray) {
    val session = JsonSession.open()
    try {
      session.validate(bytes)
    } finally {
      session.close()
    }
  }

  @Suppress("TruffleDataSessionScope")
  fun suppressedOpen(): JsonSession {
    val s = JsonSession.open()
    s.validate(ByteArray(0))
    return s
  }

  class ManagedHolder : AutoCloseable {
    private val owned: JsonSession = JsonSession.open()

    override fun close() {
      owned.close()
    }
  }

  // --- TruffleDataTapeEscape positive cases ---

  fun returnRootImplicit(bytes: ByteArray): TapeValue =
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        msg.root() // expect: TruffleDataTapeEscape
      }
    }

  fun returnRootExplicit(bytes: ByteArray): TapeValue? {
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        return msg.root() // expect: TruffleDataTapeEscape
      }
    }
  }

  fun returnNullableBranch(bytes: ByteArray, flag: Boolean): TapeValue? =
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        if (flag) msg.root() else null // expect: TruffleDataTapeEscape
      }
    }

  fun escapeBorrowCallback(bytes: ByteArray): TapeValue =
    JsonSession.open().use { session ->
      session.with(bytes) { root -> root.member("x") } // expect: TruffleDataTapeEscape
    }

  fun assignFieldsAndOuter(bytes: ByteArray) {
    var outer: TapeValue? = null
    val outerArray = arrayOfNulls<TapeValue>(1)
    val outerList = ArrayList<TapeValue>()
    val atomic = AtomicReference<TapeValue>()
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        val root = msg.root()
        this.savedField = root // expect: TruffleDataTapeEscape
        KTruffleDataStatic.staticTape = root // expect: TruffleDataTapeEscape
        outer = root // expect: TruffleDataTapeEscape
        outerArray[0] = root // expect: TruffleDataTapeEscape
        outerList.add(root) // expect: TruffleDataTapeEscape
        atomic.set(root) // expect: TruffleDataTapeEscape
      }
    }
    outer?.kind()
  }

  fun returnCapturingLambda(bytes: ByteArray): () -> String =
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        val root = msg.root()
        ({ root.stringValue() }) // expect: TruffleDataTapeEscape
      }
    }

  fun submitCapturingLambda(bytes: ByteArray) {
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        val root = msg.root()
        CompletableFuture.supplyAsync { root.stringValue() } // expect: TruffleDataTapeEscape
      }
    }
  }

  // --- TruffleDataTapeEscape negative cases ---

  private fun childHelper(parent: TapeValue, key: String): TapeValue = parent.member(key)

  fun materializeInsideUse(bytes: ByteArray, keys: List<String>): List<String> =
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        val root = childHelper(msg.root(), "nested")
        val out = ArrayList<String>()
        keys.forEach { k -> out.add(root.member(k).stringValue()) }
        out
      }
    }

  fun materializeInsideWith(bytes: ByteArray): Long =
    JsonSession.open().use { session ->
      session.with(bytes) { root -> root.longValue() }
    }

  fun returnHeapSnapshot(bytes: ByteArray): TapeSnapshot =
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        msg.snapshot()
      }
    }

  fun returnSnapshotRoot(bytes: ByteArray): TapeValue =
    JsonSession.open().use { session ->
      session.decode(bytes).use { msg ->
        val snap = msg.snapshot()
        snap.root()
      }
    }

  @Suppress("TruffleDataTapeEscape")
  fun suppressedEscape(external: JsonMessage): TapeValue =
    JsonSession.open().use { session ->
      session.validate(ByteArray(0))
      external.root()
    }
}
