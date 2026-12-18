# Awake diagnostics

Run `/efawake status` for a local summary. Run `/efawake diagnostics` to write a UTF-8 report under `logs/epicfight-awake/` in the current Minecraft instance. The command shows the relative filename. Reports stay local. The exporter keeps the ten newest matching Awake reports when cleanup succeeds. Move any report you want to keep elsewhere.

For lag, note the time, what you were doing and whether shaders were active. Send the reviewed report privately to staff. A slow frame alone cannot identify its cause. Staff may ask for a short spark profile while you reproduce a slowdown. Awake works without spark and never starts it.

For crashes, save the original crash report and relevant log excerpt before restarting. Include an earlier Awake report if available. Review the files for personal data before sharing. Forge can include the latest cached Awake snapshot. Startup crashes, native JVM or driver failures, hard freezes and power loss may leave no snapshot.

## What the recorder measures

The latest 60 completed gameplay intervals are about one second each. Average FPS uses total frames divided by elapsed gameplay time. Worst frame and stalls above 250 ms cover those intervals. A severe stall or five consecutive intervals below 20 FPS can trigger a warning. Warnings share a 30-second cooldown and the report lists up to eight. A cap of 20 FPS or less suppresses low-FPS warnings. Screens, loading overlays, pause and lost focus interrupt measurement. Recording resumes after three seconds of eligible play. Counts are session-local. No 1% low is estimated.

Set `incidentRecording=false` in `config/epicfight_awake.properties` and restart to turn off performance recording. Commands and environment information remain available. The separate advanced JFR option `diagnostics=false` stays off by default.

The report includes software versions, renderer, shader state, profile, skinning plan, selected compatibility settings, recent lifecycle state, renderer failure count, heap use and frame summaries. Some information may be unavailable. Awake excludes account details, tokens, chat, server and world identifiers, coordinates, file paths, raw exceptions and unrelated settings. It sends no diagnostics over the network. Normal Minecraft logs and crash reports can still contain personal data.

### Synthetic excerpt

```text
Epic Fight: Awake Edition diagnostics
History: 60 seconds; average FPS: 45.0; worst frame: 280.0 ms; stalls >250 ms: 1; incidents: 1
Recent incidents:
- severe frame stall at 2026-12-17T12:00:00Z
Heap used/max MiB: 2048/4096
```
