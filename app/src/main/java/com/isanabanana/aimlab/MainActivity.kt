package com.isanabanana.aimlab

import android.graphics.Color
import com.isanabanana.aim.Game
import com.isanabanana.aim.GameObject
import com.isanabanana.aim.GameScene
import com.isanabanana.aim.TextRenderer

/**
 * Clean starting point for the next AIM Lab game.
 * Put game-specific systems and scenes in this project.
 */
class MainActivity : Game() {
    override val gameWidth = 360f
    override val gameHeight = 640f
    override val gameBackground = Color.rgb(18, 24, 38)

    override fun createScene(): GameScene = NewGameScene()
}

private class NewGameScene : GameScene() {
    override fun onStart() {
        add(GameObject("NewGameTitle").apply {
            transform.x = 180f
            transform.y = 280f
            addComponent(TextRenderer("GAME BARU", 28f, Color.WHITE))
        })

        add(GameObject("NewGameSubtitle").apply {
            transform.x = 180f
            transform.y = 326f
            addComponent(TextRenderer("AIM Lab siap untuk proyek baru", 13f, Color.LTGRAY))
        })
    }
}
