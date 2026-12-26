# Jav-Workflows protocol

The server links to the proxy as a device (Jav-DCM/PROTOCOL.md), platform `workflows`, capability `workflows`. Clients call
its actions through the proxy (`POST /clients/<uuid>/control`). Errors come back as the action's error text.

| Action | Args | Result |
|---|---|---|
| `workflows.list` | | `{workflows: [{name, steps}]}` |
| `workflows.get` | `name` | `{name, steps: [Step], lines: ["1. …"], updatedAt}` |
| `workflows.run` | `name` | as `get` (logged as a run); the brain then carries the lines out |
| `workflows.create` | `name, steps` | as `get`; fails if the name is taken |
| `workflows.set` | `name, steps` | as `get`; replaces the steps, creates it if missing (Javy's editor) |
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

The file `data_workflows/<name>.json` is `{name, steps, updatedAt}`, the same as export's text.
