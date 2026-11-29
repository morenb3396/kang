package xyz.mpv.rex.ui.player.controls.components.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vivvvek.seeker.Segment
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import xyz.mpv.rex.R
import xyz.mpv.rex.database.entities.BookmarkEntity
import xyz.mpv.rex.ui.theme.spacing
import `is`.xyz.mpv.Utils

internal fun chapterKey(index: Int, chapter: Segment): Any = "${index}_${chapter.start}"

internal fun resolveActiveChapterIndex(
  chapters: List<Segment>,
  currentChapter: Segment?,
  currentChapterIndex: Int?,
): Int = currentChapterIndex?.takeIf { it in chapters.indices }
  ?: currentChapter?.let { chapters.indexOf(it) }
  ?: -1

internal fun bookmarkKey(bookmark: BookmarkEntity): Any = "bookmark_${bookmark.id}"

/** Converts a stored bookmark into a seekable seekbar segment. */
internal fun BookmarkEntity.toSegment(): Segment =
  Segment(name = title, start = positionMs / 1000f)

/**
 * A single entry in the merged chapters/bookmarks list.
 * Embedded chapters keep their original mpv index so they can still be sought by index.
 */
sealed interface ChapterSheetItem {
  val startSeconds: Float

  data class BookmarkItem(val bookmark: BookmarkEntity) : ChapterSheetItem {
    override val startSeconds: Float get() = bookmark.positionMs / 1000f
  }

  data class ChapterItem(val index: Int, val chapter: Segment) : ChapterSheetItem {
    override val startSeconds: Float get() = chapter.start
  }
}

/**
 * Interleaves embedded chapters and manual bookmarks by time, so a bookmark at 12:00 sits
 * between chapters at 2:00 and 18:00. Ties place the bookmark first (it is the more specific pin).
 */
internal fun mergeChapterSheetItems(
  chapters: List<Segment>,
  bookmarks: List<BookmarkEntity>,
): List<ChapterSheetItem> {
  val items = ArrayList<ChapterSheetItem>(chapters.size + bookmarks.size)
  bookmarks.sortedBy { it.positionMs }.forEach { items.add(ChapterSheetItem.BookmarkItem(it)) }
  chapters.forEachIndexed { index, chapter -> items.add(ChapterSheetItem.ChapterItem(index, chapter)) }
  return items.sortedWith(
    compareBy<ChapterSheetItem> { it.startSeconds }.thenByDescending {
      it is ChapterSheetItem.BookmarkItem
    },
  )
}

internal fun ChapterSheetItem.key(): Any = when (this) {
  is ChapterSheetItem.BookmarkItem -> bookmarkKey(bookmark)
  is ChapterSheetItem.ChapterItem -> chapterKey(index, chapter)
}

/**
 * The entry the playhead is currently inside.
 *
 * Mirrors chapter semantics: a stop stays "active" from its timestamp until the next stop's
 * timestamp. Because bookmarks and chapters are merged into one sorted timeline, seeking to the
 * 12:00 bookmark keeps that bookmark active until the next stop (e.g. an 18:00 chapter), even
 * though a 02:00 chapter technically also covers that position.
 *
 * Manual bookmarks win ties at the same timestamp, since they are the more specific pin.
 */
internal fun activeChapterSheetItem(
  mergedItems: List<ChapterSheetItem>,
  currentSeconds: Float?,
  activeChapterIndex: Int?,
  toleranceSeconds: Float = 0.5f,
): ChapterSheetItem? {
  if (mergedItems.isEmpty()) return null
  if (currentSeconds != null) {
    // Last stop at or before the playhead; any position before the first stop uses that first stop.
    return mergedItems.lastOrNull { it.startSeconds <= currentSeconds + toleranceSeconds }
      ?: mergedItems.first()
  }
  // Playhead unknown: fall back to whichever chapter mpv reports as active.
  return mergedItems.filterIsInstance<ChapterSheetItem.ChapterItem>()
    .lastOrNull { it.index == activeChapterIndex }
    ?: mergedItems.firstOrNull()
}

/**
 * The next stop after [currentSeconds] across chapters *and* bookmarks, so double-tap chapter
 * skip also lands on user-pinned bookmarks interleaved between chapters.
 *
 * [mergedItems] is expected to be sorted (as produced by [mergeChapterSheetItems]). Entries at or
 * before the current position are ignored, so a stop the user already passed is never re-seeked.
 */

internal fun nextChapterSheetItem(
  mergedItems: List<ChapterSheetItem>,
  currentSeconds: Float,
  toleranceSeconds: Float = 0.5f,
): ChapterSheetItem? = mergedItems.firstOrNull { it.startSeconds > currentSeconds + toleranceSeconds }

/**
 * Chapters sheet showing embedded chapters and manual bookmarks as one chronological list.
 *
 * They are merged for display only: embedded chapters are read-only and owned by mpv, while
 * bookmarks are editable and persisted locally. Chapter rows keep their original index so the
 * `chapter` property seek still works.
 */
