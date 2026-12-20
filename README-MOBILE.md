# FNF Chart Generator Redux Mobile

Native Kotlin + Jetpack Compose Android application for **Psych Engine only**. Not a WebView wrapper and no V-Slice support.

## AI workflow
- **Chart Maker:** sends selected player audio and optional opponent audio to the backend; Gemini generates Psych Engine song JSON.
- **Chart Reviewer:** sends the generated chart and shared local lessons to OpenAI; returns a corrected chart, issues and reusable lessons.
- **Shared learning memory:** SQLite on the device, available offline and shared by both roles. Audio is not retained in this database.
- **Export:** writes the current chart JSON through Android's Storage Access Framework.

AI generation and review require internet and a deployed backend. Local learning memory remains available offline.

## Render deployment
Deploy the root `render.yaml` Blueprint, or create a Node Web Service with Root Directory `backend`, Build Command `npm install`, and Start Command `npm start`. Add `GEMINI_API_KEY` and `OPENAI_API_KEY` in the Render service environment. See `backend/README.md`.

The Android default API URL is `https://fnf-chart-generator-api.onrender.com`. If Render assigns a different hostname, set Gradle property `CHART_API_BASE_URL` when building. Provider keys must never be embedded in the APK.
