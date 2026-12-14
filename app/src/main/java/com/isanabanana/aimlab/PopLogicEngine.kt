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
    val goal: String,
    val bubbleColor: Int,
    val bubbleEdgeColor: Int,
    val bubbleHighlightColor: Int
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
        require(bubbles.all { it.x in -0.5f..0.5f && it.y in -0.5f..0.5f }) {
            "Bubble coordinates must be centered normalized offsets between -0.5 and 0.5."
        }
        require(bubbles.all { bubble -> bubble.neighbors.all { it in ids } }) {
            "A bubble references an unknown neighbor."
        }
        val goal = root.optJSONObject("goal")?.optString("type", "all_popped") ?: "all_popped"
        val style = board.optJSONObject("style")
        fun styleColor(key: String, fallback: String): Int = runCatching {
            Color.parseColor(style?.optString(key, fallback) ?: fallback)
        }.getOrDefault(Color.parseColor(fallback))
        return PopLevel(
            id = root.optString("id", "level"),
            title = root.optString("name", "Pop Logic"),
            background = root.getString("background"),
            layoutType = layoutType,
            bubbles = bubbles,
            maxMoves = root.optJSONObject("limits")?.optInt("maxMoves", 0) ?: 0,
            goal = goal,
            bubbleColor = styleColor("bubbleColor", "#F3CDE3"),
            bubbleEdgeColor = styleColor("bubbleEdgeColor", "#CA8FB9"),
            bubbleHighlightColor = styleColor("bubbleHighlightColor", "#FFF6FC")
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
        val startX = layout.optDouble("startX", -0.3).toFloat()
        val startY = layout.optDouble("startY", -0.3).toFloat()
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
    private val viewportProvider: () -> com.isanabanana.aim.VirtualViewport,
    private val onSolved: () -> Unit
) : Component() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val states = level.bubbles.associate { it.id to false }.toMutableMap()
    private var moves = 0
    private var solved = false
    private var svg: SVG? = null
    private val board = RectF()
    private var centerX = 180f
    private var centerY = 330f
    private var radius = 18f
    private val bubbleColor = level.bubbleColor
    private val edgeColor = level.bubbleEdgeColor
    private val highlightColor = level.bubbleHighlightColor
    private val viewport: com.isanabanana.aim.VirtualViewport get() = viewportProvider()

    override fun onAttach() {
        svg = runCatching { SVG.getFromAsset(context.assets, level.background) }.getOrNull()
    }

    private fun updateLayout() {
        val worldWidth = viewport.worldWidth
        val worldHeight = viewport.worldHeight
        centerX = worldWidth / 2f
        centerY = worldHeight * 0.52f
        // Keep the SVG's 360:520 aspect ratio and fit the complete board inside
        // the visible EXPAND viewport. No fixed left/right coordinates are used.
        val width = min(worldWidth * 0.94f, (worldHeight - 150f).coerceAtLeast(220f) * 360f / 520f)
        val height = width * 520f / 360f
        board.set(centerX - width / 2f, centerY - height / 2f, centerX + width / 2f, centerY + height / 2f)
        radius = (width * 0.055f).coerceIn(13f, 23f)
    }

    override fun draw(canvas: Canvas) {
        updateLayout()
        val save = canvas.save()
        svg?.renderToCanvas(canvas, board)
        canvas.restoreToCount(save)

        drawHeader(canvas)
        for (bubble in level.bubbles) drawBubble(canvas, bubble)
        if (solved) {
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(35, 112, 83)
            canvas.drawRoundRect(centerX - 126f, centerY - 34f, centerX + 126f, centerY + 34f, 18f, 18f, paint)
            paint.color = Color.WHITE
            paint.textSize = 22f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("LEVEL COMPLETE!", centerX, centerY + 8f, paint)
        }
    }

    private fun drawHeader(canvas: Canvas) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(35, 42, 59)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 23f
        paint.typeface = android.graphics.Typeface.create("sans-serif-rounded", android.graphics.Typeface.BOLD)
        canvas.drawText("POP LOGIC", centerX, 42f, paint)
        paint.textSize = 13f
        paint.typeface = android.graphics.Typeface.DEFAULT
        paint.color = Color.rgb(150, 157, 181)
        canvas.drawText(level.title, centerX, 68f, paint)

        paint.textAlign = Paint.Align.LEFT
        paint.color = Color.rgb(52, 62, 83)
        canvas.drawText("Moves: $moves", 18f, 104f, paint)
        val resetLeft = viewport.worldWidth - 86f
        paint.color = Color.rgb(52, 62, 83)
        canvas.drawRoundRect(resetLeft, 78f, viewport.worldWidth - 14f, 112f, 15f, 15f, paint)
        paint.color = Color.WHITE
        paint.textSize = 12f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("RESET", resetLeft + 36f, 99f, paint)
    }

    private fun bubblePosition(bubble: BubbleDefinition): Pair<Float, Float> =
        Pair(centerX + bubble.x * board.width(), centerY + bubble.y * board.height())

    private fun drawBubble(canvas: Canvas, bubble: BubbleDefinition) {
        val (x, y) = bubblePosition(bubble)
        val pressed = states[bubble.id] == true
        val r = radius
        paint.shader = null
        paint.style = Paint.Style.FILL

        // Bubble material follows the board color. Rules are communicated by
        // glow, not by changing the bubble's body color.
        if (bubble.type == BubbleType.NEIGHBOR || bubble.type == BubbleType.CHAIN) {
            val glow = if (bubble.type == BubbleType.NEIGHBOR) Color.rgb(87, 177, 255)
                       else Color.rgb(179, 112, 255)
            paint.color = glow
            paint.alpha = 62
            canvas.drawCircle(x, y, r + 8f, paint)
            paint.alpha = 255
        }

        if (!pressed) {
            // Raised dome: soft lower rim, same-color surface and upper light.
            paint.color = edgeColor
            canvas.drawCircle(x, y + 2f, r + 1f, paint)
            paint.shader = android.graphics.LinearGradient(
                x - r, y - r, x + r, y + r,
                intArrayOf(highlightColor, bubbleColor, Color.rgb(226, 174, 207)),
                null, android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x, y, r - 1f, paint)
            paint.shader = null
            paint.color = 0x99FFFFFF.toInt()
            canvas.drawOval(x - r * 0.48f, y - r * 0.63f, x + r * 0.10f, y - r * 0.34f, paint)
            paint.color = 0x55FFFFFF
            canvas.drawOval(x - r * 0.42f, y - r * 0.57f, x + r * 0.04f, y - r * 0.39f, paint)
        } else {
            // Pressed dome becomes a concave well: dark upper inner edge,
            // brighter lower inner rim and a dim reflected light underneath.
            paint.color = edgeColor
            canvas.drawCircle(x, y + 1f, r + 1f, paint)
            paint.shader = android.graphics.RadialGradient(
                x, y - r * 0.20f, r * 1.15f,
                intArrayOf(Color.rgb(194, 137, 176), bubbleColor, Color.rgb(255, 231, 246)),
                floatArrayOf(0.08f, 0.72f, 1f), android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x, y, r - 2f, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = 0x88FFFFFF.toInt()
            canvas.drawArc(x - r * 0.72f, y - r * 0.35f, x + r * 0.72f, y + r * 0.88f, 8f, 164f, false, paint)
            paint.style = Paint.Style.FILL
            paint.color = 0x33FFFFFF
            canvas.drawOval(x - r * 0.38f, y + r * 0.43f, x + r * 0.38f, y + r * 0.64f, paint)
        }

        if (bubble.type == BubbleType.OBSTACLE) {
            paint.shader = null
            paint.color = Color.rgb(83, 91, 107)
            canvas.drawCircle(x, y, r, paint)
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = r
            canvas.drawText("×", x, y + r * 0.34f, paint)
        }
    }

    override fun onTouch(event: GameTouchEvent): Boolean {
        updateLayout()
        if (event.action != GameTouchEvent.Action.DOWN) return true
        val resetLeft = viewport.worldWidth - 86f
        if (event.x in resetLeft..viewport.worldWidth && event.y in 78f..112f) {
            states.keys.forEach { states[it] = false }
            moves = 0
            solved = false
            return true
        }
        if (solved) return true
        val bubble = level.bubbles.firstOrNull {
            val (x, y) = bubblePosition(it)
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
        val (sx, sy) = bubblePosition(source)
        return level.bubbles.filter { candidate ->
            if (candidate.id == source.id || candidate.type == BubbleType.OBSTACLE) return@filter false
            val (x, y) = bubblePosition(candidate)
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
