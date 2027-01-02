package xyz.mpv.rex.kang.recording

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "flight_records")
data class FlightRecord(
  @PrimaryKey val id: String,
  val startedAt: Long,
  val finishedAt: Long,
  val elapsedMs: Long,
)

@Entity(
  tableName = "flight_record_videos",
  primaryKeys = ["recordId", "mediaUri"],
  foreignKeys = [ForeignKey(
    entity = FlightRecord::class,
    parentColumns = ["id"],
    childColumns = ["recordId"],
    onDelete = ForeignKey.CASCADE,
  )],
)
data class FlightRecordVideo(
  val recordId: String,
  val mediaUri: String,
  val name: String,
  val watchedMs: Long,
  val visitOrder: Int,
  val lastPositionMs: Long? = null,
)

data class FlightRecordSummary(
  @Embedded val record: FlightRecord,
  val coverUri: String?,
)

data class FlightRecordDetails(
  @Embedded val record: FlightRecord,
  @Relation(parentColumn = "id", entityColumn = "recordId")
  val videos: List<FlightRecordVideo>,
)

@Dao
interface FlightRecordDao {
  @Query("""
    SELECT flight_records.*,
      (SELECT mediaUri FROM flight_record_videos
        WHERE recordId = flight_records.id ORDER BY visitOrder LIMIT 1) AS coverUri
    FROM flight_records ORDER BY finishedAt DESC, id DESC
  """)
  fun observeRecords(): Flow<List<FlightRecordSummary>>

  @Transaction
  @Query("SELECT * FROM flight_records WHERE id = :id")
  fun observeDetails(id: String): Flow<FlightRecordDetails?>

  @Transaction
  @Query("SELECT * FROM flight_records ORDER BY finishedAt DESC, id DESC")
  suspend fun getAllDetails(): List<FlightRecordDetails>

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertRecord(record: FlightRecord)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertVideos(videos: List<FlightRecordVideo>)

  @Query("DELETE FROM flight_records WHERE id = :id")
  suspend fun delete(id: String)

  @Query("DELETE FROM flight_records")
  suspend fun clear()
}
