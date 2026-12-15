package com.isanabanana.aimlab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import com.caverock.androidsvg.SVG
import com.isanabanana.aim.Component
import com.isanabanana.aim.GameTouchEvent
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

internal enum class BubbleType { NORMAL, BOMB, CHAIN, ICE, MAGNET, OBSTACLE }

internal data class BubbleDefinition(
    val id: String,
    val x: Float,
    val y: Float,
    val type: BubbleType,
    val frozenLevel: Int = 0,
    val neighbors: List<String> = emptyList(),
    // Optional radius as a fraction of the fitted board width (e.g. 0.055).
    val radius: Float = 0f
)

internal data class PopLevel(
    val id: String,
    val title: String,
    val background: String,
    val bubbles: List<BubbleDefinition>,
    val goal: String,
    val bubbleColor: Int,
    val bubblePressedColor: Int,
    val bubbleEdgeColor: Int,
    val bubbleHighlightColor: Int
)

internal object PopLevelLoader {
    fun load(root: JSONObject): PopLevel {
        val board = root.getJSONObject("board")
        val layout = board.getJSONObject("layout")
        val bubbles = when (layout.optString("type", "manual")) {
            "grid" -> buildGrid(layout)
            "mask" -> readMaskPoints(layout)
            else -> readManual(root)
        }
        require(bubbles.isNotEmpty()) { "Level has no bubbles: ${root.optString("id")}" }
        require(bubbles.map { it.id }.distinct().size == bubbles.size) { "Bubble IDs must be unique." }
        val ids = bubbles.map { it.id }.toSet()
        require(bubbles.all { it.x in -0.5f..0.5f && it.y in -0.5f..0.5f }) {
            "Bubble coordinates must be centered normalized offsets (-0.5..0.5)."
        }
        require(bubbles.all { bubble -> bubble.neighbors.all { it in ids } }) {
            "A bubble references an unknown neighbor."
        }
        val style = board.optJSONObject("style")
        fun color(key: String, fallback: String): Int =
            runCatching { Color.parseColor(style?.optString(key, fallback) ?: fallback) }
                .getOrDefault(Color.parseColor(fallback))
        return PopLevel(
            id = root.optString("id", "level"),
            title = root.optString("name", "Pop Logic"),
            background = root.getString("background"),
            bubbles = bubbles,
            goal = root.optJSONObject("goal")?.optString("type", "all_popped") ?: "all_popped",
            bubbleColor = color("bubbleColor", "#F3CDE3"),
            bubblePressedColor = color("bubblePressedColor", "#DDAACB"),
            bubbleEdgeColor = color("bubbleEdgeColor", "#C987B5"),
            bubbleHighlightColor = color("bubbleHighlightColor", "#FFF8FD")
        )
    }

    private fun readManual(root: JSONObject): List<BubbleDefinition> {
        val array = root.getJSONArray("bubbles")
        return (0 until array.length()).map { bubbleFromJson(array.getJSONObject(it)) }
    }

