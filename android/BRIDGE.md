# Android bridge

The contract between the Android app's Kotlin UI and Heeler's Swift core.
Kotlin sends commands as JSON and terminal input as bytes. Swift sends replies,
snapshots and events as JSON and terminal output as bytes. Protocol version 1.

| Piece | Where |
| --- | --- |
| Kotlin package | `dev.heeler.android` |
| JNI class | `dev.heeler.android.core.HeelerCore`, a Kotlin `object` |
| Shared library | `libheelerandroid.so`, built by `android/scripts/build-jni.sh` into `android/.work/jniLibs/arm64-v8a/` with `libc++_shared.so` and `libtailscale.so` |
| Swift side | `Packages/HeelerKit/Sources/HeelerAndroid` (protocol core, runs on Linux too) and its `JNIBridge.swift` (Android only) |
| C side | `Packages/HeelerKit/Sources/CHeelerAndroid` (`jni.h`, the main-queue Looper hook, stdout and stderr to logcat) |
| Tests | `Packages/HeelerKit/Tests/HeelerAndroidTests`, run by `android/scripts/test-bridge.sh` against the test host below |

## Kotlin declarations

```kotlin
package dev.heeler.android.core

interface HeelerListener {
    /** One JSON object. Called on the main thread. */
    fun onEvent(json: String)
    /** Raw output of terminal [terminal]. Called on the main thread. */
    fun onTerminalOutput(terminal: Int, bytes: ByteArray)
    /** Compact UTF-8 JSON delta for live streaming in chat [chat]. Called on the main thread. */
    fun onChatDelta(chat: Int, bytes: ByteArray)
}

object HeelerCore {
    init {
        System.loadLibrary("c++_shared")
        System.loadLibrary("tailscale")
        System.loadLibrary("heelerandroid")
    }
    /** Call on the main thread. Returns 0, or a negative code (see Start). */
    external fun start(configJson: String, listener: HeelerListener): Int
    /** One command (see Commands). Any thread. */
    external fun send(commandJson: String)
    /** Keyboard bytes for an open terminal. Any thread; order is kept. */
    external fun terminalInput(terminal: Int, bytes: ByteArray)
    /** The terminal's grid size in cells. Any thread. */
    external fun terminalResize(terminal: Int, columns: Int, rows: Int)
}
```

The method names and signatures are fixed: Swift looks up `onEvent(Ljava/lang/String;)V`,
`onTerminalOutput(I[B)V` and `onChatDelta(I[B)V` on the listener's class, and exports
`Java_dev_heeler_android_core_HeelerCore_start`, `..._send`, `..._terminalInput`
and `..._terminalResize`. Keep the listener's class and these members from R8
(`-keep class * implements dev.heeler.android.core.HeelerListener { *; }`).

### Live chat deltas (`onChatDelta`)

During active `herdr-core` generation while Chat is visible, Swift streams compact
UTF-8 JSON deltas over `onChatDelta(chat, bytes)` instead of re-emitting full
`chat` snapshots:

```json
{"op":"replace|append|handoff|clear","rowId":"streaming:1:0","handoffTo":"entry-id","seq":42,"text":"...","phase":"thinking|streaming|settling"}
```

Android merges `chat` snapshots (carrying `isFromCache: Boolean` and raw `markdown`
on `assistant`, `plan`, and blocked `plan` pieces instead of pre-parsed `blocks`)
with `onChatDelta` through a serialized per-chat reducer. Non-`chat` events remain
synchronous on the main thread.

## Start

Call `start` on the main thread before any other call. A later call, for
example from an activity that was created again, keeps the running core,
replaces the listener, and sends the new listener `ready` and every current
snapshot. Pass the same configuration each time.

```json
{"protocol": 1, "filesDir": "/data/user/0/dev.heeler.android/files",
 "cacheDir": "/data/user/0/dev.heeler.android/cache",
 "secretKey": "<base64 of 32 random bytes>",
 "resourcesDir": "/data/user/0/dev.heeler.android/no_backup/resources",
 "locale": "zh-Hans"}
```

- `filesDir` is `Context.filesDir`. Swift keeps its settings, the Host catalog
  and pinned host keys (UserDefaults, in `filesDir/config/defaults.plist`) and
  the sealed secrets (`filesDir/secrets`) there.
- `cacheDir` is `Context.cacheDir`. Swift points `XDG_CACHE_HOME` at it and
  `TMPDIR` at `cacheDir/tmp`.
- Kotlin must also set these environment variables itself, with
  `android.system.Os.setenv`, **before** `System.loadLibrary("heelerandroid")`:
  `XDG_CONFIG_HOME` = `filesDir/config`, `XDG_DATA_HOME` = `filesDir/data`,
  `XDG_CACHE_HOME` = `cacheDir`, `TMPDIR` = `cacheDir/tmp` (directories created
  first), and `TZ` = the device's zone (`TimeZone.getDefault().id`) and `LANG`
  = its language and region (`en_US.UTF-8`). Without `TZ` Swift guesses the
  zone from its abbreviation (`CST` read as US Central time), and Usage
  counts its days in that zone. Foundation's `Locale.current` is `en_001` on
  Android whatever the environment says (measured on the emulator), so the
  Usage page reads `HeelerLocalization.currentLocale` once configured (falling back to `LANG`
  before configuration) to write dates and figures as the device does; other screens still format in `en_001`. CoreFoundation reads them once, when the library loads, so Swift's
  own `setenv` in `start` comes too late for it (measured on Linux corelibs
  Foundation). UserDefaults does not depend on them: CoreFoundation never
  saves it on Android, so Swift keeps it in its own file (Platform services).
- `secretKey` seals the secrets: passwords and the device's SSH key. Generate it
  once, keep it encrypted by an Android Keystore key, and pass the same key on
  every start. With another key, Swift cannot read the secrets written before.
- `resourcesDir` (optional) holds `helper.zlib`, the Host Helper's files
  (Host Helper, below), and `i18n/<lang>.json` translation dictionaries. Without
  `helper.zlib` the Helper cannot be installed: the sheet says this build does
  not carry it.
- `locale` (optional) is a BCP-47 language tag such as `"en"` or `"zh-Hans"`
  (defaults to `"en"`). Before creating the stores, Swift configures
  `HeelerLocalization` with `resourcesDir` and `locale` (loading
  `resourcesDir/i18n/<locale>.json` when non-English and updating
  `currentLocale`).

`start` returns 0 when the main-queue hook is in place and the listener is
kept. A negative value means Swift will send nothing: -1 to -3 the Looper hook
failed, -10 a null argument, -11 the listener lacks a method above.

After a 0, Swift sends one of:

```json
{"type": "ready", "protocol": 1, "devicePublicKey": "ssh-ed25519 AAAA... heeler"}
{"type": "fatal", "code": "badConfig", "message": "..."}
```

then the snapshots (`hosts`, `console`, `usage`). Check `protocol`: a different number
means this document does not describe the library you loaded.

After `ready`, Swift may also send:

```json
{"type": "warning", "code": "settingsNotPersisted", "message": "..."}
```

Settings are not reaching the disk: a Host added or a key trusted now is
forgotten when the process ends. Swift checks at `start` that a write reads
back from `filesDir/config/defaults.plist`, and sends this when it does not,
when that file exists but cannot be read (this run then leaves it as it is and
saves nothing), or when a later save fails. It is sent once until a save works
again. Show it to the user; the core keeps running.

## Threading

- All store work runs on Swift's MainActor. On Android, `start` hooks
  libdispatch's main queue into the main thread's Looper, so the MainActor is
  the Android main thread.
- `send`, `terminalInput` and `terminalResize` copy their arguments and queue
  the work on the main queue. They return at once. Swift starts handling
  calls in the order they were made. A command that waits on the network
  replies when it finishes, so replies can come back in another order.
- `onEvent` and `onTerminalOutput` are called on the main thread. Return fast.
  An exception they throw is logged and dropped.
- Swift writes its logs (stdout and stderr) to logcat under the tag `HeelerCore`.

## Wire format

A command is one JSON object with `cmd`, an optional `id` (an integer Kotlin
chooses), and the command's arguments beside them:

```json
{"id": 12, "cmd": "host.remove", "hostId": "5B1C...-...-..."}
```

Every command with an `id` gets exactly one reply with the same `id`. A
command without an `id` gets none, even when it fails.

```json
{"type": "reply", "id": 12, "ok": true, "result": {}}
{"type": "reply", "id": 12, "ok": false, "error": {"code": "notFound", "message": "no host 5B1C..."}}
```

Error codes: `badJSON`, `unknownCommand`, `badArguments`, `notFound`,
`notReady` (before `ready`), `refused` (the core declined, `message` says why),
`failed` (anything else, `message` is the core's description).

Everything else Swift sends is a snapshot or an event, a JSON object whose
`type` names it. A snapshot replaces the last one of its `type` (and key, for
`terminal` and `chat`). Swift sends a snapshot when what it shows changed, at
most once per main-thread turn, and never twice in a row with the same
content. Ignore fields you do not know; later versions add fields within
protocol 1.

IDs: `hostId` is a Host record's UUID string. `paneId` is the server's pane
ID (`t2` on Herdr Core). `terminal` and `chat` are integers Swift assigns,
unique for the process.

## Backend scope (Android)

Android supports **`herdr-core` servers only** (`serverKind == .herdrCore`).
Tmux, Herdr TUI, and Rex are filtered out of `console.setHosts`, discovery,
setup guides, and creation/connection commands at the `HeelerAndroid` bridge
boundary (returning `error.code == "refused"` with `"Android supports Herdr
Core servers only."`). Legacy persisted non-`herdr-core` records remain
visible in `hosts` as unavailable/problem rows so users can remove them via
`host.remove`. Shared `HeelerDomain` and `HeelerTransport` stay intact so
upstream iOS builds and tests remain unaffected.

## Commands

### App

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `app.foreground` | none | `{}`. Call from `onStart` of the visible activity. |
| `app.background` | none | `{}`. Call from `onStop`. Connections stay up 15 s, then close until the next `app.foreground`. |
| `app.locale` | `locale` (BCP-47 tag string, e.g. `"en"`, `"zh-Hans"`) | `{}`. Updates `HeelerLocalization`'s language, dictionary and `currentLocale`, then resends every current snapshot. |
| `network.path` | `satisfied` (bool), `interfaces` (array of names), `gateways` (array), `defaultInterface` (string or null) | `{}`. Send from a `ConnectivityManager` callback on every change. |
| `state.resync` | none | `{}`, then every current snapshot again. |
| `device.publicKey` | none | `{"publicKey": "ssh-ed25519 ... heeler"}`, the line for `~/.ssh/authorized_keys` |

### Hosts

Add Host's commands (`onboarding.*`) are under "Add Host".

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `host.removal` | `hostId` | `{"confirmation": {"title", "message", "button"}}`: what to ask before `host.remove`, in iOS's words (the Hosts list's swipe and context menu). Removes nothing. |
| `host.remove` | `hostId` | `{}`. Removes every record of the Host's machine, its password and its pinned key. |
| `host.retry` | `hostId` | `{}`. Reconnects now. |
| `host.sort` | `order` (one of `sort.orders`) | `{}`. Sort Hosts: the Hosts list's order, kept as iOS keeps it. |
| `host.listVisible` | `visible` (bool) | `{}`. Send `true` when the Hosts list shows and `false` when it leaves. While it shows and the app is in front, Swift reads each connected Host's CPU, memory and disk every 10 s (`metrics` in `hosts`) and looks once at each Host it reaches for Servers found since the last look, at most once an hour (`chips` with `found`), as iOS's list does. |
| `host.seen` | `hostId` | `{}`. The user opened the Host: its found Servers stop showing as found, as iOS's Host detail marks them seen. |
| `host.setupGuide` | none | The Setup Guide (`HostSetupGuideView`), every backend and platform at once: see "Setup Guide" under "Host detail". |

### Terminals

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `terminal.open` | `hostId`, `paneId`, `columns`, `rows` | `{"terminal": 3}`. Attaches to an agent's pane or a plain terminal listed in `console`. Output starts with a full repaint of the pane. |
| `terminal.new` | `hostId`, `columns`, `rows`, `workspaceId` (optional, default the Host's first session), `cwd` (optional, default the directory of a pane in that session) | `{"terminal": 4, "paneId": "%7"}`. Opens a shell in a new tmux window, Herdr tab or Herdr Core terminal and attaches to it. |
| `terminal.closePane` | `hostId`, `paneId` | `{}`. The shell screen's Close Terminal: closes the pane on the Host, ending what runs in it. `refused` where the Host cannot close terminals (a row's `closes` is false). |
| `terminal.closeRow` | `hostId`, `paneId` | `{}`. The Terminals list's close, after the row's `close` confirmation: the tab, its workspace, or the pane, as `close.title` says. `failed` carries iOS's message. |
| `terminal.renameTab` | `hostId`, `paneId`, `name` | `{}`. The row's Rename Tab, where the row has `renameTab`; `refused` with the reason for a name the Host rejects. |
| `newTerminal.open` | `hostId`, `workspaceId` (both optional) | `{}`. Opens iOS's New Terminal form over HeelerKit's `NewTerminalStore`; its state comes as `newTerminal` snapshots. |
| `newTerminal.set` | any of `host`, `server`, `workspaceId`, `newWorkspace` (true), `directory`, `workspaceLabel`, `tabLabel` | `{}`. Changes the form. |
| `newTerminal.create` | none | `{"hostId", "paneId"}` of the new shell once it is listed (open it with `terminal.open`); the form closes. A `failed` error carries the form's message. |
| `newTerminal.close` | none | `{}`. Closes the form. |
| `terminal.retry` | `terminal` | `{}`. Reattaches a terminal whose status is `ended`. |
| `terminal.close` | `terminal` | `{}`. Detaches. The pane keeps running on the Host. |

