package com.music.bitchord.minimal

import android.content.Context
import android.net.Uri

object MinimalSettings {
    private const val PREFS = "minimal_settings"
    private const val KEY_LOCAL_MUSIC_TREE = "local_music_tree"
    private const val KEY_DOWNLOAD_TREE = "download_tree"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun localMusicTree(context: Context): Uri? =
        prefs(context).getString(KEY_LOCAL_MUSIC_TREE, null)?.let(Uri::parse)

    fun setLocalMusicTree(context: Context, uri: Uri?) {
        prefs(context).edit().apply {
            if (uri == null) remove(KEY_LOCAL_MUSIC_TREE)
            else putString(KEY_LOCAL_MUSIC_TREE, uri.toString())
        }.apply()
    }

    fun downloadTree(context: Context): Uri? =
        prefs(context).getString(KEY_DOWNLOAD_TREE, null)?.let(Uri::parse)

    fun setDownloadTree(context: Context, uri: Uri?) {
        prefs(context).edit().apply {
            if (uri == null) remove(KEY_DOWNLOAD_TREE)
            else putString(KEY_DOWNLOAD_TREE, uri.toString())
        }.apply()
    }
}
