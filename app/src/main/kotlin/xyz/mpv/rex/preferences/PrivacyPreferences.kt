package xyz.mpv.rex.preferences

import xyz.mpv.rex.preferences.preference.PreferenceStore

class PrivacyPreferences(preferenceStore: PreferenceStore) {
  val enabled = preferenceStore.getBoolean("kang_privacy_enabled", true)
  val biometricLock = preferenceStore.getBoolean("kang_biometric_lock", false)
  val keepHistory = preferenceStore.getBoolean("kang_keep_history", true)
  val volumeDownBossKey = preferenceStore.getBoolean("kang_volume_down_boss_key", true)
}
