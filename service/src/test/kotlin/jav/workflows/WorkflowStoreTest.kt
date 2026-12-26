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

    @Test fun steps() {
        val s = WorkflowStore(tmp())
        s.create("A", listOf(Step(text = "one"), Step(text = "two"), Step(text = "three")))
        assertEquals(listOf("three", "one", "two"), s.moveStep("A", 3, 1).steps.map { it.text })
        assertEquals(listOf("three", "x", "one", "two"), s.addStep("A", Step(text = "x"), 2).steps.map { it.text })
        assertEquals(listOf("three", "one", "two"), s.removeStep("A", 2).steps.map { it.text })
        assertFailsWith<IllegalArgumentException> { s.removeStep("A", 9) }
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
        val list = call("list", JsonObject(emptyMap()))["workflows"] as JsonArray
        assertEquals("Focus", (list[0] as JsonObject)["name"]!!.jsonPrimitive.content)
    }
}
