package xyz.mpv.rex.kang.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * Provides the priority token of the currently active screen/page so thumbnail & image decoders
 * always concentrate network resources on the visible page.
 */
internal val LocalThumbnailPageToken = compositionLocalOf { 0L }

/** Priority tier within the active page: currently visible items always jump ahead of lookahead prefetch. */
enum class ThumbnailTier(val rank: Int) {
  VISIBLE(0),
  PREFETCH(1),
}

internal object KangThumbnailPriority {
  private class ActiveTask(
    val id: Long,
    val pageToken: Long,
    val job: Job?,
    val onPreempt: (() -> Unit)?,
  )

  private val nextToken = AtomicLong(1L)
  private val nextTaskId = AtomicLong(1L)
  private val stackLock = Any()
  private val activeStack = ArrayDeque<Long>()

  private val tasksLock = Any()
  private val activeTasks = HashMap<Long, ActiveTask>()

  private val foregroundLoads = AtomicInteger(0)

  private val _activeTokenFlow = MutableStateFlow(0L)
  val activeTokenFlow: StateFlow<Long> = _activeTokenFlow.asStateFlow()

  @Volatile
  private var topToken: Long = 0L

  val slowNetworkThrottle = KangSlowNetworkThrottle()

  val imageDecodePool = PriorityPermitPool(
    permits = 4,
    activeTokenProvider = ::currentActiveToken,
    maxPermitsProvider = { if (slowNetworkThrottle.isSlowNetwork) 2 else 4 },
  )
  val catalogCoverPool = PriorityPermitPool(
    permits = 4,
    activeTokenProvider = ::currentActiveToken,
    maxPermitsProvider = { if (slowNetworkThrottle.isSlowNetwork) 2 else 4 },
  )
  val proxyThumbnailPool = PriorityPermitPool(
    permits = 2,
    activeTokenProvider = ::currentActiveToken,
    maxPermitsProvider = { if (slowNetworkThrottle.isSlowNetwork) 1 else 2 },
  )

  fun recordProxyProbe(elapsedMs: Long, succeeded: Boolean) {
    val changed = slowNetworkThrottle.recordProbe(elapsedMs, succeeded)
    if (changed) {
      proxyThumbnailPool.onLimitChanged()
      imageDecodePool.onLimitChanged()
      catalogCoverPool.onLimitChanged()
    }
  }

  fun allocateToken(): Long = nextToken.incrementAndGet()

  fun currentActiveToken(): Long = topToken

  fun isPageActive(token: Long): Boolean {
    val active = topToken
    return active == 0L || token == 0L || token == active
  }

  /**
   * Moves [token] to the top of the active page stack and immediately preempts any in-flight
   * thumbnail/cover work belonging to other pages so 100% of SMB bandwidth concentrates here.
   */
  fun enterPage(token: Long) {
    synchronized(stackLock) {
      activeStack.remove(token)
      activeStack.addLast(token)
      topToken = token
      _activeTokenFlow.value = token
    }
    preemptOtherPages(activeToken = token)
  }

  fun leavePage(token: Long) {
    val restored = synchronized(stackLock) {
      activeStack.remove(token)
      val next = activeStack.lastOrNull() ?: 0L
      topToken = next
      _activeTokenFlow.value = next
      next
    }
    preemptPage(token)
    if (restored != 0L) {
      preemptOtherPages(activeToken = restored)
    }
  }

  /**
   * Registers an active network thumbnail task under [pageToken]. If another page becomes active,
   * [onPreempt] is called immediately (e.g. closing the SMB stream / proxy handle) and [job] is cancelled.
   */
  fun registerTask(
    pageToken: Long,
    job: Job?,
    onPreempt: (() -> Unit)? = null,
  ): () -> Unit {
    if (pageToken == 0L) return {}
    val id = nextTaskId.incrementAndGet()
    val task = ActiveTask(id, pageToken, job, onPreempt)
    val shouldPreemptImmediately = synchronized(tasksLock) {
      val current = topToken
      if (current != 0L && current != pageToken) {
        true
      } else {
        activeTasks[id] = task
        false
      }
    }
    if (shouldPreemptImmediately) {
      runCatching { onPreempt?.invoke() }
      job?.cancel(CancellationException("Preempted by active page"))
      return {}
    }
    return {
      synchronized(tasksLock) {
        activeTasks.remove(id)
      }
    }
  }

  /** Executes [block] while marking a visible foreground load so background scanners yield SMB bandwidth. */
  suspend inline fun <T> withForegroundLoad(
    pageToken: Long,
    tier: ThumbnailTier = ThumbnailTier.VISIBLE,
    noinline onPreempt: (() -> Unit)? = null,
    crossinline block: suspend () -> T,
  ): T {
    val job = currentCoroutineContext()[Job]
    val unregister = registerTask(pageToken, job, onPreempt)
    val trackedForeground = tier == ThumbnailTier.VISIBLE && isPageActive(pageToken)
    if (trackedForeground) foregroundLoads.incrementAndGet()
    return try {
      block()
    } finally {
      if (trackedForeground) foregroundLoads.decrementAndGet()
      unregister()
    }
  }

