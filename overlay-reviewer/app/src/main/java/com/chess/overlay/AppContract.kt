package com.chess.overlay

import org.json.JSONArray
import org.json.JSONObject

/**
 * What app and engine say to each other, "app 1" (LAST-APP.md section 5): the engine's APP.json, the settings the app
 * sends from it, and the `app` lines in both directions. The app always speaks 1; what it doesn't know it ignores.
 */
object AppContract {
    const val VERSION = 1
    const val MAX_STATUS = 120
    const val MAX_KEEP = 8000
    val REASONS = setOf("checkmate", "resignation", "time", "stalemate", "agreement", "repetition", "material", "abandoned", "unknown")

    enum class Kind { SWITCH, CHOICE, NUMBER }

    data class Choice(val value: String, val label: String)

    /** One setting of the engine. Values are text, as they are kept and sent; a switch is "true" or "false". */
    data class Option(
        val name: String,
        val kind: Kind,
        val label: String,
        val help: String = "",
        val default: String,
        val choices: List<Choice> = emptyList(),
        val needsBrain: Set<String> = emptySet(),
        val onlyIf: Map<String, String> = emptyMap(),
        val min: Long = 0,
        val max: Long = 0,
        val step: Long = 1
    )

    /** How long the engine may take to say `uciok` and the first `readyok`. */
    data class Limits(val startS: Int = 60, val readyS: Int = 120)

    /** [speaksApp]: from an APP.json, so the engine understands the `app` lines. */
    data class Spec(val name: String?, val options: List<Option>, val limits: Limits, val speaksApp: Boolean)

    /** A setting as it counts now: the value in force, and whether it is shown and sent at all. */
    data class Value(val value: String, val shown: Boolean, val heldBackForBrain: Boolean = false)

    /** For an engine from before APP.json: today's options. */
    val BUILT_IN = Spec(
        null,
        listOf(
            Option("Brain", Kind.CHOICE, "Brain", "New: plays, thinks and slips like real people of the level.", "Allie",
                listOf(Choice("Allie", "New"), Choice("Classic", "Old")), needsBrain = setOf("Allie")),
            Option("Mode", Kind.CHOICE, "Style", "Calm plays quietly, Persistent keeps pressing.", "Calm",
                listOf(Choice("Calm", "Calm"), Choice("Persistent", "Persistent")), onlyIf = mapOf("Brain" to "Classic"))
        ),
        Limits(), speaksApp = false
    )

    // ----- APP.json ----------------------------------------------------------------------------------------------

    /** The engine's APP.json; [BUILT_IN] when there is none or it can't be read. */
    fun parse(json: String?): Spec {
        if (json == null) return BUILT_IN
        return try {
            val top = JSONObject(json)
            val list = top.opt("options") as? JSONArray
            val options = ArrayList<Option>()
            for (i in 0 until (list?.length() ?: 0)) {
                val o = (list!!.get(i) as? JSONObject)?.let { option(it) } ?: continue
                if (options.none { it.name.equals(o.name, true) }) options.add(o)
            }
            val limits = top.opt("limits") as? JSONObject
            Spec(top.opt("name") as? String, options,
                Limits(seconds(limits, "start_s", Limits().startS), seconds(limits, "ready_s", Limits().readyS)), speaksApp = true)
        } catch (_: Exception) {
            BUILT_IN
        } catch (_: StackOverflowError) {
            BUILT_IN
        }
    }

    private fun seconds(o: JSONObject?, key: String, usual: Int): Int =
        ((o?.opt(key) as? Number)?.toDouble()?.coerceIn(10.0, 300.0))?.toInt() ?: usual

