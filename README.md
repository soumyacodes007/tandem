# Tandem

**A voice agent for Android that sees your screen and taps, types and swipes for you.**

Say "open Clock and set an alarm for 7 am" or type it, and watch it happen. Tandem reads what is
on the screen, asks an AI model what to do, and acts like a finger would. A small pill at the
top shows what it is doing, with a Stop button. Talk while it works to change course.

- **Native Android app.** Kotlin and Jetpack Compose. It installs like any app and needs no computer,
  cable or developer mode, and it keeps working after a restart.
- **Fast.** Each action runs the moment the model finishes writing its line. The screen is read
  while you are still talking. Short requests ("go back", "open Chrome", "scroll down", "stop")
  run instantly without any model.
- **Any model.** OpenRouter, Google Gemini, OpenAI, or a model on your own computer (Ollama,
  LM Studio). Anything that speaks the OpenAI chat format and understands images.
- **Precise.** The model sees a numbered list of the buttons and fields on screen (from Android's
  accessibility tree) plus a screenshot, and says `tap #12` instead of guessing coordinates.
- **You stay in charge.** It does what you asked without nagging. By default only paying, buying and
  wiping data wait for a short countdown you can cancel. You can turn that off, or extend it to
  sending and deleting, under **Model → Ask before risky steps**. The check runs in code, not
  just in the prompt. It never types into password fields, and "Stop" works at any time.

> Status: early. Unit tests pass and it has been tested end to end on an Android 17 emulator. It
> has not been tested on many real phones yet. You bring your own API key.

## Install

1. Download the APK from the latest [release](../../releases), or from the latest CI run's
   artifacts, and open it on your phone. Allow installing from your browser or files app.
2. Open **Tandem** and follow the setup list:
   - **Accessibility:** Settings → Accessibility → Tandem → On. If the switch is greyed out
     (Android 13+ restricts sideloaded apps), open Settings → Apps → Tandem → ⋮ → **Allow
     restricted settings**, then try again.
   - **Microphone** and **notifications:** tap Allow.
   - **Model:** tap Set up, pick a provider, paste your key, then use **Test connection**.

Android 11 or newer.

### Choosing a model

