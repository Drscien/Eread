package com.eread.companion

import android.icu.text.Transliterator

/**
 * OCR 文本归一化：把常见繁体字形转成简体，便于与本地书正文、人名索引对齐。
 * 某些字体下 ML Kit 会输出繁体字形（如 鮑/溫），直接匹配简体书名会失败。
 */
object OcrText {

    private val lock = Any()

    private val transliterator: Transliterator? by lazy {
        listOf("Traditional-Simplified", "Hant-Hans").firstNotNullOfOrNull { id ->
            runCatching { Transliterator.getInstance(id) }.getOrNull()
        }
    }

    /** ICU 不可用时（例如 JVM 单元测试）的保底映射。 */
    private val fallback = mapOf(
        '鮑' to '鲍', '溫' to '温', '爾' to '尔', '維' to '维', '羅' to '罗',
        '蘭' to '兰', '麗' to '丽', '瑪' to '玛', '倫' to '伦', '傑' to '杰',
        '亞' to '亚', '澤' to '泽', '薩' to '萨', '貝' to '贝', '納' to '纳',
        '諾' to '诺', '達' to '达', '萊' to '莱', '絲' to '丝', '凱' to '凯',
        '喬' to '乔', '愛' to '爱', '國' to '国', '東' to '东', '馬' to '马',
        '聖' to '圣', '戰' to '战', '軍' to '军', '團' to '团', '與' to '与',
        '為' to '为', '這' to '这', '個' to '个', '們' to '们', '時' to '时',
        '會' to '会', '說' to '说', '後' to '后', '來' to '来', '裡' to '里',
    )

    private val cache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 256
    }

    fun simplify(raw: String): String {
        if (raw.isEmpty()) return raw
        synchronized(cache) { cache[raw]?.let { return it } }
        val simple = runCatching {
            val t = transliterator
            if (t == null) {
                fallbackMap(raw)
            } else {
                synchronized(lock) { t.transliterate(raw) }
            }
        }.getOrElse { fallbackMap(raw) }
        synchronized(cache) { cache[raw] = simple }
        return simple
    }

    private fun fallbackMap(raw: String): String {
        if (raw.none { it in fallback }) return raw
        val sb = StringBuilder(raw.length)
        raw.forEach { sb.append(fallback[it] ?: it) }
        return sb.toString()
    }
}
