# Jav-Workflows protocol

The server links to the proxy as a device (Jav-DCM/PROTOCOL.md), platform `workflows`, capability `workflows`. Clients call
its actions through the proxy (`POST /clients/<uuid>/control`). Errors come back as the action's error text.

| Action | Args | Result |
|---|---|---|
| `workflows.list` | | `{workflows: [{name, steps, devices, auto?}]}` |
| `workflows.get` | `name` | `{name, steps: [Step], lines: ["1. …"], updatedAt, devices, auto?}` |
| `workflows.run` | `name` | as `get` (logged as a run); the brain then carries the lines out |
| `workflows.enable` | `name, enabled` | switched off (`enabled: false`): left out of `list` / `get` unless `all: true`, `run` refuses it, never runs by itself |
| `workflows.create` | `name, steps` | as `get`; fails if the name is taken |
| `workflows.set` | `name, steps, devices?, auto?` | as `get`; replaces the steps (and devices / auto when given), creates it if missing (Javy's editor) |
| `workflows.schedule` | `name, cron, enabled?, on?` | as `get`; `cron` = five fields ("0 8 * * 1-5"), or `on` = `start` (when the Jav starts) / `return` (when the owner is back after a while); `""` alone removes it, `""` + enabled switches the one it has |
| `workflows.devices` | `name, devices` (uuids: a list or "a, b"; empty = any) | as `get` |
| `workflows.add_step` | `name, step, at?` | as `get` (`at` 1-based, default: the end) |
| `workflows.change_step` | `name, number, step` | as `get` |
| `workflows.remove_step` | `name, number` | as `get` |
| `workflows.move_step` | `name, from, to` | as `get` |
| `workflows.rename` | `name, to` | as `get` |
| `workflows.duplicate` | `name, to?` | as `get` (default name "<name> copy", then "copy 2"…) |
| `workflows.delete` | `name` | `{deleted}` |
| `workflows.export` | `name` | `{name, file, text}`: the JSON file's text |
| `workflows.import` | `text` (an exported file's text, or steps one per line), `name`? | the new workflow; a taken name gets " (imported)", " (imported 2)" … |

`steps`: a JSON list (or a string holding one), or lines of text ("1. Pause the music\n2. …"). A `step`:
- a string → `{"type": "text", "text": …}`
- `{"type": "action", "action": "media.key", "device": "", "args": {"key": "pause"}}` (device "" = the one the owner asks on)
- `{"type": "if", "if": "the PC is locked", "then": "skip the next step"}`

The file `data_workflows/<name>.json` is `{name, steps, updatedAt, devices?, auto?}`, the same as export's text.

- `devices`: proxy uuids of the Javs that run it (owner). Empty = any Jav by hand, and none by its schedule. A Jav not in
  the list says so instead of running it.
- `auto`: `{cron, enabled, on}` (`on` "start" / "return" instead of a time). Each brain checks the schedules every minute (local time) and runs the due ones that list
  its own uuid. The brain turns the owner's words into the cron ("every weekday at 8") and says it back in words.
  A duplicate keeps the schedule, switched off.
