package jav.workflows

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import jav.dcm.DcmConfigFile
import jav.dcm.DcmEngine
import jav.dcm.LogLevel
import jav.link.TlsIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalTime
import kotlin.system.exitProcess

private const val USAGE = """
Jav workflows: the owner's named step-by-step routines ("run workflow morning"), for every brain.
It links to the proxy (CAP) like a device and offers the "workflows" capability; brains and Javy's editor use it
through the proxy.

  --dir <folder>          where workflows.conf (+ its TLS identity) and data_workflows/ (one <name>.json per workflow,
                          workflow-changes.log) live (default: the current folder, like the proxy's cap.conf)
  --proxy <url>           the proxy to dial, e.g. https://proxy.example (port inside the URL; default on first start:
                          https://127.0.0.1:7720)
  --listen <port>         also wait for the proxy to connect here (default 0 = off)
  --name <name>           name on the proxy (default "workflows")
  --pairing               print the block for the proxy's cap.conf and exit
  --update                install the latest GitHub release over this one, then exit
  --version               print the version and exit
"""
private const val DEBUG_USAGE = """
  --debug-ui              open the realtime debug window
  --render-png <file>     after 3 s, render the debug UI offscreen to a PNG and exit
"""

fun main(args: Array<String>) {
    val opts = parseArgs(args)
    val release = System.getProperty("jav.release") == "true"
    if ("help" in opts) { println(USAGE.trimIndent() + if (release) "" else "\n" + DEBUG_USAGE.trimIndent()); return }
    val version = System.getProperty("jav.version") ?: "dev"
    if ("version" in opts) { println(version); return }
    if ("update" in opts) {
        try { jav.link.SelfUpdate.run("Codrax/Jav-Workflows", version) } catch (e: Exception) { println("Update failed: ${e.message}"); exitProcess(1) }
        return
    }
    if (release && ("debug-ui" in opts || "render-png" in opts)) { println("This is a release build: no debug window."); exitProcess(2) }

    // A service (owner): its config sits in its own folder, the workflows in data_workflows/ next to it.
    val dir = File(opts["dir"] ?: ".").canonicalFile
    val data = File(dir, "data_workflows")
    dir.mkdirs(); data.mkdirs()
    val confFile = File(dir, "workflows.conf")
    var (config, created) = DcmConfigFile.load(confFile, opts["name"] ?: "workflows")
    if (created) config = config.copy(proxyHost = "127.0.0.1", proxyPort = 7720, listenPort = 0)
    opts["name"]?.let { config = config.copy(name = it) }
    opts["listen"]?.toIntOrNull()?.let { config = config.copy(listenPort = it) }
    opts["proxy"]?.let { p ->
        config = try { config.withProxyUrl(p) } catch (e: IllegalArgumentException) { println(e.message); exitProcess(2) }
    }

    val changes = File(data, "workflow-changes.log")
    lateinit var engine: DcmEngine
    val store = WorkflowStore(data) { what ->
        runCatching { changes.appendText("${Instant.now()}\t$what\n") }
        runCatching { engine.log(LogLevel.INFO, what) }
    }
    val caps = listOf(WorkflowCapability(store))
    val changedArgs = listOf("name", "listen", "proxy").any { it in opts }
    // Rewritten when an action isn't in the file yet (owner: every action listed, commented with its default), keeping the values set.
    val listed = confFile.takeIf { it.isFile }?.readText().orEmpty()
    val missing = caps.any { c -> c.actions.keys.any { "${c.id}.$it=" !in listed } }
    if (created || changedArgs || missing) DcmConfigFile.save(confFile, config, caps, ask = true)
    if ("pairing" in opts) { print(config.proxyEntry()); return }
    val identity = TlsIdentity.loadOrCreate(File(dir, "workflows-tls.p12"), "jav-workflows ${config.uuid}")
    engine = DcmEngine(config, identity, "workflows", caps, saveConfig = { DcmConfigFile.save(confFile, it, caps, ask = true) })
    engine.askThroughClient = true   // "ask" actions are confirmed on the owner's screen by the brain (owner)
    if (created) {
        engine.log(LogLevel.INFO, "First start: made a new identity in $confFile")
        println("\nAdd this to the proxy's device list (cap.conf), or paste it in Javy's Settings → Proxy → Manage clients:\n\n" + config.proxyEntry())
    }
    engine.log(LogLevel.INFO, "Workflows in ${data.absolutePath}: ${store.all().size}")

    CoroutineScope(Dispatchers.Default).launch {
        engine.logEvents.collect { e -> if (e.level != LogLevel.DEBUG || "verbose" in opts) println("${LocalTime.now().toString().take(12)} ${e.level.name.padEnd(5)} ${e.message}") }
    }
    engine.start()
    Runtime.getRuntime().addShutdownHook(Thread { engine.close() })

    opts["render-png"]?.let { out ->
        Thread.sleep(3_000)
        val scene = androidx.compose.ui.ImageComposeScene(760, 1000, androidx.compose.ui.unit.Density(1f)) { WorkflowsDebugScreen(engine, store) }
        scene.render(0)
        val img = scene.render(1_000_000_000)
        File(out).writeBytes(img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
        println("Rendered $out")
        exitProcess(0)
    }
    if ("debug-ui" in opts) {
        application {
            Window(onCloseRequest = ::exitApplication, title = "Jav · workflows · debug", state = rememberWindowState(width = 760.dp, height = 960.dp)) {
                WorkflowsDebugScreen(engine, store)
            }
        }
        exitProcess(0)
    } else Thread.currentThread().join()
}

private fun parseArgs(args: Array<String>): Map<String, String> {
    val flags = setOf("debug-ui", "help", "update", "version", "pairing", "verbose")
    val out = mutableMapOf<String, String>()
    var i = 0
    while (i < args.size) {
        val a = args[i].removePrefix("--")
        if (a in flags || a == "h") { out[if (a == "h") "help" else a] = ""; i++ } else { out[a] = args.getOrElse(i + 1) { "" }; i += 2 }
    }
    return out
}
