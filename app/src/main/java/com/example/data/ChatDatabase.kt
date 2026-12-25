package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.model.DeliveryStatus
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["contactKey"]),
        Index(value = ["timestamp"]),
        Index(value = ["contactKey", "dedupeKey"], unique = true)
    ]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactKey: String,
    val packageName: String,
    val senderName: String,
    val text: String,
    val isOutgoing: Boolean,
    val isRead: Boolean = isOutgoing,
    val deliveryStatus: String = if (isOutgoing) DeliveryStatus.SENT.name else DeliveryStatus.RECEIVED.name,
    val timestamp: Long = System.currentTimeMillis(),
    val dedupeKey: String
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC, id ASC")
    fun getAllMessages(): Flow<List<ChatMessageEntity>>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE contactKey = :contactKey
        ORDER BY timestamp ASC, id ASC
        """
    )
    fun getMessagesForContact(contactKey: String): Flow<List<ChatMessageEntity>>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE contactKey = :contactKey
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentMessagesForContact(contactKey: String, limit: Int = 10): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateDeliveryStatus(id: Long, status: String)

    @Query("UPDATE chat_messages SET isRead = 1 WHERE contactKey = :contactKey AND isRead = 0")
    suspend fun markReadForContact(contactKey: String)

    @Query("SELECT COUNT(*) FROM chat_messages WHERE contactKey = :contactKey")
    suspend fun countMessagesForContact(contactKey: String): Int

    @Query("UPDATE OR IGNORE chat_messages SET contactKey = :newContactKey WHERE contactKey = :oldContactKey")
    suspend fun migrateContactKeyIgnoreConflicts(oldContactKey: String, newContactKey: String): Int

    @Query("DELETE FROM chat_messages WHERE contactKey = :contactKey")
    suspend fun deleteForContact(contactKey: String)

    @Query("DELETE FROM chat_messages WHERE timestamp < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAll()
}

@Database(
    entities = [ChatMessageEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao

    companion object {
        @Volatile
        private var instance: ChatDatabase? = null

        fun getInstance(context: Context): ChatDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ChatDatabase::class.java,
                    "asisten_chat.db"
                ).build().also { instance = it }
            }
        }
    }
}
