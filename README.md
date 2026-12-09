# Back in Europe: conversation backend

A local-only Spring Boot server for the Android prototype. It uses OpenAI's
Responses API and defaults to `gpt-6-luna`; API usage can incur charges.
Set a spending limit with the provider. This is not a production service.

## Run locally (Windows)

Use Java 17 or newer. The Gradle wrapper is configured to run its daemon on
Java 25 and can download it when necessary. From this directory in PowerShell:

```powershell
.\gradlew.bat bootRun
```

Put your key in `local.properties` (copy `local.properties.example`; the file is
gitignored) in this directory, or set the `OPENAI_API_KEY` environment variable.
Do not put it in source control or the Android application. Optionally set
`OPENAI_MODEL` to another Responses API-compatible model. The server binds to
`127.0.0.1:8787` only and has no authentication; don't expose it publicly.

On the computer, connect an Android device via USB debugging or start an emulator,
then run:

```powershell
adb reverse tcp:8787 tcp:8787
```

If `adb` is not on PATH, use the `platform-tools\adb.exe` inside the Android SDK.
Run the command again after reconnecting the device. When multiple devices are
connected, use `adb -s <device-serial> reverse tcp:8787 tcp:8787`.
The debug app connects to its own loopback address, forwarded to this server.
While the on-screen keyboard is open, use its send arrow to submit a question.

Each message and up to three earlier exchanges from the current conversation
are sent to OpenAI. They are not saved by this server, and the request sets
`store: false`; consult the provider's data policies before sending personal
information. NPC personality and setting instructions live in
`src\main\resources\dialogue_en.properties`. Responses are probabilistic:
historical accuracy, future-topic rejection and character consistency are not
guaranteed, even with character-specific instructions.
Human NPC replies use the same request to classify clear farewells or
departures as conversation endings. Ordinary remarks continue, and a message
containing a question should still receive a reply. This classification is
probabilistic and works with messages in the selected language. Update both
the app and backend together: older apps do not understand human end signals.
The app can request English, German or its device language. The first request
for a non-English locale sends English UI strings to OpenAI for translation
(and incurs API costs). Generated JSON is saved in `translations\<locale>.json`
relative to the backend working directory. Files are UTF-8 and can be edited
while the server is running; keep the keys and formatting placeholders intact.
Each request reads the file again, and missing keys are translated without
overwriting existing edits. The app caches the result; reselect the language to
refresh it. `ui_strings_en.xml` is the authoritative backend source; keep its
keys and English values aligned with the app's bundled offline fallback when
adding or changing UI strings. Changing existing English values does not
automatically overwrite existing translations. Locales without installed
text-to-speech data still have subtitles.
Messages to cows are also sent to OpenAI for intent classification: endings
close the dialogue, while questions and other remarks receive a local moo
with a curious, contented, puzzled, or neutral tone.
Bjorn the bull uses a separate, short-tempered personality for classification.
Horse messages are classified as approval, other, or an ending. The app usually
shows silence for other messages, with an occasional snort, and uses an
approving nicker for approval.
The gatekeepers (`gatekeeper_inner`, `gatekeeper_outer`) use the human schema
plus a required `actions` array containing zero or more of `open_gate`, `close_gate`,
`raise_bridge`, and `lower_bridge`, in request order. `/chat` includes `actions`
only when the array is nonempty. Update the app and backend together to use this protocol.
The configured OpenAI model must support Responses API structured outputs.
Invalid, refused, or incomplete model responses are reported as errors rather
than silently closing the conversation.

Run `.\gradlew.bat test` for local tests, which use a fake provider and do not
consume OpenAI credits.
