package io.rebble.libpebblecommon.connection.endpointmanager

import co.touchlab.kermit.Logger
import io.rebble.libpebblecommon.connection.endpointmanager.putbytes.PutBytesSession
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.disk.pbw.bestVariantFor
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.AppFetchRequest
import io.rebble.libpebblecommon.packets.AppFetchResponseStatus
import io.rebble.libpebblecommon.packets.ObjectType
import io.rebble.libpebblecommon.services.AppFetchService
import io.rebble.libpebblecommon.services.PutBytesService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import com.anopticlabs.gravel.locker.gravelRefusal
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

class AppFetchProvider(
    private val pbwCache: LockerPBWCache,
    private val appFetchService: AppFetchService,
    private val putBytesSession: PutBytesSession,
    private val scope: ConnectionCoroutineScope,
    private val locker: Locker,
) {
    companion object {
        private val logger = Logger.withTag(AppFetchProvider::class.simpleName!!)
    }
    fun init(watchType: WatchType) {
        scope.launch {
            appFetchService.receivedMessages.consumeEach {
                when (it) {
                    is AppFetchRequest -> {
                        val uuid = it.uuid.get()
                        logger.d { "Got app fetch request for $uuid" }
                        val appId = it.appId.get()
                        val app = try {
                            val version = locker.getApp(uuid)?.version ?: ""
                            PbwApp(pbwCache.getPBWFileForApp(uuid, version, locker))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logger.e(e) { "Failed to get app for uuid $uuid" }
                            appFetchService.sendResponse(AppFetchResponseStatus.NO_DATA)
                            return@consumeEach
                        }
                        // Remove PKJS cached file, so we get an updated version if there is one
                        pbwCache.clearPKJSFileForApp(uuid)
                        try {
                            sendApp(app, uuid, appId, watchType)
                        } catch (e: IllegalArgumentException) {
                            logger.e(e) { "App install failed: ${e.message}" }
                        } catch (e: PutBytesService.PutBytesException) {
                            logger.e(e) { "App install failed: ${e.message}" }
                        } catch (e: IllegalStateException) {
                            logger.e(e) { "App install failed: ${e.message}" }
                        } catch (e: IOException) {
                            // Gravel: caught so a file that fails to read while it is sent does not reach
                            // WatchManager's connection exception handler, which ends the connection.
                            logger.e(e) { "App install failed: ${e.message}" }
                        }
                    }
                }
            }
        }
    }

    private suspend fun sendApp(app: PbwApp, requested: Uuid, appId: UInt, watchType: WatchType) {
        // Gravel: a cached file must pass Gravel's file checks and be the app the watch asked for.
        val refusal = app.gravelRefusal()
        val isRequested = runCatching { Uuid.parse(app.info.uuid) == requested }.getOrDefault(false)
        if (refusal != null || !isRequested) {
            logger.w { "Refusing the pbw for $requested: ${refusal ?: "its appinfo names another app"}" }
            appFetchService.sendResponse(AppFetchResponseStatus.NO_DATA)
            return
        }
        // Gravel: a manifest that cannot be read (over its cap, damaged, or not a manifest) ends the search for a
        // build, so the watch gets NO_DATA. The log names the kind of failure only: the exception's message can
        // quote the file.
        val variant = try {
            app.bestVariantFor(watchType)
        } catch (e: Exception) {
            val kind = when (e) {
                is IllegalStateException -> "over its size cap"
                is IOException -> "damaged"
                is IllegalArgumentException -> "not a manifest"
                else -> "unreadable"
            }
            logger.w { "Couldn't read a manifest in the pbw: $kind" }
            null
        } ?: run {
            val platforms = runCatching { app.info.targetPlatforms }.getOrNull()
            logger.e { "No compatible build in pbw for $watchType (targetPlatforms=$platforms)" }
            appFetchService.sendResponse(AppFetchResponseStatus.NO_DATA)
            return
        }
        appFetchService.sendResponse(AppFetchResponseStatus.START)
        val manifest = app.getManifest(variant)
        val binary = app.getBinaryFor(variant)
        binary.use {
            if (manifest == null || binary == null) {
                logger.e { "No manifest or binary found for $appId" }
                appFetchService.sendResponse(AppFetchResponseStatus.NO_DATA)
                return
            }
            val resources = app.getResourcesFor(variant)
            resources.use {
                val worker = app.getWorkerFor(variant)
                worker.use {
                    putBytesSession.currentSession.filter { it == null }.first()
                    putBytesSession.beginAppSession(
                        appId,
                        manifest.application.size.toUInt(),
                        ObjectType.APP_EXECUTABLE,
                        binary
                    )
                        .flowOn(Dispatchers.IO)
                        .collect {
                            when (it) {
                                is PutBytesSession.SessionState.Open -> {
                                    logger.d { "Opened PutBytes session for binary ${it.cookie}" }
                                }

                                is PutBytesSession.SessionState.Sending -> {
                                    logger.d { "PutBytes app progress: ${((it.totalSent.toFloat() / manifest.application.size) * 100).roundToInt()}%" }
                                }

                                is PutBytesSession.SessionState.Finished -> Unit
                            }
                        }
                    logger.d { "Binary sent" }
                    if (resources != null) {
                        putBytesSession.beginAppSession(
                            appId,
                            manifest.resources!!.size.toUInt(),
                            ObjectType.APP_RESOURCE,
                            resources
                        )
                            .flowOn(Dispatchers.IO)
                            .collect {
                                when (it) {
                                    is PutBytesSession.SessionState.Open -> {
                                        logger.d { "Opened PutBytes session for resources ${it.cookie}" }
                                    }

                                    is PutBytesSession.SessionState.Sending -> {
                                        logger.d { "PutBytes app resources progress: ${((it.totalSent.toFloat() / manifest.resources.size) * 100).roundToInt()}%" }
                                    }

                                    is PutBytesSession.SessionState.Finished -> Unit
                                }
                            }
                        logger.d { "Resources sent" }
                    }
                    if (worker != null) {
                        putBytesSession.beginAppSession(
                            appId,
                            manifest.worker!!.size.toUInt(),
                            ObjectType.WORKER,
                            worker
                        )
                            .flowOn(Dispatchers.IO)
                            .collect {
                                when (it) {
                                    is PutBytesSession.SessionState.Open -> {
                                        logger.d { "Opened PutBytes session for worker ${it.cookie}" }
                                    }

                                    is PutBytesSession.SessionState.Sending -> {
                                        logger.d { "PutBytes worker progress: ${((it.totalSent.toFloat() / manifest.worker.size) * 100).roundToInt()}%" }
                                    }

                                    is PutBytesSession.SessionState.Finished -> Unit
                                }
                            }
                        logger.d { "Worker sent" }
                    }
                }
            }
        }
    }
}
