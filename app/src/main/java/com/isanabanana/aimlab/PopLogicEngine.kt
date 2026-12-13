package com.isanabanana.aimlab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.caverock.androidsvg.SVG
import com.isanabanana.aim.Component
import com.isanabanana.aim.GameObject
import com.isanabanana.aim.GameTouchEvent
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs
import kotlin.math.min

internal enum class BubbleType { NORMAL, NEIGHBOR, CHAIN, OBSTACLE }

internal data class BubbleDefinition(
    val id: String,
    val x: Float,
    val y: Float,
    val type: BubbleType,
    val neighbors: List<String> = emptyList()
)

internal data class PopLevel(
    val id: String,
    val title: String,
    val background: String,
    val layoutType: String,
    val bubbles: List<BubbleDefinition>,
    val maxMoves: Int,
    val goal: String
)

internal data class LevelCatalogEntry(val id: String, val title: String)

internal object PopLevelLoader {
    fun catalog(context: Context): List<LevelCatalogEntry> {
        val json = context.assets.open("levels/catalog.json").bufferedReader().use { it.readText() }
        val entries = JSONObject(json).getJSONArray("levels")
        return (0 until entries.length()).map { index ->
            val item = entries.getJSONObject(index)
            LevelCatalogEntry(item.getString("id"), item.optString("title", item.getString("id")))
        }
    }

    fun load(context: Context, assetPath: String): PopLevel {
        val json = context.assets.open(assetPath).bufferedReader().use { it.readText() }
        val root = JSONObject(json)
        val board = root.getJSONObject("board")
        val layout = board.getJSONObject("layout")
        val layoutType = layout.optString("type", "manual")
        val bubbles = when (layoutType) {
            "grid" -> buildGrid(layout)
            "mask" -> readMaskPoints(layout)
            else -> readManual(root)
        }
        require(bubbles.isNotEmpty()) { "Level has no bubbles: ${root.optString("id")}" }
        require(bubbles.map { it.id }.distinct().size == bubbles.size) { "Bubble IDs must be unique." }
        val ids = bubbles.map { it.id }.toSet()
        require(bubbles.all { it.x in 0f..1f && it.y in 0f..1f }) {
            "Bubble coordinates must be normalized between 0 and 1."
        }
        require(bubbles.all { bubble -> bubble.neighbors.all { it in ids } }) {
            "A bubble references an unknown neighbor."
        }
        val goal = root.optJSONObject("goal")?.optString("type", "all_popped") ?: "all_popped"
        return PopLevel(
            id = root.optString("id", "level"),
            title = root.optString("name", "Pop Logic"),
            background = root.getString("background"),
            layoutType = layoutType,
            bubbles = bubbles,
            maxMoves = root.optJSONObject("limits")?.optInt("maxMoves", 0) ?: 0,
            goal = goal
        )
    }

    private fun readManual(root: JSONObject): List<BubbleDefinition> {
        val array = root.getJSONArray("bubbles")
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            bubbleFromJson(item)
        }
    }

    private fun readMaskPoints(layout: JSONObject): List<BubbleDefinition> {
        // Mask points are authored in normalized SVG viewBox coordinates.
        val array = layout.getJSONArray("points")
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            bubbleFromJson(item)
        }
    }

    private fun buildGrid(layout: JSONObject): List<BubbleDefinition> {
        val rows = layout.getInt("rows")
        val columns = layout.getInt("columns")
        require(rows in 1..20 && columns in 1..20) { "Grid dimensions must be 1..20." }
        val startX = layout.optDouble("startX", 0.2).toFloat()
        val startY = layout.optDouble("startY", 0.3).toFloat()
        val gapX = layout.optDouble("gapX", 0.15).toFloat()
        val gapY = layout.optDouble("gapY", 0.12).toFloat()
        val types = layout.optJSONArray("types")
        return buildList {
            for (row in 0 until rows) for (column in 0 until columns) {
                val index = row * columns + column
                val type = types?.optString(index, "normal") ?: "normal"
                add(BubbleDefinition(
                    id = "b_${row}_${column}",
                    x = startX + column * gapX,
                    y = startY + row * gapY,
                    type = parseType(type)
                ))
            }
        }
    }

    private fun bubbleFromJson(item: JSONObject): BubbleDefinition {
        val neighborsJson = item.optJSONArray("neighbors")
        val neighbors = if (neighborsJson == null) emptyList() else
            (0 until neighborsJson.length()).map { neighborsJson.getString(it) }
        return BubbleDefinition(
            id = item.getString("id"),
            x = item.getDouble("x").toFloat(),
            y = item.getDouble("y").toFloat(),
            type = parseType(item.optString("type", "normal")),
            neighbors = neighbors
        )
    }

    private fun parseType(value: String): BubbleType = when (value.lowercase()) {
        "neighbor" -> BubbleType.NEIGHBOR
        "chain" -> BubbleType.CHAIN
        "obstacle" -> BubbleType.OBSTACLE
        else -> BubbleType.NORMAL
    }
}

