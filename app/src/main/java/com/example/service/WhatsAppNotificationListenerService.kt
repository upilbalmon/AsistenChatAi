package com.example.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.example.AsistenChatApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Listener notifikasi WhatsApp / WhatsApp Business untuk Asisten Chat:
 * - Hanya menyimpan pesan pribadi dari aplikasi yang dipilih pengguna.
 * - Menyimpan seluruh pesan dalam MessagingStyle (bukan hanya yang terakhir) dengan deduplikasi waktu pesan.
 * - Memproses activeNotifications saat listener tersambung memakai filter yang sama.
 * - Memakai shortcutId atau person key sebagai identitas kontak (nama sebagai cadangan).
 * - Mengabaikan total percakapan grup (tidak pernah disimpan).
 * - Menyimpan aksi RemoteInput di memori tanpa menimpa aksi yang lebih baru.
 * - TIDAK PERNAH mengirim balasan otomatis.
 */
class WhatsAppNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        processActiveNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                requestRebind(ComponentName(this, WhatsAppNotificationListenerService::class.java))
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _isConnected.value = false
        serviceScope.cancel()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        processStatusBarNotification(sbn)
    }

    private fun processActiveNotifications() {
        val current = runCatching { activeNotifications }.getOrNull() ?: return
        current
            .filterNotNull()
            .sortedBy { it.postTime }
            .forEach { sbn -> processStatusBarNotification(sbn) }
    }

    private fun processStatusBarNotification(sbn: StatusBarNotification?) {
        val statusBarNotification = sbn ?: return
        val pkg = statusBarNotification.packageName ?: return
        val container = (application as? AsistenChatApplication)?.container ?: return
        val settings = container.preferencesRepository.settings.value

        if (!ChatNotificationFilter.isPackageAllowed(pkg, settings)) {
            return
        }

        val notification = statusBarNotification.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            return
        }

        val extractedList = extractMessages(notification, pkg)
        val storable = extractedList.filter { ChatNotificationFilter.shouldStore(it, settings) }
        if (storable.isEmpty()) {
            return
        }

        val latest = storable.maxByOrNull { it.messageTimestamp } ?: storable.last()
        val actionTimestampMs = latest.messageTimestamp.takeIf { it > 0L }
            ?: statusBarNotification.postTime.takeIf { it > 0L }
            ?: 0L

        val replyAction = findReplyAction(notification)
        val phoneHint = if (replyAction != null) extractPhoneHint(notification) else null

        val orderedToSave = storable
            .withIndex()
            .sortedWith(compareBy({ it.value.messageTimestamp }, { it.index }))
            .map { it.value }

        serviceScope.launch {
            var resolvedLatestKey: String? = null
            orderedToSave.forEach { msg ->
                val result = container.chatRepository.recordIncomingMessageWithResult(
                    packageName = pkg,
                    senderName = msg.senderName,
                    text = msg.messageText,
                    sourceTimestampMs = msg.messageTimestamp,
                    contactIdentity = msg.contactIdentity
                )
                if (msg == latest) {
                    resolvedLatestKey = result.contactKey
                }
            }
            if (replyAction != null) {
                val finalKey = resolvedLatestKey
                    ?: container.chatRepository.resolveContactKey(
                        packageName = pkg,
                        senderName = latest.senderName,
                        contactIdentity = latest.contactIdentity
                    )
                container.replyActionStore.put(
                    packageName = pkg,
                    senderName = latest.senderName,
                    action = replyAction,
                    phoneNumber = phoneHint,
                    contactIdentity = latest.contactIdentity,
                    notificationTimestampMs = actionTimestampMs,
                    contactKeyOverride = finalKey
                )
            }
        }
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions
        if (!actions.isNullOrEmpty()) {
            actions.firstOrNull { action ->
                action.actionIntent != null && !action.remoteInputs.isNullOrEmpty()
            }?.let { return it }
        }
        val wearableExtender = Notification.WearableExtender(notification)
        return wearableExtender.actions.firstOrNull { action ->
            action.actionIntent != null && !action.remoteInputs.isNullOrEmpty()
        }
    }

    private fun extractPhoneHint(notification: Notification): String? {
        val messagingStyle = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull()
        messagingStyle?.messages?.asReversed()?.forEach { msg ->
            WhatsAppLaunchHelper.extractPhoneNumber(msg.person?.uri)?.let { return it }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val people = notification.extras?.getParcelableArrayList<android.app.Person>(
                Notification.EXTRA_PEOPLE_LIST
            )
            people?.forEach { person ->
                WhatsAppLaunchHelper.extractPhoneNumber(person.uri)?.let { return it }
            }
        }
        return null
    }

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        internal fun extractMessages(
            notification: Notification,
            packageName: String
        ): List<IncomingPersonalMessage> {
            val extras = notification.extras ?: return emptyList()
            val shortcutId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                notification.shortcutId?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val fallbackPersonKey = extractFallbackPersonKey(notification)

            val messagingStyle = runCatching {
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            }.getOrNull()

            if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
                val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val conversationTitle = messagingStyle.conversationTitle?.toString()
                    ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                val baseIsGroup = messagingStyle.isGroupConversation ||
                    extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) ||
                    ChatNotificationFilter.looksLikeGroupTitle(rawTitle, conversationTitle)
                val selfName = messagingStyle.user.name?.toString()?.trim()
                val selfKey = messagingStyle.user.key?.trim()?.takeIf { it.isNotEmpty() }

                val results = mutableListOf<IncomingPersonalMessage>()
                for (msg in messagingStyle.messages) {
                    val rawText = msg.text?.toString()?.trim().orEmpty()
                    val text = decorateMediaIfEmpty(rawText, msg.dataMimeType, msg.dataUri != null)
                    if (text.isEmpty()) continue

                    val person = msg.person
                    val personName = person?.name?.toString()?.trim()
                    val personKey = person?.key?.trim()?.takeIf { it.isNotEmpty() }
                    val isSelf = person == null || (
                        !personKey.isNullOrBlank() &&
                            !selfKey.isNullOrBlank() &&
                            personKey == selfKey
                        ) || (
                        !personName.isNullOrBlank() &&
                            !selfName.isNullOrBlank() &&
                            personName.equals(selfName, ignoreCase = true)
                        )

                    val rawSender = personName?.takeIf { it.isNotBlank() } ?: rawTitle
                    val sender = ChatNotificationFilter.cleanSenderName(rawSender)
                    if (sender.isEmpty()) continue

                    val isGroup = baseIsGroup || (
                        !isSelf && ChatNotificationFilter.looksLikeGroupTitle(rawSender, conversationTitle)
                        )
                    val identity = shortcutId ?: personKey?.takeIf { !isSelf } ?: fallbackPersonKey

                    results.add(
                        IncomingPersonalMessage(
                            packageName = packageName,
                            senderName = sender,
                            messageText = text,
                            isGroupConversation = isGroup,
                            isSummaryNotification = false,
                            isSelfSent = isSelf,
                            messageTimestamp = msg.timestamp,
                            contactIdentity = identity
                        )
                    )
                }

                if (results.isNotEmpty()) {
                    return results
                }
            }

            val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val sender = ChatNotificationFilter.cleanSenderName(rawTitle)
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            val directText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            val textLinesLast = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.lastOrNull()?.toString()?.trim()
            val text = bigText?.takeIf { it.isNotEmpty() }
                ?: directText?.takeIf { it.isNotEmpty() }
                ?: textLinesLast.orEmpty()
            val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) ||
                ChatNotificationFilter.looksLikeGroupTitle(rawTitle, conversationTitle)

            if (sender.isEmpty() || text.isEmpty()) return emptyList()

            val fallbackTimestamp = notification.`when`.takeIf { it > 0L } ?: 0L
            return listOf(
                IncomingPersonalMessage(
                    packageName = packageName,
                    senderName = sender,
                    messageText = text,
                    isGroupConversation = isGroup,
                    isSummaryNotification = false,
                    messageTimestamp = fallbackTimestamp,
                    contactIdentity = shortcutId ?: fallbackPersonKey
                )
            )
        }

        private fun extractFallbackPersonKey(notification: Notification): String? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val people = notification.extras?.getParcelableArrayList<android.app.Person>(
                    Notification.EXTRA_PEOPLE_LIST
                )
                people?.firstOrNull { !it.key.isNullOrBlank() }?.key?.trim()?.let { return it }
            }
            return null
        }

        private fun decorateMediaIfEmpty(rawText: String, mimeType: String?, hasDataUri: Boolean): String {
            if (rawText.isNotEmpty()) return rawText
            val cleanMime = mimeType?.lowercase().orEmpty()
            return when {
                cleanMime.startsWith("image/") -> "[Foto]"
                cleanMime.startsWith("video/") -> "[Video]"
                cleanMime.startsWith("audio/") -> "[Pesan suara]"
                cleanMime.isNotEmpty() || hasDataUri -> "[Dokumen]"
                else -> ""
            }
        }

        fun isNotificationAccessGranted(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            val componentName = ComponentName(context, WhatsAppNotificationListenerService::class.java)
            return enabledListeners.contains(componentName.flattenToString()) ||
                enabledListeners.contains(componentName.flattenToShortString())
        }

        fun openNotificationAccessSettings(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
