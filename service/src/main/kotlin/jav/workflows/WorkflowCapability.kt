package jav.workflows

import jav.dcm.ActionException
import jav.dcm.Capability
import jav.dcm.act
import jav.dcm.result
import jav.dcm.str
import jav.dcm.strOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * What the proxy (and through it the brains and Javy's editor) can ask (PROTOCOL.md):
 *   workflows.list                          → names and step counts
 *   workflows.get {name}                    → one workflow: its steps as data and as lines ("lines") for the brain
 *   workflows.run {name}                    → the same, logged as a run: the brain then does the lines in order
 *   workflows.create {name, steps}          → steps: a JSON list (strings = text steps, objects = typed steps) or lines of text
 *   workflows.set {name, steps}             → replace all steps (creates it if missing; the app's editor)
 *   workflows.add_step {name, step, at?}    → one step, at a 1-based position (default: the end)
 *   workflows.change_step {name, number, step}
 *   workflows.remove_step {name, number}
 *   workflows.move_step {name, from, to}
 *   workflows.rename {name, to}
 *   workflows.duplicate {name, to?}         → "<name> copy" when no new name is given
 *   workflows.delete {name}
 *   workflows.export {name}                 → {file name, text}: the brain saves it with filesystem.create on a device
 *   workflows.schedule {name, cron, enabled?, on?} → runs by itself at the cron time ("" = no schedule), or on "start" (the
 *                                           Jav starts) / "return" (the owner is back after a while); enabled false = kept, off
 *   workflows.devices {name, devices}       → the Javs (uuids) that run it; empty = any
 * Every workflow carries `devices` and `auto` {cron, enabled}: the brains check the schedules every minute.
 */
class WorkflowCapability(private val store: WorkflowStore) :
    Capability("workflows", "Workflows", "The owner's named step-by-step routines, run by Jav on request") {
    private val json = Json { encodeDefaults = false }

    private fun extras(w: Workflow): List<Pair<String, Any?>> = listOf(
        "devices" to w.devices,
        "auto" to w.auto?.let { a -> result("cron" to a.cron, "enabled" to a.enabled, "on" to a.on) },
        "disabled" to w.disabled.takeIf { it },
    )
    private fun summary(w: Workflow): JsonObject = result(*(listOf<Pair<String, Any?>>("name" to w.name, "steps" to w.steps.size) + extras(w)).toTypedArray())
    private fun full(w: Workflow): JsonObject = result(*(listOf<Pair<String, Any?>>(
        "name" to w.name,
        "steps" to json.encodeToJsonElement(w.steps),
        "lines" to w.steps.mapIndexed { i, s -> "${i + 1}. ${s.describe()}" },
        "updatedAt" to w.updatedAt,
    ) + extras(w)).toTypedArray())

    /** A list of uuids: a JSON list, or one string with commas. */
    private fun uuids(e: JsonElement?): List<String> = when (e) {
        null -> emptyList()
        is JsonArray -> e.mapNotNull { (it as? JsonPrimitive)?.content }
        is JsonPrimitive -> e.content.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() && it.lowercase() !in setOf("any", "all", "none") }
        else -> emptyList()
    }

    private fun <T> guard(f: () -> T): T = try { f() } catch (e: IllegalArgumentException) { throw ActionException(e.message ?: "bad request") }

    override val actions = mapOf(
        // Switched-off workflows are invisible to the brains (owner): only `all: true` (Javy's Workflows page) lists or gets them.
        "list" to act { a -> result("workflows" to store.all().filter { !it.disabled || a.strOrNull("all") == "true" }.map(::summary)) },
        "get" to act { a ->
            val n = a.str("name")
            full(store.find(n)?.takeIf { !it.disabled || a.strOrNull("all") == "true" } ?: throw ActionException("no workflow called \"$n\"" + names()))
        },
        "enable" to act { a -> guard { full(store.enable(a.str("name"), a.strOrNull("enabled")?.lowercase() !in setOf("false", "off", "no", "0"))) } },
        "run" to act { a ->
            val n = a.str("name")
            val w = store.find(n)?.takeIf { !it.disabled } ?: throw ActionException("no workflow called \"$n\"" + names())
            if (w.steps.isEmpty()) throw ActionException("\"${w.name}\" has no steps yet")
            store.changed("run \"${w.name}\"")
            full(w)
        },
        "create" to act { a -> guard { full(store.create(a.str("name"), steps(a["steps"]))) } },
        "set" to act { a -> guard {
            val auto = (a["auto"] as? JsonObject)?.let { o ->
                AutoRun((o["cron"] as? JsonPrimitive)?.content?.trim().orEmpty(), (o["enabled"] as? JsonPrimitive)?.content == "true",
                    (o["on"] as? JsonPrimitive)?.content?.trim()?.lowercase().orEmpty())
                    .also { r -> require(r.cron.isEmpty() || WorkflowStore.CRON.matches(r.cron)) { "not a schedule: \"${r.cron}\"" }
                        require(r.on in WorkflowStore.TRIGGERS) { "on: start, return or nothing" } }
            }
            full(store.set(a.str("name"), steps(a["steps"]), a["devices"]?.let(::uuids), auto))
        } },
        "schedule" to act { a -> guard {
            val on = (a["enabled"] as? JsonPrimitive)?.content?.trim()?.lowercase()?.let { it == "true" || it == "on" || it == "yes" }
            full(store.schedule(a.str("name"), a.strOrNull("cron").orEmpty(), on, a.strOrNull("on")))
        } },
        "devices" to act { a -> guard { full(store.devices(a.str("name"), uuids(a["devices"]))) } },
        "add_step" to act { a -> guard { full(store.addStep(a.str("name"), step(a["step"]), a.int("at"))) } },
        "change_step" to act { a -> guard { full(store.changeStep(a.str("name"), a.need("number"), step(a["step"]))) } },
        "remove_step" to act { a -> guard { full(store.removeStep(a.str("name"), a.need("number"))) } },
        "move_step" to act { a -> guard { full(store.moveStep(a.str("name"), a.need("from"), a.need("to"))) } },
        "rename" to act { a -> guard { full(store.rename(a.str("name"), a.str("to"))) } },
        "duplicate" to act { a -> guard { full(store.duplicate(a.str("name"), a.strOrNull("to"))) } },
        "delete" to act { a -> guard { result("deleted" to store.delete(a.str("name")).name) } },
        // An exported file's text (or plain lines with a name): a new workflow; a taken name gets " (imported)".
        "import" to act { a -> guard {
            val text = a.str("text").trim()
            val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            val given = a.strOrNull("name")?.trim().orEmpty()
            val name = given.ifEmpty { (obj?.get("name") as? JsonPrimitive)?.content?.trim().orEmpty() }
                .ifEmpty { throw ActionException("the file has no workflow name: give one") }
            val steps = if (obj != null) steps(obj["steps"] ?: throw ActionException("not a workflow file: no steps")) else steps(JsonPrimitive(text))
            var n = name; var i = 0
            while (store.find(n)?.name?.equals(n, true) == true) { i++; n = if (i == 1) "$name (imported)" else "$name (imported $i)" }
            full(store.create(n, steps))
        } },
        "export" to act { a ->
            val n = a.str("name")
            val w = store.find(n) ?: throw ActionException("no workflow called \"$n\"" + names())
            result("name" to w.name, "file" to WorkflowStore.fileName(w.name), "text" to store.toJson(w) + "\n")
        },
    )

    private fun names() = store.all().filter { !it.disabled }.takeIf { it.isNotEmpty() }?.let { " (there are: ${it.joinToString { w -> w.name }})" }.orEmpty()

    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.content.trim().toIntOrNull() }
    private fun JsonObject.need(k: String): Int = int(k) ?: throw ActionException("missing number \"$k\"")

    companion object {
        /** A step: a JSON object, a JSON string, or text that holds JSON (models write it either way). */
        fun step(e: JsonElement?): Step {
            e ?: throw ActionException("missing argument \"step\"")
            val parsed = (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.startsWith("{") }
                ?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: e
            return try { Step.from(parsed) } catch (x: IllegalArgumentException) { throw ActionException(x.message ?: "bad step") }
        }

        /** Steps: a JSON list, a string holding one, or lines of text ("1. Pause the music\n2. …"). */
        fun steps(e: JsonElement?): List<Step> {
            e ?: return emptyList()
            val list: List<JsonElement> = when {
                e is JsonArray -> e
                e is JsonPrimitive -> {
                    val t = e.content.trim()
                    if (t.startsWith("[")) (runCatching { Json.parseToJsonElement(t) }.getOrNull() as? JsonArray) ?: throw ActionException("steps: not a JSON list")
                    else t.lines().map { it.trim().replace(Regex("""^(\d+[.)]|[-*•])\s*"""), "") }.filter { it.isNotEmpty() }.map(::JsonPrimitive)
                }
                else -> listOf(e)
            }
            return list.map(::step)
        }
    }
}
