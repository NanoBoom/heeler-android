package dev.heeler.android.core

import org.json.JSONObject

// The `usage` snapshot (BRIDGE.md, "Usage"): the iPhone's Usage tab with
// every figure and label already written by the core.

/** A light and a dark `#RRGGBB`. */
data class UsageColor(val light: String, val dark: String)

data class UsageChoice(val id: String, val title: String)

data class UsageMenuItem(
    val hostId: String?,
    val title: String,
    val detail: String?,
    val enabled: Boolean,
    val chosen: Boolean,
    /** `all`, `host` or `offline`. */
    val icon: String,
)

/** [hostHelper]: the Host whose Host Helper sheet the message leads to. */
data class UsageMessage(val kind: String, val lines: List<String>, val hostHelper: String? = null)

data class UsageFailure(val message: String, val note: String)

data class UsageHero(
    val label: String,
    val dayLabel: String,
    val value: String,
    val unit: String?,
    val lines: List<String>,
    val unpriced: String?,
    val notIncluded: String?,
)

data class UsageLimitChip(
    val id: String,
    val program: String,
    val color: UsageColor,
    val top: String,
    val bottom: String,
    val percent: Double?,
    val percentText: String?,
    /** `red`, `orange` or `program`. */
    val ring: String?,
    val loading: Boolean,
)

data class UsageLimits(val detail: String?, val off: String?, val chips: List<UsageLimitChip>, val loading: Boolean)

data class UsageBand(
    val program: String,
    val name: String,
    val color: UsageColor,
    val fillLight: Double,
    val fillDark: Double,
    val lower: List<Double>,
    val upper: List<Double>,
)

data class UsageAxisLabel(val index: Int, val text: String, val anchor: String)

data class UsageTick(val value: Double, val text: String)

data class UsageLegendEntry(val program: String, val name: String, val color: UsageColor)

data class UsageChart(
    val legend: List<UsageLegendEntry>,
    val accessibility: String,
    val dates: List<String>,
    val bands: List<UsageBand>,
    val labels: List<UsageAxisLabel>,
    val ticks: List<UsageTick>,
    val top: Double,
)

data class UsageSplit(val id: String, val title: String, val value: Long, val color: UsageColor)

data class UsageDayRow(
    val name: String,
    val program: String?,
    val color: UsageColor?,
    val cost: String,
    val tokens: String,
    val tokensLine: String?,
    val detail: String?,
    val split: List<UsageSplit>,
)

data class UsageDayHero(val value: String, val unit: String?, val lines: List<String>, val unpriced: String?)

data class UsageDay(
    val date: String,
    val title: String,
    val hero: UsageDayHero,
    val cost: String,
    val line: String,
    val place: String,
    val programs: List<UsageDayRow>,
    val hosts: List<UsageDayRow>,
)

data class UsageCell(
    val day: String,
    val number: String,
    val level: Int,
    val today: Boolean,
    val future: Boolean,
    val uncovered: Boolean,
    val selectable: Boolean,
)

data class UsageCalendar(
    val title: String,
    val caption: String,
    val shortCaption: String,
    val weekdays: List<String>,
    val cells: List<UsageCell>,
    val showsUncovered: Boolean,
    val note: String?,
)

data class UsageHostRow(
    val hostId: String,
    val name: String,
    val subtitle: String,
    val value: String?,
    val excluded: Boolean,
    val offline: Boolean,
    /** The Host whose Host Helper sheet the row leads to. */
    val hostHelper: String? = null,
)

data class UsageHosts(val detail: String, val rows: List<UsageHostRow>)

data class UsageShare(val program: String, val color: UsageColor, val share: Double)

data class UsageProgramRow(
    val program: String,
    val name: String,
    val color: UsageColor,
    val value: String,
    val detail: String,
    val unpriced: String?,
)

data class UsagePrograms(val detail: String, val bar: List<UsageShare>, val rows: List<UsageProgramRow>)

data class UsageWindow(
    val name: String,
    val percent: Double?,
    val percentText: String?,
    val note: String?,
    val reset: String?,
    val countdown: String?,
)

data class UsageWindowGroup(val name: String?, val windows: List<UsageWindow>)

data class UsageLimitsCard(
    val id: String,
    val program: String,
    val color: UsageColor,
    val title: String,
    val plan: String?,
    val warning: String?,
    val loading: String?,
    val notes: List<String>,
    val message: String?,
    val groups: List<UsageWindowGroup>,
)