    private fun text(v: Any?): String? = when (v) {
        is String -> v
        is Boolean -> v.toString()
        is Int, is Long -> v.toString()
        is Number -> v.toDouble().let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() }
        else -> null
    }

    /** A name or value goes into a `setoption` line: one line, and nothing that could be read as another command. */
    private fun sendable(s: String) = s.isNotBlank() && s.length <= 200 && s.none { it < ' ' }

    private fun option(o: JSONObject): Option? {
        val name = (o.opt("name") as? String)?.takeIf { sendable(it) } ?: return null
        val kind = when (o.opt("kind")) {
            "switch" -> Kind.SWITCH
            "choice" -> Kind.CHOICE
            "number" -> Kind.NUMBER
            else -> return null
        }
        val choices = ArrayList<Choice>()
        if (kind == Kind.CHOICE) {
            val list = o.opt("choices") as? JSONArray ?: return null
            for (i in 0 until list.length()) {
                val c = list.get(i)
                val value = text(if (c is JSONArray && c.length() > 0) c.get(0) else c)?.takeIf { sendable(it) } ?: continue
                val label = (c as? JSONArray)?.takeIf { it.length() > 1 }?.let { text(it.get(1)) } ?: value
                choices.add(Choice(value, label))
            }
            if (choices.isEmpty()) return null
        }
        var min = 0L
        var max = 0L
        var step = 1L
        if (kind == Kind.NUMBER) {
            min = (o.opt("min") as? Number)?.toLong() ?: return null
            max = (o.opt("max") as? Number)?.toLong() ?: return null
            step = ((o.opt("step") as? Number)?.toLong() ?: 1L).coerceAtLeast(1L)
            if (max < min) return null
        }
        val given = text(o.opt("default"))
        val default = when (kind) {
            Kind.SWITCH -> if (given == "true") "true" else "false"
            Kind.CHOICE -> choices.firstOrNull { it.value == given }?.value ?: choices[0].value
            Kind.NUMBER -> snap(given?.toLongOrNull() ?: min, min, max, step).toString()
        }
        val needs = HashSet<String>()
        (o.opt("needs_brain") as? JSONArray)?.let { a -> for (i in 0 until a.length()) text(a.get(i))?.let { needs.add(it) } }
        val onlyIf = LinkedHashMap<String, String>()
        (o.opt("only_if") as? JSONObject)?.let { c ->
            val keys = c.keys()
            while (keys.hasNext()) {
                val k = keys.next() as String
                text(c.opt(k))?.let { onlyIf[k] = it }
            }
        }
        return Option(name, kind, o.opt("label") as? String ?: name, o.opt("help") as? String ?: "", default, choices, needs, onlyIf, min, max, step)
    }

    private fun snap(v: Long, min: Long, max: Long, step: Long): Long {
        val c = v.coerceIn(min, max)
        val s = min + (c - min + step / 2) / step * step
        return if (s > max) s - step else s
    }

    // ----- the values in force -------------------------------------------------------------------------------------

    /** [kept] are his choices by name. A kept value the engine no longer has becomes the default. In APP.json's order. */
    fun values(spec: Spec, kept: Map<String, String>, brainThere: Boolean): Map<String, Value> {
        val values = LinkedHashMap<String, Value>()
        for (o in spec.options) {
            val mine = kept[o.name]
            var v = when {
                mine == null -> o.default
                o.kind == Kind.SWITCH -> if (mine == "true" || mine == "false") mine else o.default
                o.kind == Kind.CHOICE -> if (o.choices.any { it.value == mine }) mine else o.default
                else -> mine.toLongOrNull()?.let { snap(it, o.min, o.max, o.step).toString() } ?: o.default
            }
            var held = false
            if (!brainThere && v in o.needsBrain) {
                val others = if (o.kind == Kind.SWITCH) listOf("false", "true") else o.choices.map { it.value }
                others.firstOrNull { it !in o.needsBrain }?.let { v = it; held = true }
            }
            values[o.name] = Value(v, true, held)
        }
        // `only_if` looks at the values in force, and a hidden setting switches nothing else on.
        repeat(spec.options.size) {
            for (o in spec.options) {
                val shown = o.onlyIf.all { (name, wanted) -> values[name]?.let { it.shown && it.value == wanted } == true }
                values[o.name] = values.getValue(o.name).copy(shown = shown)
            }
        }
        return values
    }

    /** Names the app sets by itself, whatever APP.json says. */
    private val OWN = listOf("UCI_LimitStrength", "UCI_Elo", "Board Delay")

    /** The `setoption` lines after `uci`, for the names the engine [advertised] there, in its spelling. */
    fun setOptions(
        spec: Spec, values: Map<String, Value>, advertised: Collection<String>,
        elo: Int, fullPower: Boolean, boardDelayMs: Int
    ): List<String> {
        fun listed(name: String) = advertised.firstOrNull { it.equals(name, ignoreCase = true) }
        val lines = ArrayList<String>()
        fun set(name: String, value: String) {
            listed(name)?.let { lines.add("setoption name $it value $value") }
        }
        set("UCI_LimitStrength", if (fullPower) "false" else "true")
        if (!fullPower) set("UCI_Elo", elo.toString())
        for (o in spec.options) {
            val v = values[o.name] ?: continue
            if (v.shown && OWN.none { it.equals(o.name, true) }) set(o.name, v.value)
        }
        set("Board Delay", boardDelayMs.toString())
        return lines
    }

    /** Whether an option value goes out that needs the brain: then the engine has to say `brain ok`. */
    fun sendsBrainValue(spec: Spec, values: Map<String, Value>, advertised: Collection<String>): Boolean =
        spec.options.any { o ->
            val v = values[o.name]
            v != null && v.shown && v.value in o.needsBrain && advertised.any { it.equals(o.name, true) }
        }

    /** `Classic` (or an engine that offers no brain at all) starts the AI chip's server. */
    fun classicBrain(values: Map<String, Value>, advertised: Collection<String>): Boolean =
        advertised.none { it.equals("Brain", true) } || values.entries.firstOrNull { it.key.equals("Brain", true) }?.value?.value == "Classic"

    // ----- the lines, engine to app ----------------------------------------------------------------------------------

    enum class BrainState { OK, MISSING, FAILED }

    sealed class FromEngine {
        data class Brain(val state: BrainState, val reason: String) : FromEngine()
        data class Status(val text: String) : FromEngine()
        data class Keep(val text: String) : FromEngine()
    }

    /** An `info string app ...` line; null for any other line and for kinds this app doesn't know. */
    fun read(line: String): FromEngine? {
        val rest = line.trim().removePrefix("info string app ").takeIf { it != line.trim() } ?: return null
        val kind = rest.substringBefore(' ')
        val text = rest.substringAfter(' ', "").trim()
        return when (kind) {
            "brain" -> {
                val state = when (text.substringBefore(' ')) {
                    "ok" -> BrainState.OK
                    "missing" -> BrainState.MISSING
                    "failed" -> BrainState.FAILED
                    else -> return null
                }
                FromEngine.Brain(state, text.substringAfter(' ', "").trim().take(MAX_STATUS))
            }
            "status" -> FromEngine.Status(text.take(MAX_STATUS))
            // Cut short it would be something else than what the engine wrote, so an over-long one is left out.
            "keep" -> if (text.isNotEmpty() && text.length <= MAX_KEEP) FromEngine.Keep(text) else null
            else -> null
        }
    }

    // ----- the lines, app to engine ----------------------------------------------------------------------------------

    enum class Outcome(val word: String) { WIN("win"), LOSS("loss"), DRAW("draw") }

    /** [outcome] is from the engine's side. */
    fun resultLine(outcome: Outcome, reason: String): String =
        "app result ${outcome.word} ${if (reason in REASONS) reason else "unknown"}"

    /** The word for what the app calls the end of a game. */
    fun reason(endedBy: String): String = when (val e = endedBy.lowercase()) {
        "time out" -> "time"
        "abandonment" -> "abandoned"
        "insufficient material" -> "material"
        else -> e.takeIf { it in REASONS } ?: "unknown"
    }

    const val NO_RESULT = "app result none"
    const val RESUMED = "app resumed"

    /** Null when there is nothing to give back. */
    fun restoreLine(kept: String?): String? =
        kept?.takeIf { it.isNotBlank() && it.length <= MAX_KEEP && it.none { c -> c == '\n' || c == '\r' } }?.let { "app restore $it" }

    private val PRIVATE = listOf("app result", "app restore", "info string app keep")

    /** A logged line as it may reach [Events], also in debug mode: results and the engine's memory are cut to their names. */
    fun forEvents(line: String): String {
        val mark = if (line.startsWith(">>> ") || line.startsWith("<<< ")) line.take(4) else ""
        val body = line.substring(mark.length).trimStart()
        val name = PRIVATE.firstOrNull { body == it || body.startsWith("$it ") } ?: return line
        return mark + name
    }

    // ----- his settings from 1.6 -------------------------------------------------------------------------------------

    /**
     * The choices 1.6 kept, as option values by name; only for keys it had written. [prefs] is what
     * PreferencesManager's file holds. Level, Full power and AI chip keep their keys and aren't here.
     */
    fun settingsFrom16(prefs: Map<String, Any?>): Map<String, String> {
        val kept = LinkedHashMap<String, String>()
        (prefs["moodfish_mode"] as? String)?.let { kept["Mode"] = if (it.equals("Persistent", true)) "Persistent" else "Calm" }
        if (prefs["moodfish_new_brain"] == false) kept["Brain"] = "Classic"
        (prefs["moodfish_moods"] as? Boolean)?.let { kept["Moods"] = it.toString() }
        return kept
    }
}
