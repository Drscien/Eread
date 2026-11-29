package com.eread.companion

/** OCR 近似名匹配：长度≥4 且编辑距离≤1 才认为是同一人的误读。 */
object NameMatcher {

    fun close(a: String, b: String, maxDistance: Int = 1): Boolean {
        if (a == b) return false
        if (a.length < 4 || b.length < 4) return false
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        return distance(a, b) <= maxDistance
    }

    fun nearest(name: String, entities: List<NameEntity>, maxDistance: Int = 1): NameEntity? =
        entities.filter {
            close(name, it.full, maxDistance) || (it.base.length >= 4 && close(name, it.base, maxDistance))
        }.maxByOrNull { it.count }

    /**
     * 把 OCR 名字映射回书里的规范写法：先做繁简归一，再允许一个形近字误差。
     * 带世次时要求世次完全一致，避免把「四世」误并到「五世」。
     */
    fun canonicalName(raw: String, entities: List<NameEntity>, maxDistance: Int = 1): String? {
        val text = OcrText.simplify(raw).trim()
        if (text.length < 2) return null
        entities.firstOrNull { OcrText.simplify(it.full) == text }?.let { return it.full }

        val parsed = NameParser.parse(text) ?: return null
        // 带「·」的长名结构复杂，只接受精确写法，避免映射到同基名的其他人
        if (parsed.segments.size > 1) return null
        if (parsed.regnal.isEmpty()) {
            // 只有基名：映射到书里的规范基名，不擅自指定世次
            val bases = entities.map { OcrText.simplify(it.base) }.distinct()
            bases.firstOrNull { it == text }?.let { return it }
            if (text.length >= 3) {
                bases.firstOrNull { b ->
                    b.length == text.length &&
                        b.first() == text.first() &&
                        (text.length > 3 || b.last() == text.last()) &&
                        distance(text, b) <= maxDistance
                }?.let { return it }
            }
            return null
        }

        entities.forEach { e ->
            val ep = NameParser.parse(OcrText.simplify(e.full)) ?: return@forEach
            if (ep.regnal != parsed.regnal) return@forEach
            if (ep.base.length != parsed.base.length || ep.base.first() != parsed.base.first()) return@forEach
            if (parsed.base.length == 3 && ep.base.last() != parsed.base.last()) return@forEach
            if (distance(parsed.base, ep.base) <= maxDistance) return e.full
        }
        return null
    }

    /**
     * 判断名字是否出现在归一化文本里，允许一个形近字误差。
     * 带世次的名字要求世次原样出现，避免把不同世次当成同一人。
     */
    fun textContains(simplifiedText: String, simplifiedName: String, maxDistance: Int = 1): Boolean {
        if (simplifiedName.length < 3) return simplifiedText.contains(simplifiedName)
        if (simplifiedText.contains(simplifiedName)) return true

        val parsed = NameParser.parse(simplifiedName)
        val base = parsed?.base ?: simplifiedName
        val regnal = parsed?.regnal.orEmpty()
        if (base.length < 3 || simplifiedText.length < base.length) return false
        // 拉丁名不做这种中文世次滑窗匹配，交给精确匹配/已有逻辑
        if (base.first().code < 128) return false

        val first = base[0]
        var i = simplifiedText.indexOf(first)
        while (i >= 0 && i + base.length <= simplifiedText.length) {
            if (regnal.isEmpty() || simplifiedText.startsWith(regnal, i + base.length)) {
                val window = simplifiedText.substring(i, i + base.length)
                if (distance(window, base) <= maxDistance &&
                    (base.length > 3 || window.last() == base.last())) return true
            }
            i = simplifiedText.indexOf(first, i + 1)
        }
        return false
    }

    private fun distance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(
                    dp[j] + 1,
                    dp[j - 1] + 1,
                    prev + if (a[i - 1] == b[j - 1]) 0 else 1,
                )
                prev = tmp
            }
        }
        return dp[b.length]
    }
}
