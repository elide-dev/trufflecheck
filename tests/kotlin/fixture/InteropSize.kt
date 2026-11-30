package fixture

import com.oracle.truffle.api.interop.InteropLibrary

// TR-INTEROP-ARRAY-SIZE.
object KInteropSize {
  // Before: the foreign size is narrowed before the bounds check.
  fun inRange(arrays: InteropLibrary, receiver: Any, start: Int, count: Int): Boolean {
    val size = arrays.getArraySize(receiver).toInt() // expect: TruffleInteropSizeNarrowing
    return start + count <= size
  }

  // After: long arithmetic for validation.
  fun checkArrayRange(arrays: InteropLibrary, receiver: Any, start: Int, count: Int): Boolean {
    val size = arrays.getArraySize(receiver)
    return start >= 0 && count >= 0 && start.toLong() + count <= size
  }

  fun buffer(buffers: InteropLibrary, receiver: Any): Short = buffers.getBufferSize(receiver).toShort() // expect: TruffleInteropSizeNarrowing

  fun widened(hashes: InteropLibrary, receiver: Any): Double = hashes.getHashSize(receiver).toDouble()

  fun checked(arrays: InteropLibrary, receiver: Any): Int = Math.toIntExact(arrays.getArraySize(receiver))
}
