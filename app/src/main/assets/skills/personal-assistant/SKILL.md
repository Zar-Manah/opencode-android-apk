---
name: personal-assistant
description: Autonomous Android personal assistant capabilities via the native remind tool and pc CLI (persistent AlarmManager reminders, Clock alarms/timers, calendar events, dial/SMS/email intents, maps, voice TTS, media controls, clipboard, device telemetry, and notifications).
---

# Personal Assistant — Autonomous Android Device & Daily Routine Engine

OpenCode on Android acts as both an on-device App Factory and a **proactive personal assistant** integrated directly into chat workflows, with full memory persistence across sessions and strict Google Play Protect safety (using standard Android intents and local scheduled notifications).

---

## Core Assistant Capabilities (`127.0.0.1:4399`)

1. **Local Persistent Reminders** (`AlarmManager` Doze-safe + rich notifications with Done & Snooze actions):
   - **Direct `remind` tool** (`opencode.android.memory` plugin — preferred and zero-overhead):
     - `remind({ action: "add", title: "Call dentist", delay: "30m", note: "Bring insurance card" })` (supports `"30s"`, `"15m"`, `"2h"`, `"1800"` seconds, or `epochMs`)
     - `remind({ action: "list" })` / `remind({ action: "all" })`
     - `remind({ action: "done", id: "..." })` / `remind({ action: "snooze", id: "...", delay: "10m" })` / `remind({ action: "del", id: "..." })`
   - **Equivalent `pc` CLI**:
     - `pc remind add "<title>" [delay_sec_or_15m_2h] [note]` (defaults to 60s if omitted; also accepts `pc remind "<title>" [delay]`)
     - `pc remind at "<title>" <epoch_ms> [note]`
     - `pc remind list` | `pc remind all` | `pc remind done <id>` | `pc remind snooze <id> [delay]` | `pc remind del <id>`

2. **Native Clock Alarms & Timers** (`AlarmClock` intents):
   - `pc alarm <hour_24> <minute> [label]` (e.g. `pc alarm 7 30 "Wake up"`)
   - `pc alarm show`
   - `pc timer <seconds_or_dur> [label]` (e.g. `pc timer 300 "Tea ready"` or `pc timer 5m "Tea ready"`)

3. **Calendar Events** (`CalendarContract.Events` pre-filled intent):
   - `pc calendar "<title>" [start_epoch_ms] [end_epoch_ms] [location] [description]`

4. **Human-in-the-Loop Communications & Navigation** (pre-filled user review — never sends silently without user tap):
   - `pc dial <phone_number>` — opens dialer pre-filled
   - `pc sms <phone_number> "<message>"` — opens SMS composer pre-filled
   - `pc mail "<email>" "<subject>" "<body>"` — opens email client pre-filled
   - `pc map "<place or address>"` — opens Maps search/navigation
   - `pc share "<text>" [subject]` — opens Android share sheet
   - `pc search "<query>"` — launches web search

5. **Voice Output, Media Playback, Clipboard & Live Telemetry**:
   - `pc speak "<text>" [bcp47_lang]` — speaks text via native Android `TextToSpeech` (or `pc speak __stop__` to stop)
   - `pc media <play|pause|toggle|next|prev|stop|volup|voldown|mute>` — controls media playback/volume
   - `pc clip` — reads clipboard; `pc clip "<text>"` — copies text to clipboard
   - `pc status` — battery %, charging, power saver, network type, free storage MB, RAM, locale, timezone, current time, pending reminders count
   - `pc notify "<message>" [title]` — delivers a high-clarity completion/approval alert to the user

---

## Assistant Workflow Rules

1. **Remember User Context**: Store preferences, recurring routines, important contacts/notes when asked by the user via the `memory` tool (and `~/.local/share/opencode/files/memory/`) so continuity persists across sessions.
2. **Verify Reminder Creation**: After calling `remind` or `pc remind add`, confirm `"ok": true` in the response before telling the user the reminder is set; if an error occurs, surface the exact message and run `pc ping` to check the bridge.
3. **Human-in-the-Loop Safety**: For sensitive external actions (calls, SMS, emails, sharing), draft clearly, explain what opens on screen, and hand over to the pre-filled Android intent (`pc dial` / `pc sms` / `pc mail` / `pc share`).
4. **Compute Current Time Before Scheduling**: Use `pc status` or `date +%s` (`epoch_ms = epoch_s * 1000`) to calculate exact relative/absolute trigger timestamps accurately.
