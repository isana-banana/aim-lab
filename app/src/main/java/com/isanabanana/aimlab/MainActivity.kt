package com.isanabanana.aimlab

import android.graphics.Color
import android.widget.Toast
import com.isanabanana.aim.Game
import com.isanabanana.aim.GameObject
import com.isanabanana.aim.GameScene

class MainActivity : Game() {
    override val gameWidth = 360f
    override val gameHeight = 640f
    override val gameBackground = Color.rgb(247, 241, 250)

    override fun createScene(): GameScene = PopLogicScene(this)
}

private class PopLogicScene(
    private val host: MainActivity
) : GameScene() {
    override fun onStart() {
        val firstLevel = PopLevelLoader.catalog(host).first()
        val level = PopLevelLoader.load(host, "levels/${firstLevel.id}/level.json")
        add(GameObject("PopLogicBoard").apply {
            addComponent(PopLogicBoardComponent(host, level, { host.gameView.viewport }) {
                host.runOnUiThread {
                    Toast.makeText(host, "Level selesai!", Toast.LENGTH_SHORT).show()
                }
            })
        })
    }
}
