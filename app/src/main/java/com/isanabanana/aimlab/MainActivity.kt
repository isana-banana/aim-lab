package com.isanabanana.aimlab

import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.widget.Toast
import com.isanabanana.aim.Game
import com.isanabanana.aim.GameObject
import com.isanabanana.aim.GameScene

class MainActivity : Game() {
    override val gameWidth = 360f
    override val gameHeight = 640f
    override val gameBackground = Color.rgb(247, 241, 250)

    private val syncRepository by lazy { GameSyncRepository(this) }
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onStart() {
        super.onStart()
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                syncRepository.sync()
            }
        }
        networkCallback = callback
        runCatching {
            connectivityManager?.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                callback
            )
        }
    }

    override fun onStop() {
        networkCallback?.let { callback ->
            runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        super.onStop()
    }

    override fun createScene(): GameScene = PopLogicScene(this)
}

private class PopLogicScene(
    private val host: MainActivity
) : GameScene() {
    private val syncRepository by lazy { GameSyncRepository(host) }

    override fun onStart() {
        // D1 is the only source of level definitions. The first ten levels
        // are cached locally, then the first ID (level_001) is opened.
        syncRepository.loadFirstLevel { level, svg, error ->
            host.runOnUiThread {
                if (level == null || svg == null) {
                    Toast.makeText(host, error ?: "Gagal memuat level dari database.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val savedProgress = syncRepository.cachedProgress(level.id)
                add(GameObject("PopLogicBoard").apply {
                    addComponent(PopLogicBoardComponent(
                        host,
                        level,
                        { host.gameView.viewport },
                        {
                            syncRepository.sync()
                            host.runOnUiThread {
                                Toast.makeText(host, "Level selesai!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        savedProgress,
                        { progress -> syncRepository.saveProgress(level.id, progress) },
                        svg
                    ))
                })
            }
        }
    }
}
