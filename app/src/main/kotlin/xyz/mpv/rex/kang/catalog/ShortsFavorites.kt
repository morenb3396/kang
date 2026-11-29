package xyz.mpv.rex.kang.catalog

import xyz.mpv.rex.preferences.preference.PreferenceStore

internal fun PreferenceStore.shortsFavorites() = getStringSet("kang_shorts_favorite_videos")
