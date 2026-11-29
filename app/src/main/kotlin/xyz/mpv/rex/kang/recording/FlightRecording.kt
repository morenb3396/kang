package xyz.mpv.rex.kang.recording

import android.os.SystemClock
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.PreferenceStore
import java.util.UUID

internal data class WatchedVideo(val uri: String, val name: String)

internal class FlightSession(val id: String, val startedAt: Long, val elapsedStart: Long) {
  private data class Visit(val media: WatchedVideo, val watchedMs: Long = 0, val lastPositionMs: Long? = null)
  private val visits = linkedMapOf<String, Visit>()
  private var playing: WatchedVideo? = null
  private var playingSince = 0L
  var pausedAt: Long? = null
    private set
  var confirmUntil: Long? = null
    private set

  fun elapsed(now: Long): Long = ((pausedAt ?: now) - elapsedStart).coerceAtLeast(0)

  fun updatePlayback(media: WatchedVideo?, now: Long, positionMs: Long? = null) {
    if (pausedAt != null) return
    if (media?.uri != playing?.uri) {
      playing?.let { previous ->
        val visit = visits.getValue(previous.uri)
        visits[previous.uri] = visit.copy(watchedMs = visit.watchedMs + (now - playingSince).coerceAtLeast(0))
      }
      playing = media
      playingSince = now
    }
    if (media != null) {
      val visit = visits[media.uri] ?: Visit(media)
      visits[media.uri] = if (positionMs != null) visit.copy(lastPositionMs = positionMs) else visit
    }
  }

  /** The first tap arms the action without affecting either clock. */
  fun requestFinish(now: Long): Boolean {
    if (pausedAt != null) return true
    if (confirmUntil?.let { now < it } != true) {
      confirmUntil = now + 3_000
      return false
    }
    pause(now)
    confirmUntil = null
    return true
  }

  fun pause(now: Long) {
    if (pausedAt != null) return
    updatePlayback(null, now)
    pausedAt = now
  }

  fun videoRows(): List<FlightRecordVideo> = visits.values.mapIndexedNotNull { index, visit ->
    visit.takeIf { it.watchedMs > 0 }?.let {
      FlightRecordVideo(id, it.media.uri, it.media.name, it.watchedMs, index, it.lastPositionMs)
    }
  }
}

internal data class FlightClock(
  val elapsedStart: Long,
  val pausedMs: Long? = null,
  val confirmUntil: Long? = null,
  val saving: Boolean = false,
  val saveFailed: Boolean = false,
)

/** Playback reports and timer actions are serialized on the main thread. */
internal class FlightRecording(
  private val database: MpvExDatabase,
  private val privacy: PrivacyPreferences,
  preferences: PreferenceStore,
) {
  val dock = preferences.getString("kang_flight_clock_dock", "end:0.65")
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val databaseActions = Mutex()
  private var session: FlightSession? = null
  private var playbackOwner: Any? = null
  private var clearing = false
  private var confirmationJob: Job? = null
  private var frozenRecord: FlightRecord? = null
  private val _clock = MutableStateFlow<FlightClock?>(null)
  val clock = _clock.asStateFlow()
  val isRunning: Boolean get() = session?.pausedAt == null && session != null

  init {
    scope.launch {
      privacy.keepHistory.changes().collect { enabled -> if (!enabled) cancel() }
    }
  }

  fun start() {
    if (session != null || clearing || !privacy.keepHistory.get()) return
    val started = FlightSession(UUID.randomUUID().toString(), System.currentTimeMillis(), SystemClock.elapsedRealtime())
    session = started
    _clock.value = FlightClock(started.elapsedStart)
  }

  fun reportPlayback(owner: Any, media: WatchedVideo?, positionMs: Long? = null) {
    val active = session ?: return
    if (media != null && active.pausedAt == null) {
      playbackOwner = owner
      active.updatePlayback(media, SystemClock.elapsedRealtime(), positionMs?.coerceAtLeast(0))
    } else if (playbackOwner === owner) {
      playbackOwner = null
      active.updatePlayback(null, SystemClock.elapsedRealtime())
    }
  }

  fun tapClock() {
    val active = session ?: return
    val state = _clock.value ?: return
    if (state.saving || clearing || !privacy.keepHistory.get()) return
    val now = SystemClock.elapsedRealtime()
    confirmationJob?.cancel()
    if (!active.requestFinish(now)) {
      val deadline = checkNotNull(active.confirmUntil)
      _clock.value = state.copy(confirmUntil = deadline)
      confirmationJob = scope.launch {
        delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        if (session === active && _clock.value?.confirmUntil == deadline) {
          _clock.value = _clock.value?.copy(confirmUntil = null)
        }
      }
      return
    }

    playbackOwner = null
    val paused = state.copy(pausedMs = active.elapsed(now), confirmUntil = null)
    _clock.value = paused.copy(saving = true, saveFailed = false)
    val record = frozenRecord ?: FlightRecord(active.id, active.startedAt, System.currentTimeMillis(), active.elapsed(now))
      .also { frozenRecord = it }
    scope.launch {
      try {
        databaseActions.withLock {
          if (session !== active || !privacy.keepHistory.get()) return@withLock
          database.withTransaction {
            val dao = database.flightRecordDao()
            dao.insertRecord(record)
            dao.insertVideos(active.videoRows())
          }
          if (session === active) cancel()
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        if (session === active) _clock.value = paused.copy(saving = false, saveFailed = true)
      }
    }
  }

  fun cancel() {
    confirmationJob?.cancel()
    confirmationJob = null
    frozenRecord = null
    session = null
    playbackOwner = null
    _clock.value = null
  }

  suspend fun clearHistory() {
    if (clearing) return
    clearing = true
    cancel()
    try {
      databaseActions.withLock {
        database.withTransaction {
          database.recentlyPlayedDao().clearAll()
          database.flightRecordDao().clear()
        }
      }
    } finally {
      clearing = false
    }
  }
}
