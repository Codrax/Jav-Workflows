package jav.workflows

import jav.dcm.ActionException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkflowStoreTest {
    private fun tmp() = kotlin.io.path.createTempDirectory("wf").toFile()

    @Test fun createRenameDuplicateDelete() {
        val d = tmp()
        val s = WorkflowStore(d)
        s.create("Morning routine", listOf(Step(text = "Pause the music"), Step("action", action = "media.key", args = mapOf("key" to "play"))))
        assertTrue(File(d, "morning-routine.json").exists())
        assertEquals("Morning routine", s.find("morning")!!.name, "a close name finds it")
        assertFailsWith<IllegalArgumentException> { s.create("morning ROUTINE", emptyList()) }
        s.rename("morning", "Wake up")
        assertTrue(!File(d, "morning-routine.json").exists() && File(d, "wake-up.json").exists())
        assertEquals("Wake up copy", s.duplicate("Wake up").name)
        assertEquals("Wake up copy 3", s.duplicate("Wake up").name)
        assertEquals(2, s.find("Wake up copy")!!.steps.size)
        s.delete("Wake up copy 3")
        assertEquals(listOf("Wake up", "Wake up copy"), s.all().map { it.name })
        assertNull(s.find("wake"), "two match: none")
    }

    @Test fun scheduleAndDevices() {
        val s = WorkflowStore(tmp())
        s.create("Morning", listOf(Step(text = "Say good morning")))
        s.schedule("Morning", "0 8 * * 1-5", null)
        s.devices("Morning", listOf("u-pc", "u-phone"))
        s.addStep("Morning", Step(text = "Read the weather"))
        s.set("Morning", listOf(Step(text = "Only this")))
        val w = s.find("Morning")!!
        assertEquals(AutoRun("0 8 * * 1-5", true), w.auto, "set and step edits keep the schedule")
        assertEquals(listOf("u-pc", "u-phone"), w.devices)
        s.schedule("Morning", "", false)
        assertEquals(AutoRun("0 8 * * 1-5", false), s.find("Morning")!!.auto, "off keeps the time")
        assertFailsWith<IllegalArgumentException> { s.schedule("Morning", "every day", true) }
        assertEquals(false, s.duplicate("Morning").auto?.enabled, "a copy starts switched off")
        val list = runBlocking { WorkflowCapability(s).actions.getValue("list")(JsonObject(emptyMap())) }
        val first = list["workflows"]!!.jsonArray.first() as JsonObject
        assertEquals(JsonPrimitive("0 8 * * 1-5"), (first["auto"] as JsonObject)["cron"])
        assertEquals(AutoRun("", true, "return"), s.schedule("Morning", "", null, "return").auto, "a trigger instead of a time")
        assertEquals(AutoRun("0 7 * * *", true, ""), s.schedule("Morning", "0 7 * * *", null).auto, "a time again")
        assertFailsWith<IllegalArgumentException> { s.schedule("Morning", "", true, "lunch") }
    }

    @Test fun steps() {
        val s = WorkflowStore(tmp())
        s.create("A", listOf(Step(text = "one"), Step(text = "two"), Step(text = "three")))
        assertEquals(listOf("three", "one", "two"), s.moveStep("A", 3, 1).steps.map { it.text })
        assertEquals(listOf("three", "x", "one", "two"), s.addStep("A", Step(text = "x"), 2).steps.map { it.text })
        assertEquals(listOf("three", "one", "two"), s.removeStep("A", 2).steps.map { it.text })
        assertFailsWith<IllegalArgumentException> { s.removeStep("A", 9) }
    }

    // Owner: changing a workflow through the brain turned its device actions into words. A full save that sends a step
    // back as the line it was shown keeps the step.
    @Test fun setKeepsActionSteps() {
        val s = WorkflowStore(tmp())
        val play = Step("action", action = "media.key", device = "PC", args = mapOf("key" to "play"))
        s.create("Music", listOf(Step(text = "Lock the screen"), play))
        val w = s.set("Music", listOf(Step(text = "Check the volume"), Step(text = "2. ${play.describe()}"), Step(text = "Lock the screen")))
        assertEquals(listOf("text", "action", "text"), w.steps.map { it.type })
        assertEquals(play, w.steps[1])
    }

    @Test fun changesNeedTheName() {
        val s = WorkflowStore(tmp())
        s.create("Wake PC", listOf(Step(text = "a")))
        assertFailsWith<IllegalArgumentException> { s.delete("Wake PC2") }
        assertEquals("Wake PC", s.find("run wake pc please")!!.name, "run / get still take extra words")
        assertEquals("Wake PC", s.delete("wake").name)
        assertTrue(s.all().isEmpty(), "the last one is gone at once (owner)")
        assertNull(s.find("Wake PC"))
    }

    @Test fun handEditsAreRead() {
        val d = tmp()
        val s = WorkflowStore(d)
        File(d, "evening.json").writeText("""{"name":"Evening","steps":[{"text":"Dim the lights"},{"type":"if","if":"the PC is on","then":"put it to sleep"}]}""")
        val w = s.find("evening")!!
        assertEquals("IF the PC is on THEN put it to sleep", w.steps[1].describe())
    }

    @Test fun capability() = runBlocking {
        val cap = WorkflowCapability(WorkflowStore(tmp()))
        suspend fun call(a: String, args: JsonObject) = cap.actions.getValue(a)(args)
        // Steps as lines of text, and a typed step written as a JSON string (models do that).
        val made = call("create", buildJsonObject { put("name", "Focus"); put("steps", "1. Mute notifications\n2. Play focus music") })
        assertEquals(2, made["steps"]!!.jsonArray.size)
        call("add_step", buildJsonObject { put("name", "focus"); put("step", """{"type":"action","action":"media.key","args":{"key":"pause"}}""") })
        val got = call("get", buildJsonObject { put("name", "Focus") })
        assertEquals("3. run media.key {key: pause} on the device the owner is talking on", got["lines"]!!.jsonArray[2].jsonPrimitive.content)
        val ex = call("export", buildJsonObject { put("name", "Focus") })
        assertEquals("focus.json", ex["file"]!!.jsonPrimitive.content)
        assertTrue(ex["text"]!!.jsonPrimitive.content.contains("Mute notifications"))
        assertFailsWith<ActionException> { call("get", buildJsonObject { put("name", "nope") }) }
        assertFailsWith<ActionException> { call("add_step", buildJsonObject { put("name", "Focus"); put("step", buildJsonObject { put("type", "if"); put("if", "x") }) }) }
        // Import (owner): the exported text comes back as a new workflow; the taken name gets " (imported)".
        val imp = call("import", buildJsonObject { put("text", ex["text"]!!.jsonPrimitive.content) })
        assertEquals("Focus (imported)", imp["name"]!!.jsonPrimitive.content)
        assertEquals(3, imp["steps"]!!.jsonArray.size)
        assertEquals("Focus (imported 2)", call("import", buildJsonObject { put("text", ex["text"]!!.jsonPrimitive.content) })["name"]!!.jsonPrimitive.content)
        assertEquals("Lines", call("import", buildJsonObject { put("text", "Lock the screen\nPlay music"); put("name", "Lines") })["name"]!!.jsonPrimitive.content)
        val list = call("list", JsonObject(emptyMap()))["workflows"] as JsonArray
        assertEquals("Focus", (list[0] as JsonObject)["name"]!!.jsonPrimitive.content)
    }
}
