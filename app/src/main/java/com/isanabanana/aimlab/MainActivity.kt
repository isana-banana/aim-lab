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
    private val syncRepository by lazy { GameSyncRepository(host) }

    override fun onStart() {
        // Refresh the cloud cache in the background. The game remains playable
        // from bundled assets and SQLite when the device has no connection.
        syncRepository.sync()

        val firstLevel = PopLevelLoader.catalog(host).first()
        val level = PopLevelLoader.load(host, "levels/${firstLevel.id}/level.json")
        val savedProgress = syncRepository.cachedProgress(level.id)

        add(GameObject("PopLogicBoard").apply {
            addComponent(PopLogicBoardComponent(
                host,
                level,
                { host.gameView.viewport },
                {
                    syncRepository.saveProgress(
                        level.id,
                        org.json.JSONObject()
                            .put("schemaVersion", 1)
                            .put("levelId", level.id)
                            .put("solved", true)
                    )
                    host.runOnUiThread {
                        Toast.makeText(host, "Level selesai!", Toast.LENGTH_SHORT).show()
                    }
                },
                savedProgress,
                { progress -> syncRepository.saveProgress(level.id, progress) }
            ))
        })
    }
}
