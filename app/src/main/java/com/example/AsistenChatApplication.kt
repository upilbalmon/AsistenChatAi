package com.example

import android.app.Application
import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.room.withTransaction
import com.example.data.AiApiClient
import com.example.data.AppPreferencesRepository
import com.example.data.ChatDatabase
import com.example.data.ChatRepository
import com.example.data.GitHubProfileSyncClient
import com.example.data.QuestionInsightRepository
import com.example.data.ReplyProfileRepository
import com.example.data.SecureKeyStore
import com.example.service.AiAssistantService
import com.example.service.ReplyActionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val maintenancePrefs =
        appContext.getSharedPreferences(MAINTENANCE_PREFS_NAME, Context.MODE_PRIVATE)

    val secureKeyStore = SecureKeyStore(appContext)
    val preferencesRepository = AppPreferencesRepository(appContext, secureKeyStore)
    val replyProfileRepository = ReplyProfileRepository(appContext)
    val gitHubProfileSyncClient = GitHubProfileSyncClient()
    private val database = ChatDatabase.getInstance(appContext)
    val aiApiClient = AiApiClient()
    val aiAssistantService = AiAssistantService(aiApiClient)
    val replyActionStore = ReplyActionStore()
    val questionInsightRepository = QuestionInsightRepository(
        dao = database.questionInsightLogDao(),
        chatMessageDao = database.chatMessageDao()
    )
    val chatRepository = ChatRepository(
        dao = database.chatMessageDao(),
        aliasDao = database.contactAliasDao(),
        runInTransaction = { block -> database.withTransaction { block() } },
        isSplitRepairDone = { maintenancePrefs.getBoolean(KEY_SPLIT_THREADS_REPAIRED_V1, false) },
        markSplitRepairDone = {
            maintenancePrefs.edit().putBoolean(KEY_SPLIT_THREADS_REPAIRED_V1, true).apply()
        },
        onContactMerged = { oldKey, targetKey ->
            replyActionStore.mergeContact(oldKey, targetKey)
            replyProfileRepository.mergeContactMetadata(oldKey, targetKey)
        }
    )

    init {
        appScope.launch {
            chatRepository.repairSplitConversationsIfNeeded()
            chatRepository.pruneOldMessages()
            questionInsightRepository.pruneExpiredLogs()
        }
    }

    internal fun sendRemoteInput(
        context: Context,
        action: Notification.Action,
        replyText: String
    ): Boolean {
        val cleanText = replyText.trim()
        if (cleanText.isEmpty()) return false
        val remoteInputs = action.remoteInputs ?: return false
        val pendingIntent = action.actionIntent ?: return false
        return try {
            val fillInIntent = Intent()
            val bundle = Bundle()
            for (input: RemoteInput in remoteInputs) {
                bundle.putCharSequence(input.resultKey, cleanText)
            }
            RemoteInput.addResultsToIntent(remoteInputs, fillInIntent, bundle)
            pendingIntent.send(context, 0, fillInIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val MAINTENANCE_PREFS_NAME = "asistenchat_maintenance"
        private const val KEY_SPLIT_THREADS_REPAIRED_V1 = "split_threads_repaired_v1"
    }
}

class AsistenChatApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
