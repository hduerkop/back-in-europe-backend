# Back in Europe: conversation backend

A local-only Spring Boot server for the Android prototype. It uses OpenAI's
Responses API and defaults to `gpt-6-luna`; API usage can incur charges.
Set a spending limit with the provider. This is not a production service.

## Run locally (Windows)

Use Java 17 or newer. The Gradle wrapper is configured to run its daemon on
Java 25 and can download it when necessary. From this directory in PowerShell:

```powershell
$env:OPENAI_API_KEY = [System.Net.NetworkCredential]::new('', (Read-Host -AsSecureString 'OpenAI API key')).Password
.\gradlew.bat bootRun
```

Keep the terminal open. The key stays in the server process environment; do not
put it in source control or the Android application. Optionally set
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
guaranteed, even with character-specific instructions. Only English is supported for now.
Messages to cows are also sent to OpenAI for intent classification: endings
close the dialogue, while questions and other remarks receive a local moo
with a curious, contented, puzzled, or neutral tone.
Bjorn the bull uses a separate, short-tempered personality for classification.
Horse messages are classified as approval, other, or an ending. The app usually
shows silence for other messages, with an occasional snort, and uses an
approving nicker for approval.
The configured OpenAI model must support Responses API structured outputs.
Invalid, refused, or incomplete model responses are reported as errors rather
than silently closing the conversation.

Run `.\gradlew.bat test` for local tests, which use a fake provider and do not
consume OpenAI credits.
