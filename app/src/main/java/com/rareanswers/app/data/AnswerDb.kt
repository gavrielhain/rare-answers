package com.rareanswers.app.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.rareanswers.app.engine.Row
import com.rareanswers.app.engine.Sql
import java.io.File

/** The bundled answers database, unpacked once per version and opened read-only. */
class AnswerDb private constructor(private val db: SQLiteDatabase) : Sql {
    override fun <T> query(sql: String, args: List<Any>, map: (Row) -> T): List<T> =
        // Numbers are written into the text: bound arguments are always strings on Android.
        db.rawQuery(inline(sql, args), args.filterIsInstance<String>().toTypedArray()).use { c ->
            val row = CursorRow(c)
            ArrayList<T>(c.count).also { while (c.moveToNext()) it += map(row) }
        }

    private fun check() {
        val n = query("SELECT COUNT(*) FROM category WHERE size > 0") { it.int(0) }.first()
        check(n > 0) { "the answers database is empty" }
    }

    private fun inline(sql: String, args: List<Any>): String {
        if (args.none { it is Number }) return sql
        val rest = args.iterator()
        return buildString {
            for (ch in sql) {
                if (ch != '?') append(ch) else rest.next().let { if (it is Number) append(it) else append('?') }
            }
        }
    }

    private class CursorRow(private val c: Cursor) : Row {
        override fun int(i: Int) = c.getInt(i)
        override fun string(i: Int): String = c.getString(i)
        override fun isNull(i: Int) = c.isNull(i)
    }

    companion object {
        private const val NAME = "answers.db"

        /** Slow the first time after an update; call off the main thread. */
        fun open(context: Context): AnswerDb {
            val version = context.assets.open("$NAME.version").use { it.reader().readText().trim() }
            val dir = File(context.noBackupFilesDir, "db").apply { mkdirs() }
            val file = File(dir, "$version.db")
            if (!file.exists()) {
                dir.listFiles()?.forEach { it.delete() }
                val tmp = File(dir, "tmp")
                context.assets.open(NAME).use { from -> tmp.outputStream().use { from.copyTo(it, 1 shl 16) } }
                check(tmp.renameTo(file))
            }
            return try {
                AnswerDb(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)).also { it.check() }
            } catch (e: RuntimeException) {
                // A copy that was cut off in the middle is made again at the next start.
                file.delete()
                throw e
            }
        }
    }
}
