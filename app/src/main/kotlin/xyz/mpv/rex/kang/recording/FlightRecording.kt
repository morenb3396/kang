package xyz.mpv.rex.kang.recording

import android.os.SystemClock
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.PreferenceStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal data class WatchedVideo(val uri: String, val name: String)

internal data class SeededFlightVisit(
  val media: WatchedVideo,
  val watchedMs: Long,
  val lastPositionMs: Long? = null,
)

internal class FlightSession(
  val id: String,
  val startedAt: Long,
  val elapsedStart: Long,
  seededVisits: List<SeededFlightVisit> = emptyList(),
) {
  private data class Visit(val media: WatchedVideo, val watchedMs: Long = 0, val lastPositionMs: Long? = null)
  private val visits = linkedMapOf<String, Visit>()
  private var playing: WatchedVideo? = null
  private var playingSince = 0L
  var pausedAt: Long? = null
    private set
  var confirmUntil: Long? = null
    private set

  init {
    for (seed in seededVisits) {
      if (seed.watchedMs > 0L) {
        visits[seed.media.uri] = Visit(seed.media, seed.watchedMs, seed.lastPositionMs)
      }
    }
  }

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

/**
 * Tracks cumulative pre-flight moving-video playback so Kang can gently remind the user after 45s
 * ("你似乎忘记起飞了", at most twice per day) and backfill the watched time & videos on tap.
 */
internal class PreFlightVideoTracker(
  private val thresholdMs: Long = FlightRecording.FORGOT_FLIGHT_THRESHOLD_MS,
  private val maxPerDay: Int = FlightRecording.MAX_REMINDERS_PER_DAY,
) {
  private data class PendingVisit(
    val media: WatchedVideo,
    val watchedMs: Long = 0L,
    val lastPositionMs: Long? = null,
  )

  private val visits = linkedMapOf<String, PendingVisit>()
  private var activeMedia: WatchedVideo? = null
  private var lastTickAt: Long = 0L
  var accumulatedMs: Long = 0L
    private set
  private var reminderArmedForCycle: Boolean = false

  fun update(media: WatchedVideo?, now: Long, positionMs: Long? = null): Boolean {
    val previous = activeMedia
    if (previous != null && lastTickAt > 0L) {
      val delta = (now - lastTickAt).coerceIn(0L, 2_000L)
      if (delta > 0L) {
        accumulatedMs += delta
        val existing = visits[previous.uri] ?: PendingVisit(previous)
        visits[previous.uri] = existing.copy(watchedMs = existing.watchedMs + delta)
      }
    }
    if (media != null) {
      val existing = visits[media.uri] ?: PendingVisit(media)
      visits[media.uri] = if (positionMs != null) existing.copy(lastPositionMs = positionMs) else existing
      activeMedia = media
      lastTickAt = now
    } else {
      activeMedia = null
      lastTickAt = 0L
    }
    return !reminderArmedForCycle && accumulatedMs >= thresholdMs
  }

  fun canTriggerToday(shownTodayCount: Int): Boolean =
    !reminderArmedForCycle && accumulatedMs >= thresholdMs && shownTodayCount < maxPerDay

  fun markReminderShown() {
    reminderArmedForCycle = true
  }

  fun snapshotBackfill(now: Long): Pair<Long, List<SeededFlightVisit>> {
    // Flush any pending delta up to now before capturing snapshot
    activeMedia?.let { update(it, now) }
    val seeded = visits.values.mapNotNull { v ->
      v.takeIf { it.watchedMs > 0L }?.let { SeededFlightVisit(it.media, it.watchedMs, it.lastPositionMs) }
    }
    return accumulatedMs to seeded
  }

  fun resetAll() {
    visits.clear()
    activeMedia = null
    lastTickAt = 0L
    accumulatedMs = 0L
    reminderArmedForCycle = false
  }
}

internal data class FlightClock(
  val elapsedStart: Long,
  val pausedMs: Long? = null,
  val confirmUntil: Long? = null,
  val saving: Boolean = false,
  val saveFailed: Boolean = false,
)

internal data class FlightTakeoffReminder(
  val nonce: Int,
  val accumulatedMs: Long,
)

/** Playback reports and timer actions are serialized on the main thread. */
internal class FlightRecording(
  private val database: MpvExDatabase,
  private val privacy: PrivacyPreferences,
  preferences: PreferenceStore,
) {
  val dock = preferences.getString("kang_flight_clock_dock", "end:0.65")
  private val reminderQuotaPref = preferences.getString("kang_flight_reminder_quota_v1", "")
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val databaseActions = Mutex()
  private var session: FlightSession? = null
  private var playbackOwner: Any? = null
  private var preFlightOwner: Any? = null
  private val preFlightTracker = PreFlightVideoTracker()
  private var reminderNonce = 0
  private var clearing = false
  private var confirmationJob: Job? = null
  private var frozenRecord: FlightRecord? = null
  private val _clock = MutableStateFlow<FlightClock?>(null)
  val clock = _clock.asStateFlow()
  private val _reminder = MutableStateFlow<FlightTakeoffReminder?>(null)
  val reminder = _reminder.asStateFlow()
  private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 2)
  val notices = _notices.asSharedFlow()
  val isRunning: Boolean get() = session?.pausedAt == null && session != null

  companion object {
    const val MIN_RECORD_DURATION_MS = 30_000L
    const val FORGOT_FLIGHT_THRESHOLD_MS = 45_000L
    const val MAX_REMINDERS_PER_DAY = 2

    internal fun shouldPersistDuration(elapsedMs: Long): Boolean = elapsedMs >= MIN_RECORD_DURATION_MS

    internal fun parseDailyQuota(raw: String, todayKey: String): Int {
      val sep = raw.indexOf(':')
      if (sep <= 0) return 0
      if (raw.substring(0, sep) != todayKey) return 0
      return raw.substring(sep + 1).toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    internal fun formatDailyQuota(todayKey: String, count: Int): String = "$todayKey:$count"
  }

  init {
    scope.launch {
      privacy.keepHistory.changes().collect { enabled ->
        if (!enabled) {
          cancel()
          dismissReminder(resetTracker = true)
        }
      }
    }
  }

  fun start() {
    if (session != null || clearing || !privacy.keepHistory.get()) return
    _reminder.value = null
    preFlightOwner = null
    preFlightTracker.resetAll()
    val started = FlightSession(UUID.randomUUID().toString(), System.currentTimeMillis(), SystemClock.elapsedRealtime())
    session = started
    _clock.value = FlightClock(started.elapsedStart)
  }

  /**
   * Starts a flight directly from the 45s reminder pill, automatically backfilling the accumulated
   * pre-flight duration and already-watched videos into the new session.
   */
  fun startFromReminder() {
    if (session != null || clearing || !privacy.keepHistory.get()) {
      _reminder.value = null
      return
    }
    val nowElapsed = SystemClock.elapsedRealtime()
    val nowWall = System.currentTimeMillis()
    val (backfillMs, seededVisits) = preFlightTracker.snapshotBackfill(nowElapsed)
    val safeBackfill = backfillMs.coerceIn(0L, 12L * 60L * 60L * 1000L)
    _reminder.value = null
    preFlightOwner = null
    preFlightTracker.resetAll()
    val started = FlightSession(
      id = UUID.randomUUID().toString(),
      startedAt = (nowWall - safeBackfill).coerceAtLeast(0L),
      elapsedStart = nowElapsed - safeBackfill,
      seededVisits = seededVisits,
    )
    session = started
    _clock.value = FlightClock(started.elapsedStart)
  }

  fun dismissReminder(resetTracker: Boolean = true) {
    _reminder.value = null
    if (resetTracker) {
      preFlightOwner = null
      preFlightTracker.resetAll()
    }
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

  /**
   * Unified reporter for moving video playback (PlayerActivity + Shorts videos).
   * - While in flight: records into the active [FlightSession].
   * - While NOT in flight: accumulates pre-flight video duration and surfaces the 45s reminder
   *   (capped at 2 times per calendar day).
   */
  fun reportVideoPlayback(owner: Any, media: WatchedVideo?, positionMs: Long? = null) {
    if (session != null) {
      reportPlayback(owner, media, positionMs)
      return
    }
    if (clearing || !privacy.keepHistory.get()) return
    val now = SystemClock.elapsedRealtime()
    if (media != null) {
      preFlightOwner = owner
      preFlightTracker.update(media, now, positionMs?.coerceAtLeast(0))
      if (_reminder.value == null) {
        val today = currentDayKey()
        val shownToday = parseDailyQuota(reminderQuotaPref.get(), today)
        if (preFlightTracker.canTriggerToday(shownToday)) {
          preFlightTracker.markReminderShown()
          reminderQuotaPref.set(formatDailyQuota(today, shownToday + 1))
          _reminder.value = FlightTakeoffReminder(
            nonce = ++reminderNonce,
            accumulatedMs = preFlightTracker.accumulatedMs,
          )
        }
      }
    } else if (preFlightOwner === owner) {
      preFlightOwner = null
      preFlightTracker.update(null, now)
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
    val elapsedMs = active.elapsed(now)
    if (!shouldPersistDuration(elapsedMs)) {
      cancel()
      _notices.tryEmit("本次不足 30 秒，未计入记录")
      return
    }
    val paused = state.copy(pausedMs = elapsedMs, confirmUntil = null)
    _clock.value = paused.copy(saving = true, saveFailed = false)
    val record = frozenRecord ?: FlightRecord(active.id, active.startedAt, System.currentTimeMillis(), elapsedMs)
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
    dismissReminder(resetTracker = true)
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

  private fun currentDayKey(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}