  /**
   * Called by background scanners (`CatalogScanner`, `ShortsIndex`) between directory steps so
   * visible cover/thumbnail loads on the active screen never fight with background crawling.
   */
  suspend fun yieldForForegroundLoads(maxWaitMs: Long = 1500L) {
    if (foregroundLoads.get() <= 0) return
    val deadline = System.currentTimeMillis() + maxWaitMs
    while (foregroundLoads.get() > 0 && System.currentTimeMillis() < deadline) {
      delay(45L)
    }
  }

  fun activeForegroundLoadCount(): Int = foregroundLoads.get()

  private fun preemptOtherPages(activeToken: Long) {
    val victims = synchronized(tasksLock) {
      val list = activeTasks.values.filter { it.pageToken != activeToken }
      list.forEach { activeTasks.remove(it.id) }
      list
    }
    for (task in victims) {
      runCatching { task.onPreempt?.invoke() }
      task.job?.cancel(CancellationException("Preempted by page $activeToken"))
    }
    imageDecodePool.cancelStaleWaiters(activeToken)
    catalogCoverPool.cancelStaleWaiters(activeToken)
    proxyThumbnailPool.cancelStaleWaiters(activeToken)
  }

  private fun preemptPage(pageToken: Long) {
    val victims = synchronized(tasksLock) {
      val list = activeTasks.values.filter { it.pageToken == pageToken }
      list.forEach { activeTasks.remove(it.id) }
      list
    }
    for (task in victims) {
      runCatching { task.onPreempt?.invoke() }
      task.job?.cancel(CancellationException("Left page $pageToken"))
    }
  }
}

@Composable
internal fun ProvideActiveThumbnailPage(
  key: Any = Unit,
  content: @Composable () -> Unit,
) {
  val token = remember(key) { KangThumbnailPriority.allocateToken() }
  DisposableEffect(token) {
    KangThumbnailPriority.enterPage(token)
    onDispose {
      KangThumbnailPriority.leavePage(token)
    }
  }
  CompositionLocalProvider(LocalThumbnailPageToken provides token) {
    content()
  }
}

/** Reactive signal that turns true whenever the enclosing page becomes the active top page again. */
@Composable
internal fun rememberIsActiveThumbnailPage(): Boolean {
  val pageToken = LocalThumbnailPageToken.current
  val activeToken by KangThumbnailPriority.activeTokenFlow.collectAsState()
  return pageToken == 0L || activeToken == 0L || activeToken == pageToken
}

/**
 * Automatically detects slow/high-RTT SMB links from thumbnail probe latency & failures so
 * heavy video probes immediately drop to 1 serial worker (preventing bandwidth contention timeouts),
 * and smoothly restore to 2 workers once fast LAN responses return.
 */
internal class KangSlowNetworkThrottle(
  private val slowThresholdMs: Long = 1_200L,
  private val fastThresholdMs: Long = 450L,
  private val fastRecoveryStreak: Int = 3,
) {
  private val lock = Any()
  @Volatile
  var isSlowNetwork: Boolean = false
    private set
  private var consecutiveFastCount: Int = 0

  /** Returns true if [isSlowNetwork] flipped state. */
  fun recordProbe(elapsedMs: Long, succeeded: Boolean): Boolean = synchronized(lock) {
    val before = isSlowNetwork
    if (!succeeded || elapsedMs >= slowThresholdMs) {
      consecutiveFastCount = 0
      isSlowNetwork = true
    } else if (elapsedMs <= fastThresholdMs) {
      consecutiveFastCount++
      if (consecutiveFastCount >= fastRecoveryStreak) {
        isSlowNetwork = false
      }
    } else {
      consecutiveFastCount = 0
    }
    before != isSlowNetwork
  }

  fun reset() = synchronized(lock) {
    isSlowNetwork = false
    consecutiveFastCount = 0
  }
}

/**
 * Cancellation-safe permit pool that always schedules:
 * 1. Active page ahead of stale/background pages
 * 2. [ThumbnailTier.VISIBLE] ahead of [ThumbnailTier.PREFETCH]
 * 3. Newest visible waiters ahead of older ones within the same tier
 * 4. Dynamically honors [maxPermitsProvider] so slow links drop cleanly to 1 serial worker.
 */