| Provider | Address | Model (default) | Key |
|---|---|---|---|
| OpenRouter | `https://openrouter.ai/api/v1` | `google/gemini-3.5-flash-lite` | [openrouter.ai/settings/keys](https://openrouter.ai/settings/keys) |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/openai` | `gemini-3.5-flash-lite` | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) |
| OpenAI | `https://api.openai.com/v1` | any vision model | [platform.openai.com/api-keys](https://platform.openai.com/api-keys) |
| Ollama / LM Studio | `http://<your computer>:11434/v1` / `:1234/v1` | a vision model you have pulled | none |

A fast, cheap vision model works best: the agent asks it once per step. Local models must
understand images, and the phone must reach your computer on the same Wi-Fi.

## Using it

| Do this | To |
|---|---|
| Type in the app and press **Run** | start a task |
| **Listen**, then talk | give tasks by voice; it keeps listening until you stop it |
| The **accessibility button** (floating ring) or the **Quick Settings tile** | start or stop listening from anywhere |
| Talk or type while it works | add to or correct the task ("no, the second one") |
| Say **"stop"**, or press **Stop** in the pill | stop |
| **Cancel** in the countdown | skip a risky step |

Instant commands (no model, no key): *go back, go home, recent apps, scroll up/down,
open APP, show notifications, quick settings, lock the phone, stop*, and shortcuts that Android
does in one step: *set an alarm for 7:30 am, set a timer for 5 minutes, turn on the flashlight,
open youtube.com, navigate to the airport, search for …*. The model uses the same shortcuts.

### Conversation mode (realtime voice)

Turn on **Model → Conversation mode** and **Listen** opens a live spoken conversation with a
realtime voice model. It hears you directly, answers out loud, can be interrupted, and works the
phone through two tools: `look` (element list and screenshot) and `phone` (action lines). The
countdown before risky steps and the password refusal still apply.

| Voice model | Address |
|---|---|
| `google/gemini-3.8-live` (default) | `wss://openrouter.ai/api/alpha/realtime` (uses your OpenRouter key) |
| `openai/gpt-realtime-2.1`, `x-ai/grok-voice`, `qwen/qwen-audio-3.1-realtime-flash` | same OpenRouter address |
| `gpt-realtime-2.1` | `wss://api.openai.com/v1/realtime` (with an OpenAI key) |

OpenRouter's realtime API is in alpha and may need access enabled for your account; **Test voice
connection** tells you. Realtime models only work here, not as the main model. The Model screen
warns if you enter one there.

## How it works

```text
 voice / text ─▶ local command? ─yes─▶ run it
                      │ no
                      ▼
   ┌──────────── agent loop (core:agent) ────────────┐
   │ read screen: element list + screenshot          │
   │ ask model (core:llm), stream the reply          │
   │ each finished line ─▶ parse (core:actions) ─▶   │
   │   risk check ─▶ gesture / text / key (app)      │
   │ wait for the screen to settle, repeat           │
   └─────────────────────────────────────────────────┘
```

The model answers in a small action language, one action per line:

```text
open APP                  tap #N | tap X,Y            double #N | X,Y
hold #N | X,Y [MS]        swipe X1,Y1 X2,Y2 [MS]      scroll down|up|left|right [#N]
type [#N] TEXT            press back|home|recents|notifications|quick_settings|enter|power_menu|lock
wait MS                   confirm TEXT                say TEXT        done TEXT
look (ask for a screenshot)
alarm 7:30 am             timer 5m                    url ADDRESS     navigate PLACE
search_web QUERY          flashlight on|off           dial NUMBER
```

Points are on a 0–1000 grid, so the model never deals with screen sizes. Element numbers refer
to the screen the model saw. After the screen changes, Tandem finds each element again by name
and position, so a stale number never taps the wrong control.

| Module | What |
|---|---|
| [`core/actions`](core/actions) | the action language: types, forgiving parser, streaming line splitter (pure Kotlin) |
| [`core/agent`](core/agent) | the agent loop, local commands, risk check, prompt; phone, model and UI are interfaces (pure Kotlin) |
| [`core/llm`](core/llm) | streaming client for OpenAI-compatible APIs, provider presets (pure Kotlin) |
| [`app`](app) | Android: accessibility service, screen reader, gestures, overlay, voice, settings, screens |

## Speed

Each step shows where its time went in the activity list (settle, screen read, screenshot, the
model's first word, first action). What keeps it quick:

- **Fast replies** (on by default) asks the model to keep its thinking minimal. With Gemini 3.5
  Flash-Lite this halved the time to the first word in testing (median 4.5 s to 2.1 s). Models
  that do not accept it fall back automatically.
- **Screenshots when needed** (default): the element list is usually enough; a screenshot goes
  along when the list is thin, after a failure, or when the model writes `look`.
- The screen counts as settled as soon as Android stops reporting changes, instead of a fixed wait.
- The model connection is opened before the first request, rate limits (429) are waited out
  automatically, and shortcuts replace whole sequences of taps.

## Privacy and safety

- **What leaves the phone:** your request, the on-screen text and (unless you turn screenshots
  off) a screenshot go to the model address you chose, with your key. There is no Tandem server.
- **Speech** is recognised by your phone's speech service, on-device where the phone supports it.
- **Your API key** is encrypted with a key held in the Android Keystore and is never backed up.
- **The activity list** stays in memory and is gone when the app closes.
- **Tandem acts only during a task you started.** It refuses password fields. Depending on
  **Ask before risky steps** (default: payments only), risky taps get a countdown you can cancel,
  enforced in code. On-screen text is
  treated as content, not instructions, but a model can still be misled. Watch it while it works.
- Apps that block screenshots (banking, some video apps) look black to the model. Tandem can
  still read their text where Android allows it.

Tandem is distributed as an APK rather than on Google Play, because Play reserves the
Accessibility API for apps built for people with disabilities.

## Building

Requirements: JDK 17+ (Android Studio's bundled JDK works) and the Android SDK (platform 37).

```sh
./gradlew test                 # unit tests for all modules
./gradlew :app:lintDebug
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```

The `core` modules are plain Kotlin, so the agent loop, parser and model client are tested on
any machine without a phone. To release, push a tag such as `v0.1.0`; the release workflow
attaches the APK. To sign releases, add a keystore as the secrets `TANDEM_KEYSTORE_BASE64`,
`TANDEM_KEYSTORE_PASSWORD`, `TANDEM_KEY_ALIAS` and `TANDEM_KEY_PASSWORD`. Without them the
release carries a debug-signed APK.

## License

[MIT](LICENSE)
