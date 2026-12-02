package com.isanabanana.aimlab

import android.graphics.Color
import android.os.Bundle
import android.view.View
import com.isanabanana.aim.Game
import com.isanabanana.aim.Scene
import com.isanabanana.aim.GameScene
import com.isanabanana.aim.Label
import com.isanabanana.aim.Button
import kotlin.math.max

class MainActivity : Game() {
    override val gameWidth = 360f
    override val gameHeight = 640f
    override val gameBackground = Color.rgb(15, 23, 34)

    override fun onCreate(savedInstanceState: Bundle?) {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
        super.onCreate(savedInstanceState)
    }

    override fun createScene(): GameScene = PlantUniverseScene()
}

private class PlantUniverseScene : Scene() {
    private enum class Screen { SPLASH, LOADING, GARDEN }
    private enum class Seed(val title: String, val cost: Int, val growSeconds: Long, val damage: Int, val income: Int) {
        PEA("Pea Sprout", 25, 12, 5, 0),
        SUN("Sun Bloom", 40, 18, 0, 3),
        THORN("Thorn Bud", 60, 25, 12, 0)
    }
    private data class Plot(var seed: Seed? = null, var plantedAt: Long = 0L, var ready: Boolean = false, var attackAt: Long = 0L)

    private var screen = Screen.SPLASH
    private var screenTimer = 0f
    private var coins = 100
    private var level = 1
    private var mobHp = 18
    private var mobMaxHp = 18
    private var mobName = "Kucing Liar"
    private var selectedSeed = Seed.PEA
    private val plots = MutableList(20) { Plot() }
    private var lastEconomyTick = 0L
    private var lastUiRefresh = 0f
    private var statusLabel: Label? = null
    private var coinLabel: Label? = null
    private var levelLabel: Label? = null
    private var mobLabel: Label? = null
    private var selectedLabel: Label? = null
    private var plotButtons = mutableListOf<Button>()
    private var seedButtons = mutableListOf<Button>()

    override fun onCreate() {
        coins = loadInt("coins", 100)
        level = loadInt("level", 1).coerceAtLeast(1)
        mobHp = loadInt("mob_hp", 18).coerceAtLeast(1)
        mobMaxHp = loadInt("mob_max_hp", 18).coerceAtLeast(18)
        val now = System.currentTimeMillis()
        lastEconomyTick = loadLong("last_tick", now).coerceAtMost(now)
        for (i in plots.indices) {
            val type = loadString("plot_${i}_seed", "")
            val planted = loadLong("plot_${i}_time", 0L)
            if (type.isNotEmpty() && planted > 0L) {
                plots[i].seed = runCatching { Seed.valueOf(type) }.getOrNull()
                plots[i].plantedAt = planted
                plots[i].ready = now - planted >= (plots[i].seed?.growSeconds ?: Long.MAX_VALUE) * 1000L
                plots[i].attackAt = now
            }
        }
        showSplash()
    }

    override fun onUpdate(delta: Float) {
        screenTimer += delta
        when (screen) {
            Screen.SPLASH -> if (screenTimer >= 1.8f) showLoading()
            Screen.LOADING -> if (screenTimer >= 2.6f) showGarden()
            Screen.GARDEN -> {
                updateIdleSystems()
                lastUiRefresh += delta
                if (lastUiRefresh >= .35f) {
                    lastUiRefresh = 0f
                    refreshHud()
                    refreshPlots()
                }
            }
        }
    }

    private fun clearScreen() {
        gameObjects.toList().forEach { remove(it) }
        plotButtons.clear()
        seedButtons.clear()
        statusLabel = null
        coinLabel = null
        levelLabel = null
        mobLabel = null
        selectedLabel = null
    }

    private fun showSplash() {
        clearScreen()
        screen = Screen.SPLASH
        screenTimer = 0f
        text("mine", 180f, 300f, 76f, Color.rgb(245, 28, 42))
        text("PLANT VS THE UNIVERSE", 180f, 355f, 15f, Color.rgb(255, 100, 100))
    }

    private fun showLoading() {
        clearScreen()
        screen = Screen.LOADING
        screenTimer = 0f
        text("PLANT", 180f, 265f, 54f, Color.rgb(105, 238, 45))
        text("VS THE UNIVERSE", 180f, 315f, 29f, Color.WHITE)
        text("MENYIAPKAN TAMAN...", 180f, 570f, 16f, Color.WHITE)
        panel(48f, 590f, 264f, 14f, Color.rgb(30, 65, 85), 8f)
        panel(48f, 590f, 24f, 10f, Color.rgb(116, 235, 62), 6f)
    }

