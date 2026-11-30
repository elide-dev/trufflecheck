package variant

fun appended(): Any = java.util.ArrayDeque<Any>() // expect: TruffleForbiddenCollection

fun kept(): Any = java.util.LinkedList<Any>() // expect: TruffleForbiddenCollection
