package jav.workflows

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jav.dcm.DcmEngine
import jav.dcm.LogLevel
import jav.dcm.debugui.DebugTabs

private val Ok = Color(0xFF3DDC84)
private val Off = Color(0xFF7A8290)
private val Warn = Color(0xFFFFB300)
private val Bad = Color(0xFFFF5370)

/** Realtime debug view: link to the proxy, every workflow and its steps, the log. Editing is Javy's job. */
@Composable
fun WorkflowsDebugScreen(engine: DcmEngine, store: WorkflowStore) {
    val link by engine.linkState.collectAsState()
    val config by engine.config.collectAsState()
    val actions by engine.actions.collectAsState()
    val log by engine.log.collectAsState()
    // Re-read on every action (and the files are re-read when they change by hand).
    val flows = remember(actions.size, log.size) { store.all() }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            DebugTabs(
                dashboard = {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(14.dp).clip(CircleShape).background(if (link.connected) Ok else Off))
                                    Spacer(Modifier.width(10.dp))
                                    Text(if (link.connected) "LINKED TO THE PROXY" else "NOT LINKED", color = if (link.connected) Ok else Off,
                                        fontWeight = FontWeight.Bold, fontSize = 20.sp)
                                }
                                Kv("proxy", link.remote ?: link.dialing ?: config.proxyUrl())
                                link.lastError?.takeIf { !link.connected }?.let { Kv("last error", it, Bad) }
                                Kv("workflows", "${flows.size}")
                                Kv("runs", "${actions.count { it.action == "workflows.get" }} reads by brains")
                            }
                        }
                    }
                    if (flows.isEmpty()) item { Text("None yet. Make one in Javy (Customize → Workflows) or say \"Jav, make a workflow …\".", color = Color.Gray, fontSize = 13.sp) }
                    items(flows) { w ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(w.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                    TextButton(onClick = { runCatching { store.delete(w.name) } }) { Text("Delete", color = Bad, fontSize = 12.sp) }
                                }
                                w.steps.forEachIndexed { i, s -> Text("${i + 1}. ${s.describe()}", fontSize = 13.sp) }
                            }
                        }
                    }
                },
                settings = {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("This server on the proxy", style = MaterialTheme.typography.titleSmall)
                                Kv("name", config.name)
                                Kv("uuid", config.uuid)
                                Kv("dials", config.proxyUrl().ifBlank { "off" })
                                Kv("listens", if (config.listenPort == 0) "off" else "${config.listenHost}:${config.listenPort}")
                                Spacer(Modifier.heightIn(6.dp))
                                Text("Add to the proxy's cap.conf:", fontSize = 12.sp, color = Color.Gray)
                                SelectionContainer { Text(config.proxyEntry(), fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                            }
                        }
                    }
                },
                logs = {
                    items(log.asReversed().take(400)) { e ->
                        val color = when (e.level) { LogLevel.DEBUG -> Color.Gray; LogLevel.INFO -> Color.White; LogLevel.WARN -> Warn; LogLevel.ERROR -> Bad }
                        Text("${hms(e.time)}  ${e.message}", color = color, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                },
            )
        }
    }
}

@Composable
private fun Kv(k: String, v: String, color: Color = Color.Unspecified) {
    Row {
        Text(k, Modifier.width(80.dp), fontSize = 12.sp, color = Color.Gray)
        Text(v, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = color)
    }
}

private fun hms(t: Long): String {
    val d = t % 86_400_000
    fun p(n: Long) = n.toString().padStart(2, '0')
    return "${p(d / 3_600_000)}:${p(d / 60_000 % 60)}:${p(d / 1000 % 60)} UTC"
}
