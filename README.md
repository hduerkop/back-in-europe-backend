# Back in Europe: conversation backend

A Spring Boot server for the Android prototype. It uses OpenAI's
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

## Remote prototype deployment

The x1.nw-tech.eu deployment runs the container with host networking, while the
backend remains bound to `127.0.0.1:8787`. Apache terminates HTTPS and proxies
`/back-in-europe-api/` to the backend. `deploy/apache.conf.example` uses the host's existing
wildcard certificate. Its virtual host is included before the wildcard virtual
host in `/etc/apache2/sites-available/000-default.conf`; a backup of that file
is at `/srv/back-in-europe/000-default.conf.before`.

The restricted `/srv/back-in-europe/secrets/backend.properties` contains the
OpenAI settings, `game.api.key`, and `game.api.required=true`. The container
mounts it read-only, and runs as UID/GID 10001. Its persistent translations
directory is `/srv/back-in-europe/translations`; back up that directory and the
secrets separately. The API key protects endpoints other than `/health`, with
a shared global limit of 20 requests per minute when a key is configured.
The Android APK contains this key, so it is extractable; this is not production
authentication. Set an OpenAI spending limit as an additional safeguard.

For an update, build `bootJar` locally, copy the JAR to
`/srv/back-in-europe/build/backend.jar`, and update the Dockerfile there if it
changed. On the host, build `docker build -t back-in-europe-backend:local
/srv/back-in-europe/build`. Replace the existing container using:

```sh
docker stop back-in-europe-backend
docker rm back-in-europe-backend
docker run -d --name back-in-europe-backend --restart unless-stopped \
  --network host --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --memory 512m --cpus 1 --cap-drop ALL --security-opt no-new-privileges \
  -e SPRING_CONFIG_IMPORT=file:/run/secrets/backend.properties -e GAME_API_REQUIRED=true \
  --mount type=bind,src=/srv/back-in-europe/secrets/backend.properties,dst=/run/secrets/backend.properties,readonly \
  --mount type=bind,src=/srv/back-in-europe/translations,dst=/app/translations \
  --mount type=bind,src=/srv/back-in-europe/saves,dst=/data -e GAME_SAVE_DIR=/data \
  back-in-europe-backend:local
```

The saves directory must exist and be writable by UID 10001
(`mkdir -p /srv/back-in-europe/saves && chown 10001:10001 /srv/back-in-europe/saves`).

Check `https://x1.nw-tech.eu/back-in-europe-api/health` and `docker logs
back-in-europe-backend` after updating. If changing the shared API key, update
the app's ignored `backend-access.properties` and rebuild the APK. The app
uses HTTPS for both chat and translations; `adb reverse` is unnecessary.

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

Human NPCs also return a `trade` object (`action` none/list/buy/sell, `item`,
`quantity`). The optional request field `shopper` (`coins`, `room`: item to
additional units that fit, `owned`: item to units the player holds, `resale`:
units the player earlier sold to this NPC, which the NPC offers again at the
same price; saved in the state as `resale`) lets the
server validate it against the catalogue in `Shop` (currently only the milkmaid
sells milk, 1 coin). Every human buys the items they do not sell themselves at
the catalogue price, with unlimited coins. An impossible trade is retried twice
with a correction, then the trade is dropped and only the reply is returned. `/chat` adds `trade` for `list`
(`offers`), `buy` and `sell` (`item`, `quantity`, `price`) only.

Save games: `GET /state/{uuid}` (200 or 404) and `PUT /state/{uuid}` (204) store
one validated JSON file per anonymous player id in `game.save.dir`
(`GAME_SAVE_DIR`, default `./saves`), capped at 1000 files. `/state` has its own
rate limit of 60 requests per minute.
Invalid, refused, or incomplete model responses are reported as errors rather
than silently closing the conversation.

Run `.\gradlew.bat test` for local tests, which use a fake provider and do not
consume OpenAI credits.
