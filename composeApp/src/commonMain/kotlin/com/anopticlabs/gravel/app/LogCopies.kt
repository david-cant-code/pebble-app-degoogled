package com.anopticlabs.gravel.app

import co.touchlab.kermit.Logger
import coredevices.coreapp.util.FileLogWriter
import kotlinx.coroutines.CancellationException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Empties the app log and deletes its copies, the export zips in [exportsDir] included, and says whether all went. */
suspend fun emptyLogCopies(fileLogWriter: FileLogWriter, exportsDir: () -> Path): Boolean {
    val logGone = try {
        fileLogWriter.clear()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(e) { "Could not empty the log" }
        false
    }
    val exportsGone = try {
        deleteBugReportExports(exportsDir())
    } catch (e: Exception) {
        Logger.w(e) { "Could not delete old bug report exports" }
        false
    }
    return logGone && exportsGone
}

/** Deletes the export zips (`bug-report-<time>.zip`) that the bug report flow leaves in [dir] and says whether all went. */
internal fun deleteBugReportExports(dir: Path): Boolean {
    if (!SystemFileSystem.exists(dir)) return true
    var allGone = true
    SystemFileSystem.list(dir)
        .filter { it.name.startsWith("bug-report-") && it.name.endsWith(".zip") }
        .forEach { export ->
            try {
                SystemFileSystem.delete(export, mustExist = false)
            } catch (e: Exception) {
                Logger.w(e) { "Could not delete ${export.name}" }
                allGone = false
            }
        }
    return allGone
}