    private fun showGarden() {
        clearScreen()
        screen = Screen.GARDEN
        screenTimer = 0f
        panel(180f, 28f, 344f, 42f, Color.rgb(76, 48, 25), 14f)
        coinLabel = text("KOIN: $coins", 92f, 34f, 16f, Color.rgb(255, 224, 93))
        levelLabel = text("LEVEL $level", 270f, 34f, 16f, Color.WHITE)

        text("TAMAN AWAL", 180f, 88f, 23f, Color.WHITE)
        text("Pertahankan taman dari serangan mob!", 180f, 112f, 12f, Color.rgb(220, 240, 220))

        panel(180f, 190f, 330f, 112f, Color.rgb(91, 157, 203), 18f)
        text("JALUR SERANGAN", 180f, 153f, 13f, Color.WHITE)
        text("🐾", 180f, 205f, 46f, Color.WHITE)
        mobLabel = text("$mobName  HP $mobHp/$mobMaxHp", 180f, 253f, 17f, Color.WHITE)
        statusLabel = text("Tanam benih untuk membuat petarung!", 180f, 286f, 11f, Color.WHITE)

        text("PILIH BENIH", 180f, 326f, 14f, Color.WHITE)
        seedButtons += button("PEA 25", 65f, 353f, 96f, 34f, Color.rgb(49, 145, 56)) { chooseSeed(Seed.PEA) }
        seedButtons += button("SUN 40", 180f, 353f, 96f, 34f, Color.rgb(224, 166, 37)) { chooseSeed(Seed.SUN) }
        seedButtons += button("THORN 60", 295f, 353f, 104f, 34f, Color.rgb(130, 83, 40)) { chooseSeed(Seed.THORN) }
        selectedLabel = text("Dipilih: ${selectedSeed.title}", 180f, 385f, 12f, Color.rgb(255, 240, 160))

        text("PETAK TANAM  •  Sentuh petak kosong", 180f, 410f, 13f, Color.WHITE)
        for (i in plots.indices) {
            val col = i % 5
            val row = i / 5
            val x = 42f + col * 69f
            val y = 452f + row * 43f
            val p = plots[i]
            val label = when {
                p.seed == null -> "+"
                !p.ready -> "…"
                p.seed == Seed.SUN -> "☀"
                p.seed == Seed.THORN -> "🌵"
                else -> "🌱"
            }
            val color = if (p.seed == null) Color.rgb(131, 76, 34) else Color.rgb(83, 119, 43)
            plotButtons += button(label, x, y, 58f, 36f, color) { tapPlot(i) }
        }
        text("Petarung menyerang otomatis • Tanaman matang menghasilkan kekuatan", 180f, 632f, 9f, Color.WHITE)
        refreshHud()
        refreshPlots()
    }

    private fun chooseSeed(seed: Seed) {
        selectedSeed = seed
        selectedLabel?.value("Dipilih: ${seed.title}  •  ${seed.cost} koin")
    }

    private fun tapPlot(index: Int) {
        val plot = plots[index]
        if (plot.seed != null) {
            statusLabel?.value(if (plot.ready) "${plot.seed!!.title} siap bertarung!" else "Sedang tumbuh: ${plot.seed!!.title}")
            return
        }
        if (coins < selectedSeed.cost) {
            statusLabel?.value("Koin belum cukup untuk ${selectedSeed.title}.")
            return
        }
        coins -= selectedSeed.cost
        val now = System.currentTimeMillis()
        plot.seed = selectedSeed
        plot.plantedAt = now
        plot.ready = false
        plot.attackAt = now
        saveInt("coins", coins)
        saveString("plot_${index}_seed", selectedSeed.name)
        saveLong("plot_${index}_time", now)
        statusLabel?.value("${selectedSeed.title} ditanam. Tunggu hingga tumbuh!")
        refreshHud()
        refreshPlots()
    }

    private fun updateIdleSystems() {
        val now = System.currentTimeMillis()
        val elapsed = max(0L, now - lastEconomyTick)
        if (elapsed >= 1000L) {
            val seconds = elapsed / 1000L
            val sunIncome = plots.sumOf { if (it.ready && it.seed == Seed.SUN) it.seed!!.income else 0 }
            if (sunIncome > 0) coins += (sunIncome * seconds).coerceAtMost(100000L).toInt()
            lastEconomyTick = now
            saveLong("last_tick", now)
            if (sunIncome > 0) saveInt("coins", coins)
        }
        for (i in plots.indices) {
            val p = plots[i]
            val seed = p.seed ?: continue
            if (!p.ready && now - p.plantedAt >= seed.growSeconds * 1000L) {
                p.ready = true
                p.attackAt = now
                statusLabel?.value("${seed.title} telah menjadi petarung!")
            }
            if (p.ready && seed.damage > 0 && now - p.attackAt >= 1800L) {
                p.attackAt = now
                mobHp -= seed.damage
                if (mobHp <= 0) defeatMob()
            }
        }
    }

    private fun defeatMob() {
        val reward = 12 + level * 2
        coins += reward
        level += 1
        mobMaxHp = 18 + level * 7
        mobHp = mobMaxHp
        mobName = mobForLevel(level)
        saveInt("coins", coins)
        saveInt("level", level)
        saveInt("mob_hp", mobHp)
        saveInt("mob_max_hp", mobMaxHp)
        statusLabel?.value("Mob dikalahkan! +$reward koin. Musuh berikutnya: $mobName")
    }

    private fun mobForLevel(value: Int): String = when (value) {
        in 1..3 -> "Serangga"
        in 4..7 -> "Ayam Liar"
        in 8..12 -> "Kucing Liar"
        in 13..20 -> "Anjing Liar"
        in 21..35 -> "Serigala"
        in 36..55 -> "Monster Hutan"
        in 56..80 -> "Raksasa"
        in 81..100 -> "Naga"
        in 101..150 -> "Alien"
        in 151..200 -> "Penguasa Planet"
        in 201..300 -> "Dewa Kosmik"
        else -> "Entitas Semesta"
    }

    private fun refreshHud() {
        coinLabel?.value("KOIN: $coins")
        levelLabel?.value("LEVEL $level")
        mobLabel?.value("$mobName  HP $mobHp/$mobMaxHp")
    }

    private fun refreshPlots() {
        for (i in plots.indices) {
            val p = plots[i]
            val label = when {
                p.seed == null -> "+"
                !p.ready -> "…"
                p.seed == Seed.SUN -> "☀"
                p.seed == Seed.THORN -> "🌵"
                else -> "🌱"
            }
            plotButtons.getOrNull(i)?.label(label)
        }
    }

    override fun onDestroy() {
        saveInt("coins", coins)
        saveInt("level", level)
        saveInt("mob_hp", mobHp)
        saveInt("mob_max_hp", mobMaxHp)
        saveLong("last_tick", System.currentTimeMillis())
        super.onDestroy()
    }
}
