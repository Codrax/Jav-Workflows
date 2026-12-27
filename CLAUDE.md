# Jav-Workflows

Part of **Jav** ("YOU-DEVICE"). The owner's workflows: named, step-by-step routines ("run workflow morning"), kept for every
brain. Architecture: `../CLAUDE.md`. Actions: **PROTOCOL.md**. Built like Jav-Knowledge (owner: "a new server like knowledge").

## Layout
```
service/src/main/kotlin/jav/workflows/
  WorkflowStore.kt         data_workflows/<name>.json, one per workflow (hand-editable, re-read when changed); Step, Workflow
  WorkflowCapability.kt    the `workflows` capability (list, get, run, create, set, *_step, rename, duplicate, delete, export, import)
  WorkflowsDebugScreen.kt  debug UI (DebugTabs from Jav-DCM)
  Main.kt                  CLI: --dir, --proxy <url>, --listen, --name, --pairing, --update, --version (+ --debug-ui in dev)
```
Depends on `../Jav-DCM` (includeBuild): it links to the proxy like a device (DcmEngine, platform `workflows`).

## Commands
```bash
./gradlew :service:test   |   ./gradlew :service:runDebug
```

## Decisions
- Files in the folder it runs from (owner, like the proxy and the knowledge server): workflows.conf, workflows-tls.p12,
  data_workflows/ (+ workflow-changes.log). All private: gitignored, never commit.
- A step (owner): `text` (natural words), `action` (machine: action + device + args; device "" = the one the owner asks
  on), or `if` (`if` condition + `then`, both words). Order matters; the brain carries them out (Jav-Brain: workflows.run).
- Names are unique ignoring case; lookups take a close name when only one workflow matches.
- Javy's Workflows screen edits them with workflows.set; the brain uses the rest (owner: run, create, modify, rename,
  duplicate, delete, export by voice). Export returns the file's text; the brain saves it on a device.
  Import takes a file's text (the brain reads the file on a device; Javy's Import button picks one).
- A full save (`set`) keeps a step sent back as the line it was shown as ("run media.key {key: pause} on PC") as that
  step (owner: the brain's whole rewrites turned every device action into words).
- Auto-run (owner): `auto {cron, enabled}` + `devices` (uuids of the Javs that run it, by hand or schedule; empty = any by
  hand, none by schedule); the brains check every minute (Jav-Brain `Cron`, `Supervisor` schedule tick).
- Release (like Jav-DCM / Jav-Knowledge): `:service:createDistributable`, tar as `jav-workflows-<v>-linux-x64.tar.gz`,
  `gh release create v<v>` (owner's OK each time). `JAV_VERSION` in service/build.gradle.kts.
- **On / off** (owner, 2026-12-27: "if I disable them they are invisible to Jav and they won't auto run"): `Workflow.disabled`,
  `workflows.enable {name, enabled}`. Off ones aren't in `list` / `get` unless `all: true` (Javy), `run` refuses them (no such
  workflow), so the brains never see them and the schedule check (which reads `list`) never runs them.
