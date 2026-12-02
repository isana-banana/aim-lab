package com.isanabanana.aimlab

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import java.io.IOException

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var music: MediaPlayer? = null
    private var loadingStartedAt = 0L
    private var loadingProgress: ProgressBar? = null
    private var loadingPercent: TextView? = null
    private val loadingDurationMs = 1_000L
    private val splashDurationMs = 1_800L
    private var loadingRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(FrameLayout(this).apply { setBackgroundColor(Color.BLACK) })
        runCatching { hideSystemBars() }
        runCatching { showSplash() }.onFailure { showStartupFallback() }
    }

    private fun hideSystemBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
    }

    private fun showStartupFallback() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val title = TextView(this).apply {
            text = "PLANT VS THE UNIVERSE"
            setTextColor(Color.WHITE)
            textSize = 22f
            gravity = Gravity.CENTER
        }
        root.addView(title, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)
        handler.postDelayed({
            runCatching { showLoading() }.onFailure { showGameplayFallback() }
        }, splashDurationMs)
    }

    private fun showGameplayFallback() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(45, 110, 42)) }
        val title = TextView(this).apply {
            text = "PLANT VS THE UNIVERSE - TAMAN SIAP DIMUAT"
            setTextColor(Color.WHITE)
            textSize = 22f
            gravity = Gravity.CENTER
        }
        root.addView(title, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)
    }

    private fun showSplash() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val logo = GifLogoView(this, "splash_logo.gif")
        root.addView(logo, FrameLayout.LayoutParams(dp(270), dp(270), Gravity.CENTER))
        setContentView(root)
        handler.postDelayed({ showLoading() }, splashDurationMs)
    }

    private fun showLoading() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(18, 133, 245)) }
        addAssetImage(root, "loading_background.png", ImageView.ScaleType.FIT_XY)

        val bottomPanel = FrameLayout(this).apply {
            background = rounded(Color.argb(150, 0, 35, 70), 18)
        }
        val panelParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(46), Gravity.BOTTOM
        ).apply { setMargins(dp(24), 0, dp(24), dp(34)) }
        root.addView(bottomPanel, panelParams)

        loadingProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            val layers = android.graphics.drawable.LayerDrawable(arrayOf(
                rounded(Color.argb(120, 255, 255, 255), 12),
                rounded(Color.rgb(115, 235, 48), 12)
            ))
            layers.setId(0, android.R.id.background)
            layers.setId(1, android.R.id.progress)
            progressDrawable = layers
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(115, 235, 48))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(100, 255, 255, 255))
        }
        bottomPanel.addView(loadingProgress, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(12), Gravity.CENTER
        ).apply { setMargins(dp(12), 0, dp(12), 0) })

        loadingPercent = TextView(this).apply {
            text = "MEMUAT 0%"
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val percentParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(22), Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(2) }
        bottomPanel.addView(loadingPercent, percentParams)

        setContentView(root)
        loadingStartedAt = SystemClock.uptimeMillis()
        val ticker = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.uptimeMillis() - loadingStartedAt
                val progress = ((elapsed * 100L) / loadingDurationMs).toInt().coerceIn(0, 100)
                loadingProgress?.progress = progress
                loadingPercent?.text = "MEMUAT $progress%"
                if (progress >= 100) {
                    showGameplay()
                } else {
                    handler.postDelayed(this, 16L)
                }
            }
        }
        loadingRunnable = ticker
        handler.post(ticker)
    }

    private fun showGameplay() {
        loadingRunnable?.let { handler.removeCallbacks(it) }
        loadingRunnable = null
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(95, 190, 70)) }
        addAssetImage(root, "gameplay_background.png", ImageView.ScaleType.FIT_XY)
        // Animated garden defender, constrained to the garden paths.
        root.addView(GameCharacterView(this, "lili.png"), FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val soundToggle = TextView(this).apply {
            text = "♫"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.argb(165, 45, 92, 35), 24)
            contentDescription = "Musik latar aktif"
            elevation = dp(6).toFloat()
        }
        root.addView(soundToggle, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(18), dp(18), 0)
        })
        soundToggle.setOnClickListener {
            val player = music
            if (player?.isPlaying == true) {
                player.pause()
                soundToggle.text = "♪"
                soundToggle.contentDescription = "Musik latar dijeda"
            } else {
                startMusic()
                soundToggle.text = "♫"
                soundToggle.contentDescription = "Musik latar aktif"
            }
        }
        setContentView(root)
        startMusic()
    }

    private fun startMusic() {
        if (music?.isPlaying == true) return
        if (music == null) {
            try {
                val audioFile = java.io.File(cacheDir, "nature.mp3")
                assets.open("nature.mp3").use { input ->
                    audioFile.outputStream().use { output -> input.copyTo(output) }
                }
                music = MediaPlayer().apply {
                    setDataSource(audioFile.absolutePath)
                    isLooping = true
                    setVolume(0.72f, 0.72f)
                    prepare()
                }
            } catch (_: IOException) {
                music = null
            } catch (_: IllegalArgumentException) {
                music = null
            }
        }
        runCatching { music?.start() }
    }

    private fun addAssetImage(root: FrameLayout, fileName: String, scaleType: ImageView.ScaleType) {
        val image = ImageView(this).apply {
            this.scaleType = scaleType
            adjustViewBounds = false
            try {
                assets.open(fileName).use { stream ->
                    setImageBitmap(android.graphics.BitmapFactory.decodeStream(stream))
                }
            } catch (_: IOException) {
                setImageDrawable(GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.rgb(20, 155, 250), Color.rgb(90, 220, 245))
                ))
            }
        }
        root.addView(image, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onPause() {
        super.onPause()
        if (music?.isPlaying == true) music?.pause()
    }

    override fun onResume() {
        super.onResume()
        if (music != null && !isFinishing) runCatching { music?.start() }
        hideSystemBars()
    }

    override fun onDestroy() {
        loadingRunnable?.let { handler.removeCallbacks(it) }
        music?.release()
        music = null
        super.onDestroy()
    }
}


