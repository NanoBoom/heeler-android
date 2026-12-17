package dev.heeler.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

// Add Host (BRIDGE.md, `onboarding`): NewHostWizardView step by step, every
// word as Swift wrote it. The sheet shows while Swift has a wizard open.

/** A button and the `onboarding.<command>` it sends. */
data class WizardButton(val title: String, val command: String, val enabled: Boolean, val busy: Boolean)

data class WizardSteps(val current: Int, val titles: List<String>, val label: String)

data class CopyLine(val title: String, val copied: String, val text: String)

/** Why the last attempt did not reach the Servers, and what the card offers about it. */
data class WizardFailure(val look: LookFailure, val copyDeviceKey: CopyLine?, val switchToPassword: String?)

data class WizardConnect(
    val failure: WizardFailure?,
    val header: String,
    val address: FormField,
    val findLocal: String,
    val user: FormField,
    val moreOptions: String,
    val footer: String,
    val auth: FormAuth,
    /** False while connecting. */
    val enabled: Boolean,
)

data class WizardTrust(
    val title: String,
    val message: String,
    val header: String,
    val fingerprint: String,
    val copy: String,
    val copied: String,
    val command: String,
    val footer: String,
)

data class FoundServerRow(
    val kind: String,
    val name: String,
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    /** On already, on the Host in the catalog: it cannot be unchecked. */
    val alreadyOn: Boolean,
)

data class WizardServers(
    val header: String,
    val rows: List<FoundServerRow>,
    /** No Server found: its title and what was looked for. */
    val empty: Pair<String, String>?,
    val footer: String?,
    val setUpHeader: String?,
    val setUp: List<MissingServerRow>,
    val setUpFooter: String?,
    val nameHeader: String?,
    val name: FormField?,
    val savedMachines: WizardSavedMachines?,
)

/** The machines saved in herdr on the Host, each its name and target line. */
data class WizardSavedMachines(val header: String, val rows: List<Pair<String, String>>, val footer: String)

data class NewHostWizard(
    val id: String,
    val title: String,
    /** connect, trust or servers */
    val step: String,
    val steps: WizardSteps,
    /** Cancel, or Back on the Trust step. */
    val leading: WizardButton,
    /** A swipe or Back may close the sheet. */
    val dismissible: Boolean,
    /** The toolbar's capsule while the keyboard is up, in place of the bottom bar. */
    val keyboard: WizardButton?,
    val primary: WizardButton,
    val secondary: WizardButton?,
    /** Changes when Swift filled a text field itself: the fields read their values again. */
    val fills: Int,
    val connect: WizardConnect?,
    val trust: WizardTrust?,
    val servers: WizardServers?,
    /** More Options: the first route's page title and fields. */
    val moreOptions: Pair<String, RouteFields>?,
    val alert: FormAlert?,
)

object NewHosts {
    private val _wizard = MutableStateFlow<NewHostWizard?>(null)
    val wizard: StateFlow<NewHostWizard?> = _wizard.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _wizard.value = event.obj("wizard")?.let(::wizard)
    }

    private fun button(o: JSONObject?) = WizardButton(
        o?.optString("title").orEmpty(), o?.optString("command").orEmpty(), o?.optBoolean("enabled", true) ?: false, o?.optBoolean("busy") == true,
    )

    private fun wizard(o: JSONObject): NewHostWizard {
        val steps = o.obj("steps") ?: JSONObject()
        return NewHostWizard(
            id = o.optString("id"), title = o.optString("title"), step = o.optString("step"),
            steps = WizardSteps(steps.optInt("current"), steps.optJSONArray("titles").strings(), steps.optString("label")),
            leading = button(o.obj("leading")), dismissible = o.optBoolean("dismissible"),
            keyboard = o.obj("keyboard")?.let(::button), primary = button(o.obj("primary")), secondary = o.obj("secondary")?.let(::button),
            fills = o.optInt("fills"),
            connect = o.obj("connect")?.let(::connect),
            trust = o.obj("trust")?.let { t ->
                WizardTrust(
                    t.optString("title"), t.optString("message"), t.optString("header"), t.optString("fingerprint"),
                    t.optString("copy"), t.optString("copied"), t.optString("command"), t.optString("footer"),
                )
            },
            servers = o.obj("servers")?.let(::servers),
            moreOptions = o.obj("moreOptions")?.let { it.optString("title") to HostForms.fields(it.obj("fields") ?: JSONObject()) },
            alert = o.obj("alert")?.let { FormAlert(it.optString("title"), it.optString("message"), it.optString("button")) },
        )
    }

    private fun connect(o: JSONObject): WizardConnect {
        val address = o.obj("address") ?: JSONObject()
        return WizardConnect(
            failure = o.obj("failure")?.let { f ->
                val signIn = f.obj("signIn")
                WizardFailure(
                    LookFailure(
                        f.optString("summary"), f.optString("brief"), f.str("detail"), f.optString("details"), f.optString("hideDetails"),
                        signIn?.str("title"), signIn?.str("url"),
                    ),
                    f.obj("copyDeviceKey")?.let { CopyLine(it.optString("title"), it.optString("copied"), it.optString("text")) },
                    f.str("switchToPassword"),
                )
            },
            header = address.optString("header"), address = HostForms.field(address.obj("address")), findLocal = address.optString("findLocal"),
            user = HostForms.field(address.obj("user")), moreOptions = address.optString("moreOptions"), footer = address.optString("footer"),
            auth = HostForms.auth(o.obj("auth") ?: JSONObject()),
            enabled = o.optBoolean("enabled"),
        )
    }

    private fun servers(o: JSONObject): WizardServers {
        val setUp = o.obj("setUp")
        val name = o.obj("name")
        return WizardServers(
            header = o.optString("header"),
            rows = o.optJSONArray("rows").items { r ->
                FoundServerRow(
                    r.optString("kind"), r.optString("name"), r.optString("title"), r.optString("subtitle"),
                    r.optBoolean("checked"), r.optBoolean("alreadyOn"),
                )
            },
            empty = o.obj("empty")?.let { it.optString("title") to it.optString("detail") },
            footer = o.str("footer"),
            setUpHeader = setUp?.str("header"),
            setUp = setUp?.optJSONArray("rows").items { m ->
                MissingServerRow(
                    m.optString("title"), m.str("note"),
                    m.obj("guide")?.let { SetupGuideLink(it.optString("title"), it.optString("backend"), it.optString("platform")) },
                )
            },
            setUpFooter = setUp?.str("footer"),
            nameHeader = name?.str("header"),
            name = name?.obj("field")?.let(HostForms::field),
            savedMachines = o.obj("savedMachines")?.let { s ->
                WizardSavedMachines(
                    s.optString("header"), s.optJSONArray("rows").items { it.optString("title") to it.optString("subtitle") }, s.optString("footer"),
                )
            },
        )
    }
}
