package com.music.bitchord.minimal

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.Http
import com.music.bitchord.data.MonotonicClock
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.InnerTubeXResolver
import java.util.Locale

class MinimalApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        MonotonicClock.nowMs = SystemClock::elapsedRealtime

        // Register the OkHttp network fetcher explicitly so remote artwork
        // loads reliably in every process/entry point.
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components {
                    add(OkHttpNetworkFetcherFactory(callFactory = { Http.client }))
                }
                .crossfade(true)
                .build()
        }
        Innertube.appLanguage = { Locale.getDefault().toLanguageTag() }
        DebugLog.sink = DebugLog.Sink { level, tag, message, error ->
            when (level) {
                'D' -> Log.d(tag, message, error)
                'I' -> Log.i(tag, message, error)
                'W' -> Log.w(tag, message, error)
                else -> Log.e(tag, message, error)
            }
        }

        // Stream resolution needs InnerTubeX's player-config cache and player
        // directory. No BotGuard provider here: age-gated tracks are out of
        // scope for the minimal build.
        val prefs = getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
        InnerTubeXResolver.init(
            filesDir = filesDir,
            store = object : InnerTubeXResolver.ConfigStore {
                override fun getString(key: String): String? = prefs.getString(key, null)
                override fun getLong(key: String): Long? =
                    if (prefs.contains(key)) prefs.getLong(key, 0L) else null

                override fun putString(key: String, value: String) =
                    prefs.edit().putString(key, value).apply()

                override fun putLong(key: String, value: Long) =
                    prefs.edit().putLong(key, value).apply()
            },
            poTokenProvider = null,
        )
    }
}
