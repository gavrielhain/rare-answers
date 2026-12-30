package com.rareanswers.app

import com.rareanswers.app.engine.Engine
import com.rareanswers.app.engine.Row
import com.rareanswers.app.engine.SentenceModel
import com.rareanswers.app.engine.Sql
import java.io.File
import java.nio.channels.FileChannel
import java.sql.DriverManager
import java.sql.ResultSet

/** The real bundled database, opened with JDBC. */
object TestDb : Sql {
    val file = listOf("src/main/assets/answers.db", "app/src/main/assets/answers.db").map(::File).first { it.exists() }
    private val c = DriverManager.getConnection("jdbc:sqlite:file:${file.path}?mode=ro&immutable=1")
    private val assets = file.parentFile
    val model by lazy {
        fun map(name: String) = File(assets, "model/$name").let { f -> f.inputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, 0, f.length()) } }
        SentenceModel(File(assets, "model/pieces.tsv").inputStream(), map("examples.bin"), map("questions.onnx"))
    }
    val engine by lazy { Engine(this).also { it.parser.meaning = model } }

    override fun <T> query(sql: String, args: List<Any>, map: (Row) -> T): List<T> = c.prepareStatement(sql).use { st ->
        args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
        st.executeQuery().use { rs ->
            val row = R(rs)
            ArrayList<T>().also { while (rs.next()) it += map(row) }
        }
    }

    private class R(private val rs: ResultSet) : Row {
        override fun int(i: Int) = rs.getInt(i + 1)
        override fun string(i: Int): String = rs.getString(i + 1)
        override fun isNull(i: Int) = rs.getObject(i + 1) == null
    }
}
