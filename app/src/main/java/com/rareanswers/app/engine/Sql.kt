package com.rareanswers.app.engine

/** Minimal read access to SQLite, so that the engine runs both on the phone and in JVM tests. */
interface Sql {
    fun <T> query(sql: String, args: List<Any> = emptyList(), map: (Row) -> T): List<T>
}

interface Row {
    fun int(i: Int): Int
    fun string(i: Int): String
    fun isNull(i: Int): Boolean
    fun intOrNull(i: Int): Int? = if (isNull(i)) null else int(i)
    fun stringOrNull(i: Int): String? = if (isNull(i)) null else string(i)
}