/** SVG board art plus code-rendered, data-driven Pop It bubbles. */
internal class PopLogicBoardComponent(
    private val context: Context,
    private val level: PopLevel,
    private val onSolved: () -> Unit
) : Component() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val states = level.bubbles.associate { it.id to false }.toMutableMap()
    private var moves = 0
    private var solved = false
    private var svg: SVG? = null
    private val board = RectF(12f, 92f, 348f, 568f)
    private val radius = 18f

    override fun onAttach() {
        svg = runCatching { SVG.getFromAsset(context.assets, level.background) }.getOrNull()
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(board.left, board.top)
        svg?.renderToCanvas(canvas, RectF(0f, 0f, board.width(), board.height()))
        canvas.restoreToCount(save)

        drawHeader(canvas)
        for (bubble in level.bubbles) drawBubble(canvas, bubble)
        if (solved) {
            paint.color = Color.rgb(35, 112, 83)
            canvas.drawRoundRect(44f, 270f, 316f, 350f, 18f, 18f, paint)
            paint.color = Color.WHITE
            paint.textSize = 24f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("LEVEL COMPLETE!", 180f, 318f, paint)
        }
    }

    private fun drawHeader(canvas: Canvas) {
        paint.color = Color.rgb(35, 42, 59)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 23f
        paint.typeface = android.graphics.Typeface.create("sans-serif-rounded", android.graphics.Typeface.BOLD)
        canvas.drawText("POP LOGIC", 180f, 42f, paint)
        paint.textSize = 13f
        paint.typeface = android.graphics.Typeface.DEFAULT
        paint.color = Color.rgb(185, 196, 216)
        canvas.drawText(level.title, 180f, 66f, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.color = Color.rgb(52, 62, 83)
        canvas.drawRoundRect(246f, 76f, 340f, 108f, 14f, 14f, paint)
        paint.color = Color.WHITE
        paint.textSize = 12f
        canvas.drawText("RESET", 293f, 96f, paint)
        paint.color = Color.rgb(52, 62, 83)
        canvas.drawText("Moves: $moves", 20f, 88f, paint)
    }

    private fun drawBubble(canvas: Canvas, bubble: BubbleDefinition) {
        val x = board.left + bubble.x * board.width()
        val y = board.top + bubble.y * board.height()
        val popped = states[bubble.id] == true
        val fill = when (bubble.type) {
            BubbleType.NORMAL -> Color.rgb(222, 163, 208)
            BubbleType.NEIGHBOR -> Color.rgb(54, 132, 211)
            BubbleType.CHAIN -> Color.rgb(137, 78, 194)
            BubbleType.OBSTACLE -> Color.rgb(83, 91, 107)
        }
        if (bubble.type == BubbleType.NEIGHBOR || bubble.type == BubbleType.CHAIN) {
            paint.color = if (bubble.type == BubbleType.NEIGHBOR) 0x5589D7FF else 0x66D5A5FF
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 7f
            canvas.drawCircle(x, y, radius + 3f, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = if (popped) darken(fill) else fill
        canvas.drawCircle(x, y, radius, paint)
        paint.color = if (popped) 0x55333333 else 0x66FFFFFF
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        canvas.drawCircle(x, y, radius - 2f, paint)
        paint.style = Paint.Style.FILL
        if (!popped && bubble.type != BubbleType.OBSTACLE) {
            paint.color = 0x77FFFFFF
            canvas.drawOval(x - 8f, y - 11f, x + 5f, y - 5f, paint)
        }
        if (bubble.type == BubbleType.OBSTACLE) {
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 18f
            canvas.drawText("×", x, y + 6f, paint)
        }
    }

    private fun darken(color: Int): Int = Color.rgb(
        (Color.red(color) * 0.55f).toInt(),
        (Color.green(color) * 0.55f).toInt(),
        (Color.blue(color) * 0.55f).toInt()
    )

    override fun onTouch(event: GameTouchEvent): Boolean {
        if (event.action != GameTouchEvent.Action.DOWN) return true
        if (event.x in 246f..340f && event.y in 76f..108f) {
            states.keys.forEach { states[it] = false }
            moves = 0
            solved = false
            return true
        }
        if (solved) return true
        val bubble = level.bubbles.firstOrNull {
            val x = board.left + it.x * board.width()
            val y = board.top + it.y * board.height()
            val dx = event.x - x
            val dy = event.y - y
            dx * dx + dy * dy <= radius * radius
        } ?: return false
        if (bubble.type == BubbleType.OBSTACLE) return true
        moves++
        when (bubble.type) {
            BubbleType.NORMAL -> toggle(bubble.id)
            BubbleType.NEIGHBOR -> {
                toggle(bubble.id)
                adjacent(bubble).forEach { toggle(it.id) }
            }
            BubbleType.CHAIN -> runChain(bubble)
            BubbleType.OBSTACLE -> Unit
        }
        solved = when (level.goal) {
            "all_raised" -> states.values.none { it }
            else -> level.bubbles.filter { it.type != BubbleType.OBSTACLE }
                .all { states[it.id] == true }
        }
        if (solved) onSolved()
        return true
    }

    private fun toggle(id: String) { states[id] = !(states[id] ?: false) }

    private fun adjacent(source: BubbleDefinition): List<BubbleDefinition> {
        if (source.neighbors.isNotEmpty()) {
            val ids = source.neighbors.toSet()
            return level.bubbles.filter { it.id in ids && it.type != BubbleType.OBSTACLE }
        }
        val sx = board.left + source.x * board.width()
        val sy = board.top + source.y * board.height()
        return level.bubbles.filter { candidate ->
            if (candidate.id == source.id || candidate.type == BubbleType.OBSTACLE) return@filter false
            val x = board.left + candidate.x * board.width()
            val y = board.top + candidate.y * board.height()
            val dx = abs(x - sx)
            val dy = abs(y - sy)
            (dx < radius * 2.8f && dy < 2f) || (dy < radius * 2.8f && dx < 2f)
        }
    }

    private fun runChain(start: BubbleDefinition) {
        val queue = ArrayDeque<BubbleDefinition>()
        val visited = mutableSetOf<String>()
        queue.add(start)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current.id) || current.type == BubbleType.OBSTACLE) continue
            toggle(current.id)
            if (current.type == BubbleType.CHAIN) {
                adjacent(current).filter { it.type == BubbleType.CHAIN }.forEach { queue.add(it) }
            }
        }
    }
}
