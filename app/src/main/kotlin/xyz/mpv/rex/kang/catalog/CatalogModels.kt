package xyz.mpv.rex.kang.catalog

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CatalogType { IMAGES, VIDEOS, MIXED }
enum class CatalogAvailability { AVAILABLE, UNAVAILABLE }
enum class ScanStatus { IDLE, RUNNING, PAUSED, COMPLETED, CANCELLED, FAILED }

@Entity(
  tableName = "kang_scan_roots",
  indices = [Index(value = ["serverId", "path"], unique = true)],
)
data class ScanRoot(
  @PrimaryKey val id: String,
  val serverId: Long,
  val path: String,
  val displayName: String,
  val enabled: Boolean = true,
)

@Entity(
  tableName = "kang_catalog_directories",
  indices = [Index("serverId"), Index("type"), Index("favorite")],
)
data class CatalogDirectory(
  @PrimaryKey val id: String,
  val rootId: String,
  val serverId: Long,
  val path: String,
  val displayName: String,
  val type: CatalogType,
  val imageCount: Int,
  val videoCount: Int,
  val favorite: Boolean = false,
  val availability: CatalogAvailability = CatalogAvailability.AVAILABLE,
  val lastSuccessfulScan: Long,
  val generation: Long,
)

data class ScanJob(
  val root: ScanRoot? = null,
  val status: ScanStatus = ScanStatus.IDLE,
  val currentPath: String = "",
  val visitedDirectories: Int = 0,
  val discoveredDirectories: Int = 0,
  val error: String? = null,
)

fun stableCatalogId(serverId: Long, path: String): String =
  "$serverId:${normalizeRemotePath(path).lowercase()}"

fun normalizeRemotePath(path: String): String =
  path.replace('\\', '/').split('/').filter(String::isNotBlank).joinToString("/")

