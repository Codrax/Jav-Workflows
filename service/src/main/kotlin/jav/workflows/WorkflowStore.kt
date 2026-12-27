package jav.workflows

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * One line of a workflow (owner): what to do, in order.
 *   text   — said the owner's way ("Turn the volume down", "Wait until the song ends")
 *   action — a device action as data: [action] ("media.key"), [device] ("" = the device the owner asks on), [args]
 *   if     — [condition] and [then], both in words ("the PC is locked" / "skip to step 5")
 */
@Serializable
data class Step(
    val type: String = "text",
    val text: String = "",
    val action: String = "",
    val device: String = "",
    val args: Map<String, String> = emptyMap(),
    @SerialName("if") val condition: String = "",
    val then: String = "",
) {
    /** The line as the brain follows it. */
    fun describe(): String = when (type) {
        "action" -> "run $action" + (if (args.isEmpty()) "" else " " + args.entries.joinToString(", ", "{", "}") { "${it.key}: ${it.value}" }) +
            " on " + device.ifBlank { "the device the owner is talking on" }
        "if" -> "IF $condition THEN $then"
        else -> text
    }

    companion object {
        /** A step from the brain or the app: a plain string is a text step; an object has type + its fields. */
        fun from(e: JsonElement): Step {
            if (e is JsonPrimitive) return Step(text = e.content.trim()).also { require(it.text.isNotEmpty()) { "an empty step" } }
            val o = e.jsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val type = s("type").lowercase().ifEmpty { if (s("action").isNotEmpty()) "action" else if (s("if").isNotEmpty() || s("condition").isNotEmpty()) "if" else "text" }
            val args = (o["args"] as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: v.toString() }.orEmpty()
            val step = when (type) {
                "action" -> Step("action", action = s("action"), device = s("device"), args = args)
                "if" -> Step("if", condition = s("if").ifEmpty { s("condition") }, then = s("then"))
                else -> Step("text", text = s("text"))
            }
            when (step.type) {
                "action" -> require(Regex("""[a-z0-9-]+\.[a-z0-9_-]+""").matches(step.action)) { "an action step needs an action like media.key" }
                "if" -> require(step.condition.isNotEmpty() && step.then.isNotEmpty()) { "an IF step needs a condition and a THEN" }
                else -> require(step.text.isNotEmpty()) { "an empty step" }
            }
            return step
        }
    }
}

/**
 * When a workflow runs by itself (owner: "auto run … at times"): a five-field cron expression ("0 8 * * 1-5"), made from
 * the owner's words or Javy's schedule editor by the brain / app; [enabled] switches it on and off.
 */
@Serializable
data class AutoRun(val cron: String = "", val enabled: Boolean = false,
                   /** What starts it instead of a time (owner): "start" = when the Jav starts (device on, app launched),
                    *  "return" = when the owner comes back after a long time away; "" = the [cron] time. */
                   val on: String = "")

/**
 * [devices]: the Javs (proxy uuids) that run it, by hand or by its schedule (owner: "pick on which AI devices the
 * workflow is auto run … jav will only run that workflow if the device matches"); empty = any Jav, and none by schedule.
 */
@Serializable
data class Workflow(val name: String, val steps: List<Step> = emptyList(), val updatedAt: Long = 0,
                    val devices: List<String> = emptyList(), val auto: AutoRun? = null,
                    /** Switched off (owner, 2026-12-27: "invisible to Jav and they won't auto run"): only Javy's list shows it. */
                    val disabled: Boolean = false)

/**
 * The owner's workflows: `data_workflows/<name>.json`, one file each, hand-editable (re-read when changed). Names are
 * unique ignoring case; lookups accept a close name ("morning" finds "Morning routine") when only one matches.
 */
class WorkflowStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis, val changed: (String) -> Unit = {}) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = false }
    private var cache: List<Pair<File, Workflow>> = emptyList()
    // null = read again. Not "": an empty folder stamps "" too, so deleting the last workflow kept it cached (owner).
    private var stamp: String? = null

    init { dir.mkdirs() }

    @Synchronized fun all(): List<Workflow> = load().map { it.second }.sortedBy { it.name.lowercase() }

    /** The workflow called [name] (exact, ignoring case), else the only one whose name contains it. */
    @Synchronized fun find(name: String): Workflow? = entry(name, loose = true)?.second

    @Synchronized fun create(name: String, steps: List<Step>): Workflow {
        val n = cleanName(name)
        require(entryExact(n) == null) { "there's already a workflow called \"${entryExact(n)!!.second.name}\"" }
        return write(null, Workflow(n, steps, clock())).also { changed("created \"$n\" (${steps.size} steps)") }
    }

    /** Replaces the steps (and creates it if it doesn't exist): the app's editor saves this way. */
    @Synchronized fun set(name: String, steps: List<Step>, devices: List<String>? = null, auto: AutoRun? = null): Workflow {
        val n = cleanName(name)
        val old = entryExact(n)
        // A step sent back as the line it was shown as ("run media.key {key: pause} on PC") stays the step it was (owner:
        // the brain's full saves turned every device action into words).
        val was = old?.second?.steps.orEmpty().associateBy { it.describe().lowercase() }
        val kept = steps.map { s -> if (s.type == "text") was[s.text.replace(Regex("""^\d+\.\s*"""), "").trim().lowercase()] ?: s else s }
        val base = old?.second ?: Workflow(n)
        val a = if (auto == null) base.auto else auto.takeIf { it.cron.isNotEmpty() || it.on.isNotEmpty() }
        return write(old?.first, base.copy(steps = kept, updatedAt = clock(), devices = devices ?: base.devices, auto = a))
            .also { changed("saved \"${it.name}\" (${steps.size} steps)") }
    }

    /** The schedule: [cron] "" (and no [enabled]) = none. Switched on unless [enabled] says otherwise. */
    @Synchronized fun schedule(name: String, cron: String, enabled: Boolean?, on: String? = null): Workflow {
        val (f, w) = need(name)
        val c = cron.trim()
        require(c.isEmpty() || CRON.matches(c)) { "not a schedule: \"$cron\" (five cron fields, e.g. 0 8 * * 1-5)" }
        val trig = on?.trim()?.lowercase() ?: if (c.isNotEmpty()) "" else w.auto?.on.orEmpty()
        require(trig in TRIGGERS) { "on: start, return or nothing (a time)" }
        // "" alone removes it; "" with enabled on / off switches the time (or trigger) it has.
        val auto = if (c.isEmpty() && on == null && enabled == null) null
            else AutoRun(if (trig.isNotEmpty()) "" else c.ifEmpty { w.auto?.cron.orEmpty() }, enabled ?: true, trig)
        require(auto == null || auto.on.isNotEmpty() || auto.cron.isNotEmpty()) { "\"${w.name}\" has no schedule yet: give one" }
        return write(f, w.copy(auto = auto, updatedAt = clock())).also {
            changed("\"${w.name}\": " + (auto?.let { a -> (if (a.on.isNotEmpty()) "runs on ${a.on}" else "runs at \"${a.cron}\"") + if (a.enabled) "" else " (off)" } ?: "no schedule"))
        }
    }

    /** The Javs (uuids) that run it; empty = any. */
    /** On / off (owner): an off workflow isn't listed to the brains, can't run and never runs by itself. */
    @Synchronized fun enable(name: String, on: Boolean): Workflow {
        val (f, w) = need(name)
        return write(f, w.copy(disabled = !on, updatedAt = clock())).also { changed("\"${w.name}\": switched ${if (on) "on" else "off"}") }
    }

    @Synchronized fun devices(name: String, uuids: List<String>): Workflow {
        val (f, w) = need(name)
        val list = uuids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return write(f, w.copy(devices = list, updatedAt = clock())).also { changed("\"${w.name}\": runs on " + if (list.isEmpty()) "any Jav" else "${list.size} Jav(s)") }
    }

    @Synchronized fun addStep(name: String, step: Step, at: Int? = null): Workflow {
        val (f, w) = need(name)
        val i = ((at ?: (w.steps.size + 1)) - 1).coerceIn(0, w.steps.size)
        return write(f, w.copy(steps = w.steps.toMutableList().apply { add(i, step) }, updatedAt = clock())).also { changed("\"${w.name}\": step ${i + 1} added") }
    }

    @Synchronized fun changeStep(name: String, number: Int, step: Step): Workflow {
        val (f, w) = need(name)
        require(number in 1..w.steps.size) { "\"${w.name}\" has steps 1 to ${w.steps.size}" }
        return write(f, w.copy(steps = w.steps.toMutableList().apply { set(number - 1, step) }, updatedAt = clock())).also { changed("\"${w.name}\": step $number changed") }
    }

    @Synchronized fun removeStep(name: String, number: Int): Workflow {
        val (f, w) = need(name)
        require(number in 1..w.steps.size) { "\"${w.name}\" has steps 1 to ${w.steps.size}" }
        return write(f, w.copy(steps = w.steps.toMutableList().apply { removeAt(number - 1) }, updatedAt = clock())).also { changed("\"${w.name}\": step $number removed") }
    }

    @Synchronized fun moveStep(name: String, from: Int, to: Int): Workflow {
        val (f, w) = need(name)
        require(from in 1..w.steps.size && to in 1..w.steps.size) { "\"${w.name}\" has steps 1 to ${w.steps.size}" }
        val steps = w.steps.toMutableList().apply { add(to - 1, removeAt(from - 1)) }
        return write(f, w.copy(steps = steps, updatedAt = clock())).also { changed("\"${w.name}\": step $from moved to $to") }
    }

    @Synchronized fun rename(name: String, to: String): Workflow {
        val (f, w) = need(name)
        val n = cleanName(to)
        entryExact(n)?.let { require(it.first == f) { "there's already a workflow called \"${it.second.name}\"" } }
        return write(f, w.copy(name = n, updatedAt = clock())).also { changed("renamed \"${w.name}\" to \"$n\"") }
    }

    @Synchronized fun duplicate(name: String, to: String? = null): Workflow {
        val (_, w) = need(name)
        val n = to?.takeIf { it.isNotBlank() }?.let(::cleanName) ?: generateSequence(2) { it + 1 }
            .map { if (it == 2) "${w.name} copy" else "${w.name} copy $it" }.first { entryExact(it) == null }
        require(entryExact(n) == null) { "there's already a workflow called \"${entryExact(n)!!.second.name}\"" }
        // The copy keeps its Javs and schedule, switched off (it would run twice otherwise).
        return write(null, Workflow(n, w.steps, clock(), w.devices, w.auto?.copy(enabled = false))).also { changed("duplicated \"${w.name}\" as \"$n\"") }
    }

    @Synchronized fun delete(name: String): Workflow {
        val (f, w) = need(name)
        f.delete(); stamp = null
        changed("deleted \"${w.name}\"")
        return w
    }

    /** The file's text: what export writes (the same as data_workflows/<name>.json). */
    fun toJson(w: Workflow): String = json.encodeToString(Workflow.serializer(), w)

    // ---- files

    private fun need(name: String) = entry(name) ?: throw IllegalArgumentException(
        "no workflow called \"$name\"" + all().takeIf { it.isNotEmpty() }?.let { " (there are: ${it.joinToString { w -> w.name }})" }.orEmpty())

    private fun entryExact(name: String) = load().firstOrNull { it.second.name.equals(name.trim(), true) }

    /** [loose] (run, get): the name may also come with extra words ("wake pc please"). Changes take the name or a part
     *  of it only (owner's log: a second "delete Wake PC2" would have matched "Wake PC", as "wakepc2" holds "wakepc"). */
    private fun entry(name: String, loose: Boolean = false): Pair<File, Workflow>? {
        val q = name.trim().removePrefix("workflow ").removeSuffix(" workflow").trim()
        if (q.isEmpty()) return null
        entryExact(q)?.let { return it }
        fun norm(s: String) = jav.dcm.SearchText.key(s)   // case, spaces, symbols, accents, "&" / "and" don't matter (owner)
        val close = load().filter { norm(it.second.name).contains(norm(q)) || (loose && norm(q).contains(norm(it.second.name))) }
        return close.singleOrNull()
    }

    private fun load(): List<Pair<File, Workflow>> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
        val now = files.joinToString("|") { "${it.name}:${it.lastModified()}:${it.length()}" }
        if (now == stamp) return cache
        cache = files.mapNotNull { f ->
            runCatching { f to json.decodeFromString(Workflow.serializer(), f.readText()).let { w -> if (w.name.isBlank()) w.copy(name = f.nameWithoutExtension) else w } }
                .onFailure { changed("can't read ${f.name}: ${it.message}") }.getOrNull()
        }
        stamp = now
        return cache
    }

    private fun write(old: File?, w: Workflow): Workflow {
        val target = File(dir, fileName(w.name))
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(json.encodeToString(Workflow.serializer(), w) + "\n")
        java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        if (old != null && old.canonicalFile != target.canonicalFile) old.delete()
        stamp = null
        return w
    }

    companion object {
        /** Five cron fields: digits, names, * , - / only (the brain checks the rest). */
        val TRIGGERS = setOf("", "start", "return")
        val CRON = Regex("""^\s*[\w*,/-]+(\s+[\w*,/-]+){4}\s*$""")

        fun cleanName(name: String): String {
            val n = name.replace(Regex("""[\r\n\t]"""), " ").replace(Regex("""\s+"""), " ").trim()
                .removeSuffix(" workflow").removePrefix("workflow ").trim()
            require(n.isNotEmpty()) { "a workflow needs a name" }
            require(n.length <= 80) { "a name of at most 80 characters" }
            return n
        }

        /** "Morning routine" → "morning-routine.json" (letters and digits of any language kept). */
        fun fileName(name: String): String =
            name.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').ifEmpty { "workflow" } + ".json"
    }
}
