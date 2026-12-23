package app.velotube.player.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import app.velotube.player.core.model.AccentKey
import app.velotube.player.core.model.ChannelSubscription
import app.velotube.player.core.model.OfflineDownloadItem
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.YouTubeProfile
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val accent: String = AccentKey.CRIMSON.name,
    val homeTopic: String = "trending indonesia",
    val hideShorts: Boolean = false,
    val sponsorBlockEnabled: Boolean = true,
    val sponsorSkippedSec: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis()
)

fun ProfileEntity.toModel(): YouTubeProfile = YouTubeProfile(
    id = id,
    name = name,
    accent = runCatching { AccentKey.valueOf(accent) }.getOrDefault(AccentKey.CRIMSON),
    homeTopic = homeTopic,
    hideShorts = hideShorts,
    sponsorBlockEnabled = sponsorBlockEnabled,
    sponsorSkippedSec = sponsorSkippedSec
)

fun YouTubeProfile.toEntity(): ProfileEntity = ProfileEntity(
    id = id,
    name = name,
    accent = accent.name,
    homeTopic = homeTopic,
    hideShorts = hideShorts,
    sponsorBlockEnabled = sponsorBlockEnabled,
    sponsorSkippedSec = sponsorSkippedSec
)

@Entity(
    tableName = "subscriptions",
    primaryKeys = ["profileId", "channelId"]
)
data class SubscriptionEntity(
    val profileId: String,
    val channelId: String,
    val name: String,
    val url: String = "",
    val thumbnail: String = "",
    val bellPref: String = "all",
    val subscribedAtMs: Long = System.currentTimeMillis()
)

fun SubscriptionEntity.toModel(): ChannelSubscription = ChannelSubscription(
    channelId = channelId,
    name = name,
    url = url,
    thumbnail = thumbnail,
    bellPref = bellPref
)

@Entity(
    tableName = "watch_history",
    primaryKeys = ["profileId", "videoId"]
)
data class WatchHistoryEntity(
    val profileId: String,
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String = "",
    val thumbnail: String,
    val durationSec: Int = 0,
    val durationLabel: String = "",
    val watchedSec: Int = 0,
    val isShort: Boolean = false,
    val watchedAtMs: Long = System.currentTimeMillis()
)

fun WatchHistoryEntity.toVideoItem(): VideoItem = VideoItem(
    videoId = videoId,
    title = title,
    channelName = channelName,
    channelId = channelId,
    thumbnail = thumbnail,
    durationSec = durationSec,
    durationLabel = durationLabel,
    isShort = isShort,
    watchedSec = watchedSec
)

@Entity(
    tableName = "watch_later",
    primaryKeys = ["profileId", "videoId"]
)
data class WatchLaterEntity(
    val profileId: String,
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String = "",
    val thumbnail: String,
    val durationSec: Int = 0,
    val durationLabel: String = "",
    val isShort: Boolean = false,
    val addedAtMs: Long = System.currentTimeMillis()
)

fun WatchLaterEntity.toVideoItem(): VideoItem = VideoItem(
    videoId = videoId,
    title = title,
    channelName = channelName,
    channelId = channelId,
    thumbnail = thumbnail,
    durationSec = durationSec,
    durationLabel = durationLabel,
    isShort = isShort
)

@Entity(
    tableName = "hidden_videos",
    primaryKeys = ["profileId", "videoId"]
)
data class HiddenVideoEntity(
    val profileId: String,
    val videoId: String,
    val hiddenAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "blocked_channels",
    primaryKeys = ["profileId", "channelKey"]
)
data class BlockedChannelEntity(
    val profileId: String,
    val channelKey: String,
    val channelName: String,
    val blockedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "recent_searches",
    primaryKeys = ["profileId", "query"]
)
data class RecentSearchEntity(
    val profileId: String,
    val query: String,
    val searchedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "offline_downloads")
data class OfflineDownloadEntity(
    @PrimaryKey val id: String,
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnail: String,
    val format: String,
    val contentUri: String,
    val sizeBytes: Long = 0L,
    val savedAtMs: Long = System.currentTimeMillis()
)

