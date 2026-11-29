package com.eread.companion

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DataActivity : Activity() {

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private lateinit var bookUrl: String
    private lateinit var bookName: String

    private var state: BookState? = null
    private var cards: List<Card> = emptyList()
    private val adapter = CardAdapter()

    private lateinit var currentPosValue: TextView
    private lateinit var latestPosValue: TextView
    private lateinit var emptyHint: TextView
    private lateinit var statusText: TextView
    private var loadGen = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        Theme.apply(this)
        super.onCreate(savedInstanceState)
        bookUrl = intent.getStringExtra("bookUrl").orEmpty()
        bookName = intent.getStringExtra("bookName").orEmpty()
        setContentView(buildRoot())
        loadState()
    }

    override fun onDestroy() {
        loadGen++
        super.onDestroy()
    }

    // ---------------- 界面骨架 ----------------

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.bg)
            setPadding(dp(20), dp(24), dp(20), 0)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "数据"
            textSize = 24f
            setTextColor(Theme.text)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "返回"
            textSize = 13f
            setTextColor(Theme.accent)
            background = rounded(0x1F7FB2FF, dp(10))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { finish() }
        })
        root.addView(header)

        root.addView(TextView(this).apply {
            text = bookName
            textSize = 13f
            setTextColor(Theme.sub)
            setPadding(0, dp(6), 0, dp(4))
        })

        statusText = TextView(this).apply {
            text = "加载中…"
            textSize = 11.5f
            setTextColor(Theme.faint)
            setPadding(0, dp(2), 0, dp(6))
        }
        root.addView(statusText)

        // 人物多时用 ListView 回收视图，避免一次性创建全部卡片
        val list = ListView(this).apply {
            divider = null
            dividerHeight = 0
            isVerticalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(20))
        }
        list.addHeaderView(buildPositionHeader(), null, false)
        list.addHeaderView(sectionTitle("人物档案"), null, false)
        emptyHint = TextView(this).apply {
            text = "还没有生成过人物概述"
            textSize = 12f
            setTextColor(Theme.faint)
            setPadding(0, dp(4), 0, dp(8))
            visibility = View.GONE
        }
        list.addFooterView(emptyHint, null, false)
        list.adapter = adapter
        root.addView(list, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        return root
    }

    private fun buildPositionHeader(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(sectionTitle("阅读位置"))
        val (currentRow, currentValue) = positionRow("当前页")
        currentPosValue = currentValue
        box.addView(currentRow)
        val (latestRow, latestValue) = positionRow("最新页")
        latestPosValue = latestValue
        box.addView(latestRow)
        return box
    }

    private fun positionRow(label: String): Pair<LinearLayout, TextView> {
        val value = TextView(this).apply {
            text = "—"
            textSize = 13f
            setTextColor(Theme.text)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
            addView(TextView(this@DataActivity).apply {
                text = label
                textSize = 13f
                setTextColor(Theme.sub)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(value)
        }
        return row to value
    }

    private fun sectionTitle(t: String): TextView = TextView(this).apply {
        text = t
        textSize = 12f
        setTextColor(Theme.accent)
        setPadding(0, dp(16), 0, dp(6))
    }

    // ---------------- 数据加载 ----------------

    private fun loadState() {
        val gen = ++loadGen
        statusText.visibility = View.VISIBLE
        statusText.text = "加载中…"
        Thread {
            var loaded = runCatching { BookState.load(this, bookUrl, bookName) }.getOrNull()
            if (loaded == null) {
                runOnUiThread {
                    if (gen != loadGen || isFinishing || isDestroyed) return@runOnUiThread
                    statusText.text = "读取档案失败"
                }
                return@Thread
            }
            if (loaded.cards.isEmpty() && loaded.latestPos == 0) {
                BookState.all(this).firstOrNull { it.bookName == bookName }?.let { loaded = it }
            }
            val finalState = loaded!!
            // 解析与索引清理都在后台完成，主线程只负责渲染；书与索引没变时跳过重复清理
            val store = Store(this)
            val signature = cleanupSignature(finalState)
            if (store.cleanupSignature(bookName) != signature) {
                runCatching {
                    cleanup(finalState)
                    store.setCleanupSignature(bookName, cleanupSignature(finalState))
                }
            }
            val sorted = finalState.cards.values.sortedByDescending { it.updatedAt }
            runOnUiThread {
                if (gen != loadGen || isFinishing || isDestroyed) return@runOnUiThread
                state = finalState
                cards = sorted
                statusText.visibility = View.GONE
                currentPosValue.text = formatPos(finalState.currentPos)
                latestPosValue.text = formatPos(finalState.latestPos)
                adapter.notifyDataSetChanged()
                emptyHint.visibility = if (cards.isEmpty()) View.VISIBLE else View.GONE
            }
        }.start()
    }

    private fun cleanupSignature(s: BookState): String {
        val local = runCatching { LocalStore(this).findMatching(bookName) }.getOrNull()
        val version = local?.let {
            it.fileName + ":" + it.chapters.size + ":" + (it.chapters.lastOrNull()?.end ?: 0L)
        }.orEmpty()
        return (version + "#" + s.cards.keys.sorted().joinToString("\u0000")).hashCode().toString()
    }

    /** 清理历史误建档案；只在后台线程调用。 */
    private fun cleanup(s: BookState): Boolean {
        var changed = false
        s.cards.entries.toList().forEach { (name, card) ->
            if (card.relations.contains("资料未载直接关系者") || card.relations.contains("B 是 A 的")) {
                val cleaned = card.relations.lines()
                    .filterNot { it.contains("资料未载直接关系者") || it.contains("B 是 A 的") }
                    .joinToString("\n").trim()
                s.cards[name] = card.copy(relations = cleaned)
                changed = true
            }
        }
        if (changed) s.save(this)

        // 用已有的书名索引清理历史误建的歧义档案，并把英文名换成中文全名
        runCatching {
            val local = LocalStore(this).findMatching(bookName) ?: return@runCatching
            val index = NameIndex(NameIndexStore.load(this, local))
            if (index.entities.isEmpty()) return@runCatching
            var indexChanged = false
            s.cards.keys.toList().forEach { rawKey ->
                val key = NameParser.cleanDescriptor(rawKey)
                if (key != rawKey) {
                    val moved = s.cards.remove(rawKey) ?: return@forEach
                    s.cards[key] = moved.copy(name = key)
                    indexChanged = true
                }
                val self = index.entities.firstOrNull { it.full == key }
                val near = NameMatcher.nearest(
                    key,
                    index.entities.filter { it.full != key && (self == null || it.count > self.count) },
                    Store(this).nameCloseDistance,
                )
                if (near != null) {
                    val from = s.cards.remove(key) ?: return@forEach
                    val to = s.cards[near.full]
                    s.cards[near.full] = if (to == null) {
                        from.copy(name = near.full, latin = near.latin.ifBlank { from.latin })
                    } else {
                        to.copy(
                            summary = listOf(to.summary, from.summary).filter { it.isNotBlank() }.joinToString("\n").take(600),
                            relations = mergeRelationText(to.relations, from.relations),
                        )
                    }
                    indexChanged = true
                    return@forEach
                }
                when (val r = index.resolve(key)) {
                    is NameResolution.NotFound -> {
                        val near = NameMatcher.nearest(key, index.entities)
                        if (near != null && near.full != key) {
                            val from = s.cards.remove(key) ?: return@forEach
                            val to = s.cards[near.full]
                            s.cards[near.full] = if (to == null) {
                                from.copy(name = near.full, latin = near.latin.ifBlank { from.latin })
                            } else {
                                to.copy(
                                    summary = listOf(to.summary, from.summary).filter { it.isNotBlank() }.joinToString("\n").take(600),
                                    relations = mergeRelationText(to.relations, from.relations),
                                )
                            }
                            indexChanged = true
                        }
                    }
                    is NameResolution.Ambiguous -> {
                        val card = s.cards[key]
                        if (card != null && card.summary.isBlank() && card.biography.isBlank() && card.relations.isBlank()) {
                            s.cards.remove(key)
                            indexChanged = true
                        }
                    }
                    is NameResolution.Unique -> {
                        val full = r.entity.full
                        if (full != key) {
                            val card = s.cards.remove(key) ?: return@forEach
                            s.cards[full] = card.copy(
                                name = full,
                                latin = r.entity.latin.ifBlank { card.latin },
                            )
                            indexChanged = true
                        }
                    }
                    else -> Unit
                }
            }
            if (indexChanged) {
                s.save(this)
                changed = true
            }
        }
        return changed
    }

    // ---------------- 列表 ----------------

    private class CardHolder(
        val root: LinearLayout,
        val name: TextView,
        val latin: TextView,
        val importance: TextView,
        val meta: TextView,
        val summaryBtn: TextView,
        val bioBtn: TextView,
        val relationBtn: TextView,
        val deleteBtn: TextView,
    )

    private inner class CardAdapter : BaseAdapter() {
        override fun getCount(): Int = cards.size
        override fun getItem(position: Int): Any = cards[position]
        override fun getItemId(position: Int): Long = cards[position].name.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val holder: CardHolder
            val view: View
            if (convertView == null) {
                holder = createCardHolder()
                view = holder.root
                view.tag = holder
            } else {
                view = convertView
                holder = view.tag as CardHolder
            }
            bindCard(holder, cards[position])
            return view
        }
    }

    private fun createCardHolder(): CardHolder {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Theme.card, dp(12))
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val nameBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val name = TextView(this).apply {
            textSize = 15f
            setTextColor(Theme.text)
        }
        val latin = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Theme.faint)
            setPadding(0, dp(2), 0, 0)
        }
        nameBox.addView(name)
        nameBox.addView(latin)
        top.addView(nameBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val importance = TextView(this).apply {
            textSize = 10f
            setTextColor(Theme.accent)
            background = rounded(0x1F7FB2FF, dp(8))
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        top.addView(importance)
        box.addView(top)

        val meta = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Theme.faint)
            setPadding(0, dp(5), 0, dp(6))
        }
        box.addView(meta)

        fun action(label: String, accent: Boolean): TextView = TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            isSingleLine = true
            setTextColor(if (accent) Theme.accent else 0xFFE57373.toInt())
            setPadding(dp(2), dp(7), dp(2), dp(7))
            background = rounded(if (accent) Theme.chip else 0xFF2A1C1F.toInt(), dp(8))
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val summaryBtn = action("最新概述", true)
        val bioBtn = action("详细档案", true)
        val relationBtn = action("人物关系", true)
        val deleteBtn = action("删除", false)
        listOf(summaryBtn, bioBtn, relationBtn, deleteBtn).forEachIndexed { i, btn ->
            actions.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < 3) rightMargin = dp(6)
            })
        }
        box.addView(actions)
        outer.addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return CardHolder(outer, name, latin, importance, meta, summaryBtn, bioBtn, relationBtn, deleteBtn)
    }

    private fun bindCard(h: CardHolder, card: Card) {
        h.name.text = card.name
        h.latin.text = card.latin
        h.latin.visibility = if (card.latin.isBlank()) View.GONE else View.VISIBLE
        h.importance.text = card.importance
        val place = if (card.pos > 0) formatPos(card.pos) else "位置未记录"
        h.meta.text = place + " · 更新 " + card.updates + " 次 · " + time(card.updatedAt)
        h.summaryBtn.setOnClickListener { openSummary(card) }
        h.bioBtn.setOnClickListener { openBiography(card) }
        h.relationBtn.setOnClickListener { openRelation(card) }
        h.deleteBtn.setOnClickListener { confirmDelete(card) }
    }

    private fun openSummary(card: Card) {
        val s = state ?: return
        startActivity(Intent(this, SummaryActivity::class.java)
            .putExtra("bookUrl", s.bookUrl)
            .putExtra("bookName", s.bookName)
            .putExtra("character", card.name))
    }

    private fun openBiography(card: Card) {
        val s = state ?: return
        startActivity(Intent(this, BiographyActivity::class.java)
            .putExtra("bookUrl", s.bookUrl)
            .putExtra("bookName", s.bookName)
            .putExtra("character", card.name))
    }

    private fun openRelation(card: Card) {
        val s = state ?: return
        startActivity(Intent(this, RelationActivity::class.java)
            .putExtra("bookUrl", s.bookUrl)
            .putExtra("bookName", s.bookName)
            .putExtra("character", card.name))
    }

    private fun confirmDelete(card: Card) {
        AlertDialog.Builder(this)
            .setTitle("删除人物档案")
            .setMessage("确定删除「" + card.name + "」的档案？")
            .setPositiveButton("删除") { _, _ ->
                val s = state ?: return@setPositiveButton
                s.cards.remove(card.name)
                s.save(this@DataActivity)
                cards = s.cards.values.sortedByDescending { it.updatedAt }
                adapter.notifyDataSetChanged()
                emptyHint.visibility = if (cards.isEmpty()) View.VISIBLE else View.GONE
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun mergeRelationText(a: String, b: String): String {
        val lines = LinkedHashSet<String>()
        (a + "\n" + b).lines().map { it.trim() }.filter { it.isNotBlank() }.forEach { lines.add(it) }
        return lines.joinToString("\n")
    }

    private fun formatPos(pos: Int): String {
        if (pos <= 0) return "—"
        val chapter = Position.chapterOf(pos) + 1
        val offset = Position.posOf(pos)
        return "第 " + chapter + " 项 · 第 " + (offset / 330 + 1) + " 页（约）"
    }

    private fun time(t: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(t))

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(color)
    }
}
