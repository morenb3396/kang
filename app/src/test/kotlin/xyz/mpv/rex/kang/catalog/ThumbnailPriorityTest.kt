package xyz.mpv.rex.kang.catalog

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class ThumbnailPriorityTest {
  @Test
  fun visibleWaitersJumpAheadOfPrefetchWaitersAndPreferNewest() = runBlocking {
    val pool = PriorityPermitPool(permits = 1, activeTokenProvider = { 2L })
    val gate = CompletableDeferred<Unit>()
    val order = mutableListOf<String>()

    val holder = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L, tier = ThumbnailTier.VISIBLE) {
        gate.await()
      }
    }

    val prefetchOld = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L, tier = ThumbnailTier.PREFETCH) {
        order += "prefetch-1"
      }
    }
    val prefetchNew = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L, tier = ThumbnailTier.PREFETCH) {
        order += "prefetch-2"
      }
    }
    val visibleOld = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L, tier = ThumbnailTier.VISIBLE) {
        order += "visible-1"
      }
    }
    val visibleNew = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L, tier = ThumbnailTier.VISIBLE) {
        order += "visible-2"
      }
    }

    gate.complete(Unit)
    holder.join()
    prefetchOld.join()
    prefetchNew.join()
    visibleOld.join()
    visibleNew.join()

    assertEquals(listOf("visible-2", "visible-1", "prefetch-2", "prefetch-1"), order)
  }

  @Test
  fun switchingActivePageImmediatelyPreemptsPreviousPageTasks() = runBlocking {
    val pageA = KangThumbnailPriority.allocateToken()
    val pageB = KangThumbnailPriority.allocateToken()
    val preempted = AtomicBoolean(false)
    val started = CompletableDeferred<Unit>()

    try {
      KangThumbnailPriority.enterPage(pageA)
      val jobA = launch(start = CoroutineStart.UNDISPATCHED) {
        KangThumbnailPriority.withForegroundLoad(
          pageToken = pageA,
          tier = ThumbnailTier.VISIBLE,
          onPreempt = { preempted.set(true) },
        ) {
          started.complete(Unit)
          awaitCancellation()
        }
      }
      started.await()
      assertTrue(KangThumbnailPriority.activeForegroundLoadCount() >= 1)

      // Switching to page B must immediately trigger onPreempt and cancel page A's task.
      KangThumbnailPriority.enterPage(pageB)
      jobA.join()
      assertTrue(preempted.get())
      assertTrue(jobA.isCancelled)
    } finally {
      KangThumbnailPriority.leavePage(pageB)
      KangThumbnailPriority.leavePage(pageA)
    }
  }

  @Test
  fun cancellingQueuedWaiterDoesNotLeakPermit() = runBlocking {
    val pool = PriorityPermitPool(permits = 1, activeTokenProvider = { 1L })
    val gate = CompletableDeferred<Unit>()
    val order = mutableListOf<String>()

    val holder = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 1L) {
        gate.await()
      }
    }

    val cancelledWaiter = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 1L) {
        order += "cancelled"
      }
    }
    val survivor = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 1L) {
        order += "survivor"
      }
    }

    cancelledWaiter.cancel()
    yield()
    gate.complete(Unit)
    holder.join()
    survivor.join()

    assertEquals(listOf("survivor"), order)

    var ranAfter = false
    pool.withPermit(pageToken = 1L) {
      ranAfter = true
    }
    assertTrue(ranAfter)
  }

  @Test
  fun pageTokenStackRestoresPreviousActivePageOnLeave() {
    val t1 = KangThumbnailPriority.allocateToken()
    val t2 = KangThumbnailPriority.allocateToken()
    try {
      KangThumbnailPriority.enterPage(t1)
      assertEquals(t1, KangThumbnailPriority.currentActiveToken())
      KangThumbnailPriority.enterPage(t2)
      assertEquals(t2, KangThumbnailPriority.currentActiveToken())
      KangThumbnailPriority.leavePage(t2)
      assertEquals(t1, KangThumbnailPriority.currentActiveToken())
    } finally {
      KangThumbnailPriority.leavePage(t2)
      KangThumbnailPriority.leavePage(t1)
    }
  }

  @Test
  fun slowNetworkThrottleDropsToSingleWorkerAndRecoversAfterFastStreak() {
    val throttle = KangSlowNetworkThrottle(slowThresholdMs = 1_200L, fastThresholdMs = 450L, fastRecoveryStreak = 3)
    assertFalse(throttle.isSlowNetwork)

    // Slow probe (> 1200ms) immediately flips to slow mode (1 serial worker)
    assertTrue(throttle.recordProbe(elapsedMs = 1_500L, succeeded = true))
    assertTrue(throttle.isSlowNetwork)

    // Two fast probes are not enough yet
    assertFalse(throttle.recordProbe(elapsedMs = 200L, succeeded = true))
    assertFalse(throttle.recordProbe(elapsedMs = 250L, succeeded = true))
    assertTrue(throttle.isSlowNetwork)

    // Third consecutive fast probe recovers normal concurrency
    assertTrue(throttle.recordProbe(elapsedMs = 300L, succeeded = true))
    assertFalse(throttle.isSlowNetwork)

    // Any probe failure also immediately drops back to slow serial mode
    assertTrue(throttle.recordProbe(elapsedMs = 400L, succeeded = false))
    assertTrue(throttle.isSlowNetwork)
  }
}
