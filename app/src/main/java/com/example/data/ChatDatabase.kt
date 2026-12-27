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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

@Entity(
    tableName = "contact_aliases",
    primaryKeys = ["packageName", "aliasType", "aliasValue", "contactKey"],
    indices = [
        Index(value = ["contactKey"]),
        Index(value = ["packageName", "aliasType", "aliasValue"])
    ]
)
data class ContactAliasEntity(
    val packageName: String,
    val aliasType: String,
    val aliasValue: String,
    val contactKey: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class ContactSenderPair(
    val contactKey: String,
    val senderName: String
)

data class PackageContactSenderTuple(
    val contactKey: String,
    val packageName: String,
    val senderName: String
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC, id ASC")
    fun getAllMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY contactKey ASC, timestamp ASC, id ASC")
    suspend fun getAllMessagesOnce(): List<ChatMessageEntity>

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
        ORDER BY timestamp ASC, id ASC
        """
    )
    suspend fun getMessagesForContactOnce(contactKey: String): List<ChatMessageEntity>

    @Query(
        """
        SELECT * FROM chat_messages
        WHERE contactKey = :contactKey
        ORDER BY timestamp DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentMessagesForContact(contactKey: String, limit: Int = 10): List<ChatMessageEntity>

    @Query("SELECT DISTINCT contactKey, senderName FROM chat_messages WHERE packageName = :packageName")
    suspend fun getDistinctContactSenderPairs(packageName: String): List<ContactSenderPair>

    @Query("SELECT DISTINCT contactKey, packageName, senderName FROM chat_messages")
    suspend fun getAllDistinctContactSenderPairs(): List<PackageContactSenderTuple>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateDeliveryStatus(id: Long, status: String)

    @Query("UPDATE chat_messages SET isRead = 1 WHERE id = :id AND isRead = 0")
    suspend fun markMessageReadById(id: Long)

    @Query("UPDATE chat_messages SET isRead = 1 WHERE contactKey = :contactKey AND isRead = 0")
    suspend fun markReadForContact(contactKey: String)

    @Query("SELECT COUNT(*) FROM chat_messages WHERE contactKey = :contactKey")
    suspend fun countMessagesForContact(contactKey: String): Int

    @Query("UPDATE OR IGNORE chat_messages SET contactKey = :newContactKey WHERE id = :id")
    suspend fun updateContactKeyForMessage(id: Long, newContactKey: String): Int

    @Query("UPDATE OR IGNORE chat_messages SET contactKey = :newContactKey WHERE contactKey = :oldContactKey")
    suspend fun migrateContactKeyIgnoreConflicts(oldContactKey: String, newContactKey: String): Int

    @Query("DELETE FROM chat_messages WHERE id = :id")
    suspend fun deleteMessageById(id: Long)

    @Query("DELETE FROM chat_messages WHERE contactKey = :contactKey")
    suspend fun deleteForContact(contactKey: String)

    @Query("DELETE FROM chat_messages WHERE timestamp < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAll()
}

@Dao
interface ContactAliasDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(alias: ContactAliasEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(aliases: List<ContactAliasEntity>)

    @Query(
        """
        SELECT DISTINCT contactKey FROM contact_aliases
        WHERE packageName = :packageName
          AND aliasType = :aliasType
          AND aliasValue = :aliasValue
        """
    )
    suspend fun findContactKeys(packageName: String, aliasType: String, aliasValue: String): List<String>

    @Query(
        """
        SELECT * FROM contact_aliases
        WHERE contactKey = :contactKey
        """
    )
    suspend fun getAliasesForContact(contactKey: String): List<ContactAliasEntity>

    @Query(
        """
        DELETE FROM contact_aliases
        WHERE packageName = :packageName
          AND aliasType = :aliasType
          AND aliasValue = :aliasValue
          AND contactKey != :keepContactKey
        """
    )
    suspend fun deleteOtherAliasesForIdentity(
        packageName: String,
        aliasType: String,
        aliasValue: String,
        keepContactKey: String
    )

    @Query("DELETE FROM contact_aliases WHERE contactKey = :contactKey")
    suspend fun deleteForContact(contactKey: String)

    @Query("DELETE FROM contact_aliases WHERE contactKey NOT IN (SELECT DISTINCT contactKey FROM chat_messages)")
    suspend fun deleteOrphanedAliases()

    @Query("DELETE FROM contact_aliases")
    suspend fun deleteAll()
}

@Entity(
    tableName = "question_insights_log",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["category"]),
        Index(value = ["importDedupeKey"], unique = true)
    ]
)
data class QuestionInsightLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val dateText: String,
    val questionText: String,
    val category: String,
    val profileId: String = "",
    val profileName: String = "",
    val statusName: String = "",
    val wizardChoicesSummary: String = "",
    val wizardChoicesJson: String = "",
    val draftSource: String = "",
    val initialDraft: String = "",
    val finalText: String = "",
    val wasEdited: Boolean = false,
    val importDedupeKey: String? = null
)

@Dao
interface QuestionInsightLogDao {
    @Query("SELECT * FROM question_insights_log ORDER BY timestamp DESC, id DESC")
    fun getAllLogs(): Flow<List<QuestionInsightLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: QuestionInsightLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(log: QuestionInsightLogEntity): Long

    @Query("SELECT * FROM question_insights_log WHERE importDedupeKey = :key LIMIT 1")
    suspend fun findByImportDedupeKey(key: String): QuestionInsightLogEntity?

    @Query(
        """
        UPDATE question_insights_log
        SET finalText = :finalText, timestamp = :timestamp, dateText = :dateText
        WHERE id = :id
        """
    )
    suspend fun updateImportedReply(id: Long, finalText: String, timestamp: Long, dateText: String)

    @Query("DELETE FROM question_insights_log WHERE timestamp < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM question_insights_log")
    suspend fun deleteAll()
}

@Database(
    entities = [
        ChatMessageEntity::class,
        ContactAliasEntity::class,
        QuestionInsightLogEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun contactAliasDao(): ContactAliasDao
    abstract fun questionInsightLogDao(): QuestionInsightLogDao

    companion object {
        @Volatile
        private var instance: ChatDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `contact_aliases` (
                        `packageName` TEXT NOT NULL,
                        `aliasType` TEXT NOT NULL,
                        `aliasValue` TEXT NOT NULL,
                        `contactKey` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`, `aliasType`, `aliasValue`, `contactKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_contact_aliases_contactKey` ON `contact_aliases` (`contactKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_contact_aliases_packageName_aliasType_aliasValue` ON `contact_aliases` (`packageName`, `aliasType`, `aliasValue`)"
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `question_insights_log` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `dateText` TEXT NOT NULL,
                        `questionText` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `profileId` TEXT NOT NULL,
                        `profileName` TEXT NOT NULL,
                        `statusName` TEXT NOT NULL,
                        `wizardChoicesSummary` TEXT NOT NULL,
                        `wizardChoicesJson` TEXT NOT NULL,
                        `draftSource` TEXT NOT NULL,
                        `initialDraft` TEXT NOT NULL,
                        `finalText` TEXT NOT NULL,
                        `wasEdited` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_question_insights_log_timestamp` ON `question_insights_log` (`timestamp`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_question_insights_log_category` ON `question_insights_log` (`category`)"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `question_insights_log` ADD COLUMN `importDedupeKey` TEXT"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_question_insights_log_importDedupeKey` ON `question_insights_log` (`importDedupeKey`)"
                )
            }
        }

        fun getInstance(context: Context): ChatDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ChatDatabase::class.java,
                    "asisten_chat.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
