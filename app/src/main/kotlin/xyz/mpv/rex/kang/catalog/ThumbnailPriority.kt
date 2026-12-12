package xyz.mpv.rex.kang.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * Provides the priority token of the currently active screen/page so thumbnail & image decoders
 * always prioritize visible cards on the active page ahead of offscreen or previous-page work.
 */
internal val LocalThumbnailPageToken = compositionLocalOf { 0L }

internal object KangThumbnailPriority {
  private val nextToken = AtomicLong(1L)
  private val stackLock = Any()
  private val activeStack = ArrayDeque<Long>()

  @Volatile
  private var topToken: Long = 0L

  val imageDecodePool = PriorityPermitPool(permits = 4, activeTokenProvider = ::currentActiveToken)
  val catalogCoverPool = PriorityPermitPool(permits = 4, activeTokenProvider = ::currentActiveToken)
  val proxyThumbnailPool = PriorityPermitPool(permits = 3, activeTokenProvider = ::currentActiveToken)

  fun allocateToken(): Long = nextToken.incrementAndGet()

  fun currentActiveToken(): Long = topToken

  fun enterPage(token: Long) {
    synchronized(stackLock) {
      activeStack.remove(token)
      activeStack.addLast(token)
      topToken = token
    }
  }

  fun leavePage(token: Long) {
    synchronized(stackLock) {
      activeStack.remove(token)
      topToken = activeStack.lastOrNull() ?: 0L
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

/**
 * Cancellation-safe permit pool that always schedules waiters belonging to the currently active
 * page ahead of background/stale pages, and prefers newer (currently visible) waiters within a page.
 */
internal class PriorityPermitPool(
  permits: Int,
  private val activeTokenProvider: () -> Long,
) {
  private class Waiter(
    val pageToken: Long,
    val seq: Long,
    val cont: CancellableContinuation<Unit>,
    var granted: Boolean = false,
    val released: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(false),
  )

  private val lock = Any()
  private var availablePermits = permits.coerceAtLeast(1)
  private val seqGen = AtomicLong(0L)
  private val waiters = ArrayList<Waiter>()

  suspend fun <T> withPermit(pageToken: Long, block: suspend () -> T): T {
    val releaseGuard = acquire(pageToken)
    try {
      return block()
    } finally {
      if (releaseGuard.compareAndSet(false, true)) {
        release()
      }
    }
  }

  private suspend fun acquire(pageToken: Long): java.util.concurrent.atomic.AtomicBoolean {
    synchronized(lock) {
      if (availablePermits > 0) {
        availablePermits--
        return java.util.concurrent.atomic.AtomicBoolean(false)
      }
    }
    val released = java.util.concurrent.atomic.AtomicBoolean(false)
    suspendCancellableCoroutine { cont ->
      val waiter = Waiter(pageToken, seqGen.incrementAndGet(), cont, released = released)
      val acquiredImmediately = synchronized(lock) {
        if (availablePermits > 0) {
          availablePermits--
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

  private fun release() {
    while (true) {
      val next: Waiter? = synchronized(lock) {
        if (waiters.isEmpty()) {
          availablePermits++
          null
        } else {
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
              else -> candidate.seq > best.seq // Prefer newest visible item on same tier
            }
            if (better) {
              bestIndex = i
              best = candidate
            }
          }
          waiters.removeAt(bestIndex).also { it.granted = true }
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
