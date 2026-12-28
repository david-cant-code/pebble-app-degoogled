package io.rebble.libpebblecommon.pebblekit.two

import android.content.Context
import android.content.Intent
import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.pebblekit.CompanionListener
import com.anopticlabs.gravel.pebblekit.companionListener
import io.rebble.libpebblecommon.ErrorTracker
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.CompanionApp
import io.rebble.libpebblecommon.connection.UserFacingError
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import io.rebble.libpebblecommon.di.LibPebbleKoinComponent
import io.rebble.libpebblecommon.js.CompanionAppDevice
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.services.appmessage.AppMessageData
import io.rebble.libpebblecommon.services.appmessage.AppMessageDictionary
import io.rebble.libpebblecommon.services.appmessage.AppMessageResult
import io.rebble.pebblekit2.common.PebbleKitIntents
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import io.rebble.pebblekit2.server.DefaultPebbleListenerConnector
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

class PebbleKit2(
    private val device: CompanionAppDevice,
    private val appInfo: PbwAppInfo,
    private val pkjsRunning: Boolean,
    private val libpebbleScope: LibPebbleCoroutineScope,
    private val connectionScope: ConnectionCoroutineScope,
) : LibPebbleKoinComponent, CompanionApp {
    private val nextTransactionId = atomic(0)
    private val targetPackages = appInfo.companionApp?.android?.apps.orEmpty().mapNotNull { it.pkg }
    private val listener: CompanionListener<DefaultPebbleListenerConnector>? by lazy(::createListener)
    private val errorTracker: ErrorTracker = getKoin().get<ErrorTracker>()
    private val watchConfig: WatchConfigFlow = getKoin().get()

    val uuid: Uuid by lazy { Uuid.Companion.parse(appInfo.uuid) }
    private var runningScope: CoroutineScope? = null
    private var incomingConsumer: Job? = null

    // Fork: stop() binds out to the companion only if start() did, which the toggle can refuse.
    private var connectorOpened = false

    override suspend fun start(incomingAppMessages: Flow<AppMessageData>) {
        // Fork: a session that exists while PebbleKit 2 is off does not bind out.
        if (!watchConfig.value.pebbleKit2Enabled) {
            logger.w { "PebbleKit 2 is off; session for $uuid connects to nothing" }
            return
        }
        connectorOpened = true
        val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
            logger.e(throwable) { "Unhandled exception in PebbleKit2 $uuid: ${throwable.message}" }
        }
        val scope = connectionScope + Job() + CoroutineName("PebbleKit2-$uuid") + exceptionHandler
        runningScope = scope

        scope.launch {
            val listener = listener
            val connectSuccess = listener != null &&
                listener.connector.sendOnAppOpened(uuid.toJavaUuid(), WatchIdentifier(listener.watchId))

            if (connectSuccess) {
                launchIncomingAppMessageHandler(listener, scope, incomingAppMessages)
            } else {
                if (appInfo.companionApp?.android?.required != false) {
                    val appName = appInfo.shortName
                    val downloadUrl = appInfo.companionApp?.android?.url
                    errorTracker.reportError(
                        UserFacingError.MissingCompanionApp(
                            "$appName needs a companion app to function properly",
                            appName,
                            uuid,
                            downloadUrl
                        )
                    )
                }
                if (!pkjsRunning) {
                    // Don't auto-NACK if PKJS is running
                    launchNackAllIncomingMessages(scope, incomingAppMessages)
                }
            }
        }
    }

    override suspend fun stop() {
        incomingConsumer?.cancel()

        val scope = runningScope
        runningScope = null

        // Cancel the scope immediately to release the AppMessage channel
        scope?.cancel()

        if (!connectorOpened) return

        // Give the companion app a couple of seconds to clean up before closing the connection
        libpebbleScope.launch {
            val listener = listener ?: return@launch
            listener.connector.sendOnAppClosed(uuid.toJavaUuid(), WatchIdentifier(listener.watchId))
            delay(5.seconds)
            listener.connector.close()
        }
    }

    private fun createListener(): CompanionListener<DefaultPebbleListenerConnector>? {
        val context: Context = getKoin().get()
        val identity: PebbleKitWatchIdentity = getKoin().get()
        return companionListener(
            companions = targetPackages,
            hasListener = { pkg ->
                val intent = Intent(PebbleKitIntents.RECEIVE_DATA).setPackage(pkg)
                context.packageManager.queryIntentServices(intent, 0).isNotEmpty()
            },
            watchIdFor = { pkg -> identity.pseudonymFor(pkg, device.watchInfo.serial) },
            connect = { packages -> DefaultPebbleListenerConnector(context, packages) },
        )
    }

    fun isAllowedToCommunicate(pkg: String): Boolean {
        return targetPackages.contains(pkg)
    }

    suspend fun sendMessage(pebbleDictionary: PebbleDictionary): TransmissionResult {
        val transactionId = (nextTransactionId.getAndIncrement() % UByte.MAX_VALUE.toInt()).toUByte()

        return try {
            val runningScope = runningScope ?: return TransmissionResult.FailedDifferentAppOpen
            // Send through async to ensure that cancelling of the running scope (presumably because app got closed)
            // immediately cancels the sending
            val res = runningScope.async {
                device.sendAppMessage(AppMessageData(transactionId, uuid, pebbleDictionary.toAppMessageDict()))
            }.await()

            when (res) {
                is AppMessageResult.ACK -> TransmissionResult.Success
                is AppMessageResult.NACK -> TransmissionResult.FailedWatchNacked
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()

            TransmissionResult.FailedDifferentAppOpen
        }
    }

    private fun launchIncomingAppMessageHandler(
        listener: CompanionListener<DefaultPebbleListenerConnector>,
        scope: CoroutineScope,
        messages: Flow<AppMessageData>,
    ) {
        incomingConsumer = messages.onEach { appMessageData ->
            try {
                logger.d { "Got inbound AppMessage" }

                val pebbleDictionary = appMessageData.data.toPebbleDictionary()
                val result = listener.connector.sendOnMessageReceived(
                    uuid.toJavaUuid(),
                    pebbleDictionary,
                    WatchIdentifier(listener.watchId)
                )

                if (result == ReceiveResult.Ack) {
                    replyACK(appMessageData.transactionId)
                } else {
                    replyNACK(appMessageData.transactionId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e(e) { "Error receiving app message from $uuid: ${e.message}" }
            }
        }.launchIn(scope)
    }

    private fun launchNackAllIncomingMessages(scope: CoroutineScope, messages: Flow<AppMessageData>) {
        incomingConsumer = messages.onEach { appMessageData ->
            try {
                logger.d { "Got inbound AppMessage, but valid companion app is not running. Nacking..." }

                replyNACK(appMessageData.transactionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e(e) { "Error receiving app message from $uuid: ${e.message}" }
            }
        }.launchIn(scope)
    }

    private suspend fun replyNACK(id: UByte) {
        withTimeoutOrNull(3.seconds) {
            device.sendAppMessageResult(AppMessageResult.NACK(id))
        }
    }

    private suspend fun replyACK(id: UByte) {
        withTimeoutOrNull(1000) {
            device.sendAppMessageResult(AppMessageResult.ACK(id))
        }
    }


    companion object {
        private val logger = Logger.Companion.withTag(PebbleKit2::class.simpleName!!)
    }
}

private fun PebbleDictionary.toAppMessageDict(): AppMessageDictionary {
    return map { it.key.toInt() to it.value.value }.toMap()
}

private fun AppMessageDictionary.toPebbleDictionary(): PebbleDictionary {
    return map {
        val key = it.key.toUInt()
        val value = when (val rawValue = it.value) {
            is String -> PebbleDictionaryItem.Text(rawValue)
            is UByteArray -> PebbleDictionaryItem.Bytes(rawValue.toByteArray())
            is ByteArray -> PebbleDictionaryItem.Bytes(rawValue)
            is Int -> PebbleDictionaryItem.Int32(rawValue)
            is Long -> PebbleDictionaryItem.Int32(rawValue.toInt())
            is ULong -> PebbleDictionaryItem.UInt32(rawValue.toUInt())
            is UInt -> PebbleDictionaryItem.UInt32(rawValue)
            is Short -> PebbleDictionaryItem.Int16(rawValue)
            is UShort -> PebbleDictionaryItem.UInt16(rawValue)
            is Byte -> PebbleDictionaryItem.Int8(rawValue)
            is UByte -> PebbleDictionaryItem.UInt8(rawValue)
            else -> throw IllegalArgumentException("Unsupported type: ${rawValue::class.simpleName}")
        }

        key to value
    }.toMap()

}