data class UsageDetailsHost(
    val hostId: String,
    val name: String,
    val state: String?,
    val stateLoading: Boolean,
    val off: String?,
    val cards: List<UsageLimitsCard>,
)

data class UsageDetails(val hosts: List<UsageDetailsHost>, val footer: List<String>)

data class UsageToggle(val id: String, val title: String, val on: Boolean)

data class UsageHostSettings(
    val hostId: String,
    val name: String,
    val readsUsage: Boolean,
    val summary: String,
    val readsFooter: String,
    val limits: List<UsageToggle>,
    val notes: List<String>,
)

data class UsageState(
    val open: Boolean,
    val scope: String?,
    val metric: String,
    val range: String,
    val metrics: List<UsageChoice>,
    val ranges: List<UsageChoice>,
    val title: String,
    val subtitle: String?,
    val canRefresh: Boolean,
    val menu: List<UsageMenuItem>,
    /** `noHosts`, `message`, `loading` or `report`. */
    val content: String,
    val message: UsageMessage?,
    val failures: List<UsageFailure>,
    val hero: UsageHero?,
    val limits: UsageLimits?,
    val chart: UsageChart?,
    val days: Map<String, UsageDay>,
    val calendar: UsageCalendar?,
    val hosts: UsageHosts?,
    val loadingHosts: List<String>?,
    val programs: UsagePrograms?,
    val footer: List<String>,
    val details: UsageDetails,
    val settings: List<UsageHostSettings>,
)

object ParseUsage {
    private fun color(o: JSONObject?) = UsageColor(o?.optString("light") ?: "#808080", o?.optString("dark") ?: "#808080")
    private fun doubles(o: JSONObject, key: String): List<Double> {
        val array = o.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { array.optDouble(it, 0.0) }
    }
    private fun double(o: JSONObject, key: String): Double? = if (o.isNull(key)) null else o.optDouble(key)

    fun state(o: JSONObject) = UsageState(
        open = o.optBoolean("open"),
        scope = o.str("scope"),
        metric = o.optString("metric"),
        range = o.optString("range"),
        metrics = o.optJSONArray("metrics").items { UsageChoice(it.optString("id"), it.optString("title")) },
        ranges = o.optJSONArray("ranges").items { UsageChoice(it.optString("id"), it.optString("title")) },
        title = o.optString("title"),
        subtitle = o.str("subtitle"),
        canRefresh = o.optBoolean("canRefresh"),
        menu = o.optJSONArray("menu").items {
            UsageMenuItem(it.str("hostId"), it.optString("title"), it.str("detail"), it.optBoolean("enabled"),
                it.optBoolean("chosen"), it.optString("icon"))
        },
        content = o.optString("content"),
        message = o.obj("message")?.let { UsageMessage(it.optString("kind"), it.optJSONArray("lines").strings(), it.str("hostHelper")) },
        failures = o.optJSONArray("failures").items { UsageFailure(it.optString("message"), it.optString("note")) },
        hero = o.obj("hero")?.let {
            UsageHero(it.optString("label"), it.optString("dayLabel"), it.optString("value"), it.str("unit"),
                it.optJSONArray("lines").strings(), it.str("unpriced"), it.str("notIncluded"))
        },
        limits = o.obj("limits")?.let { limits ->
            UsageLimits(
                limits.str("detail"), limits.str("off"),
                limits.optJSONArray("chips").items {
                    UsageLimitChip(it.optString("id"), it.optString("program"), color(it.obj("color")),
                        it.optString("top"), it.optString("bottom"), double(it, "percent"), it.str("percentText"),
                        it.str("ring"), it.optBoolean("loading"))
                },
                limits.optBoolean("loading"))
        },
        chart = o.obj("chart")?.let(::chart),
        days = o.optJSONArray("days").items(::day).associateBy { it.date },
        calendar = o.obj("calendar")?.let { c ->
            UsageCalendar(
                c.optString("title"), c.optString("caption"), c.optString("shortCaption"),
                c.optJSONArray("weekdays").strings(),
                c.optJSONArray("cells").items {
                    UsageCell(it.optString("day"), it.optString("number"), it.optInt("level"), it.optBoolean("today"),
                        it.optBoolean("future"), it.optBoolean("uncovered"), it.optBoolean("selectable"))
                },
                c.optBoolean("showsUncovered"), c.str("note"))
        },
        hosts = o.obj("hosts")?.let { h ->
            UsageHosts(h.optString("detail"), h.optJSONArray("rows").items {
                UsageHostRow(it.optString("hostId"), it.optString("name"), it.optString("subtitle"), it.str("value"),
                    it.optBoolean("excluded"), it.optBoolean("offline"), it.str("hostHelper"))
            })
        },
        loadingHosts = o.optJSONArray("loadingHosts")?.strings(),
        programs = o.obj("programs")?.let { p ->
            UsagePrograms(
                p.optString("detail"),
                p.optJSONArray("bar").items { UsageShare(it.optString("program"), color(it.obj("color")), it.optDouble("share")) },
                p.optJSONArray("rows").items {
                    UsageProgramRow(it.optString("program"), it.optString("name"), color(it.obj("color")),
                        it.optString("value"), it.optString("detail"), it.str("unpriced"))
                })
        },
        footer = o.optJSONArray("footer").strings(),
        details = o.obj("details").let { d ->
            UsageDetails(
                d?.optJSONArray("hosts").items(::detailsHost),
                d?.optJSONArray("footer").strings())
        },
        settings = o.optJSONArray("settings").items { s ->
            UsageHostSettings(
                s.optString("hostId"), s.optString("name"), s.optBoolean("readsUsage"), s.optString("summary"),
                s.optString("readsFooter"),
                s.optJSONArray("limits").items { UsageToggle(it.optString("id"), it.optString("title"), it.optBoolean("on")) },
                s.optJSONArray("notes").strings())
        },
    )

