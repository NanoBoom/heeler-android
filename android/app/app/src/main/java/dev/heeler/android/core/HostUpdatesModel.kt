package dev.heeler.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

// Every Host's Plugin and Helper (BRIDGE.md, `hostUpdates`): HostUpdateRow,
// HostUpdatesView and HostUpdateDetailView, every word as Swift wrote it.

/** What trails a row: a pill, Waiting, a spinner, the version updated to, or what the Host holds. */
data class UpdateTrailing(
    /** pill, waiting, progress, updated or value */
    val kind: String,
    val text: String?,
    val attention: Boolean,
)

data class UpdateRow(
    val id: String,
    /** plugin or helper */
    val component: String,
    val title: String,
    val subtitle: String,
    val warning: Boolean,
    val wraps: Boolean,
    val trailing: UpdateTrailing,
    /** The label opens the item's page in Updates. */
    val opens: Boolean,
    /** The Server page the row opens, with the Host Helper sheet up when [serverOpensHelper]. */
    val serverHostId: String?,
    val serverOpensHelper: Boolean,
)

data class GuideLink(val title: String, val url: String)

data class UpdatesGroup(val header: String, val rows: List<UpdateRow>, val notes: List<String>, val guide: GuideLink?)

data class UpToDateRow(val title: String, val subtitle: String, val value: String)

data class UpdateStanding(
    /** failure, updating, upToDate or update */
    val kind: String,
    val title: String,
    val message: String?,
    val detail: String?,
    val guide: GuideLink?,
)

data class UpdateDetail(
    val id: String,
    val title: String,
    val header: String,
    val rows: List<Pair<String, String>>,
    val footer: String?,
    val standing: UpdateStanding?,
    val retry: String?,
    val copy: String?,
    val copied: String?,
    val details: String?,
)

data class HostUpdatesState(
    val title: String,
    val done: String,
    val removed: String,
    val groups: List<UpdatesGroup>,
    val upToDateHeader: String?,
    val upToDate: List<UpToDateRow>,
    val progress: String?,
    val action: String?,
    val details: List<UpdateDetail>,
)

object HostUpdates {
    private val _state = MutableStateFlow(HostUpdatesState("", "", "", emptyList(), null, emptyList(), null, null, emptyList()))
    val state: StateFlow<HostUpdatesState> = _state.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        val upToDate = event.obj("upToDate")
        val bar = event.obj("bar")
        _state.value = HostUpdatesState(
            title = event.optString("title"),
            done = event.optString("done"),
            removed = event.optString("removed"),
            groups = event.optJSONArray("sections").items { s ->
                UpdatesGroup(s.optString("header"), s.optJSONArray("rows").items(::row), s.optJSONArray("notes").strings(), guide(s.obj("guide")))
            },
            upToDateHeader = upToDate?.str("header"),
            upToDate = upToDate?.optJSONArray("rows").items { UpToDateRow(it.optString("title"), it.optString("subtitle"), it.optString("value")) },
            progress = bar?.str("progress"),
            action = bar?.str("action"),
            details = event.optJSONArray("details").items { d ->
                UpdateDetail(
                    d.optString("id"), d.optString("title"), d.optString("header"),
                    d.optJSONArray("rows").items { it.optString("title") to it.optString("value") },
                    d.str("footer"),
                    d.obj("standing")?.let { UpdateStanding(it.optString("kind"), it.optString("title"), it.str("message"), it.str("detail"), guide(it.obj("guide"))) },
                    d.str("retry"), d.str("copy"), d.str("copied"), d.str("details"),
                )
            },
        )
    }

    fun row(o: JSONObject): UpdateRow {
        val trailing = o.obj("trailing") ?: JSONObject()
        val server = o.obj("server")
        return UpdateRow(
            o.optString("id"), o.optString("component"), o.optString("title"), o.optString("subtitle"),
            o.optBoolean("warning"), o.optBoolean("wraps"),
            UpdateTrailing(trailing.optString("kind"), trailing.str("text"), trailing.optBoolean("attention")),
            o.optBoolean("opens"), server?.str("hostId"), server?.optBoolean("helper") == true,
        )
    }

    private fun guide(o: JSONObject?) = o?.let { GuideLink(it.optString("title"), it.optString("url")) }
}
