package xyz.mpv.rex.kang.catalog

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailPriorityTest {
  @Test
  fun activePageWaitersJumpAheadOfBackgroundPages() = runBlocking {
    var activePage = 2L
    val pool = PriorityPermitPool(permits = 1, activeTokenProvider = { activePage })
    val gate = CompletableDeferred<Unit>()
    val order = mutableListOf<String>()

    val holder = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 1L) {
        gate.await()
      }
    }

    val staleOld = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 1L) {
        order += "stale-1"
      }
    }
    val staleNew = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 1L) {
        order += "stale-2"
      }
    }
    val activeOld = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L) {
        order += "active-1"
      }
    }
    val activeNew = launch(start = CoroutineStart.UNDISPATCHED) {
      pool.withPermit(pageToken = 2L) {
        order += "active-2"
      }
    }

    gate.complete(Unit)
    holder.join()
    staleOld.join()
    staleNew.join()
    activeOld.join()
    activeNew.join()

    // Active page runs before stale page, and newest visible waiter runs first within each tier.
    assertEquals(listOf("active-2", "active-1", "stale-2", "stale-1"), order)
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

    // Verify permit is fully returned to the pool after completion.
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
}