    private fun readMaskPoints(layout: JSONObject): List<BubbleDefinition> {
        val array = layout.getJSONArray("points")
        return (0 until array.length()).map { bubbleFromJson(array.getJSONObject(it)) }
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
                add(BubbleDefinition(
                    id = "b_${row}_${column}",
                    x = startX + column * gapX,
                    y = startY + row * gapY,
                    type = parseType(types?.optString(index, "normal") ?: "normal"),
                    frozenLevel = layout.optJSONArray("frozenLevels")?.optInt(index, if ((types?.optString(index) ?: "normal") == "obstacle") 1 else 0)?.coerceIn(0, 2)
                        ?: if ((types?.optString(index) ?: "normal") == "obstacle") 1 else 0,
                    radius = layout.optDouble("radius", 0.0).toFloat()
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
            frozenLevel = item.optInt("frozenLevel", if (item.optString("type") == "obstacle") 1 else 0).coerceIn(0, 2),
            neighbors = neighbors,
            radius = item.optDouble("radius", 0.0).toFloat()
        )
    }

    private fun parseType(value: String): BubbleType = when (value.lowercase()) {
        "neighbor", "bomb" -> BubbleType.BOMB
        "chain" -> BubbleType.CHAIN
        "ice" -> BubbleType.ICE
        "magnet" -> BubbleType.MAGNET
        "obstacle" -> BubbleType.OBSTACLE
        else -> BubbleType.NORMAL
    }
}

/** Responsive, centered SVG board with code-rendered tactile Pop It bubbles. */
internal class PopLogicBoardComponent(
    private val context: Context,
    private val level: PopLevel,
    private val viewportProvider: () -> com.isanabanana.aim.VirtualViewport,
    private val onSolved: () -> Unit,
    private val initialProgress: JSONObject? = null,
    private val onProgressChanged: (JSONObject) -> Unit = {},
    private val backgroundSvg: String? = null,
    private val onPreviousLevel: () -> Unit = {},
    private val onNextLevel: () -> Unit = {},
    private val levelNumber: Int = 1,
    private val totalLevels: Int = 1
) : Component() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val states = level.bubbles.associate { it.id to false }.toMutableMap()
    // Type is immutable level data; frozenLevel is a separate protective shell.
    private val frozenLevels = level.bubbles.associate { it.id to it.frozenLevel }.toMutableMap()
    // Marked bubbles are targets waiting for a later neighboring pop.
    private val chainMarked = mutableSetOf<String>()
    // Mutable positions let Magnet pull bubbles while their IDs retain all marks/frozen state.
    private val positions = level.bubbles.associate { it.id to Pair(it.x, it.y) }.toMutableMap()
    private var moves = 0
    private var elapsedMs = 0L
    private var snapshotTimer = 0f
    private var solved = false
    private val pendingPops = java.util.ArrayDeque<String>()
    private var popDelayAccumulator = 0f
    private val popDelaySeconds = 0.035f
    private var svg: SVG? = null

    // Vector indicators are parsed once and rendered with canvas-layer alpha,
    // so their transparency is consistent on every Android emoji/font renderer.
    private val bombIcon: SVG? by lazy {
        runCatching { SVG.getFromString(BOMB_ICON_SVG) }.getOrNull()
    }
    private val radiationIcon: SVG? by lazy {
        runCatching { SVG.getFromString(RADIATION_ICON_SVG) }.getOrNull()
    }
    private val iceIcon: SVG? by lazy {
        runCatching { SVG.getFromString(ICE_ICON_SVG) }.getOrNull()
    }
    private val magnetIcon: SVG? by lazy {
        runCatching { SVG.getFromString(MAGNET_ICON_SVG) }.getOrNull()
    }
    private val splashMarker: SVG? by lazy {
        runCatching { SVG.getFromString(SPLASH_MARKER_SVG) }.getOrNull()
    }

    init {
        initialProgress?.let { saved ->
            val savedStates = saved.optJSONObject("states")
            val savedFrozen = saved.optJSONObject("frozenLevels")
            level.bubbles.forEach { bubble ->
                if (savedStates?.has(bubble.id) == true) states[bubble.id] = savedStates.optBoolean(bubble.id)
                if (savedFrozen?.has(bubble.id) == true) {
                    frozenLevels[bubble.id] = savedFrozen.optInt(bubble.id, bubble.frozenLevel).coerceIn(0, 2)
                }
                val savedPositions = saved.optJSONObject("positions")
                if (savedPositions?.has(bubble.id) == true) {
                    val point = savedPositions.optJSONObject(bubble.id)
                    if (point != null) positions[bubble.id] = Pair(point.optDouble("x", bubble.x).toFloat(), point.optDouble("y", bubble.y).toFloat())
                }
            }
            moves = saved.optInt("moves", 0).coerceAtLeast(0)
            elapsedMs = saved.optLong("elapsedMs", 0L).coerceAtLeast(0L)
            solved = saved.optBoolean("solved", false)
            val marked = saved.optJSONArray("chainMarked")
            if (marked != null) for (i in 0 until marked.length()) chainMarked.add(marked.getString(i))
            val queued = saved.optJSONArray("pendingPops")
            if (queued != null) for (i in 0 until queued.length()) pendingPops.addLast(queued.getString(i))
            popDelayAccumulator = saved.optDouble("popDelayAccumulator", 0.0).toFloat().coerceAtLeast(0f)
        }
    }

