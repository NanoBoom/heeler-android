package dev.heeler.android.core

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Extracts packaged APK assets (`helper.zlib` and `i18n` JSON files) into
 * `noBackupFilesDir/resources` atomically so the Swift core reads current files
 * after every app update.
 */
object AppResources {
    private const val TAG = "HeelerResources"
    private const val HELPER_ASSET = "helper.zlib"
    private const val I18N_DIR = "i18n"

    fun extractResources(context: Context): String {
        val directory = File(context.noBackupFilesDir, "resources")
        return extractResourcesToDirectory(
            targetDir = directory,
            openAsset = { path -> context.assets.open(path) },
            listAssets = { path ->
                context.assets.list(path)?.toList()
                    ?: throw IOException("assets.list returned null for $path")
            },
            onError = { component, error -> Log.e(TAG, "failed extracting $component", error) },
        )
    }

    internal fun extractResourcesToDirectory(
        targetDir: File,
        openAsset: (String) -> InputStream,
        listAssets: (String) -> List<String>,
        onError: (String, Throwable) -> Unit = { _, _ -> },
    ): String {
        targetDir.mkdirs()

        runCatching {
            copyAtomically(openAsset, HELPER_ASSET, File(targetDir, HELPER_ASSET))
        }.onFailure { error ->
            onError(HELPER_ASSET, error)
        }

        runCatching {
            extractI18nDirectory(targetDir, openAsset, listAssets, onError)
        }.onFailure { error ->
            onError(I18N_DIR, error)
        }

        return targetDir.absolutePath
    }

    private fun extractI18nDirectory(
        targetDir: File,
        openAsset: (String) -> InputStream,
        listAssets: (String) -> List<String>,
        onError: (String, Throwable) -> Unit,
    ) {
        // Fetch asset listing before touching existing extracted files so a
        // listing failure never deletes valid dictionaries already on disk.
        val assetEntries = listAssets(I18N_DIR)
        val jsonNames = assetEntries.filter(::isSafeJsonFileName)
        val expectedNames = jsonNames.toSet()

        val i18nDir = File(targetDir, I18N_DIR).apply { mkdirs() }
        for (name in jsonNames) {
            val assetPath = "$I18N_DIR/$name"
            runCatching {
                copyAtomically(openAsset, assetPath, File(i18nDir, name))
            }.onFailure { error ->
                onError(assetPath, error)
            }
        }

        i18nDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val staleJson = file.name.endsWith(".json") && file.name !in expectedNames
            val strayPart = file.name.endsWith(".json.part")
            if (staleJson || strayPart) {
                file.delete()
            }
        }
    }

    private fun isSafeJsonFileName(name: String): Boolean =
        name.length > ".json".length &&
            name.endsWith(".json") &&
            !name.contains('/') &&
            !name.contains('\\') &&
            !name.contains('\u0000') &&
            name != "." &&
            name != ".."

    private fun copyAtomically(
        openAsset: (String) -> InputStream,
        assetPath: String,
        destination: File,
    ) {
        val part = File(destination.parentFile, "${destination.name}.part")
        try {
            openAsset(assetPath).use { input ->
                part.outputStream().use { output -> input.copyTo(output) }
            }
            if (!part.renameTo(destination)) {
                throw IOException("could not write ${destination.path}")
            }
        } catch (error: Throwable) {
            part.delete()
            throw error
        }
    }
}