### Agents

The agent screen's "…" menu and switcher, as iOS's (`console`, `menu` and
`switcher`, below).

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `agent.pin` | `hostId`, `paneId` | `{}`. Pins the agent, or unpins it: pinned agents lead the switcher and the list. |
| `agent.rename` | `hostId`, `paneId`, `subject` (`agent`, `workspace` or `tab`), `name` | `{}` once renamed, or `refused` with the reason (a name Herdr would reject, a subject the menu does not offer). For `agent` an empty `name` goes back to the program's own name. |
| `agent.close` | `hostId`, `paneId`, `confirmed` (default false) | `{"confirmation": {"title", "message", "button"}}` when iOS would ask first (a turn in progress, a conversation Resume cannot bring back, the workspace's last tab): show it and send again with `confirmed: true`. Otherwise closes the agent's pane (or removes its saved chat) and answers `{"closed": true}`. |

### Lists

The Agents list's presentation, filters and search, kept by HeelerKit's
`ConsoleListPresentationStore` as on iOS (saved across restarts, except the
search). The `agentList` snapshot follows each change.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `list.mode` | `mode` (`flat`, `grouped` or `byWorkspace`) | `{}`. All Agents, By Host or By Workspace. |
| `list.search` | `query` | `{}`. Filters the Agents list as iOS's search field does. |
| `list.toggleHost` | `hostId` (any record of the Host) | `{}`. Adds the Host to the Host filter, or drops it. The Agents and Terminals lists and the switcher share the filter. |
| `list.clearHosts` | none | `{}`. All Hosts. |
| `list.toggleStatus` | `status` (`blocked`, `working`, `done` or `idle`) | `{}`. Adds the status to the status filter, or drops it. |
| `list.clearStatuses` | none | `{}`. All Status. |
| `list.toggleSection` | `hostId`, `workspaceId` (optional) | `{}`. Folds or opens a By Host section (`hostId` alone) or a By Workspace card or worktree (with `workspaceId`). Ignored while searching. |

With `"list": "terminals"`, `list.mode` (`byWorkspace` or `byHost`),
`list.search` and `list.toggleSection` act on the Terminals list
(`TerminalListPresentationStore`) instead; the Host filter is shared.

### New Agent

iOS's New Agent form over HeelerKit's `StartAgentStore`; its state comes as
`newAgent` snapshots.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `newAgent.open` | `hostId` (optional, the Host to start on), or `besideHostId` and `besidePaneId` (the "…" menu's New Agent: a new tab beside that agent, in its folder) | `{}`. Opens the form, replacing one already open, and asks the Host which agents it can start. |
| `newAgent.set` | any of `host`, `server` (record IDs), `workspaceId`, `newWorkspace` (true), `directory`, `workspaceLabel`, `kind`, `name`, `tabLabel`, `prompt`, `arguments`, `worktree` (bool), `branch`, `base` | `{}`. Changes the form. |
| `newAgent.detect` | none | `{}`. Detect Again. |
| `newAgent.start` | none | `{"hostId", "paneId"}` of the started agent (both null for a Template that started as a terminal), once it is listed; the form closes. A `failed` error carries the form's message. |
| `newAgent.close` | none | `{}`. Closes the form. |

### Chat

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `chat.open` | `hostId`, `paneId` | `{"chat": 5}`. The agent must have `"chat": true` in `console`. |
| `chat.send` | `chat`, `text` | `{"outcome": "delivered"}` (or `"unknown"` when the check after sending got no answer), or a `refused` error whose `message` says why. Types the message into the agent's input box after checking that the box is empty and the agent is not blocked. Send only while the chat's `phase` is `following`. |
| `chat.loadOlder` | `chat` | `{}`. Shows 200 more of the entries already read, or reads further back once all of them show; the `chat` snapshot grows. |
| `chat.loadOutput` | `chat`, `id` (a tool message's `id`) | `{}`. Reads a call's whole output again, as an opened tool row does on iOS when its output was cut short (`readsOutput`, `outputTruncated`); the message's `tool` then carries it. |
| `chat.choose` | `chat`, `ordinal` | `{}`. Picks an option of the open `blocked` dialog. |
| `chat.act` | `chat`, `action`, and as the action needs `ordinal`, `text`, `ordinals` | `{}`. Answers the open `blocked` card as iOS's card does: `choose` (`ordinal`), `amend` (`ordinal` with the note `text`: Allow or Decline with Note), `respond` (`ordinal`'s field with `text`: a question's own answer, the plan's Send Back), `approvePlan` (`text`, Approve with Note), `submitSelection` (the checked `ordinals`, and `text` where the program takes it), `focus` (`ordinal`, beside previews) or `dismiss`. |
| `chat.submitForm` | `chat`, `answers` | `{}`. Answers every question of a `blocked.form` at once, in order, each `{"option": i}`, `{"options": [i, j], "text": "…"}`, `{"text": "…"}` or `{"skipped": true}` (indices into the question's `options`). |
| `chat.dismiss` | `chat` | `{}`. Presses Esc on the open `blocked` dialog. |
| `chat.close` | `chat` | `{}`. Stops following the conversation. |

### Usage

The Usage tab's view state, as iOS keeps it beside its page (`usage`, below).

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `usage.open` | none | `{}`. Send when the Usage tab first shows. From then on Swift reads every Host's Usage, as iOS does once the tab is mounted, and reads again whenever a Host's limits choice changes. |
| `usage.scope` | `hostId` (a record of the Host, or null for All Hosts) | `{}`. `notFound` for a Host Usage does not list. |
| `usage.metric` | `metric`: `cost` or `tokens` | `{}` |
| `usage.range` | `range`: `today`, `last7Days` or `last30Days` | `{}` |
| `usage.refresh` | none | `{}` once the scoped Hosts were read again (pull to refresh). |
| `usage.setChoice` | `hostId`, and any of `readsUsage`, `claude`, `codex`, `agy` (bools) | `{}`. Settings › Usage for that Host: whether Heeler reads its Usage, and which programs' Usage Limits it asks for. Claude Code limits start off, as on iOS. |

## Snapshots and events

### `hosts`

```json
{"type": "hosts", "hosts": [{
  "hostId": "...", "machine": "heeler@10.0.2.2:2222", "name": "", "displayName": "heeler@10.0.2.2",
  "address": "10.0.2.2", "port": 2222, "username": "heeler", "auth": "password",
  "kind": "tmux", "sessionName": "default",
  "status": {"state": "connected"}
}],
 "machines": [{
  "hostIds": ["..."], "name": "heeler@10.0.2.2", "icon": "server",
  "group": "connected", "tone": "connected", "subtitle": "heeler@10.0.2.2:2222", "isProblem": false,
  "trailing": "4 ms",
  "servers": [{"hostId": "...", "label": "Tmux", "tone": "connected", "offersRetry": false, "isDialing": false}],
  "chips": [{"text": "Tmux", "tone": "connected"}, {"text": "Herdr TUI", "found": true}],
  "metrics": [{"symbol": "cpu", "text": "34%", "level": "normal", "spoken": "CPU 34%"},
              {"symbol": "memorychip", "text": "60%", "level": "normal", "spoken": "Memory 60%"},
              {"symbol": "internaldrive", "text": "91%", "level": "critical", "spoken": "Disk 91%"}]
}]}
```

- `hosts`: one entry per Host record, in catalog order. Records of one machine share
  `machine`.
- `machines`: the Hosts list, one entry per Host (the records that reach one
  machine the same way, `hostIds` in catalog order), as the iOS Hosts list
  reads them (`HostMachineRowPresentation`). Show these rows; do not derive a
  Host's state from its records. While any server is connected the Host is
  `connected`; otherwise the server that most needs the user decides.
  `group` is the list section: `cannotConnect` ("Can't Connect"), `trying`,
  `connected`, `notConnected`, in that order. `tone` (`connected`, `pending`,
  `paused`, `reconnecting`, `warning`, `unavailable`) colors the Host's badge
  and each server's chip. `subtitle` (absent when it would repeat `name`) is
  the address while all is well, else the state; `isProblem` shows it in red.
  `trailing` is the best latency. A server with `offersRetry` has stopped;
  `host.retry` its `hostId`. `icon` is the Host's `HostIcon`.
- `chips` are the row's server chips as iOS draws them (`HostServerChips`):
  one per Server that is on, in `tone`'s colors (the four that most need the
  user when there are more), then a muted chip (no `tone`) for "+2 more" or
  "No servers on". `found` chips are dashed with a plus: Servers found running
  and off since the user last opened the Host (`host.seen`), at most two and
  then "3 more".
- `metrics` is the CPU, memory and disk line under the chips, present while
  a connected Server has read them (`host.listVisible`). `symbol` is the SF
  Symbol, `level` `normal`, `high` (80 % and over, orange) or `critical`
  (90 % and over, red), `spoken` the figure for a screen reader.
- `sort`, beside `machines`, is Sort Hosts while there is more than one
  Host: the `order` in use and the `orders` to pick from (`{"order":
  "nameAscending", "title": "Name (A–Z)"}`). iOS's Reorder Hosts is not offered.
- `kind`: `tmux`, `herdrTUI`, `herdrCore`, `rex`, or `unconfirmed` (saved with
  no server on; the console does not connect to it).
- `status.state`: `connecting`, `connected`, `reconnecting` (with `attempt`),
  `failed`, `suspended`, `ended`, or `idle` (no connection, for example
  `unconfirmed`). `failed` and `reconnecting` carry `message`. A changed or
  unknown host key adds `"hostKey": {"known": "SHA256:...", "presented": "SHA256:..."}`
  (`known` is null for an unknown key). Host detail's look meets the same key
  and offers to trust it (`keyReplacement`, `trust` in `hostDetail`).

### `console`

```json
{"type": "console", "hosts": [{"hostId": "...",
  "agents": [{"paneId": "%0", "kind": "claude", "title": "Claude", "name": null,
              "status": "blocked", "workspace": "main", "workspaceId": "$0", "tab": "claude",
              "cwd": "/srv/app", "chat": true}],
  "terminals": [{"paneId": "%1", "title": "bash", "workspace": "main", "workspaceId": "$0", "tab": "bash",
                 "cwd": "/home/heeler", "command": "bash"}]}]}
```

- One entry per connected Host record, the agents and plain terminals its
  server reports, in the server's order.
- `status`: `idle`, `working`, `blocked`, `done`, `error`, or `unknown`.
  On tmux the status comes from the pane option `@heeler-status`, which
  Heeler's Claude Code hook writes; without the hook it is `unknown`. On
  Herdr TUI herdr reports it, read off the agent's screen. On Herdr Core the
  agent reports it to the core (Program Status, OSC 7501).
- `workspace`: the tmux session or Herdr workspace. On Herdr Core without
  the desktop app, the pane's launch folder.
- `chat` tells whether `chat.open` works for the agent.

Names, as the iOS app (and so Herdr's own sidebar) shows them. Show these
strings as they are rather than building names from the fields above:

```json
{"order": 0, "hostName": "Studio Mac",
 "card": {"title": "Storefront", "qualifier": null,
          "trailing": [{"kind": "host", "text": "Studio Mac"}],
          "lines": [{"text": "checkout-retry",
                     "trailing": [{"kind": "changes", "parts": [{"text": "+82", "tone": "added"},
                                                                 {"text": "−2", "tone": "removed"}]}]}]},
 "detailTitle": "Fix the flaky test", "folder": "storefront",
 "mark": {"label": "Claude Code", "monogram": "C", "asset": "claude", "tint": "#D97757", "tintDark": "#D97757"}}
```

- `card` is the agent's row on the iOS Agents list: the Host's row layout
  (Herdr's sidebar fields where the Host follows its sidebar plugin, else
  the terminal title over the workspace) with the Host and the Checkout's
  changes on the right. `title` starts the first line, followed by
  `" · " + qualifier` when set (the program, when two rows share a title).
  Each of `lines` is a line under it. A `trailing` entry is `text` or `host`
  (consecutive ones read joined by `" · "`), `changes` (`parts` in order,
  `tone` `added`, `removed` or `files`) or `status` (the status capsule).
  Changes appear once the bridge has read the agent's Checkout with git.
- `order` is the agent's place in the iOS flat list across every Host.
- `hostName` is the Host's name as rows show it.
- `detailTitle` titles the agent's screen, terminal and chat alike; `folder`
  (the last component of `cwd`, or null) follows the program's name under it.
- `mark` is the program's mark in the status ring: the template asset
  `asset` tinted `tint` (`tintDark` in dark mode, label color when null), or
  `monogram` when `asset` is null.

The agent screen's status line and "…" menu, as iOS draws them:

```json
{"git": {"branch": "main", "detached": false, "counts": ["!1", "?1"]},
 "changes": [{"text": "+3", "tone": "added"}, {"text": "−1", "tone": "removed"}],
 "menu": {"copyPaneId": "%0", "renameTab": {"value": "claude"},
          "renameAgent": {"value": "", "hint": "Leave empty to fall back to the detected kind (claude)."},
          "renameWorkspace": {"value": "main"}, "newAgent": true, "close": "Close Agent"}}
```

- `git` is the status line's Git item (Tide's prompt): the branch, or with
  `detached` the short commit to show after `@`, then the nonzero counts in
  order (behind `⇣`, ahead `⇡`, conflicted `~`, staged `+`, modified `!`,
  untracked `?`). Null until the bridge has read the Checkout.
- `changes` is the Checkout's totals for the status line's right side,
  parts as in `card` (null when clean or unread).
- `menu` holds the items the "…" menu offers for this agent's Host, each
  absent when not offered: Copy Pane ID (the ID to copy), Rename Tab, Rename
  Agent, Rename Workspace (each with the sheet's starting `value` and the
  `hint` under its field), New Agent, and Close Agent (`close`, the item's
  title: "Close Agent", or "Remove Saved Chat"; `swipeClose`, the list row's
  swipe button for it: "Close", or "Remove"). The Agents list's rows offer
  the same items in their context menu and swipes, as iOS's do.

Each entry of `hosts` also has `latency`, the status line's right end ("6 ms"),
present while the Host is connected and measured.

`switcher`, beside `hosts`, is the agent switcher under the terminal and in
Chat's composer card: every agent in the Console's order, each
`{"hostId", "paneId", "title", "qualifier", "status", "pinned", "hidden"}`.
`title` is the list row's first line on one line; `qualifier` (or null) is
the program, when another program's chip reads the same. `hidden` chips are
on Hosts the lists' Host filter leaves out; show them only for the agent on
screen.

`terminalWorkspaces`, beside `hosts`, is the iOS Terminals list (By Workspace):
one card per workspace with plain terminals, titled `title` with `hostName`
beside it; each terminal row has `paneId`, `title`, `subtitle` (the tab when
the workspace has several, and the folder shortened to `~`) and the running
`command` or null.

```json
"terminalWorkspaces": [{"hostId": "...", "workspaceId": "$0", "title": "main", "hostName": "Studio Mac",
  "terminals": [{"paneId": "%1", "title": "bash", "subtitle": "~", "command": null}]}]
```

### `agentList`

The Agents list as iOS draws it, in order:

```json
{"type": "agentList", "mode": "byWorkspace",
 "modes": [{"mode": "flat", "title": "All Agents"}, {"mode": "grouped", "title": "By Host"},
           {"mode": "byWorkspace", "title": "By Workspace"}],
 "filter": {"isFiltered": false, "hosts": [],
            "statuses": [{"status": "blocked", "title": "Blocked (0)", "selected": false}, ...]},
 "query": "", "offersNew": true, "empty": null,
 "items": [{"kind": "agent", "hostId": "...", "paneId": "%0", "card": ".../main",
            "first": true, "last": true, "rule": false,
            "heading": {"title": "main", "detail": null, "pending": false, "symbol": "book.closed", "prominent": true},
            "row": {"title": "Claude", "trailing": [...], "lines": [...]}}]}
```

- `items` are the rows to draw, in order. `kind` `agent` is an agent's row:
  draw its `card` from `console` (look it up by `hostId` and `paneId`), or
  `row` where present. `host` is a By Host section's header: `title` (the
  Host), `icon`, `tone`, `readiness` (absent while connected), `collapsed`,
  and `pills` (status counts, `{"status", "text"}`) while collapsed.
- By Workspace rows carry `card`, the workspace card they belong to, with
  `first`, `last` and `rule` (a line across the card above the row). `header`
  is a card's header (`title`, `subtitle` "Host · path", `count`,
  `collapsed`); `summary` a folded card's `pills` and its `checkouts`;
  `checkout` a checkout with several agents (`heading`, `count`,
  `collapsed`, `statuses`). An agent alone in its checkout has a `heading`
  (the checkout's title and SF Symbol name) drawn in its first line's place,
  and a `row` without the workspace and, unless the heading names it, the
  Host.
- `filter.hosts` lists the Hosts (by one record's `hostId`) when there are
  several; `statuses` has each status with its count among the searched
  agents.
- `empty`, when `items` is empty, says why: `title`, `message`, and an
  `action` (`showAllStatuses`, `showAllHosts`, `newAgent`) with its
  `actionTitle`.
- `offersNew`: some Host can start an agent.

### `terminalList`

The Terminals list as iOS draws it, in order:

```json
{"type": "terminalList", "mode": "byWorkspace", "modes": [...], "isFiltered": false, "hosts": [],
 "query": "", "offersNew": true,
 "items": [{"kind": "workspace", "hostId": "...", "workspaceId": "$0", "title": "main",
            "detail": "Studio Mac", "collapsed": false, "running": null, "nested": false,
            "directory": "/home/heeler", "newTerminal": true,
            "terminals": [{"paneId": "%1", "title": "bash", "subtitle": "~", "command": null,
                           "copyPaneId": "%1", "closes": true}]}]}
```

- `workspace` items are a header (`title`, then `detail` in a quieter color:
  the Host By Workspace, and the shell count while `collapsed`; `running`,
  "2 running", while folded) over a card of `terminals` that ends in New
  Terminal when `newTerminal`. A workspace with a `directory` opens New
  Terminal there (`terminal.new` with `workspaceId` and `cwd`); without one
  the form asks. `nested` workspaces sit under a By Host header.
- `host` items (By Host) are a Host's header: `title`, `icon`, `tone`,
  `readiness` (absent while connected), `collapsed`, and while folded
  `count` ("3 terminals") and `running`.
- Each terminal row carries what its screen's menu offers: `copyPaneId`
  and `closes` (Close Terminal). For the row's context menu and swipe, as
  iOS's: `menuTitle` ("bash · main · Studio Mac"), `cwd` (the folder Copy
  Path copies, present where a Terminal can start there) with `newHere` (New
  Terminal Here: `terminal.new` with the row's workspace and `cwd`),
  `renameTab` (`{"value"}`, `terminal.renameTab`), and `close`
  (`{"title": "Close Tab", "question": "Close Tab?", "message"}`, then
  `terminal.closeRow`).

### `newTerminal`

The open New Terminal form (`{"type": "newTerminal", "open": false}` when
none): `hosts`, `servers`, `workspaces` (choices as `newAgent`'s),
`newWorkspace`, `directory`, `offersWorkspaceName`, `offersTabName`,
`canCreate`, `state` (`editing`, `creating`, `created`, `failed` with
`failure`).

### `newAgent`

The open New Agent form (`{"type": "newAgent", "open": false}` when none):
`hosts`, `servers` and `workspaces` (choices `{"id", "title", "detail",
"selected"}`), `notice` (a Server that cannot start agents now), `newWorkspace`
and `directory`, `offersWorkspaceName`, `offersWorktree`, `worktree`,
`branch`, `agents` (`{"state": "idle" | "loading" | "loaded" | "none" |
"failed" | "unavailable", "message"}`), `kinds` (the programs the Host can
start), `agentsFooter`, `offersPrompt`, `defaultName` (what an empty name
becomes), `nameError`, `offersTabName`, `offersArguments`, `argumentsError`,
`canStart`, `state` (`editing`, `starting`, `failed` with `failure`,
`started`), and `besideOrigin` (the folder, when opened beside an agent).

### `terminal`

```json
{"type": "terminal", "terminal": 3, "status": "live"}
{"type": "terminal", "terminal": 3, "status": "ended", "message": "The pane closed."}
```

`status`: `waitingForSize`, `connecting`, `live`, `reconnecting`, `restarting`,
`ended` (with `message`; `terminal.retry` reattaches), `finished` (the program
exited), `stopped`, or `closed` (after `terminal.close`; the number is not
used again).

### `chat`

```json
{"type": "chat", "chat": 5, "hostId": "...", "paneId": "%0",
 "phase": "following", "title": "heeler-probe echo", "hasOlder": false,
 "messages": [
   {"id": "u:...", "role": "user", "text": "Use the Bash tool to run: echo heeler-probe"},
   {"id": "t:...", "role": "tool", "text": "echo heeler-probe",
    "tool": {"name": "Bash", "kind": "command", "title": "echo heeler-probe", "subtitle": "Print probe string",
             "status": "succeeded", "output": "heeler-probe"}},
   {"id": "a:...", "role": "assistant", "text": "The command printed heeler-probe.",
    "blocks": [{"kind": "paragraph", "text": "The command printed heeler-probe."}]}],
 "blocked": null, "sending": []}
```

- `permissionMode` and `permissionTitle`: the program's permission mode when
  it is not the default (`acceptEdits`, "accept edits"), for the status line
  in Chat; absent otherwise.
- `modelLine`: the model and effort of the newest reply as iOS's header
  writes them ("Opus 5.5 · xhigh"), absent when the transcript names none:
  Claude's model by its title, Codex's and Antigravity CLI's by their
  catalogs' titles, any other program's as recorded; the effort only where
  the program offers it for that model (none for programs without efforts).
  The header's title is the agent's `detailTitle` from `console`, not `title`.
- `phase`: `locating`, `following`, or `unavailable` (with `reason`). On
  Herdr TUI, Chat finds a Claude Code conversation by the session herdr's
  Claude Code integration reports when the session starts
  (`herdr integration install claude`); without it the phase stays
  `unavailable` ("Waiting for Conversation").
- `rows`: the timeline as iOS draws it (Timeline, below). Draw these;
  `messages` holds what their message rows show.
- `messages`: the entries the timeline shows, oldest first: the newest 200
  at first, more after each `chat.loadOlder`. `role` is `user`,
  `assistant`, `reasoning`, `tool`, `plan`, `questions`, `notice` or `divider`.
  `text` is plain text. `blocks` (assistant and plan) is the Markdown as
  iOS's Chat draws it, one block at a time (Markdown, below).
- `missingOutputText`: what an opened tool row says while its output was
  never read ("Loading output…", or why it cannot be).
- `hasOlder`: `rows` starts with an `older` row the user can tap.
- `blocked`: the agent's open dialog, read from its screen, or null:
  `{"kind": "claudeBash", "title": "Bash command", "body": ["touch c1.txt"],
  "options": [{"ordinal": 0, "number": 1, "label": "Yes", "detail": null,
  "role": "approve", "focused": true}], "multiSelect": false}`, with the
  card's layout beside it (Blocked card, below). Answer with `chat.act`,
  `chat.submitForm`, `chat.choose` or `chat.dismiss`.
- `sending`: messages sent from this device that the transcript has not shown
  yet, each `{"text", "state"}`.

#### Blocked card

The dialog as iOS's BlockedCardView lays it out:

- `cardTitle` ("Bash command", "Question", "Review your answers"), `symbol`
  (an SF Symbol name: `terminal`, `pencil`, `doc.text`, `globe`,
  `list.bullet`, `questionmark.circle`, `folder`, `hand.raised`), `detail`
  ("2 of 3") and `source` (the subagent that asked).
- `content`: what the card shows above its answers, in order: `text`,
  `code` (`command` for a shell command), `changes` (`lines`, `marks` to tint
  `+` and `-` lines), `plan` (`text` and its Markdown `blocks`), `question`
  (`text`, `progress`), `review` (each `question` and its `answer`) and
  `preview` (the focused answer's preview, with `previews`).
- `choices`: `decision` (the option `lead` filled beside `decline`, the
  `rest` folded under More Options), `list` (`rest` as rows), `check` (`rest`
  with check boxes, `checked` at first, sent with `selectionTitle` as
  `submitSelection`) or `previews` (`rest` marked by `focused`: a tap
  sends `focus`, and `selectionTitle` answers the focused one with
  `choose`). Each option may carry `emphasis`
  (`destructive`, or `caution` with `caution`, the line saying what else it
  does: saves a rule, switches the permission mode).
- `entry`: the field the card offers: `note` (Add a Note, then Allow with
  Note `allow` or Decline with Note `decline`, each `amend`), `planFeedback`
  (Send Back as `respond` to `ordinal`; Approve with Note when
  `approvalLabel` names what it picks), `answer` (`respond` to `ordinal`) or
  `codexOther`.
- `form`: a question form (Claude Code's AskUserQuestion with several
  questions): each question's `header`, `text`, `multiSelect`, `options`
  (`label`, `detail`, `preview`) and `hasPreviews`, plus `checked` and
  `typed` at first. Answer it page by page on the card, then send every
  answer with `chat.submitForm`.
- `state` (`ready`, `acting`, `unconfirmed`), `ready` (answers can go now),
  `canStop`, `stopTitle` (set when the card offers Esc itself, named for
  what it does), `aside` (Claude's `Chat about this`), `notice`, `note` and
  `answersHeld`.

#### Timeline

```json
{"id": "turn:a:9", "kind": "turn", "spacing": "turn", "turn": {"state": "worked", "duration": 35, "steps": 4}}
{"id": "group:t:7", "kind": "group", "spacing": "step", "parent": "turn:a:9",
 "group": {"summary": "Ran 2 commands, Read 1 file", "kind": "command", "failed": 0, "running": false, "calls": 3}}
{"id": "t:5", "kind": "message", "message": "t:5", "spacing": "step", "parent": "group:t:7", "nested": true}
```

The store's ChatTimelineModel builds the rows and ChatTimelineProjection
folds them, as on iOS: a finished turn keeps its prompt, the rows it pins
(plans, questions, calls waiting on the user, errors) and its final answer,
and folds the rest behind a `turn` header ("Worked for 35s", or "Details"
when the records give no duration); two or more calls in a row fold behind
one `group` header that sums them up. Every header comes open: each row
names in `parent` the header that hides it while closed, and the app opens
and closes headers itself (a header's own `parent` folds it too). Opening a
turn opens none of the groups inside it.

- `kind`: `message` (the entry `message` names in `messages`), `pending` (a
  message sent from this phone that the transcript does not show yet:
  `pending.text`, `pending.state` one of `sending`, `sent`, `queued`,
  `unconfirmed`, `outcomeUnknown`, `failed`, `notDelivered`, `discarded`,
  `refused`, `misdirected`, and `pending.detail` with `failed` and `refused`),
  `older` (Load Earlier Messages: `older.state` `available`, `loading`, or
  `failed` with `older.message`), `turn` (`turn.state` `working` with `since`,
  milliseconds since 1970, or `worked` with `duration` seconds; `steps`), or
  `group` (`summary`, the first call's `kind`, `added` and `removed` lines,
  `failed` calls, `running`, `calls`).
- `copyText`: what the row's Copy and Select Text take (`ChatRow.copyText`:
  a message as written, an answer's Markdown source, a call's title,
  subtitle, output and changes); absent for rows with no text. With
  `selectsInPlace` the row selects its text where it is (a message, an
  answer, a plan) and the selection's menu adds Copy Message; any other row
  with `copyText` offers Copy and Select Text on a long press.
- `spacing`: what iOS's ChatRowBuilder spaces by. Space a row from the row
  shown above it: 8 for the first; `user` 24; `information` 4 after another
  `information`, else 12; `step` 4 after a `step`, else 10; `turn` 10;
  `divider` 20; `older` 0; `text` 12.
- `nested`: inside an open group, drawn indented with the group's line.
  `muted`: the model's text inside an open turn, drawn in the secondary
  color as the process rather than the answer.

A message's extra fields, by `role`:

- `user`: `user.command` and `user.arguments` (a slash command),
  `user.shellCommand` (a queued `!` command), `user.sender`,
  `user.imageCount`, `user.attachments`, `user.queued`.
- `reasoning`: `durationMs`, for "Thought for 5s".
- `tool`: besides `name`, `kind`, `title`, `subtitle`, `status`, `exitCode`
  and `output` (the start of the output, or all of it once read again):
  `subtitleIsProse`, `note`, `diff` (`added`, `removed`), `cardAnswer`
  (`allowed` or `stopped`, as answered on the Blocked card), `notUpdating`
  (running when last seen), `expandable` (opening shows a detail), `ran`,
  `outputTruncated`, `imageCount`, `outputRead` (`loading`, `read`, `failed`
  or `unavailable`, with `outputReadMessage`), `readsOutput`, `questions`,
  `imagePath`, `subagent` (`title`, `path`, `history`), `showsDiffAsOutput`,
  `files` (each changed file's `path`, `label` such as "Updated", `added`,
  `removed`, and the start of its diff as `lines` of `kind` `added`,
  `removed`, `context` or `gap` with `count`, plus `hiddenLines`) and
  `fileNotes`.
- `plan`: `plan.status`, `plan.cardAnswer`, `plan.note`.
- `questions` (and a tool's or notice's): each `header`, `text`, `answer`,
  `queuedAnswer`, `skipped`.
- `notice`: `notice.kind`, `title`, `detail`, `command` (a command the user
  typed, shown as their message) and `questions`.
- `divider`: `divider.kind` (`compaction` or `historyUnavailable`) and
  `detail`.

#### Markdown

```json
{"kind": "listItem", "text": "• Run **all** tests", "marker": "•", "depth": 1, "blankLineBefore": true,
 "runs": [{"text": "Run "}, {"text": "all", "styles": ["strong"]}, {"text": " tests"}]}
```

Each block is what `ChatMarkdown.blocks` gives iOS's `ChatMarkdownView`:

- `kind`: `paragraph`, `heading` (with `level`, 1 to 6), `listItem` (with
  `marker`: a bullet that changes with depth, `•` `◦` `▪`, the item's number,
  or a task's box `☐` or `☑`), `code` (with `language`, the fence's first
  word), `table` (with `table`), `thematicBreak` or `html` (shown as written).
- `text`: the block as plain text, for copying. A list item's starts with its
  marker and a space.
- `runs` (paragraphs, headings and list items): the text to draw, in pieces
  with one set of inline styles each. `styles` holds any of `strong`,
  `emphasis`, `code` and `strikethrough`. `link` is a web link that passed
  iOS's link policy (http or https with a host); the parser keeps the text of
  every other link and drops its destination. `image` marks a path to an image
  or video on the Host, `file` a path to another file there.
- `depth`: how many list items contain the block. A list item's marker sits
  `depth - 1` indents in, a block continuing an item `depth` indents.
- `quoteDepth`: how many block quotes contain the block.
- `blankLineBefore`: a blank line comes before the block, as Claude Code's
  terminal shows it; without it the block starts on the next line.
- `table`: `columns`, each column's alignment (`left`, `center`, `right`),
  and `rows`, the header row first, each cell as `runs`.

### `usage`

The iPhone's Usage tab (`AgentUsageDashboard`), every figure and label
written by Swift from the same stores and presentations iOS reads. Draw what
is here; do not add up, format or name anything.

```json
{"type": "usage", "open": true, "scope": null, "metric": "cost", "range": "last30Days",
 "metrics": [{"id": "cost", "title": "Est. Cost"}, {"id": "tokens", "title": "Tokens"}],
 "ranges": [{"id": "today", "title": "Today"}, {"id": "last7Days", "title": "7 Days"}, {"id": "last30Days", "title": "30 Days"}],
 "title": "All Hosts", "subtitle": "Updated 9:41 AM", "canRefresh": true, "content": "report",
 "menu": [{"hostId": null, "title": "All Hosts", "detail": null, "enabled": true, "chosen": true, "icon": "all"}],
 "hero": {"label": "Estimated API cost · Last 30 days", "dayLabel": " · Estimated API cost", "value": "$15,466.07",
          "unit": null, "lines": ["32.7B tokens on this Host"], "unpriced": "Includes unpriced tokens (532M)", "notIncluded": null},
 "limits": {"detail": null, "off": null, "loading": false, "chips": [{"id": "...", "program": "codex",
            "color": {"light": "#1C1C1E", "dark": "#F2F2F7"}, "top": "Codex", "bottom": "Weekly",
            "percent": 57, "percentText": "57%", "ring": "program", "loading": false}]},
 "chart": {...}, "days": [...], "calendar": {...}, "hosts": null, "programs": {...},
 "footer": ["Estimated API cost is based on recorded Token Usage, not your subscription bill.", "..."],
 "details": {...}, "settings": [...]}
```

- `content` decides the page: `noHosts` (no Host Usage can read: offer Add
  Host), `message` (`message.lines`; `message.kind` `usageOff` offers Usage
  Settings), `loading` (the first read: `hero.label`, `limits` with
  `loading` placeholders, `calendar` and `loadingHosts` names), or `report`.
- `menu` is the scope menu: All Hosts, the Hosts that report (with their
  30-day estimate), the ones still loading, then the ones left out
  (`enabled` false, `detail` says why; `icon` `offline` when not connected).
  `title` labels the menu's button.
- `failures`: a banner per Host whose last refresh failed (`message`, `note`).
- `hero`: the figure for the range. While the chart is held on a day, show
  that day's `days[].hero` instead, under the label `days[].title + dayLabel`.
- `limits`: each Host's tightest window per program, fullest first. `ring`
  colors the ring: `red` (90% and up), `orange` (70% and up), or the
  program's `color`. `off` replaces the chips when there are none.
- `chart`: `dates` (the newest 30 days, or 7 for Today and 7 Days); `bands`
  bottom first, each `lower` and `upper` per date, drawn as a monotone curve
  with its area at `fill` opacity; `ticks` the y axis (`value`, `text`) up to
  `top`; `labels` four day labels by date `index`, `anchor` `leading` for
  the first, `trailing` for the last; `legend` in iOS's order.
- `days`: each of the calendar's 30 days and the chart's: `title` ("Fri,
  Oct 23"), `hero`, and the readout and day sheet rows: `programs` (`cost`,
  `tokens`, `tokensLine`, and `split` by token type with its `color`) and,
  with several Hosts, `hosts` (`detail` names the day and time zone).
- `calendar`: a month grid (`cells` in rows of 7 from the locale's first
  weekday, `weekdays` over them). Each cell has `level` (0 to 4, the shade),
  `today`, `future`, `uncovered` (hatched: before the first day recorded)
  and `selectable` (tap opens the day). `caption`, or `shortCaption` when it
  does not fit; `note` under the card.
- `hosts` (All Hosts with several Hosts): each Host's 30-day share; an
  `excluded` row says why in `subtitle`. Tapping a row scopes to it.
- `programs`: `bar` (each program's share of the metric) and `rows`.
- `details` is the Usage Limits sheet (Details): per scoped Host, a `state`
  line, `off`, or `cards`. A card has `title`, `plan`, `warning` (an Account
  that adds nothing), `loading`, `notes`, `message` (why there is no
  reading), and `groups` of `windows`, each with `name`, `percent`,
  `percentText`, `note`, `reset` ("Resets Nov 30, 3:00 PM") and `countdown`
  ("in 2d 3h"). Countdowns move on once a minute while the tab is open.
- `settings`: Settings › Usage per Host: `readsUsage`, `summary`, the
  `limits` switches (`id` for `usage.setChoice`) and `notes` under them.

## Terminal bytes

- `onTerminalOutput(terminal, bytes)` carries the pane's output exactly as the
  server sends it: UTF-8 text and VT escape sequences. Feed it to Termux's
  `TerminalEmulator.append`.
- `terminalInput(terminal, bytes)` takes what the keyboard produced, raw. On
  tmux Swift turns it into `send-keys`, so any VT input sequence works,
  bracketed paste included. Input sent while the terminal's status is not
  `live` is dropped.
- `terminalResize(terminal, columns, rows)` reports the emulator's grid. Send
  it on every change. Swift starts the attach on the first size it gets after
  `terminal.open`, so `terminal.open` carries the first size too.
- Bytes for a terminal number that is closed or unknown are dropped.

## Overlay networks

The app joins a tailnet itself, as the iOS app does: a Tailscale node
(tsnet from libtailscale) runs inside the app process for each network, with
no Tailscale app and no system VPN, and a Host whose route names the network
dials SSH through it. Tailscale is the only overlay on Android (iOS also has
ZeroTier, EasyTier and tailcat).

| Piece | Where |
| --- | --- |
| Native library | `libtailscale.so` from `android/scripts/build-overlay-native.sh`: libtailscale, tailscale.com, Go and Heeler's patches at the pins heeler-overlay-natives builds iOS's `CTailscale` from. `build-jni.sh` links it and copies it to `jniLibs`; Kotlin loads it before `heelerandroid`. |
| Swift | `HeelerAndroid/Overlay`: iOS's `TailscaleNode` and its status parsing (from `Packages/HeelerOverlay`), a runtime with one node per network that resolves Host routes (`OverlayRouteDefaults`), and the store behind these commands. |
| Node state | `filesDir/overlay/tailscale/<networkId>/`: tsnet's keys and login. The catalog is UserDefaults' `overlayNetworks` in iOS's format; auth keys are sealed secrets (`overlay-tailscale-authkey-<networkId>`). |

### Commands

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `overlay.add` | `name` (may be blank: shows as "Tailscale"), `hostname` (this device's name on the tailnet, required), `controlURL` (blank for Tailscale's own; else an https URL, or http for a Headscale without TLS), `authKey` (optional) | `{"networkId": "..."}` |
| `overlay.update` | `networkId`, and any of `name`, `hostname`, `controlURL`, `authKey` (blank keeps the saved key) | `{}`. A new coordination server or auth key is a new login: the node restarts from a clean state. |
| `overlay.remove` | `networkId` | `{}`. Removes the network, its auth key and its node's state. Hosts routed through it fail until edited. |
| `overlay.connect` | `networkId` | `{"online": bool}` once the node came online or gave up (30 s). A failure shows in the snapshot. The switch and the only way back after Sign Out. |
| `overlay.signIn` | `networkId` | `{"url": "..."}`: open it in the browser; the snapshot turns `online` once the login completes. `{}` when the network came online at once (a saved auth key) or failed. |
| `overlay.cancelConnect` | `networkId` | `{}` |
| `overlay.disconnect` | `networkId` | `{}`. Stops the node; a Host dial starts it again. |
| `overlay.signOut` | `networkId` | `{}`. Logs this device out of the tailnet and deletes its login; Hosts leave the network alone until the next `overlay.connect` or `overlay.signIn`. |
| `overlay.refresh` | `networkId` (optional) | `{}`. Reads the nodes' status and peers now. Send every 2 s while a screen shows networks, as iOS polls. |

A Host's route goes through a network when its route page picks one, in
Edit Host or Add Host's More Options, or when Add Host opens on a tailnet
machine (`onboarding.open` with `network` and `peer`). The address is then the
machine's tailnet address or name. `hosts` entries carry `overlayNetworkId`
and `networkName` (null for Direct), and an Add Host failure that needs a
sign-in carries `connect.failure.signIn`.

### `overlays`

```json
{"type": "overlays", "networks": [{
  "networkId": "...", "name": "", "displayName": "Tailscale", "hostname": "heeler",
  "controlURL": "https://headscale.example.com", "hasAuthKey": true,
  "state": "online", "signInURL": null, "addresses": ["100.64.0.2", "fd7a:115c:a1e0::2"],
  "deviceName": "heeler.tailnet.example", "nodeId": "n1A2b3", "control": "toggle", "isOn": true,
  "title": "Connected", "subtitle": "1 of 1 machine online", "rowSummary": "Connected · 1 of 1 online",
  "symbol": "checkmark", "tone": "ok", "footer": null, "awaitingApproval": false, "signedOut": false,
  "machines": [{"id": "...", "name": "heeler-test-host", "addresses": ["100.64.0.1"], "online": true,
                "reachability": "Relayed", "hostId": null}]}]}
```

- `state`: `stopped`, `starting`, `needsLogin` (with `signInURL`), `waiting`
  (a tailnet admin must approve the device), `online` or `failed`.
- `control`: the row's trailing control, as iOS's: `signIn` (a Sign In
  button), `connecting` (Cancel with a spinner), `signingOut` (disabled), or
  `toggle` (a switch reading `isOn`).
- `title`, `subtitle`, `rowSummary`, `symbol` (an SF Symbol name), `tone`
  (`ok`, `attention`, `failed`, `idle`, `busy`) and `footer` are iOS's words
  for the detail card, the list row and the card's footer. Kotlin draws them.
- `machines`: the tailnet's other devices while online, online first. `hostId`
  names the Host already routed to that machine through this network.

## Host detail

Host detail is iOS's `HostMachineDetailView`, section by section in its
words: the Host's Servers (each on or off, the kinds a look did not find,
Add by Name), the machines saved in herdr there, Routes, a changed host key,
Plugin & Helper (see "Updates"), Account, and Remove Host. Each time the page
shows it looks at the Host for its Servers, as iOS's page does.

| Piece | Where |
| --- | --- |
| Swift | `HeelerAndroid/BridgeHostDetail.swift`, `HeelerAndroid/BridgeSetupGuide.swift` |
| Kotlin | `core/HostDetailModel.kt`, `ui/HostDetail.kt`, `ui/SetupGuide.kt`, Plugin & Helper in `ui/HostUpdates.kt`, on the shared list kit `ui/IosForm.kt` |

### Commands

Every command but `hostDetail.open` answers `refused` while no page is open.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `hostDetail.open` | `hostId` (any record of the Host), `returning` (bool, optional) | `{}`. `hostDetail` snapshots follow this Host, and Swift looks at it for its Servers. With `returning` (the page shows again after a screen pushed over it closed), the page comes back as it was, as SwiftUI keeps it; otherwise it starts fresh. `notFound` for an unknown record. |
| `hostDetail.close` | none | `{}`. The page went away or a screen was pushed over it: the look stops. |
| `hostDetail.scan` | none | `{}` once Scan Again's look ended. |
| `hostDetail.cancelScan` | none | `{}`. The header's Cancel: the look stops, a trust prompt it put up is declined. |
| `hostDetail.trust` | `accept` (bool) | `{}`. Answers `trust`. `refused` when no key waits. |
| `hostDetail.trustNewKey` | none | `{}` once the key in `keyReplacement` is trusted for every record of the Host and a new look ended. Ask first with `keyReplacement.confirmation`. |
| `hostDetail.serverOn` | `kind`, `name` (optional) | `{}` once the Server is on (a row's switch, Add by Name's Turn On). A failure comes as `alert`. |
| `hostDetail.serverOff` | `hostId` (the row's) | `{}` once the Server is off: its record goes, the row stays, off. A failure comes as `alert`. |
| `hostDetail.nameCheck` | `kind`, `name` | `{"footer", "refused"}`: Add by Name's footer for what is typed, red and Turn On disabled when `refused`. |
| `hostDetail.reconnect` | none | `{}`. Routes' Reconnect: the Host forgets its route and every Server dials again. |
| `hostDetail.stopConnecting` | none | `{}`. Routes' Stop: every Server still dialing stops. |
| `hostDetail.remove` | none | `{}` once the Host is gone (the snapshot's `page` is then null). Ask first with `remove.confirmation`. A failure comes as `alert`. |
| `hostDetail.addSavedMachine` | `machine` (a `savedMachines` row's `id`) | `{}` once Swift read the machine's SSH config on the Host (the row's `state` is `resolving` meanwhile) and opened Add Host on a Host reached through this one as a Jump Host (see "Add Host"). Why it could not comes as `alert`. `notFound` for a machine not listed. |
| `hostDetail.dismissAlert` | none | `{}`. The alert's button. |

### `hostDetail`

```json
{"type": "hostDetail", "hostId": "...",
 "page": {"title": "tmux", "recordId": "...", "edit": "Edit",
  "servers": {"header": "Servers", "looking": false, "action": {"title": "Scan Again", "cancels": false},
   "failure": null, "placeholder": null,
   "rows": [{"id": "tmux.default", "kind": "tmux", "name": "default", "title": "Tmux", "line": "Running · 3.5a",
             "problem": false, "newTag": null, "hostId": "...", "on": true, "busy": false}],
   "missing": [{"title": "Herdr TUI not found", "note": null,
                "guide": {"title": "Setup Guide", "backend": "herdrTUI", "platform": "macOS"}}],
   "addByName": "Add by Name…", "footer": "Heeler shows the Agents, Terminals and notifications of every server that is on. ..."},
  "savedMachines": null,
  "routes": {"header": "Routes", "dialing": false, "action": {"title": "Reconnect", "stops": false},
   "rows": [{"route": {"id": "...", "kind": "direct", "address": "127.0.0.1", "port": 2722, "endpoint": "127.0.0.1:2722"},
             "subtitle": "Direct", "problem": false, "tag": {"text": "In Use", "tint": "green"}}],
   "footer": null},
  "keyReplacement": null,
  "updates": {"header": "Plugin & Helper", "updateAll": null,
   "rows": [{"id": "helper.<record>", "component": "helper", "title": "Host Helper", "subtitle": "Tmux",
             "warning": false, "wraps": false, "trailing": {"kind": "value", "text": "Node.js Missing", "attention": true},
             "opens": false, "server": {"hostId": "...", "helper": true}}],
   "footer": "What Heeler installed on tmux. Newer versions arrive with updates to the app."},
  "account": {"header": "Account", "rows": [{"title": "User", "value": "heeler"}, {"title": "Authentication", "value": "Password"}]},
  "remove": {"title": "Remove Host", "confirmation": {"title": "Remove tmux?", "message": "...", "button": "Remove Host", "cancel": "Cancel"}},
  "addByName": {"title": "Add by Name", "cancel": "Cancel", "turnOn": "Turn On", "kind": "Kind",
   "kinds": [{"kind": "herdrTUI", "title": "Herdr TUI", "placeholder": "Session (blank for default)"}]}},
 "trust": null, "alert": null}
```

- `hostId` is the record `hostDetail.open` named, null while no page is
  open. `page` is null once the Host is gone: leave the page, as iOS does.
  `recordId` is a record of the Host now (records come and go with its
  Servers): Edit opens it.
- `servers`: the header's spinner while `looking`, and its action (Scan Again,
  or Cancel when `cancels`). `failure` is why the last look found nothing
  (`summary`, `brief`, and `detail` behind `details` / `hideDetails`, and an
  Overlay Network's `signIn` link). `placeholder` stands in for no rows
  ("Looking for servers…", "No servers found"). A row with `hostId` is on: its
  title and chevron open the Server's page, its switch turns it off. One
  without is off, only a switch. `line` goes under the title, red when
  `problem`; `newTag` is a blue capsule for a Server found since the user
  last looked; `busy` puts a spinner in the switch's place. `missing` rows
  open the Setup Guide on `guide`.
- `savedMachines`: herdr's saved machines on the Host, when it has any.
  `state` `added` (the row opens that Host, `hostId`), `blocked` (dimmed: the
  footer says why), `add` (the row sends `hostDetail.addSavedMachine`; none
  does while another is `resolving`), or `resolving` (a spinner in place of
  `trailing`).
- `routes`: every route of the Host. `route` is the route's own fields, as
  the Host form edits them (`kind` `direct`, `overlay` or `jumpHost` picks
  iOS's icon and tint; `jump` when it uses a Jump Host). `tag` is In Use
  (green) or Failed (red); `subtitle` is red when `problem`. The header's
  action is Stop while `dialing` (with a spinner), else Reconnect. `footer` is
  red when `problem`.
- `keyReplacement`: after a look met a changed host key: the new key, the
  command that prints it on the Host (`copy`, then `copied`), the red trust
  row, the footer, and the `confirmation` to ask first.
- `updates`: Plugin & Helper (`HostUpdatesSection`), once Updates read the
  Host's plugin or Helper; null before. `updateAll` is the header's button
  (`updates.updateAll` with this page's `recordId`) when more than one is
  ready. Each row is an Updates row (see `hostUpdates`); one with `server`
  opens that record's Server page, with the Host Helper sheet up when
  `helper`.
- `account`: `rows` of title and value, and `copyDeviceKey` (`title`,
  `copied`, `key`) for a Device Key login.
- `trust`: a look met a key never trusted: an alert with `title`, `message`,
  `trust` and `decline` for `hostDetail.trust`. `alert`: why a switch, a
  removal or a saved machine failed, with its one `button`.

### Setup Guide

`host.setupGuide` answers with the sheet's every page:

```json
{"title": "Setup Guide", "done": "Done",
 "backends": [{"id": "herdrTUI", "title": "Herdr TUI"}], "platforms": [{"id": "macOS", "title": "macOS"}],
 "footer": "Heeler connects over SSH to a machine running Herdr TUI, Herdr Core, Tmux, or Rex.",
 "pages": [{"backend": "tmux", "platform": "linux", "title": "Set Up Tmux", "unsupported": null,
   "connected": "SSH is already connected.",
   "steps": [{"number": 1, "title": "Install and Start Tmux", "detail": "...", "items": [{"command": "tmux new -s main"}]}]}],
 "fullGuide": {"title": "Full Guide on GitHub", "url": "https://github.com/..."}}
```

`pages` has one page per backend and platform, so the two segmented pickers
switch without asking again. A page is `unsupported` (an info notice in place
of steps), or its `steps` (each item a `link` or a `command` block)
under the green `connected` line. Android opens the guide only where SSH
works already (Host detail's missing Servers and Add Host's Set One Up), so
it is always iOS's `alreadyConnected` guide; iOS's other one, from
Settings, whose last step adds the Host, is not offered.

## Host Helper

On a Herdr Core, Tmux or Rex Host, Usage reads through the Host Helper, a
background service Heeler installs on the Host (a systemd user service on
Linux, a LaunchAgent on macOS; `docs/guides/herdr-core.md#host-helper`). The
Server page of a Herdr Core, Tmux or Rex Server shows it as iOS's does: a Host
Helper row that opens the install sheet (`HostHelperSheet`), which lists what
an install writes, then installs, updates, repairs, turns linger on, or
removes it. A Helper update from Updates runs in this store too. The store is iOS's
`HostHelperStore`, one per Host, reading through the Console's connection
while there is one and dialing its own otherwise (pinned keys only).

| Piece | Where |
| --- | --- |
| Swift | `HeelerAndroid/BridgeHostHelper.swift` |
| The Helper's files | `helper.zlib`, packed as the iOS app packs it (`scripts/pack-bundled-resources.py`, through `android/scripts/pack-helper.py`). `build-app.sh` puts it in the APK's assets; at each start Kotlin copies it to `noBackupFilesDir/resources` and passes that folder as `resourcesDir`. Swift reads it with `HostHelperBundle.load(from: Bundle(path: resourcesDir))`: HeelerKit has no SwiftPM resources (no `Bundle.module`), and `Bundle.main` is the app process, so the folder is named explicitly. The Linux tests do the same (`test-bridge.sh`). |

### Commands

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `helper.open` | `hostId` (any record of the Host) | `{}`. The Server page shows: `hostHelper` snapshots now follow this Host, and Swift reads its Helper again (each open reads, as each visit to iOS's Server page does). `notFound` for an unknown record. |
| `helper.close` | `hostId` (optional) | `{}`. The Server page went away; ignored when `hostId` is not the one open. |
| `helper.install` | `hostId` | `{}` once the sheet's `install` action (Install, Update or Repair, whatever its `title` says) finished; how it went is in the snapshot (`failure`). `refused` when the sheet offers none, or while an action runs. |
| `helper.linger` | `hostId` | `{}` once Turn On Linger finished. `refused` when not offered. |
| `helper.remove` | `hostId` | `{}` once Remove finished. Ask first with `remove`'s `title`, `message`, `confirm` and `cancel`. `refused` when not offered. |

After a reading, Updates and the Console go by the Helper's new state and,
once the Usage tab was opened, Usage reads that Host again.

### `hostHelper`

```json
{"type": "hostHelper", "hostId": "...",
 "row": {"title": "Host Helper", "value": "Not Installed", "mark": null},
 "sheet": {"title": "Host Helper", "done": "Done", "checking": false, "status": "Not Installed",
  "needsAttention": false, "detail": "A background service for Agent Notifications, Live Activity, Usage, and Pi and Oh My Pi Chat.",
  "install": {"title": "Install", "running": false}, "busy": false, "running": null,
  "linger": null, "failure": null,
  "files": {"header": "Files This Writes", "locations": [{"title": "Helper", "summary": "~/.local/share/heeler/host-helper",
   "kind": "helper", "count": "87 files",
   "folder": {"name": "", "displayPath": "~/.local/share/heeler/host-helper", "count": "87",
              "folders": [{"name": "app", "displayPath": "...", "count": "85", "folders": [], "files": ["main.js"]}], "files": ["installed.json"]}}]},
  "remove": null}}
```

- `hostId` is the record `helper.open` named, null after `helper.close`.
  `row` and `sheet` are absent when no Server of the Host uses the Helper (a
  Herdr TUI Host has the Heeler plugin instead): show no row.
- `row`: the Server page's row. `mark`: `progress` (an action runs),
  `update` (iOS's blue arrow: a newer Helper is bundled) or `warning` (orange
  triangle: the Helper needs attention).
- `sheet`: the install sheet, section by section. `checking` shows a spinner
  in place of the `status` capsule (orange when `needsAttention`). `install`
  is the big button (`running` adds its spinner); `busy` disables every
  action. `linger` is the Systemd Linger section (`header`, `button`,
  `footer`), on Linux while linger is off. `failure` is why the last action
  failed, in red. `files` is Files This Writes: each location's row (`kind`
  `helper`, `service` or `extensions` picks iOS's folder, gear or puzzle
  glyph) opens its `folder`, whose `folders` come first and open in turn, then
  its `files`; `displayPath` goes under the list. `remove` is the red Remove
  row and its confirmation.

Usage leads here: a `usage` snapshot's `message` and a Hosts card row carry
`hostHelper` (a record's ID) when that Host's Usage waits on what this sheet
does (install, update or repair the Helper, or why it could not report).
Open that record's Server page over its Host's detail, with the sheet up, as
iOS does.

## Server page

A Server's page is iOS's `HostOnboardingView`, opened from an on Server's row
in Host detail: what Heeler installed for the Server (the Heeler Plugin row
on Herdr TUI, the Host Helper row from `hostHelper` otherwise), Preflight,
Rex's features, Start for a core or tmux that is not running, the core's
leaked variables, Claude Code hooks on a connected tmux Server, Usage,
herdr's sessions and an Overlay Network's sign-in. The store is iOS's
`HostOnboardingStore`: the checks run as the page opens, and the page dials
the Console again after checks that pass, checks again when the Console
reads the server stopped or back, and adopts its record once edited, as the
iOS page does.

| Piece | Where |
| --- | --- |
| Swift | `HeelerAndroid/BridgeServerPage.swift`; Usage's section in `HeelerAndroid/BridgeUsage.swift` (`serverUsage`) |
| Kotlin | `core/ServerPageModel.kt`, `ui/ServerPage.kt`, the Host Helper row and sheet in `ui/HostHelper.kt` |

### Commands

Every command but `server.open` answers `refused` while no page is open.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `server.open` | `hostId` (the Server's record) | `{}`. `serverPage` snapshots follow this record and its checks start. `notFound` for an unknown record, `refused` for one with no Server. |
| `server.close` | none | `{}`. The page went away: checks still running stop. |
| `server.runChecks` | none | `{}` once Run Checks Again's checks ended. |
| `server.cancelChecks` | none | `{}`. Cancel Checks: the checks stop, a trust prompt they put up is declined. |
| `server.trust` | `accept` (bool) | `{}`. Answers `trust`. `refused` when no key waits. |
| `server.trustNewKey` | none | `{}` once the key in `keyReplacement` is trusted for every record of the Host and the checks ran again. Ask first with its `confirmation`. |
| `server.start` | none | `{}` once Start Herdr Core or Start Tmux ran and the checks after it ended; how it went is the section's `note`. Ask first with the button's `confirmation`. `refused` when nothing can start. |
| `server.selectSession` | `name` | `{}`. A session of `sessions`: the record moves to it and the page checks it. A save that fails comes as `alert`. |
| `server.pluginAction` | none | `{}` once the plugin notice's `action` ran; a failure is in the action's `failure`. |
| `server.dismissAlert` | none | `{}`. The alert's button. |
| `server.hooks.load` | none | `{}`. Claude Code hooks' Try Again. |
| `server.hooks.review` | `root`, `adding` (bool) | `{}` once the change that adds (or removes) the hooks under that root is read for review. |
| `server.hooks.accept` | `root` | `{}` once the reviewed change is written. |
| `server.hooks.dismiss` | `root` | `{}`. Cancel on a review, or OK on a refusal or failure. |

### `serverPage`

```json
{"type": "serverPage", "hostId": "...",
 "page": {"title": "Tmux", "syncIssue": null, "keyReplacement": null,
  "integration": {"rows": [], "plugin": null, "hostHelper": true},
  "preflight": {"header": "Preflight", "running": false,
   "action": {"title": "Run Checks Again", "cancels": false, "enabled": true},
   "rows": [{"title": "SSH connection", "status": "passed", "hint": null}], "footer": "Tmux 3.5a"},
  "rex": null,
  "start": [{"id": "tmux", "button": {"title": "Start Tmux", "running": false,
    "confirmation": {"title": "Start Tmux?", "message": "...", "button": "Start", "cancel": "Cancel"}},
    "explanation": null, "command": null, "note": null}],
  "environment": null,
  "hooks": {"header": "Claude Code Hooks", "footer": "...", "loading": false, "failure": null, "tryAgain": "Try Again",
   "roots": [{"id": "/home/heeler/.claude", "title": "Default", "path": "/home/heeler/.claude", "state": "read",
              "status": "Off", "add": "Add Hooks"}], "accountsUnreadable": null},
  "usage": {"header": "Usage", "summary": null,
   "message": {"text": "Usage needs the Host Helper. See this Host's details.", "loading": false},
   "limit": null, "open": "Open in Usage"},
  "sessions": null, "signIn": null},
 "trust": null, "alert": null}
```

- `hostId` is the record `server.open` named, null after `server.close`.
  `page` is null once the record is gone: leave the page.
- `syncIssue`: why a connected Server's Agents could not be synced (orange
  arrows). `keyReplacement`: as in `hostDetail`, for `server.trustNewKey`.
- `integration`: where a paired herdr lives (`rows`), the Heeler Plugin row
  (`plugin`: `mark` `progress`, `update`, `warning` or `info` when there is
  something to do, and its `notice` sheet: `message`, `commands`, `notes`,
  the `action` Heeler can run with its `failure`, and `runChecks`), and
  whether the Host Helper row shows (`hostHelper`; the row is the
  `hostHelper` snapshot's). Null for a Server with none of them.
- `preflight`: each check's `status` (`passed`, `failed` with its `hint`,
  `blocked`, or `pending` while it runs); the header's action is Cancel
  Checks while `running`, Run Checks Again (disabled unless `enabled`)
  otherwise; `footer` is the version the checks read.
- `rex`: on a Rex Server, value rows (`text` and `value`) and lines
  (`secondary` in gray).
- `start`: a section per server that is not running (`id` `core` or
  `tmux`): its Start `button` (busy while `running`), or the `command` to
  run on the Host with its `explanation`; `note` says how the last Start went.
- `environment`: the core's (or tmux's) leaked variables, each `name` over
  what it `breaks`, the fix as `footer`.
- `hooks`: a connected tmux Server's Claude Code hooks. Each root's `state`:
  `busy` (a spinner), `read` (`status`, and `add` / `remove` for
  `server.hooks.review`), `review` (the `change` lines, red `-` or green `+`
  with `noNewline`, and the `folder` of files it adds, then `apply` and
  `cancel`), or `message` with `ok`.
- `usage`: the Host's 30 days (`summary`: `cost` and `tokens`, or redacted
  placeholders while they are null; `days` is each day's cost on the
  calendar's ramp, 0 to 4, oldest first, the last one today, outlined), or a
  `message` (a spinner when `loading`); the tightest Usage Limits window
  (`limit`); `open` shows this Host on the Usage tab (`usage.scope`).
- `sessions`: herdr's sessions on a Herdr TUI Server, the `selected` one
  checked; a row that is not `enabled` is dimmed.
- `signIn`: an Overlay Network waits on a browser sign-in at `url`.
- `trust` and `alert` as in `hostDetail`.

## Updates

Every Host's Heeler Plugin and Host Helper is iOS's `HostUpdatesStore`
(ADR 0048), fed as `HeelerAppModel` feeds it: each Host is read as it
connects, and every reading of a plugin or Helper made elsewhere (a Server
page's checks, the Host Helper sheet) goes to it. Host detail lists its Host's
in Plugin & Helper; a failed row opens Updates (`HostUpdatesView`) on that
item's page (`HostUpdateDetailView`). A Helper update runs in the Host's
Helper store (see "Host Helper"), which reads the Helper's files from
`resourcesDir`. The prompt iOS opens after an app update, and the card and
badge on the Hosts list, are not on Android yet.

| Piece | Where |
| --- | --- |
| Swift | `HeelerAndroid/BridgeHostUpdates.swift` |
| Kotlin | `core/HostUpdatesModel.kt`, `ui/HostUpdates.kt` |

### Commands

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `updates.open` | none | `{}`. Updates shows: what updated stays marked while it does. |
| `updates.close` | none | `{}`. Updates went away. |
| `updates.update` | `item` (a row's `id`) | `{}`. Starts that row's Update, Retry or Repair; how it goes is in the snapshots. `notFound` for an unknown `item`. |
| `updates.updateAll` | `hostId` (optional, any record of the Host) | `{}`. Starts every update, retry and repair that can start, on that Host only with `hostId`. |

### `hostUpdates`

```json
{"type": "hostUpdates", "title": "Updates", "done": "Done", "removed": "Host removed",
 "sections": [{"header": "Helper Box", "rows": [{"id": "helper.<record>", "component": "helper", "title": "Host Helper",
   "subtitle": "Tmux · 0.5.20 → 0.5.25", "warning": false, "wraps": false, "trailing": {"kind": "pill", "text": "Update"},
   "opens": false, "server": null}], "notes": [], "guide": null}],
 "upToDate": {"header": "Up to Date", "rows": [{"title": "herdr-tui", "subtitle": "Heeler Plugin · Herdr TUI", "value": "0.14.0"}]},
 "bar": {"progress": null, "action": "Update All"},
 "details": [{"id": "helper.<record>", "title": "Host Helper", "header": "Helper Box · Tmux",
   "rows": [{"title": "Installed", "value": "0.5.20"}, {"title": "In This App", "value": "0.5.25"}],
   "footer": null, "standing": {"kind": "update", "title": "Update"},
   "retry": null, "copy": null, "copied": null, "details": null}]}
```

- A row (`HostUpdateRow`): `title` over `subtitle` (orange when `warning`,
  wrapping when `wraps`), and its `trailing`: `pill` (Update, Retry or Repair:
  `updates.update`), `waiting`, `progress`, `updated` (the version, a green
  check) or `value` (what the Host holds, the warning glyph when
  `attention`). `opens`: the row's label opens its page in `details`.
  Commands name a row by its `id` as `item`.
- `sections`: the Hosts with something to do, their `notes` and a `guide`
  link (How to Update Manually) after a failure. `upToDate`: the rest.
- `bar`: the page's one button: a run's `progress`, or the `action` that
  starts every update (`updates.updateAll`); null for none.
- `details`: every item's page: the versions, the `footer` under a failed
  one, its `standing` (`failure` with `message`, `detail` and `guide`;
  `updating`; `upToDate`; `update`), and for a failure the bar's `retry`
  (`updates.update`) and Copy Details (`copy`, `copied`, what it copies in
  `details`). An item no longer listed shows `removed`.

## Add Host

Add Host is iOS's `NewHostWizardView` over HeelerKit's `NewHostWizard`, a
sheet of three steps: Connect (Address, User, More Options, Authentication,
and why the last attempt failed), Trust (the key's fingerprint), Servers
(what a look found, checked to turn on, the Name, herdr's saved machines).
Swift holds the wizard and its draft and writes every word; the sheet shows
while it has one open, over whichever screen opened it. Nothing reaches the
catalog before the last step, unless the user picks Save Without Connecting.
More Options is the first route's page (`BridgeRouteFields`, as Edit Host's),
with Find on Local Network, Choose from Tailnet… and Add Overlay Network….
Left out, as Android has none of them: the SSH Certificate picker, and Scan
to Pair's Add Host on a paired machine.

| Piece | Where |
| --- | --- |
| Swift | `HeelerAndroid/BridgeNewHost.swift`; Authentication in `BridgeAuthentication.swift`, shared with Edit Host |
| Kotlin | `core/NewHostModel.kt`, `ui/NewHost.kt`, `ui/HostAuthentication.kt`, `ui/HostRouteFields.kt`, on the shared list kit `ui/IosForm.kt` |

### Commands

Every command but `onboarding.open` answers `refused` while no Add Host is
open. A button in the snapshot names its command: send `onboarding.<command>`.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `onboarding.open` | `network` and `peer` (optional: a tailnet machine from `overlays`' `machines`) | `{}`. Opens Add Host on a blank draft, or on the machine's address and name routed through the network, as iOS's Add Host… on a peer. Closes one already open. Host detail's `hostDetail.addSavedMachine` opens one too. |
| `onboarding.close` | none | `{}`. Cancel, or the sheet swiped away: a key trusted for a Host never saved is forgotten. |
| `onboarding.set` | `field` (`address`, `user`, `password`, `auth`, `name`), `value` | `{}`. |
| `onboarding.setRoute` | `field` (`address`, `port`, `jumpAddress`, `jumpPort`, `jumpUser`, `network`), `value` | `{}`. More Options: the first route. |
| `onboarding.findLocal` | none | `{}`. Opens Find on Local Network for the first route (`localNetwork`). |
| `onboarding.choosePeer` | none | `{}`. Opens Choose from Tailnet… for the first route's network (`overlayPeers`). |
| `onboarding.retryKey` | none | `{}`. Try Again on `keyProblem`. |
| `onboarding.replaceKey` | none | `{}`. Replace RSA Key, after its `confirmation`. A failure comes as `alert`. |
| `onboarding.connect` | none | `{}`. Connect, or Try Again: the look runs on, through Trust to Servers, or back to Connect with `failure`. `refused` while the draft cannot connect. |
| `onboarding.trust` | none | `{}`. Trust and Continue. `refused` when no key waits. |
| `onboarding.decline` | none | `{}`. Don't Trust: Add Host closes. |
| `onboarding.back` | none | `{}`. Back from Trust: the attempt ends, the form is as it was. |
| `onboarding.toggle` | `kind`, `name` (a Servers row's) | `{}`. Checks or unchecks the Server. `refused` for one on already. |
| `onboarding.scanAgain` | none | `{}`. Scan Again, when no Server was found. |
| `onboarding.finish` | none | `{"hostId": "..."}` once the Host is saved with the checked Servers on (or Save Without Connecting, or Done / Turn On for a Host in the catalog); Add Host then closes, unless a Server did not turn on, which comes as `alert`. `failed` when nothing could be saved. |
| `onboarding.dismissAlert` | none | `{}`. The alert's button; after a save, Add Host closes. |

### `onboarding`

```json
{"type": "onboarding",
 "wizard": {"id": "...", "title": "New Host", "step": "connect",
  "steps": {"current": 0, "titles": ["Connect", "Trust", "Servers"], "label": "Step 1 of 3, Connect"},
  "leading": {"title": "Cancel", "command": "close", "enabled": true, "busy": false}, "dismissible": true,
  "keyboard": {"title": "Connect", "command": "connect", "enabled": true, "busy": false},
  "primary": {"title": "Connect", "command": "connect", "enabled": true, "busy": false}, "secondary": null, "fills": 0,
  "connect": {"failure": null,
   "address": {"header": "Address", "address": {"value": "127.0.0.1", "placeholder": "Address"},
    "findLocal": "Find on Local Network", "user": {"value": "heeler", "placeholder": "User"},
    "moreOptions": "More Options", "footer": "Port 2722. Add a Jump Host or an overlay network under More Options."},
   "auth": {"header": "Authentication", "method": "password", "methods": [], "password": "Password"}, "enabled": true},
  "trust": null, "servers": null,
  "moreOptions": {"title": "Route 1", "fields": {"networkLeads": false, "address": {}, "jump": {}, "network": {}}},
  "alert": null}}
```

- `wizard` is null while no Add Host is open: the sheet goes.
- `step`: `connect`, `trust` or `servers`, with that step's section
  (`connect`, `trust`, `servers`). `steps` draws the indicator (bars in the
  tint up to `current`) and `label` is what TalkBack reads.
- `leading` is Cancel (`close`) or, on Trust, Back (`back`). `dismissible`:
  a swipe may close the sheet (on Connect, while not connecting).
- `primary` and `secondary` are the bottom bar's buttons: Connect (busy while
  connecting), Try Again and Save Without Connecting, Trust and Continue and
  Don't Trust (Looking for servers…, busy, once trusted), Add Host with N
  Servers or Add Host Without Servers, Scan Again. `keyboard` takes the bar's
  place as a toolbar capsule while the keyboard is up (Connect or Try Again,
  Save), as iOS does.
- `connect.failure`: why the last attempt failed (`summary`, `brief`, and
  `detail` behind `details` / `hideDetails`), in Add Host's words for a
  rejected login; `copyDeviceKey` (`title`, `copied`, `text`) and
  `switchToPassword` for a rejected key, `signIn` for an Overlay Network
  waiting on a sign-in. `connect.auth` is Authentication as in `hostForm`.
  Text fields read their values again when `fills` changes; `enabled` is
  false while connecting.
- `trust`: the hero (`title`, `message`), the `fingerprint` under `header`,
  the `command` that prints it (`copy`, then `copied`), the `footer`.
- `servers`: `header` (Servers on the address), `rows` (`kind`, `name`,
  `title`, `subtitle`, `checked`, `alreadyOn` greyed and fixed on a Host in
  the catalog) and `footer`; with none found, `empty` (`title`, `detail`) and
  `setUp` (`header`, rows of `title`, `note` and a `guide` opening
  `host.setupGuide`, `footer`). `name` (`header`, `field`)
  for a new Host. `savedMachines` (`header`, rows of `title` and `subtitle`,
  `footer`) when herdr saved machines on it.
- `moreOptions`: the first route's page (`title`, `fields` as a `hostForm`
  page's).
- `alert`: why saving stopped (Could Not Finish) or Replace RSA Key failed,
  with its one `button`.

## Edit Host

Edit Host is iOS's `HostFormView`, a sheet over Host detail or the Hosts
list: Host (Name, Icon, User), Routes (each route's page, Add Route's page,
the header's Edit and Done, delete and reorder), and Authentication (Device
Key, RSA Key or Password). Swift holds the draft (`HostDraft`, the one iOS
edits) and writes every word; Save puts the whole draft on every record of
the Host through `HostStore.updateHost`, as iOS does. Android has no SSH
certificate profiles, so the SSH Certificate picker never shows; the RSA Key
is made and signs with `_CryptoExtras` (see NOTES.md).

A route's page is iOS's `HostRouteFields` (Address, Jump Host, Network) and
`BridgeRouteFields` builds it, for Add Host's More Options page too. From it
open Find on Local Network (`localNetwork`, below), Choose from Tailnet…
(`overlayPeers`) and Add Overlay Network… (Settings' Add Network form; the
new network becomes the route's).

| Piece | Where |
| --- | --- |
| Swift | `HeelerAndroid/BridgeHostForm.swift`, `BridgeAuthentication.swift`, `BridgeRouteFields.swift`, `BridgeLocalNetwork.swift`, `BridgeOverlayPeers.swift` |
| Kotlin | `core/HostFormModel.kt`, `core/Bonjour.kt`, `ui/EditHost.kt`, `ui/HostAuthentication.kt`, `ui/HostRouteFields.kt`, on the shared list kit `ui/IosForm.kt` |

### Commands

Every command but `hostForm.open` answers `refused` while no form is open. A
route is named by its `route` ID from the snapshot.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `hostForm.open` | `hostId` (any record of the Host) | `{"hostId": "..."}`: the record the form edits, which `hostForm` snapshots carry. Replaces a form already open. `notFound` for an unknown record. |
| `hostForm.close` | none | `{}`. The sheet went away (Cancel, or after Save): the draft and its sheets go. |
| `hostForm.set` | `field` (`name`, `icon`, `user`, `auth`, `password`), `value` (a string: an icon's `icon`, an auth `method`) | `{}`. |
| `hostForm.setRoute` | `route`, `field` (`address`, `port`, `jumpAddress`, `jumpPort`, `jumpUser`, `network`), `value` (`network`: a network's ID or `""` for Direct) | `{}`. Edits a route of the draft, or Add Route's. |
| `hostForm.editRoutes` | `editing` (bool) | `{}`. The Routes header's Edit and Done; edit mode needs two routes or more. |
| `hostForm.moveRoute` | `from`, `to` (places in the routes) | `{}`. The route at `from` moves to `to`. |
| `hostForm.deleteRoute` | `route` | `{}`. Keeps at least one route. |
| `hostForm.newRoute` | none | `{"route": "..."}`. Add Route: `newRoute` is its page, on a copy of the draft. |
| `hostForm.saveNewRoute` | none | `{}`. New Route's Save: the route joins the draft. `refused` until it has an address and a port. |
| `hostForm.discardNewRoute` | none | `{}`. Back from New Route: nothing joins. |
| `hostForm.save` | none | `{"saved": true}` once the Host has the draft (the form then closes), or `{"saved": false}` with the reason in `alert`. |
| `hostForm.dismissAlert` | none | `{}`. The alert's button. |
| `hostForm.retryKey` | none | `{}`. Try Again on `keyProblem`. |
| `hostForm.replaceKey` | none | `{}`. Replace RSA Key, after its `confirmation`. A failure comes as `alert`. |
| `hostForm.findLocal` | `route` | `{}`. Opens Find on Local Network for the route: `localNetwork` snapshots follow. |
| `hostForm.choosePeer` | `route` | `{}`. Opens Choose from Tailnet… for the route's network: `overlayPeers` snapshots follow. `refused` for a route on no network. |

### `hostForm`

```json
{"type": "hostForm", "hostId": "...",
 "form": {"title": "Edit Host", "cancel": "Cancel", "save": "Save", "canSave": true, "unsaved": false, "fills": 0,
  "host": {"header": "Host", "name": {"value": "tmux", "placeholder": "Name (optional)"},
   "icon": {"title": "Icon", "selected": "server", "choices": [{"icon": "server", "title": "Server", "symbol": "server.rack"}]},
   "user": {"value": "heeler", "placeholder": "User"}},
  "routes": {"header": "Routes", "toggle": null, "editing": false,
   "rows": [{"route": "...", "kind": "direct", "title": "127.0.0.1:2722", "subtitle": "Direct", "valid": true}],
   "delete": null, "addRoute": "Add Route", "footer": "Add another way to reach this Host, ..."},
  "auth": {"header": "Authentication", "method": "password",
   "methods": [{"method": "deviceKey", "title": "Device Key"}, {"method": "rsaKey", "title": "RSA Key"}, {"method": "password", "title": "Password"}],
   "password": "Password (blank keeps current)", "key": null, "keyProblem": null, "footer": null},
  "pages": [{"route": "...", "title": "Route 1", "delete": null, "save": null, "canSave": null,
   "fields": {"networkLeads": false,
    "address": {"header": "Address", "address": {"value": "127.0.0.1", "placeholder": "Address"},
     "port": {"value": "2722", "placeholder": "Port"}, "findLocal": "Find on Local Network"},
    "jump": {"header": "Jump Host", "address": {"value": "", "placeholder": "Jump Host address (optional)"},
     "port": null, "user": null, "footer": "Leave blank to connect to the Host directly."},
    "network": {"header": "Network", "title": "Network", "selected": "", "choices": [{"network": "", "title": "Direct"}],
     "peer": null, "addNetwork": "Add Overlay Network…", "footer": "Direct uses this device's own network connection. ..."}}}],
  "newRoute": null, "alert": null}}
```

- `form` is null while no form is open. `canSave` enables Save; `unsaved`
  (the draft differs from the Host) keeps the sheet from closing but by
  Cancel, as iOS keeps it from being swiped away.
- Text fields keep what the user types and send it with `hostForm.set` or
  `hostForm.setRoute`; they take the snapshot's values again only when
  `fills` changes, which Swift bumps when it fills a field itself (a machine
  from the local network, a peer).
- `host.icon.choices`: iOS's twelve icons, each with its SF Symbol `symbol`.
- `routes`: rows as `HostRouteRow` (`kind` `direct`, `overlay` or `jumpHost`
  for the tile; the title red when not `valid`). `toggle` is the header's
  Edit or Done (`title`, and `label` for TalkBack), with two routes or more;
  in edit mode (`editing`) rows show delete and a drag handle, `delete`
  titles the swipe action, and `addRoute` is null.
- `auth`: `password` is the password field's placeholder (Password); `key`
  the line to register (`line`, `copy`, `copied`), with `footer` (Device Key,
  RSA Key); `keyProblem` the red `label` and its `action` (Try Again, or
  Replace RSA Key asking `confirmation` first).
- `pages`: each route's page, titled Route 1, 2, …; `delete` (Delete Route)
  with two routes or more. `newRoute`: Add Route's page, with `save` and
  `canSave`. `fields` (`BridgeRouteFields`): Network comes first when
  `networkLeads`; `jump.port` and `jump.user` show with a Jump Host address;
  `network.peer` is Choose from Tailnet… (`title`) or the chosen peer
  (`label`, `value`), with the route on a network.
- `alert`: why Save, or Replace RSA Key, failed, with its one `button`.

### Local network

Find on Local Network is iOS's `LocalMachinePickerView` over HeelerCore's
`LocalMachinePickerModel`. Its browser is Kotlin's NsdManager: Swift asks
with events, Kotlin answers with commands (`core/Bonjour.kt`). Swift picks the
address a Route keeps: the first IPv4, else a routable IPv6 without its
scope; a link-local address only, or none, is iOS's error.

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `localNetwork.pick` | `machine` (a row's `machine`) | `{}`. Resolves the machine; once it answers, the route takes its address and port (and an unnamed Host its name) and the sheet closes. |
| `localNetwork.retry` | none | `{}`. Try Again after `searchError`. |
| `localNetwork.close` | none | `{}`. Cancel. |
| `bonjour.found` | `machines` (array of `{"name", "serviceType", "domain"}`) | `{}`. Every `_ssh._tcp` service NsdManager knows now. |
| `bonjour.waiting` | none | `{}`. The search waits for the network. |
| `bonjour.failed` | `message` | `{}`. The search failed for good. |
| `bonjour.resolved` | `request`, `name`, and `addresses` (array) and `port`, or `failure` (a message) | `{}`. Answers `bonjourResolve`. |

```json
{"type": "localNetwork", "sheet": {"title": "Local Network", "cancel": "Cancel", "searchError": null,
 "machines": [{"machine": "MacBook 128|_ssh._tcp.|local.", "name": "MacBook 128"}], "placeholder": null,
 "resolving": null, "footer": ["Machines that offer SSH on this network. ..."], "resolveError": null}}
{"type": "bonjour", "searching": true}
{"type": "bonjourResolve", "request": 1, "name": "MacBook 128", "serviceType": "_ssh._tcp.", "domain": "local."}
```

- `sheet` is null while the sheet is closed. `placeholder` (`text`, a spinner
  while `searching`) stands in for no rows; `resolving` is the row with a
  spinner; `searchError` (`message`, `retry`) replaces the list; `footer`
  lines go under it; `resolveError` is red under them.
- `bonjour`: start NsdManager's search for `_ssh._tcp` when `searching`, stop
  it otherwise. `bonjourResolve`: resolve that service; Swift gives up after
  5 s.

### Choose from Tailnet…

iOS's `OverlayPeerPickerView`: the route's network's peers, once its node is
online (opening the sheet connects it), to fill the route's first hop (the
Jump Host's address when the route has one, else the Host's).

| `cmd` | Arguments | Result |
| --- | --- | --- |
| `overlayPeers.query` | `query` | `{}`. The search field: peers whose name or address contains it. |
| `overlayPeers.style` | `style` (`ipAddress`, `machineName`) | `{}`. Fill In. |
| `overlayPeers.pick` | `peer` | `{}`. The route takes the peer's address in that style (an unnamed Host its name); the sheet closes. |
| `overlayPeers.retry` | none | `{}`. Try Again. |
| `overlayPeers.stop` | none | `{}`. Stop Connecting. |
| `overlayPeers.close` | none | `{}`. Cancel. |

```json
{"type": "overlayPeers", "sheet": {"title": "Test Tailnet", "cancel": "Cancel", "phase": "loaded",
 "styles": {"title": "Fill In", "selected": "ipAddress", "choices": [{"style": "ipAddress", "title": "IP Address"}],
  "footer": "The IP address stays the same while the machine is in the tailnet."},
 "header": "Choose the Host", "search": "Name or address", "empty": null,
 "peers": [{"peer": "...", "name": "heeler-test-host", "address": "100.64.0.1", "reachability": "Relayed",
  "online": true, "host": null, "chosen": false}]}}
```

- `phase`: `loading` (`loading`: its text and Stop Connecting), `loaded`,
  `failed` or `cancelled` (`status`: `title` and `value`, `explanation`, a
  `signIn` link, `retry` and `footer`).
- A peer: `address` in the chosen style, `reachability`, a green or gray
  dot from `online` (none when null), the `host` tag when another Host
  already reaches it, and the check when `chosen`.

## Platform services

| Service | How |
| --- | --- |
| Secret storage (`KeychainSecretStore.backend`) | Swift keeps secrets in AES-GCM sealed files under `filesDir/secrets`, keyed by `secretKey`. Kotlin keeps `secretKey` itself sealed by an Android Keystore key. |
| Network path (`NetworkPathChanges.report`) | The `network.path` command. |
| Files and caches | `filesDir` and `cacheDir` in the start config. Swift sets `XDG_CONFIG_HOME`, `XDG_DATA_HOME`, `XDG_CACHE_HOME` and `TMPDIR` from them before any store runs. |
| UserDefaults | `filesDir/config/defaults.plist`, a property list Swift reads at `start` before any store and writes, through a temporary file and a rename, after every command (before its reply) and whenever the Host catalog changes. CoreFoundation on Android writes nothing, and off Apple platforms it overwrites its file in place. |
| App lifecycle | `app.foreground` and `app.background`. |
| Local network search | NsdManager, over the `bonjour` events and commands (see "Edit Host"). The bridge hands its browser to each Find on Local Network, so `BonjourServiceBrowser.backend` stays unset. |

Nothing else in README's seam table is installed yet: images, voice, push and
the banner sound stay unavailable, as README describes.

## Test host

`android/scripts/test-host.sh start [tmux|herdr|core|systemd]` builds (first run) and
starts a Debian 13 container with OpenSSH and one backend. Each backend's
binary is the official one, checked against the SHA-256 its release lists.

| Backend | Container | Mac port | Server | Agent pane | Shell pane |
| --- | --- | --- | --- | --- | --- |
| `tmux` (the default) | `heeler-android-host` | 2222 | tmux 3.5a, session `main` | window 0 | window 1 |
| `herdr` | `heeler-android-herdr` | 2224 | Herdr TUI 0.9.5 (`herdr server`, headless) with the Heeler plugin, workspace `main` | tab 1, `w1:p1` | tab 2, `w1:p2` |
| `core` | `heeler-android-core` | 2225 | Herdr Core 0.1.23 at `~/.local/bin/herdr-core`, no desktop app | terminal `claude` | terminal `shell` |
| `systemd` | `heeler-android-systemd` | 2226 | tmux 3.5a as on `tmux`, on a host whose PID 1 is systemd, with Node.js 20, where the Host Helper installs | window 0 | window 1 |

| | |
| --- | --- |
| From the Mac | `ssh heeler@localhost -p PORT`. The port listens on 127.0.0.1 only; `HEELER_TEST_HOST_PORT` changes the one being started. `HEELER_TEST_HOST_SUFFIX` (appended to the container names) and `HEELER_TEST_HOST_PORT_OFFSET` (added to the ports) run a second set beside the first, for example `-usage` and 100. |
| From an emulator | `10.0.2.2` (the Mac's localhost) and the port, or `adb reverse tcp:PORT tcp:PORT` and `localhost` |
| From a phone over USB | `adb reverse tcp:PORT tcp:PORT`, then `localhost` and the port |
| From other containers | the container's name, port 22, on the docker network `heeler-android` |
| Login | user `heeler`, password `heeler-pass`; or the device key, once its line is in `/home/heeler/.ssh/authorized_keys` |
| Host key | ed25519, made once per image, so it stays the same across restarts; each image has its own |

The hosts can run at once. On each, the agent pane runs
`android/testhost/claude`, a stand-in for Claude Code that Heeler detects as
a `claude` agent, and the shell pane a plain bash. A second stand-in runs in
`~/web-app`, in a workspace of its own (tmux session and Herdr workspace
`web`, Herdr Core terminal `web`), so there are agents to switch between and
group. Both agents' folders are Git checkouts (branches `main` and
`feature/login`) with 3 lines added, 1 removed and a file not yet tracked.
`claude` on the login PATH (`~/.local/bin`) starts one more stand-in, in a
session of its own, so New Agent finds Claude Code and starts it.

- Its Chat starts with the captured transcript
  `Tests/HeelerTests/ChatFixtures/claude/probe1-transcript.jsonl`. A message
  sent to it gets an echo reply. A message that starts with `run ` (for
  example `run touch x`) blocks on a Bash permission dialog. Option 1 runs
  the command, and option 4 or Esc declines it.
- For Chat's checks, `markdown` gets a reply that uses every Markdown feature
  Chat draws, `tools` a turn of reasoning and five tool calls before its
  answer, and `long N` N more turns with long replies (a few hundred push the
  transcript past the 1 MB Chat reads first).
- For the question and plan cards, `ask` (one single-select question),
  `askmulti` (one multi-select question) and `askform` (a multi-select and a
  single-select question, with tabs and the review page) block on Claude
  Code's AskUserQuestion dialog, and `plan` on its ExitPlanMode dialog, drawn
  as the captures in `Tests/HeelerTests/ChatFixtures/screens/claude` show
  them. They take Claude Code's keys (digits, arrows, Enter, pasted text, Tab
  and left/right between pages, shift+tab to approve a plan with the note
  typed, Esc to decline and end the turn), and each answer writes the
  `tool_result` and `toolUseResult` Claude Code writes.
- Its status reaches Heeler as Claude Code's does on each server: on tmux
  it sets `@heeler-status` as Heeler's hook does; on Herdr TUI it reports its
  session as herdr's Claude Code integration does, and herdr reads the status
  off the screen; on Herdr Core it writes OSC 7501 Program Status reports.

Only the Herdr TUI host has Usage, and it gets it as a real Host does. Its
image (`heeler-android-herdr:2`, built on `:1`) adds Node.js 20 and npm. Each
start copies the repository's `plugin/` to `~/heeler-plugin`, builds it with
the manifest's `npm ci --omit=dev` (from the image's npm cache) and runs
`herdr plugin link` before the server starts. The plugin's startup hook
then records its runtime, so the app's Usage read (`plugin.list` for the
root, `usage-query.js` over SSH) runs the plugin's own scan and limits code.

`android/testhost/usage-fixture.py` writes 30 days of Claude Code, Codex and
Antigravity CLI transcripts in each program's format: one heavier day 3 days
back, and about 2% of the tokens on models outside `pricing.json`. Its token
counts come from a seed alone; `usage-fixture.py --totals` prints each
program's 30-day totals. Day k sits in the 5 minutes before the start time
minus k days, so in any time zone each of the 30 days has usage until the
next midnight there (unless the host started in the 5 minutes after one).
Each stand-in chat reply adds 2 Claude Code tokens.
`android/testhost/cli` is the `claude`, `codex` and `agy` the plugin finds
(`~/.local/bin`, `~/.antigravity/bin`), and answers their Usage Limits
requests: Claude Code (plan max 5x, read only with Claude Code limits on)
5-hour 12% and weekly 30%, Codex (plus) 5-hour 22% and weekly 57%,
Antigravity Gemini 5-hour 9% and weekly 36% and Claude & GPT 5-hour 4% and
weekly 18%. 5-hour windows reset 2 hours after the read, weekly ones 3 days
after. `claude` with any other arguments runs the agent stand-in.
`docker exec -u heeler heeler-android-herdr /opt/testhost/check-usage.py
[ZONE]` reads Usage as the app does and fails unless all of this is there.

On the tmux and Herdr Core hosts the app reads Usage through the Host
Helper, a systemd user service, and these containers have no systemd. The
app lists the Host Helper as not available there, and Usage says it needs
the Host Helper.

The `systemd` host is where the Host Helper installs: systemd runs as PID 1
(the container is privileged, with a cgroup namespace of its own and 768 MB),
sshd is its `ssh.service`, Debian's Node.js 20 is on the PATH, and a polkit
rule lets `heeler` turn linger on for itself, which starts off. Its tmux
fixture is the `tmux` host's, with the Herdr TUI host's 30 days of
transcripts and Usage Limits stand-ins (`testhost/systemd-start.sh`), so
Usage reads figures once the Helper is installed.

`test-host.sh stop [tmux|herdr|core]` removes the container. Each start
begins from the same state: the transcript, the panes, the status counts and
the Usage files are fresh.

## Tests

    android/scripts/test-bridge.sh

starts each test host (`BACKENDS`, default `tmux herdr core`) and runs
`HeelerAndroidTests` against it on Linux (the `heeler-swift-linux:6.4.3`
image, corelibs Foundation as on Android) joined to the `heeler-android`
network, one process per host. The tests drive `HeelerBridge` through JSON
commands exactly as Kotlin does and read what it sends back. The bridge
reads the Host Helper from a `helper.zlib` packed by `pack-helper.py`, as
the app does.

    BACKENDS=systemd android/scripts/test-bridge.sh

runs only `BridgeHostHelperEndToEndTests` on the `systemd` host: the Server page
reads the Helper as not installed and Usage leads there, the sheet lists the
files and installs it, linger goes on, Usage reads its figures through the
Helper, and Remove takes it away.

    android/scripts/smoke-bridge.sh

runs the JNI layer on the connected device or emulator: a small Java app
around `libheelerandroid.so` adds the test host (`tmux` unless the first
argument names another backend) through `adb reverse`, types into a terminal,
and chats with the stand-in Claude Code. It checks that every callback arrives
on the main thread. Then it force-stops the app and starts it again: the Host
must be listed at once and connect without asking about its key. It uses a
test host that is already running as it is, and uninstalls itself.

## Decisions

Choices made without the owner, each easy to change:

- Secrets are sealed by Swift with a key Kotlin supplies, instead of Swift
  calling Kotlin for each read and write. This keeps every JNI call one-way
  (Kotlin to Swift, or Swift to Kotlin on the main thread) and lets the Linux
  tests cover the store.
- Strings cross JNI as UTF-16 (`GetStringRegion`, `NewString`), because JNI's
  "UTF" functions use Modified UTF-8 and break emoji.
- Hosts are listed per record, with `machine` to group them, which keeps edits
  and removals per machine as on iOS.
- Keyboard-interactive (2FA) prompts are declined: the app offers password and
  device-key logins only.
- GitHub reads are off: the Android UI does not show GitHub yet.
- Usage is on, as on iOS. Widgets and background refresh are not built
  (`PLAN.md`, Decided), so Usage reads only while the app is open.