    private fun persistProgress() {
        val savedStates = JSONObject()
        states.forEach { (id, value) -> savedStates.put(id, value) }
        val savedFrozen = JSONObject()
        frozenLevels.forEach { (id, value) -> savedFrozen.put(id, value) }
        val marked = org.json.JSONArray()
        chainMarked.forEach { marked.put(it) }
        val queued = org.json.JSONArray()
        pendingPops.forEach { queued.put(it) }
        val savedPositions = JSONObject()
        positions.forEach { (id, point) -> savedPositions.put(id, JSONObject().put("x", point.first).put("y", point.second)) }
        onProgressChanged(JSONObject()
            .put("schemaVersion", 1)
            .put("levelId", level.id)
            .put("states", savedStates)
            .put("frozenLevels", savedFrozen)
            .put("chainMarked", marked)
            .put("pendingPops", queued)
            .put("positions", savedPositions)
            .put("popDelayAccumulator", popDelayAccumulator.toDouble())
            .put("moves", moves)
            .put("elapsedMs", elapsedMs)
            .put("solved", solved))
    }
    private val board = RectF()
    private var centerX = 180f
    private var centerY = 380f
    private var radius = 18f
    private val viewport get() = viewportProvider()

    override fun onAttach() {
        svg = runCatching {
            if (!backgroundSvg.isNullOrBlank()) SVG.getFromString(backgroundSvg)
            else SVG.getFromAsset(context.assets, level.background)
        }.getOrNull()
    }

    override fun update(deltaSeconds: Float) {
        val safeDelta = deltaSeconds.coerceAtMost(0.1f).coerceAtLeast(0f)
        elapsedMs += (safeDelta * 1000f).toLong()
        snapshotTimer += safeDelta
        if (pendingPops.isEmpty()) {
            if (snapshotTimer >= 5f) { snapshotTimer = 0f; persistProgress() }
            return
        }
        popDelayAccumulator += safeDelta
        var changed = false
        while (pendingPops.isNotEmpty() && popDelayAccumulator >= popDelaySeconds) {
            popDelayAccumulator -= popDelaySeconds
            // Ice is deliberately deferred until all other queued effects have resolved.
            val id = pendingPops.firstOrNull { queuedId ->
                level.bubbles.firstOrNull { it.id == queuedId }?.type != BubbleType.ICE
            } ?: pendingPops.peekFirst()
            pendingPops.remove(id)
            val target = level.bubbles.firstOrNull { it.id == id }
            if (target != null) activateBubble(target)
            changed = true
        }
        if (changed) { persistProgress(); snapshotTimer = 0f }
        if (pendingPops.isEmpty()) {
            popDelayAccumulator = 0f
            checkSolved()
            persistProgress()
            snapshotTimer = 0f
        }
    }

    /**
     * All level positions are centered offsets. (0,0) is the board center;
     * x/y are fractions of the fitted SVG width/height, not device pixels.
     */
    private fun updateLayout() {
        val worldWidth = viewport.worldWidth
        val worldHeight = viewport.worldHeight
        centerX = worldWidth * 0.5f

        // Square board, fully fitted into the available play area.
        // The header occupies the top 124 logical units; keep safe margins
        // around the board so the SVG never clips on short or narrow devices.
        val playTop = 140f
        val playBottom = worldHeight - 28f
        centerY = (playTop + playBottom) * 0.5f
        val availableWidth = (worldWidth - 40f).coerceAtLeast(160f)
        val availableHeight = (playBottom - playTop).coerceAtLeast(160f)
        val size = min(availableWidth, availableHeight)
        board.set(centerX - size * 0.5f, centerY - size * 0.5f,
            centerX + size * 0.5f, centerY + size * 0.5f)
        val nearestSpacing = level.bubbles.flatMapIndexed { index, bubble ->
            val (x, y) = bubblePositionForSize(bubble, size)
            level.bubbles.drop(index + 1).mapNotNull { other ->
                val (ox, oy) = bubblePositionForSize(other, size)
                val dx = abs(ox - x)
                val dy = abs(oy - y)
                val distance = kotlin.math.sqrt(dx * dx + dy * dy)
                distance.takeIf { it > 1f }
            }
        }.minOrNull() ?: size * 0.2f
        radius = min(size * 0.085f, nearestSpacing * 0.43f).coerceAtLeast(7f)
    }

