package xyz.mpv.rex.kang.catalog

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CatalogDao {
  @Query("SELECT * FROM kang_catalog_directories ORDER BY favorite DESC, displayName COLLATE NOCASE")
  fun observeAll(): Flow<List<CatalogDirectory>>

  @Query("SELECT * FROM kang_catalog_directories WHERE serverId = :serverId")
  suspend fun byServer(serverId: Long): List<CatalogDirectory>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<CatalogDirectory>)

  @Query("UPDATE kang_catalog_directories SET favorite = :favorite WHERE id = :id")
  suspend fun setFavorite(id: String, favorite: Boolean)

  @Query("DELETE FROM kang_catalog_directories WHERE rootId = :rootId AND generation != :generation AND favorite = 0")
  suspend fun removeStale(rootId: String, generation: Long)

  @Query("UPDATE kang_catalog_directories SET availability = 'UNAVAILABLE' WHERE rootId = :rootId AND generation != :generation AND favorite = 1")
  suspend fun markStaleFavoritesUnavailable(rootId: String, generation: Long)

  @Query("DELETE FROM kang_catalog_directories WHERE id = :id AND availability = 'UNAVAILABLE'")
  suspend fun removeUnavailable(id: String)
}

@Dao
interface ScanRootDao {
  @Query("SELECT * FROM kang_scan_roots ORDER BY displayName COLLATE NOCASE")
  fun observeAll(): Flow<List<ScanRoot>>

  @Query("SELECT * FROM kang_scan_roots WHERE serverId = :serverId AND enabled = 1")
  suspend fun enabledForServer(serverId: Long): List<ScanRoot>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(root: ScanRoot)

  @Query("DELETE FROM kang_scan_roots WHERE id = :id")
  suspend fun delete(id: String)
}