internal class PriorityPermitPool(
  permits: Int,
  private val activeTokenProvider: () -> Long,
  private val maxPermitsProvider: () -> Int = { permits },
) {
  private class Waiter(
    val pageToken: Long,
    val tier: ThumbnailTier,
    val seq: Long,
    val cont: CancellableContinuation<Unit>,
    var granted: Boolean = false,
    val released: AtomicBoolean = AtomicBoolean(false),
  )

  private val lock = Any()
  private val maxHardPermits = permits.coerceAtLeast(1)
  private var inFlightPermits = 0
  private val seqGen = AtomicLong(0L)
  private val waiters = ArrayList<Waiter>()

  private fun currentCap(): Int = maxPermitsProvider().coerceIn(1, maxHardPermits)

  fun onLimitChanged() {
    while (true) {
      val next = synchronized(lock) {
        if (inFlightPermits < currentCap() && waiters.isNotEmpty()) {
          inFlightPermits++
          popBestWaiterLocked()
        } else {
          null
        }
      } ?: return
      if (next.cont.isActive) {
        next.cont.resume(Unit)
      } else if (next.released.compareAndSet(false, true)) {
        release()
      }
    }
  }

  suspend fun <T> withPermit(
    pageToken: Long,
    tier: ThumbnailTier = ThumbnailTier.VISIBLE,
    block: suspend () -> T,
  ): T {
    val releaseGuard = acquire(pageToken, tier)
    try {
      return block()
    } finally {
      if (releaseGuard.compareAndSet(false, true)) {
        release()
      }
    }
  }

  /** Cancels queued waiters belonging to pages other than [activeToken] so stale queues empty immediately. */
  fun cancelStaleWaiters(activeToken: Long) {
    if (activeToken == 0L) return
    val stale = synchronized(lock) {
      val victims = ArrayList<Waiter>()
      val it = waiters.iterator()
      while (it.hasNext()) {
        val waiter = it.next()
        if (waiter.pageToken != 0L && waiter.pageToken != activeToken) {
          it.remove()
          victims.add(waiter)
        }
      }
      victims
    }
    for (waiter in stale) {
      waiter.cont.cancel(CancellationException("Preempted by active page $activeToken"))
    }
  }

  private suspend fun acquire(pageToken: Long, tier: ThumbnailTier): AtomicBoolean {
    synchronized(lock) {
      val activeToken = activeTokenProvider()
      if (activeToken != 0L && pageToken != 0L && pageToken != activeToken) {
        throw CancellationException("Page $pageToken is not active (active=$activeToken)")
      }
      // Only grant immediately if within current concurrency cap and no higher-priority waiter is ahead.
      val canTakeImmediately = inFlightPermits < currentCap() &&
        (tier == ThumbnailTier.VISIBLE || waiters.none { it.tier == ThumbnailTier.VISIBLE })
      if (canTakeImmediately) {
        inFlightPermits++
        return AtomicBoolean(false)
      }
    }
    val released = AtomicBoolean(false)
    suspendCancellableCoroutine { cont ->
      val waiter = Waiter(pageToken, tier, seqGen.incrementAndGet(), cont, released = released)
      val acquiredImmediately = synchronized(lock) {
        val activeToken = activeTokenProvider()
        if (activeToken != 0L && pageToken != 0L && pageToken != activeToken) {
          cont.cancel(CancellationException("Page $pageToken is not active (active=$activeToken)"))
          return@suspendCancellableCoroutine
        }
        val canTake = inFlightPermits < currentCap() &&
          (tier == ThumbnailTier.VISIBLE || waiters.none { it.tier == ThumbnailTier.VISIBLE })
        if (canTake) {
          inFlightPermits++
          waiter.granted = true
          true
        } else {
          waiters.add(waiter)
          false
        }
      }
      cont.invokeOnCancellation {
        val mustRelease = synchronized(lock) {
          if (waiter.granted) {
            true
          } else {
            waiters.remove(waiter)
            false
          }
        }
        if (mustRelease && waiter.released.compareAndSet(false, true)) {
          release()
        }
      }
      if (acquiredImmediately) {
        cont.resume(Unit)
      }
    }
    return released
  }

  private fun popBestWaiterLocked(): Waiter {
    val activeToken = activeTokenProvider()
    var bestIndex = 0
    var best = waiters[0]
    for (i in 1 until waiters.size) {
      val candidate = waiters[i]
      val candidateActive = activeToken != 0L && candidate.pageToken == activeToken
      val bestActive = activeToken != 0L && best.pageToken == activeToken
      val better = when {
        candidateActive && !bestActive -> true
        !candidateActive && bestActive -> false
        candidate.tier.rank != best.tier.rank -> candidate.tier.rank < best.tier.rank
        else -> candidate.seq > best.seq // Prefer newest visible item on same tier
      }
      if (better) {
        bestIndex = i
        best = candidate
      }
    }
    return waiters.removeAt(bestIndex).also { it.granted = true }
  }

  private fun release() {
    while (true) {
      val next: Waiter? = synchronized(lock) {
        if (inFlightPermits > 0) inFlightPermits--
        if (waiters.isEmpty() || inFlightPermits >= currentCap()) {
          null
        } else {
          inFlightPermits++
          popBestWaiterLocked()
        }
      }
      if (next == null) return
      if (next.cont.isActive) {
        next.cont.resume(Unit)
        return
      }
      // Waiter was already cancelled before resume; reclaim permit if its cancellation handler didn't.
      if (!next.released.compareAndSet(false, true)) {
        return
      }
    }
  }
}
