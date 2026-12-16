package dev.heeler.android.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/** The Server page's Host Helper row (BRIDGE.md, `hostHelper`). */
data class HostHelperRow(val title: String, val value: String, /** progress, update or warning */ val mark: String?)

/** One folder of what an install writes: its folders, then its files. */
data class HostHelperFolder(
    val name: String,
    val displayPath: String,
    val count: String,
    val folders: List<HostHelperFolder>,
    val files: List<String>,
)

/** A place on the Host an install writes to, as Files This Writes lists it. */
data class HostHelperLocation(
    val title: String,
    val summary: String,
    /** helper, service or extensions */
    val kind: String,
    val count: String,
    val folder: HostHelperFolder,
)

data class HostHelperRemoval(val button: String, val title: String, val message: String, val confirm: String, val cancel: String)

data class HostHelperLinger(val header: String, val button: String, val footer: String)

/** The install sheet (HostHelperSheet), every word as Swift wrote it. */
data class HostHelperSheetState(
    val title: String,
    val done: String,
    val checking: Boolean,
    val status: String,
    val needsAttention: Boolean,
    val detail: String?,
    val installTitle: String?,
    val installing: Boolean,
    val busy: Boolean,
    val linger: HostHelperLinger?,
    val failure: String?,
    val filesHeader: String?,
    val locations: List<HostHelperLocation>,
    val remove: HostHelperRemoval?,
)

/** The Helper of the Host whose detail is open; [row] null when no Server of it uses one. */
data class HostHelperState(val hostId: String?, val row: HostHelperRow?, val sheet: HostHelperSheetState?)

object HostHelpers {
    private val _state = MutableStateFlow(HostHelperState(null, null, null))
    val state: StateFlow<HostHelperState> = _state.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _state.value = HostHelperState(
            hostId = event.str("hostId"),
            row = event.obj("row")?.let { HostHelperRow(it.optString("title"), it.optString("value"), it.str("mark")) },
            sheet = event.obj("sheet")?.let(::sheet),
        )
    }

    private fun sheet(o: JSONObject): HostHelperSheetState {
        val install = o.obj("install")
        val files = o.obj("files")
        return HostHelperSheetState(
            title = o.optString("title"),
            done = o.optString("done"),
            checking = o.optBoolean("checking"),
            status = o.optString("status"),
            needsAttention = o.optBoolean("needsAttention"),
            detail = o.str("detail"),
            installTitle = install?.str("title"),
            installing = install?.optBoolean("running") == true,
            busy = o.optBoolean("busy"),
            linger = o.obj("linger")?.let { HostHelperLinger(it.optString("header"), it.optString("button"), it.optString("footer")) },
            failure = o.str("failure"),
            filesHeader = files?.str("header"),
            locations = files?.optJSONArray("locations").items { l ->
                HostHelperLocation(l.optString("title"), l.optString("summary"), l.optString("kind"), l.optString("count"), folder(l.optJSONObject("folder") ?: JSONObject()))
            },
            remove = o.obj("remove")?.let {
                HostHelperRemoval(it.optString("button"), it.optString("title"), it.optString("message"), it.optString("confirm"), it.optString("cancel"))
            },
        )
    }

    private fun folder(o: JSONObject): HostHelperFolder = HostHelperFolder(
        o.optString("name"), o.optString("displayPath"), o.optString("count"),
        o.optJSONArray("folders").items(::folder), o.optJSONArray("files").strings(),
    )

    /**
     * Copies the APK's `helper.zlib` (the Host Helper's files) to where Swift
     * reads it, `resourcesDir` in the start config, and returns that folder.
     * Each start writes it again, through a rename, so an updated app never
     * installs the files of the build before it.
     */
    fun extractResources(context: Context): String {
        val directory = File(context.noBackupFilesDir, "resources").apply { mkdirs() }
        val part = File(directory, "helper.zlib.part")
        context.assets.open("helper.zlib").use { input -> part.outputStream().use { input.copyTo(it) } }
        check(part.renameTo(File(directory, "helper.zlib"))) { "could not write ${directory.path}/helper.zlib" }
        return directory.absolutePath
    }
}