    private fun chart(c: JSONObject) = UsageChart(
        legend = c.optJSONArray("legend").items { UsageLegendEntry(it.optString("program"), it.optString("name"), color(it.obj("color"))) },
        accessibility = c.optString("accessibility"),
        dates = c.optJSONArray("dates").strings(),
        bands = c.optJSONArray("bands").items {
            val fill = it.obj("fill")
            UsageBand(it.optString("program"), it.optString("name"), color(it.obj("color")),
                fill?.optDouble("light") ?: 0.15, fill?.optDouble("dark") ?: 0.2, doubles(it, "lower"), doubles(it, "upper"))
        },
        labels = c.optJSONArray("labels").items { UsageAxisLabel(it.optInt("index"), it.optString("text"), it.optString("anchor")) },
        ticks = c.optJSONArray("ticks").items { UsageTick(it.optDouble("value"), it.optString("text")) },
        top = c.optDouble("top", 1.0),
    )

    private fun dayRow(o: JSONObject) = UsageDayRow(
        name = o.optString("name"),
        program = o.str("program"),
        color = o.obj("color")?.let(::color),
        cost = o.optString("cost"),
        tokens = o.optString("tokens"),
        tokensLine = o.str("tokensLine"),
        detail = o.str("detail"),
        split = o.optJSONArray("split").items { UsageSplit(it.optString("id"), it.optString("title"), it.optLong("value"), color(it.obj("color"))) },
    )

    private fun day(o: JSONObject) = UsageDay(
        date = o.optString("date"),
        title = o.optString("title"),
        hero = o.obj("hero").let {
            UsageDayHero(it?.optString("value").orEmpty(), it?.str("unit"), it?.optJSONArray("lines").strings(), it?.str("unpriced"))
        },
        cost = o.optString("cost"),
        line = o.optString("line"),
        place = o.optString("place"),
        programs = o.optJSONArray("programs").items(::dayRow),
        hosts = o.optJSONArray("hosts").items(::dayRow),
    )

    private fun detailsHost(o: JSONObject) = UsageDetailsHost(
        hostId = o.optString("hostId"),
        name = o.optString("name"),
        state = o.str("state"),
        stateLoading = o.optBoolean("stateLoading"),
        off = o.str("off"),
        cards = o.optJSONArray("cards").items { c ->
            UsageLimitsCard(
                c.optString("id"), c.optString("program"), color(c.obj("color")), c.optString("title"), c.str("plan"),
                c.str("warning"), c.str("loading"), c.optJSONArray("notes").strings(), c.str("message"),
                c.optJSONArray("groups").items { g ->
                    UsageWindowGroup(g.str("name"), g.optJSONArray("windows").items {
                        UsageWindow(it.optString("name"), double(it, "percent"), it.str("percentText"), it.str("note"),
                            it.str("reset"), it.str("countdown"))
                    })
                })
        },
    )
}
