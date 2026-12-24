package dev.heeler.android.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class AppResourcesTest {
    @Rule
    @JvmField
    val temp = TemporaryFolder()

    @Test
    fun extractsHelperAndI18nJsonAtomicallyAndIgnoresNonJson() {
        val target = temp.newFolder("resources")
        val assets = mapOf(
            "helper.zlib" to "helper-v1".toByteArray(),
            "i18n/zh-Hans.json" to """{"Settings":"设置"}""".toByteArray(),
            "i18n/ja.json" to """{"Settings":"設定"}""".toByteArray(),
            "i18n/README.txt" to "ignore me".toByteArray(),
        )
        val errors = mutableListOf<Pair<String, Throwable>>()

        val path = AppResources.extractResourcesToDirectory(
            targetDir = target,
            openAsset = { name -> ByteArrayInputStream(assets.getValue(name)) },
            listAssets = { dir ->
                if (dir == "i18n") listOf("zh-Hans.json", "ja.json", "README.txt", ".json", "bad\u0000.json", "../evil.json")
                else emptyList()
            },
            onError = { key, err -> errors += key to err },
        )

        assertEquals(target.absolutePath, path)
        assertTrue(errors.isEmpty())
        assertArrayEquals(assets.getValue("helper.zlib"), File(target, "helper.zlib").readBytes())
        assertArrayEquals(assets.getValue("i18n/zh-Hans.json"), File(target, "i18n/zh-Hans.json").readBytes())
        assertArrayEquals(assets.getValue("i18n/ja.json"), File(target, "i18n/ja.json").readBytes())
        assertFalse(File(target, "i18n/README.txt").exists())
        assertFalse(File(target, "i18n/.json").exists())
        assertFalse(File(target, "helper.zlib.part").exists())
        assertTrue(File(target, "i18n").listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun overwritesExistingFilesAndRemovesStaleJsonOnly() {
        val target = temp.newFolder("resources")
        val i18nDir = File(target, "i18n").apply { mkdirs() }
        File(target, "helper.zlib").writeText("old-helper")
        File(i18nDir, "zh-Hans.json").writeText("{}")
        File(i18nDir, "obsolete.json").writeText("{}")
        File(i18nDir, "keep.txt").writeText("user-file")

        AppResources.extractResourcesToDirectory(
            targetDir = target,
            openAsset = { name ->
                when (name) {
                    "helper.zlib" -> ByteArrayInputStream("new-helper".toByteArray())
                    "i18n/zh-Hans.json" -> ByteArrayInputStream("""{"Hosts":"主机"}""".toByteArray())
                    else -> throw IOException("missing $name")
                }
            },
            listAssets = { dir -> if (dir == "i18n") listOf("zh-Hans.json") else emptyList() },
        )

        assertEquals("new-helper", File(target, "helper.zlib").readText())
        assertEquals("""{"Hosts":"主机"}""", File(i18nDir, "zh-Hans.json").readText())
        assertFalse(File(i18nDir, "obsolete.json").exists())
        assertTrue(File(i18nDir, "keep.txt").exists())

        // Empty APK i18n list removes remaining stale .json files.
        AppResources.extractResourcesToDirectory(
            targetDir = target,
            openAsset = { name ->
                if (name == "helper.zlib") ByteArrayInputStream("new-helper".toByteArray())
                else throw IOException("missing $name")
            },
            listAssets = { emptyList() },
        )
        assertFalse(File(i18nDir, "zh-Hans.json").exists())
        assertTrue(File(i18nDir, "keep.txt").exists())
    }

    @Test
    fun isolatesHelperFailureFromI18nExtraction() {
        val target = temp.newFolder("resources")
        val errors = mutableListOf<String>()

        val path = AppResources.extractResourcesToDirectory(
            targetDir = target,
            openAsset = { name ->
                when (name) {
                    "helper.zlib" -> throw IOException("helper unreadable")
                    "i18n/zh-Hans.json" -> ByteArrayInputStream("""{"Settings":"设置"}""".toByteArray())
                    else -> throw IOException("missing $name")
                }
            },
            listAssets = { dir -> if (dir == "i18n") listOf("zh-Hans.json") else emptyList() },
            onError = { key, _ -> errors += key },
        )

        assertEquals(target.absolutePath, path)
        assertEquals(listOf("helper.zlib"), errors)
        assertFalse(File(target, "helper.zlib").exists())
        assertFalse(File(target, "helper.zlib.part").exists())
        assertEquals("""{"Settings":"设置"}""", File(target, "i18n/zh-Hans.json").readText())
    }

    @Test
    fun isolatesI18nListAndFileFailuresAndCleansPartFiles() {
        val target = temp.newFolder("resources")
        val i18nDir = File(target, "i18n").apply { mkdirs() }
        File(i18nDir, "zh-Hans.json").writeText("existing")
        val listErrors = mutableListOf<String>()

        // listAssets failure must NOT delete existing extracted .json files.
        AppResources.extractResourcesToDirectory(
            targetDir = target,
            openAsset = { name ->
                if (name == "helper.zlib") ByteArrayInputStream("helper-ok".toByteArray())
                else throw IOException("missing $name")
            },
            listAssets = { throw IOException("list failed") },
            onError = { key, _ -> listErrors += key },
        )
        assertEquals(listOf("i18n"), listErrors)
        assertEquals("helper-ok", File(target, "helper.zlib").readText())
        assertEquals("existing", File(i18nDir, "zh-Hans.json").readText())

        // Single failing i18n file mid-stream does not block other files or leave .part files.
        val fileErrors = mutableListOf<String>()
        val failingStream = object : InputStream() {
            private var emitted = false
            override fun read(): Int {
                if (!emitted) {
                    emitted = true
                    return '{'.code
                }
                throw IOException("boom mid-stream")
            }
        }
        AppResources.extractResourcesToDirectory(
            targetDir = target,
            openAsset = { name ->
                when (name) {
                    "helper.zlib" -> ByteArrayInputStream("helper-v2".toByteArray())
                    "i18n/bad.json" -> failingStream
                    "i18n/good.json" -> ByteArrayInputStream("""{"OK":"确定"}""".toByteArray())
                    else -> throw IOException("missing $name")
                }
            },
            listAssets = { dir -> if (dir == "i18n") listOf("bad.json", "good.json") else emptyList() },
            onError = { key, _ -> fileErrors += key },
        )
        assertEquals(listOf("i18n/bad.json"), fileErrors)
        assertEquals("helper-v2", File(target, "helper.zlib").readText())
        assertEquals("""{"OK":"确定"}""", File(i18nDir, "good.json").readText())
        assertFalse(File(i18nDir, "bad.json.part").exists())
        assertFalse(File(i18nDir, "zh-Hans.json").exists())
    }
}
