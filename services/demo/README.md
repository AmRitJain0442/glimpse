# Glimpse public demo

**Live:** https://glimpse-demo-939419364980.asia-south1.run.app

One Cloud Run service (`glimpse-demo`, project `gen-lang-client-0663392387`, region `asia-south1`) serves:

| Path | What |
|---|---|
| `/` | The landing site (`web/`), with the in-browser camera demo, screenshots and the download |
| `POST /api/look` | The camera demo: a photo and a question in, Glimpse's answer out (objects, "is there a …", menus) |
| `POST /v1/models/{model}:{method}` | The Gemini gateway the demo APK uses, so the app works with no key |
| `/download/glimpse-demo.apk` | Redirects to the signed APK in the public bucket `gen-lang-client-0663392387-glimpse-demo` |
| `/api/status`, `/health` | APK size and SHA-256, health |

## No keys anywhere

- **Gemini.** Calls to Gemini on Vertex AI use the runtime service account `glimpse-demo-runtime`, which has only `roles/aiplatform.user`, through Application Default Credentials. The container, the site and the APK contain no key. `deploy.sh` refuses to ship if anything credential-shaped appears in the bundle.
- **The APK** holds only the public demo URL, set with `-Pglimpse.demoServer=…`. When a user adds their own key or Vertex file in Settings, it takes over.
- **Release signing.** The keystore and passwords live outside the repo, in `~/.glimpse/` on the build machine. For the team, they're also stored in Secret Manager as `glimpse-demo-keystore` and `glimpse-demo-keystore-password`. `*.jks` and `*.keystore` are git-ignored.

## Abuse limits

The service is public, so it is bounded in these ways:
- **Gateway allow-list.** Only `gemini-3.5-flash-lite`, `gemini-3.5-flash` and `gemini-2.5-flash-tts` are served, and only through `generateContent` and `streamGenerateContent`.
- **Request shaping.** `tools` and `cachedContent` are stripped, `maxOutputTokens` is capped at 4096, and requests may be at most 4 MB (photos at most 2 MB).
- **Per visitor:** the camera demo allows 30 requests a minute and 600 a day; the gateway allows 120 a minute and 3,000 a day. Visitors are keyed by the address Google's front end appends to `X-Forwarded-For`. On the live service, spoofed headers didn't reset the count, while a second network was served normally at the same moment.
- **Per instance:** a daily cap, and Cloud Run runs at most 3 instances. These counters are in memory, so they reset whenever an instance restarts. They limit bursts but don't set a hard budget: the gateway is an open Gemini proxy billed to this project, and it shares the project's Vertex quota with its other apps.

The demo server never stores or logs photos and questions; the logs hold only the request kind, model and timing. Gemini on Vertex AI processes them under Google Cloud's terms.

**Consider:** adding a budget alert on the billing account for this project.

## Rebuild and redeploy

```sh
# APK (signing settings from ~/.glimpse/signing.properties as -P flags)
./gradlew :app:assembleRelease -Pglimpse.demoServer=https://glimpse-demo-939419364980.asia-south1.run.app \
  -Pglimpse.signing.storeFile=… -Pglimpse.signing.storePassword=… -Pglimpse.signing.keyAlias=glimpse-demo -Pglimpse.signing.keyPassword=…

# Site + server (+ APK upload). Always pass the APK, or the download settings are dropped.
PROJECT=gen-lang-client-0663392387 REGION=asia-south1 ./services/demo/deploy.sh app/build/outputs/apk/release/app-release.apk
```

## Tests

```sh
cd services/demo && pip install -r requirements.txt pytest && python -m pytest   # server, Gemini faked
cd web && npm run test:a11y                                                      # axe, light/dark, phone/desktop
cd web && DEMO_URL=https://glimpse-demo-939419364980.asia-south1.run.app/ node scripts/demo-e2e.mjs  # live, real Gemini
```