fun OfflineDownloadEntity.toModel(): OfflineDownloadItem = OfflineDownloadItem(
    id = id,
    videoId = videoId,
    title = title,
    channelName = channelName,
    thumbnail = thumbnail,
    format = format,
    contentUri = contentUri,
    sizeBytes = sizeBytes,
    savedAtMs = savedAtMs
)

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY createdAtMs ASC")
    fun observeProfiles(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE id = :id LIMIT 1")
    suspend fun getProfile(id: String): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ProfileEntity)

    @Query("UPDATE profiles SET sponsorSkippedSec = sponsorSkippedSec + :deltaSec WHERE id = :id")
    suspend fun incrementSponsorSkipped(id: String, deltaSec: Long)

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions WHERE profileId = :profileId ORDER BY subscribedAtMs DESC")
    fun observeSubscriptions(profileId: String): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions WHERE profileId = :profileId ORDER BY subscribedAtMs DESC")
    suspend fun getSubscriptions(profileId: String): List<SubscriptionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SubscriptionEntity)

    @Query("UPDATE subscriptions SET bellPref = :bellPref WHERE profileId = :profileId AND channelId = :channelId")
    suspend fun updateBellPref(profileId: String, channelId: String, bellPref: String)

    @Query("DELETE FROM subscriptions WHERE profileId = :profileId AND channelId = :channelId")
    suspend fun delete(profileId: String, channelId: String)
}

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history WHERE profileId = :profileId ORDER BY watchedAtMs DESC LIMIT :limit")
    fun observeHistory(profileId: String, limit: Int = 100): Flow<List<WatchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchHistoryEntity)

    @Query("UPDATE watch_history SET watchedSec = :watchedSec, watchedAtMs = :watchedAtMs WHERE profileId = :profileId AND videoId = :videoId")
    suspend fun updateProgress(profileId: String, videoId: String, watchedSec: Int, watchedAtMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM watch_history WHERE profileId = :profileId AND videoId = :videoId")
    suspend fun delete(profileId: String, videoId: String)

    @Query("DELETE FROM watch_history WHERE profileId = :profileId")
    suspend fun clearAll(profileId: String)
}

@Dao
interface WatchLaterDao {
    @Query("SELECT * FROM watch_later WHERE profileId = :profileId ORDER BY addedAtMs DESC")
    fun observeWatchLater(profileId: String): Flow<List<WatchLaterEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchLaterEntity)

    @Query("DELETE FROM watch_later WHERE profileId = :profileId AND videoId = :videoId")
    suspend fun delete(profileId: String, videoId: String)

    @Query("DELETE FROM watch_later WHERE profileId = :profileId")
    suspend fun clearAll(profileId: String)
}

@Dao
interface HiddenVideoDao {
    @Query("SELECT videoId FROM hidden_videos WHERE profileId = :profileId")
    fun observeHiddenVideoIds(profileId: String): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: HiddenVideoEntity)

    @Query("DELETE FROM hidden_videos WHERE profileId = :profileId AND videoId = :videoId")
    suspend fun delete(profileId: String, videoId: String)

    @Query("DELETE FROM hidden_videos WHERE profileId = :profileId")
    suspend fun clearAll(profileId: String)
}

@Dao
interface BlockedChannelDao {
    @Query("SELECT * FROM blocked_channels WHERE profileId = :profileId ORDER BY blockedAtMs DESC")
    fun observeBlockedChannels(profileId: String): Flow<List<BlockedChannelEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BlockedChannelEntity)

    @Query("DELETE FROM blocked_channels WHERE profileId = :profileId AND channelKey = :channelKey")
    suspend fun delete(profileId: String, channelKey: String)

    @Query("DELETE FROM blocked_channels WHERE profileId = :profileId")
    suspend fun clearAll(profileId: String)
}

@Dao
interface RecentSearchDao {
    @Query("SELECT * FROM recent_searches WHERE profileId = :profileId ORDER BY searchedAtMs DESC LIMIT :limit")
    fun observeRecentSearches(profileId: String, limit: Int = 20): Flow<List<RecentSearchEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecentSearchEntity)

    @Query("DELETE FROM recent_searches WHERE profileId = :profileId AND query = :query")
    suspend fun delete(profileId: String, query: String)

    @Query("DELETE FROM recent_searches WHERE profileId = :profileId")
    suspend fun clearAll(profileId: String)
}

@Dao
interface OfflineDownloadDao {
    @Query("SELECT * FROM offline_downloads ORDER BY savedAtMs DESC")
    fun observeDownloads(): Flow<List<OfflineDownloadEntity>>

    @Query("SELECT * FROM offline_downloads WHERE videoId = :videoId LIMIT 1")
    suspend fun getByVideoId(videoId: String): OfflineDownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: OfflineDownloadEntity)

    @Query("DELETE FROM offline_downloads WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(
    entities = [
        ProfileEntity::class,
        SubscriptionEntity::class,
        WatchHistoryEntity::class,
        WatchLaterEntity::class,
        HiddenVideoEntity::class,
        BlockedChannelEntity::class,
        RecentSearchEntity::class,
        OfflineDownloadEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class VeloDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun watchLaterDao(): WatchLaterDao
    abstract fun hiddenVideoDao(): HiddenVideoDao
    abstract fun blockedChannelDao(): BlockedChannelDao
    abstract fun recentSearchDao(): RecentSearchDao
    abstract fun offlineDownloadDao(): OfflineDownloadDao

    companion object {
        @Volatile
        private var INSTANCE: VeloDatabase? = null

        fun getInstance(context: Context): VeloDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VeloDatabase::class.java,
                    "velotube.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