/**
 * 5 columns x 4 rows sprite sheet. Columns: idle, walk-1, walk-2,
 * attack, hit. Rows: right, down, left, up.
 *
 * The normalized walkable zones are intentionally separate from the
 * background image so their shape can be tuned without changing the art.
 */
private class GameCharacterView(context: android.content.Context, assetName: String) : View(context) {
    private data class Point(val x: Float, val y: Float)
    private enum class Motion { IDLE, WALK, ATTACK, HIT }
    private val bitmap = context.assets.open(assetName).use {
        android.graphics.BitmapFactory.decodeStream(it)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cellW = bitmap.width / 5
    private val cellH = bitmap.height / 4
    private val frameW = cellW.toFloat()
    private val frameH = cellH.toFloat()
    private var x = 0.50f
    private var y = 0.73f
    private var fromX = x
    private var fromY = y
    private var targetX = x
    private var targetY = y
    private var facing = 1 // row 1: down
    private var motion = Motion.IDLE
    private var walkFrame = 0
    private var motionStarted = SystemClock.uptimeMillis()
    private var nextDecision = motionStarted + 700
    private var lastTick = motionStarted
    private val random = java.util.Random()
    private val walkable = listOf(
        listOf(Point(.27f,.91f), Point(.73f,.91f), Point(.82f,.78f), Point(.70f,.68f),
               Point(.64f,.56f), Point(.36f,.56f), Point(.30f,.68f), Point(.18f,.78f)),
        listOf(Point(.18f,.79f), Point(.34f,.70f), Point(.42f,.57f), Point(.58f,.57f),
               Point(.66f,.70f), Point(.82f,.79f), Point(.75f,.86f), Point(.25f,.86f))
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastTick).coerceIn(0L, 50L)).toFloat()
        lastTick = now
        updateCharacter(now, dt)
        val col = when (motion) {
            Motion.IDLE -> 0
            Motion.WALK -> if (((now - motionStarted) / 180L).toInt() % 2 == 0) 1 else 2
            Motion.ATTACK -> 3
            Motion.HIT -> 4
        }
        val src = android.graphics.Rect(col * cellW, facing * cellH,
            (col + 1) * cellW, (facing + 1) * cellH)
        val size = minOf(width * .23f, height * .17f).coerceAtLeast(1f)
        val dst = android.graphics.RectF(
            x * width - size * .5f, y * height - size * .78f,
            x * width + size * .5f, y * height + size * .22f
        )
        // Ground shadow anchors the sprite to the path.
        paint.color = Color.argb(75, 0, 0, 0)
        canvas.drawOval(dst.left + size*.22f, dst.bottom-size*.17f,
            dst.right-size*.22f, dst.bottom, paint)
        paint.color = Color.WHITE
        canvas.drawBitmap(bitmap, src, dst, paint)
        postInvalidateOnAnimation()
    }

    private fun updateCharacter(now: Long, dt: Float) {
        when (motion) {
            Motion.ATTACK -> if (now - motionStarted > 520) settle(now)
            Motion.HIT -> if (now - motionStarted > 430) settle(now)
            Motion.IDLE -> if (now >= nextDecision) chooseAction(now)
            Motion.WALK -> {
                val dx = targetX - x
                val dy = targetY - y
                val distance = kotlin.math.sqrt(dx*dx + dy*dy)
                if (distance < .012f) {
                    x = targetX; y = targetY
                    motion = Motion.IDLE
                    motionStarted = now
                    nextDecision = now + 350 + random.nextInt(1100)
                } else {
                    val step = (.00022f * dt).coerceAtMost(distance)
                    x += dx / distance * step
                    y += dy / distance * step
                }
            }
        }
    }

    private fun chooseAction(now: Long) {
        val roll = random.nextInt(100)
        if (roll < 13) {
            motion = Motion.ATTACK
            motionStarted = now
            return
        }
        if (roll < 19) {
            motion = Motion.HIT
            motionStarted = now
            return
        }
        repeat(50) {
            val candidateX = .18f + random.nextFloat() * .64f
            val candidateY = .57f + random.nextFloat() * .34f
            if (isWalkable(candidateX, candidateY)) {
                fromX = x; fromY = y
                targetX = candidateX; targetY = candidateY
                facing = directionRow(targetX - x, targetY - y)
                motion = Motion.WALK
                motionStarted = now
                return
            }
        }
        motion = Motion.IDLE
        nextDecision = now + 500
    }

    private fun settle(now: Long) {
        motion = Motion.IDLE
        motionStarted = now
        nextDecision = now + 250 + random.nextInt(900)
    }

    private fun directionRow(dx: Float, dy: Float): Int =
        if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) { if (dx >= 0) 0 else 2 }
        else { if (dy >= 0) 1 else 3 }

    private fun isWalkable(px: Float, py: Float): Boolean =
        walkable.any { polygon -> pointInPolygon(px, py, polygon) }

    private fun pointInPolygon(px: Float, py: Float, polygon: List<Point>): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]; val b = polygon[j]
            if (((a.y > py) != (b.y > py)) &&
                (px < (b.x-a.x) * (py-a.y) / ((b.y-a.y).takeIf { it != 0f } ?: .00001f) + a.x))
                inside = !inside
            j = i
        }
        return inside
    }
}

private class GifLogoView(context: android.content.Context, assetName: String) : View(context) {
    private val movie: Movie? = try {
        context.assets.open(assetName).use { Movie.decodeStream(it) }
    } catch (_: Throwable) { null }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val startTime = SystemClock.uptimeMillis()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val gif = movie
        if (gif == null) {
            paint.color = Color.rgb(238, 24, 34)
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 72f
            paint.typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            canvas.drawText("mine", width / 2f, height / 2f + 24f, paint)
            return
        }
        val duration = gif.duration().takeIf { it > 0 } ?: 1000
        gif.setTime(((SystemClock.uptimeMillis() - startTime) % duration).toInt())
        val scale = minOf(width.toFloat() / gif.width(), height.toFloat() / gif.height())
        val save = canvas.save()
        canvas.translate((width - gif.width() * scale) / 2f, (height - gif.height() * scale) / 2f)
        canvas.scale(scale, scale)
        gif.draw(canvas, 0f, 0f, paint)
        canvas.restoreToCount(save)
        postInvalidateOnAnimation()
    }
}