    override fun draw(canvas: Canvas) {
        updateLayout()
        val surfaceSave = canvas.save()
        canvas.clipRect(0f, 0f, viewport.worldWidth, viewport.worldHeight)
        canvas.translate(board.left, board.top)
        canvas.scale(board.width() / 360f, board.height() / 360f)
        svg?.renderToCanvas(canvas)
        canvas.restoreToCount(surfaceSave)

        drawHeader(canvas)
        level.bubbles.forEach { drawBubble(canvas, it) }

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
        paint.typeface = android.graphics.Typeface.create("sans-serif-rounded", android.graphics.Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.rgb(35, 42, 59)
        paint.textSize = 23f
        canvas.drawText("POP LOGIC", centerX, 42f, paint)
        paint.typeface = android.graphics.Typeface.DEFAULT
        paint.textSize = 13f
        paint.color = Color.rgb(150, 157, 181)
        canvas.drawText(level.title, centerX, 66f, paint)
        paint.textSize = 12f
        paint.color = Color.rgb(100, 108, 130)
        canvas.drawText("LEVEL $levelNumber / $totalLevels     MOVES: $moves", centerX, 86f, paint)

        drawHeaderButton(canvas, 12f, 96f, 82f, 130f, "‹ PREV", levelNumber > 1)
        drawHeaderButton(canvas, centerX - 37f, 96f, centerX + 37f, 130f, "RESET", true)
        drawHeaderButton(canvas, viewport.worldWidth - 82f, 96f, viewport.worldWidth - 12f, 130f, "NEXT ›", levelNumber < totalLevels)
    }

    private fun drawHeaderButton(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, label: String, enabled: Boolean) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = if (enabled) Color.rgb(52, 62, 83) else 0x55343E53
        canvas.drawRoundRect(left, top, right, bottom, 12f, 12f, paint)
        paint.color = if (enabled) Color.WHITE else 0x99FFFFFF.toInt()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 11f
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        canvas.drawText(label, (left + right) * 0.5f, top + 22f, paint)
        paint.typeface = android.graphics.Typeface.DEFAULT
    }

    private fun bubblePosition(bubble: BubbleDefinition): Pair<Float, Float> {
        val point = positions[bubble.id] ?: Pair(bubble.x, bubble.y)
        return Pair(board.centerX() + point.first * board.width(), board.centerY() + point.second * board.height())
    }

    private fun bubblePositionForSize(bubble: BubbleDefinition, size: Float): Pair<Float, Float> =
        Pair(size * 0.5f + bubble.x * size, size * 0.5f + bubble.y * size)

    private fun drawBubble(canvas: Canvas, bubble: BubbleDefinition) {
        val (x, y) = bubblePosition(bubble)
        val pressed = states[bubble.id] == true
        val type = bubble.type
        val frozen = (frozenLevels[bubble.id] ?: bubble.frozenLevel) > 0
        val marked = bubble.id in chainMarked
        val r = bubble.radius.takeIf { it > 0f }?.let { it * board.width() } ?: radius
        paint.shader = null
        paint.style = Paint.Style.FILL


        if (frozen) {
            drawFrozenBubble(canvas, x, y, r)
        } else if (!pressed) {
            drawRaisedDome(canvas, x, y, r)
        } else {
            drawPressedWell(canvas, x, y, r)
        }

        // The target marker is a translucent SVG splash laid over the dome.
        if (marked) drawTransparentSvg(canvas, splashMarker, x, y, r * 2.25f, 112)

        // Neighbor and chain bubbles use translucent vector artwork, not font glyphs.
        if (!frozen && !pressed) {
            val icon = when (type) {
                BubbleType.BOMB -> bombIcon
                BubbleType.CHAIN -> radiationIcon
                BubbleType.ICE -> iceIcon
                BubbleType.MAGNET -> magnetIcon
                else -> null
            }
            if (icon != null) drawTransparentSvg(canvas, icon, x, y, r * 1.18f, 188)
        }
    }

