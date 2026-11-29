package com.eread.companion

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/** 本地导入书的索引与正文读取 */
class LocalStore(context: Context) {

    private val dir = File(context.filesDir, "local").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")

    @Volatile
    private var cachedBooks: List<LocalBook>? = null

    fun books(): List<LocalBook> {
        cachedBooks?.let { return it }
        if (!indexFile.exists()) {
            cachedBooks = emptyList()
            return emptyList()
        }
        val list = runCatching {
            val arr = JSONArray(indexFile.readText())
            (0 until arr.length()).mapNotNull { LocalBook.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        cachedBooks = list
        return list
    }

    fun findMatching(title: String): LocalBook? {
        val key = normalize(title)
        if (key.isEmpty()) return null
        val all = books()
        return all.firstOrNull { normalize(it.name) == key }
            ?: all.firstOrNull { normalize(it.name).contains(key) || key.contains(normalize(it.name)) }
    }

    fun save(book: LocalBook) {
        val all = books().filterNot { it.fileName == book.fileName }.toMutableList()
        all.add(book)
        writeIndex(all)
        cachedBooks = all.toList()
    }

    fun remove(book: LocalBook) {
        runCatching { File(dir, book.fileName).delete() }
        val remaining = books().filterNot { it.fileName == book.fileName }
        writeIndex(remaining)
        cachedBooks = remaining
    }

    fun chapterText(book: LocalBook, index: Int): String? =
        openReader(book)?.use { it.chapterText(book, index) }

    /** 一次检索共用同一个文件句柄，避免逐章 new RandomAccessFile。 */
    fun openReader(book: LocalBook): ChapterReader? = runCatching {
        ChapterReader(RandomAccessFile(File(dir, book.fileName), "r"))
    }.getOrNull()

    class ChapterReader internal constructor(private val raf: RandomAccessFile) : Closeable {
        fun chapterText(book: LocalBook, index: Int): String? {
            val chapter = book.chapters.getOrNull(index) ?: return null
            return runCatching {
                val len = (chapter.end - chapter.start).toInt()
                if (len <= 0) return null
                val buf = ByteArray(len)
                synchronized(raf) {
                    raf.seek(chapter.start)
                    raf.readFully(buf)
                }
                String(buf, Charsets.UTF_8)
            }.getOrNull()
        }

        override fun close() {
            runCatching { raf.close() }
        }
    }

    private fun writeIndex(list: List<LocalBook>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        indexFile.writeText(arr.toString())
    }

    private fun normalize(s: String): String =
        s.replace(Regex("[\\s\\p{Punct}·：:（）()《》\\[\\]]"), "").lowercase()
}