    private fun drawTransparentSvg(
        canvas: Canvas,
        image: SVG?,
        centerX: Float,
        centerY: Float,
        size: Float,
        alpha: Int
    ) {
        if (image == null || size <= 0f) return
        val save = canvas.save()
        val left = centerX - size * 0.5f
        val top = centerY - size * 0.5f
        canvas.translate(left, top)
        canvas.scale(size / 100f, size / 100f)
        val layer = canvas.saveLayerAlpha(RectF(0f, 0f, 100f, 100f), alpha)
        image.renderToCanvas(canvas)
        canvas.restoreToCount(layer)
        canvas.restoreToCount(save)
    }

    private fun drawFrozenBubble(canvas: Canvas, x: Float, y: Float, r: Float) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x55312635
        canvas.drawCircle(x, y + r * 0.18f, r + 2f, paint)
        paint.color = Color.rgb(91, 97, 111)
        canvas.drawCircle(x, y, r, paint)
        paint.shader = LinearGradient(x-r, y-r, x+r, y+r,
            intArrayOf(Color.rgb(176,180,190), Color.rgb(100,106,120), Color.rgb(55,61,75)),
            null, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y-r*0.04f, r-2f, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1.5f, r*0.075f)
        paint.color = 0xCC343B49.toInt()
        val cracks = android.graphics.Path().apply {
            moveTo(x-r*0.12f,y-r*0.82f); lineTo(x+r*0.02f,y-r*0.18f)
            lineTo(x-r*0.34f,y+r*0.16f)
            moveTo(x+r*0.02f,y-r*0.18f); lineTo(x+r*0.42f,y+r*0.42f)
        }
        canvas.drawPath(cracks, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawRaisedDome(canvas: Canvas, x: Float, y: Float, r: Float) {
        // Soft cast shadow and raised silicone rim.
        paint.shader = null
        paint.color = 0x332F1830
        canvas.drawCircle(x, y + r * 0.13f, r + 1.5f, paint)
        paint.color = level.bubbleEdgeColor
        canvas.drawCircle(x, y, r, paint)

        paint.shader = LinearGradient(
            x - r * 0.55f, y - r, x + r * 0.7f, y + r,
            intArrayOf(level.bubbleHighlightColor, level.bubbleColor, level.bubblePressedColor),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(x, y - r * 0.06f, r - 2f, paint)
        paint.shader = null

        // Curved top glare, plus a thin bright crescent at the upper rim.
        paint.color = 0xBFFFFFFF.toInt()
        canvas.drawOval(x - r * 0.48f, y - r * 0.66f, x + r * 0.08f, y - r * 0.38f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f
        paint.color = 0x99FFFFFF.toInt()
        canvas.drawArc(x - r * 0.78f, y - r * 0.78f, x + r * 0.78f, y + r * 0.78f,
            205f, 112f, false, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawPressedWell(canvas: Canvas, x: Float, y: Float, r: Float) {
        // The bubble is now concave: dark upper inner wall and lower reflected light.
        paint.shader = null
        paint.color = level.bubbleEdgeColor
        canvas.drawCircle(x, y, r, paint)
        paint.shader = RadialGradient(
            x, y - r * 0.34f, r * 1.32f,
            intArrayOf(level.bubblePressedColor, level.bubbleColor, level.bubbleHighlightColor),
            floatArrayOf(0.12f, 0.72f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(x, y, r - 2f, paint)
        paint.shader = null

        // Inner shadow near the upper lip gives the inverted curvature depth.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.12f
        paint.color = 0x553D203A
        canvas.drawArc(x - r * 0.76f, y - r * 0.72f, x + r * 0.76f, y + r * 0.72f,
            195f, 150f, false, paint)

        // A dim, soft glare sits below the center, like light inside the dimple.
        paint.style = Paint.Style.FILL
        paint.color = 0x44FFFFFF
        canvas.drawOval(x - r * 0.34f, y + r * 0.34f, x + r * 0.34f, y + r * 0.59f, paint)
        paint.color = 0x22FFFFFF
        canvas.drawOval(x - r * 0.48f, y + r * 0.42f, x + r * 0.48f, y + r * 0.68f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = 0x88FFFFFF.toInt()
        canvas.drawArc(x - r * 0.74f, y - r * 0.70f, x + r * 0.74f, y + r * 0.74f,
            18f, 145f, false, paint)
        paint.style = Paint.Style.FILL
    }

    override fun onTouch(event: GameTouchEvent): Boolean {
        updateLayout()
        if (event.action != GameTouchEvent.Action.DOWN) return true
        if (event.y in 96f..130f) {
            if (event.x in 12f..82f) {
                if (levelNumber > 1) onPreviousLevel()
                return true
            }
            if (event.x in (centerX - 37f)..(centerX + 37f)) {
                states.keys.forEach { states[it] = false }
                level.bubbles.forEach { frozenLevels[it.id] = it.frozenLevel }
                level.bubbles.forEach { positions[it.id] = Pair(it.x, it.y) }
                chainMarked.clear()
                pendingPops.clear()
                popDelayAccumulator = 0f
                moves = 0
                solved = false
                persistProgress()
                return true
            }
            if (event.x in (viewport.worldWidth - 82f)..(viewport.worldWidth - 12f)) {
                if (levelNumber < totalLevels) onNextLevel()
                return true
            }
        }
        if (solved || pendingPops.isNotEmpty()) return true
        val bubble = level.bubbles.firstOrNull {
            val (x, y) = bubblePosition(it)
            val dx = event.x - x
            val dy = event.y - y
            val hitRadius = it.radius.takeIf { value -> value > 0f }?.let { value -> value * board.width() } ?: radius
            dx * dx + dy * dy <= hitRadius * hitRadius
        } ?: return false
        if ((frozenLevels[bubble.id] ?: bubble.frozenLevel) > 0) return true
        val wasChainMarked = bubble.id in chainMarked
        moves++
        activateBubble(bubble, wasChainMarked)
        if (pendingPops.isEmpty()) checkSolved()
        persistProgress()
        return true
    }

    private fun checkSolved() {
        if (solved) return
        solved = when (level.goal) {
            "all_raised" -> states.values.none { it }
            else -> level.bubbles.all {
                (frozenLevels[it.id] ?: it.frozenLevel) == 0 && states[it.id] == true
            }
        }
        if (solved) onSolved()
    }

    private fun popBubble(bubble: BubbleDefinition) {
        if ((frozenLevels[bubble.id] ?: bubble.frozenLevel) > 0) {
            damageFrozen(bubble)
            return
        }
        states[bubble.id] = true
        chainMarked.remove(bubble.id)
    }

    private fun damageFrozen(bubble: BubbleDefinition) {
        val current = frozenLevels[bubble.id] ?: bubble.frozenLevel
        if (current > 0) frozenLevels[bubble.id] = current - 1
    }

    private fun markAround(source: BubbleDefinition, includeDiagonals: Boolean, includeCardinals: Boolean) {
        surrounding(source).forEach { target ->
            val diagonal = !isCardinal(source, target)
            val allowed = if (diagonal) includeDiagonals else includeCardinals
            if (allowed && states[target.id] != true) chainMarked.add(target.id)
        }
    }

    private fun surrounding(source: BubbleDefinition): List<BubbleDefinition> {
        if (source.neighbors.isNotEmpty()) {
            val ids = source.neighbors.toSet()
            return level.bubbles.filter { it.id in ids }
        }
        val (sx, sy) = bubblePosition(source)
        val candidates = level.bubbles.filter { it.id != source.id }.map { candidate ->
            val (x, y) = bubblePosition(candidate)
            Triple(candidate, abs(x - sx), abs(y - sy))
        }
        val stepX = candidates.filter { it.second > 1f && it.third < 2f }.minOfOrNull { it.second } ?: radius * 2.5f
        val stepY = candidates.filter { it.third > 1f && it.second < 2f }.minOfOrNull { it.third } ?: radius * 2.5f
        return candidates.filter { (_, dx, dy) ->
            dx <= stepX * 1.35f && dy <= stepY * 1.35f &&
                (dx > 1f || dy > 1f)
        }.map { it.first }
    }

    private fun isCardinal(source: BubbleDefinition, target: BubbleDefinition): Boolean {
        val (sx, sy) = bubblePosition(source)
        val (tx, ty) = bubblePosition(target)
        return abs(tx - sx) < 2f || abs(ty - sy) < 2f
    }

    private fun activateBubble(bubble: BubbleDefinition, wasMarked: Boolean = bubble.id in chainMarked) {
        if (states[bubble.id] == true) return
        if (bubble.type == BubbleType.OBSTACLE) {
            if ((frozenLevels[bubble.id] ?: bubble.frozenLevel) > 0) damageFrozen(bubble)
            else states[bubble.id] = true
            chainMarked.remove(bubble.id)
            return
        }
        if ((frozenLevels[bubble.id] ?: bubble.frozenLevel) > 0) {
            damageFrozen(bubble)
            chainMarked.remove(bubble.id)
            return
        }
        chainMarked.remove(bubble.id)
        when (bubble.type) {
            BubbleType.NORMAL -> {
                popBubble(bubble)
                markAround(bubble, includeDiagonals = false, includeCardinals = true)
            }
            BubbleType.BOMB -> {
                popBubble(bubble)
                val around = surrounding(bubble)
                // Bomb activates the four cardinal neighbors; diagonals become marked targets.
                around.filter { isCardinal(bubble, it) && it.type != BubbleType.OBSTACLE && states[it.id] != true }
                    .forEach { enqueueEffect(it) }
                around.filter { !isCardinal(bubble, it) && it.type != BubbleType.OBSTACLE && states[it.id] != true }
                    .forEach { chainMarked.add(it.id) }
            }
            BubbleType.CHAIN -> {
                popBubble(bubble)
                // Chain is a trigger only: it never creates new marks.
                queueChainWave(bubble)
            }
            BubbleType.ICE -> {
                popBubble(bubble)
                // Freeze all eight surrounding bubbles; stones are immune.
                surrounding(bubble).filter { it.type != BubbleType.OBSTACLE && states[it.id] != true }
                    .forEach { target -> frozenLevels[target.id] = maxOf(frozenLevels[target.id] ?: target.frozenLevel, 1) }
            }
            BubbleType.MAGNET -> {
                popBubble(bubble)
                pullNearestBubbles(bubble)
            }
            BubbleType.OBSTACLE -> Unit
        }
    }

    private fun enqueueEffect(target: BubbleDefinition) {
        if (states[target.id] == true || target.id in pendingPops) return
        pendingPops.addLast(target.id)
    }

    private fun queueChainWave(start: BubbleDefinition) {
        // Only already-marked neighbors are triggered. Their own type effects execute
        // when their turn arrives; a marked Chain can relay to its own marked neighbors.
        surrounding(start)
            .filter { it.id in chainMarked && states[it.id] != true }
            .sortedBy { if (it.type == BubbleType.ICE) 1 else 0 }
            .forEach { enqueueEffect(it) }
    }

    private fun pullNearestBubbles(source: BubbleDefinition) {
        val sourcePoint = positions[source.id] ?: Pair(source.x, source.y)
        val nearest = level.bubbles.filter {
            it.id != source.id && it.type != BubbleType.OBSTACLE && states[it.id] != true
        }.sortedBy { candidate ->
            val p = positions[candidate.id] ?: Pair(candidate.x, candidate.y)
            val dx = p.first - sourcePoint.first
            val dy = p.second - sourcePoint.second
            dx * dx + dy * dy
        }.take(4)
        // Move the bubbles 45% toward the magnet. Their IDs retain frozen/marked states.
        nearest.forEach { target ->
            val p = positions[target.id] ?: Pair(target.x, target.y)
            positions[target.id] = Pair(
                p.first + (sourcePoint.first - p.first) * 0.45f,
                p.second + (sourcePoint.second - p.second) * 0.45f
            )
        }
    }
    private companion object {
        const val BOMB_ICON_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 100">
              <g opacity="0.9">
                <path d="M58 23 L69 12 L78 21 L67 32" fill="#F2B84B" stroke="#714A32" stroke-width="4" stroke-linejoin="round"/>
                <path d="M72 10 Q80 3 86 10 Q88 16 82 19" fill="none" stroke="#E58B35" stroke-width="4" stroke-linecap="round"/>
                <circle cx="49" cy="56" r="31" fill="#343B4A" stroke="#202633" stroke-width="5"/>
                <path d="M28 47 Q34 29 52 28" fill="none" stroke="#FFFFFF" stroke-opacity="0.55" stroke-width="6" stroke-linecap="round"/>
                <circle cx="39" cy="68" r="5" fill="#FFFFFF" fill-opacity="0.18"/>
              </g>
            </svg>
        """
        const val RADIATION_ICON_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 100">
              <g fill="#FFD34E" fill-opacity="0.88" stroke="#493B20" stroke-width="3.5" stroke-linejoin="round">
                <circle cx="50" cy="50" r="11"/>
                <path d="M43 35 L34 12 Q50 5 66 12 L57 35 Q50 31 43 35Z"/>
                <path d="M36 58 L12 69 Q4 54 12 39 L37 46 Q33 52 36 58Z"/>
                <path d="M64 58 L88 69 Q96 54 88 39 L63 46 Q67 52 64 58Z"/>
              </g>
              <circle cx="50" cy="50" r="39" fill="none" stroke="#493B20" stroke-opacity="0.5" stroke-width="3"/>
            </svg>
        """
        const val ICE_ICON_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 100">
              <g fill="none" stroke="#B9F1FF" stroke-width="8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M50 8 V92 M13.6 29 L86.4 71 M13.6 71 L86.4 29"/>
                <path d="M50 8 L40 19 M50 8 L60 19 M50 92 L40 81 M50 92 L60 81 M13.6 29 L28 29 M13.6 29 L20 42 M86.4 71 L72 71 M86.4 71 L80 58 M13.6 71 L28 71 M13.6 71 L20 58 M86.4 29 L72 29 M86.4 29 L80 42"/>
              </g>
            </svg>
        """
        const val MAGNET_ICON_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 100">
              <path d="M20 18 V55 A30 30 0 0 0 80 55 V18 H61 V55 A11 11 0 0 1 39 55 V18Z" fill="#E64B61" stroke="#592C48" stroke-width="5" stroke-linejoin="round"/>
              <path d="M20 18 H39 V39 H20Z M61 18 H80 V39 H61Z" fill="#DCEBFA" stroke="#592C48" stroke-width="4"/>
              <path d="M10 12 Q2 4 11 2 M90 12 Q98 4 89 2" fill="none" stroke="#F4C94E" stroke-width="5" stroke-linecap="round"/>
            </svg>
        """
        const val SPLASH_MARKER_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 100">
              <path d="M50 2 L59 22 L76 9 L75 31 L98 30 L83 48 L99 62 L77 67 L82 91 L60 79 L49 99 L39 78 L17 91 L22 68 L1 60 L17 45 L3 28 L27 30 L29 7 L45 23Z"
                fill="#FF3434" fill-opacity="0.34" stroke="#FF4545" stroke-opacity="0.42" stroke-width="3" stroke-linejoin="round"/>
              <path d="M50 19 C67 19 81 33 81 50 C81 67 67 81 50 81 C33 81 19 67 19 50 C19 33 33 19 50 19Z"
                fill="#FF4B4B" fill-opacity="0.13"/>
            </svg>
        """
    }

}
