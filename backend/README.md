# Render backend

Deploy as a Render Web Service with Root Directory `backend`, Build Command `npm install`, Start Command `npm start`. Set `GEMINI_API_KEY` and `OPENAI_API_KEY` in the Render service environment.

## Models and fallback

- `GEMINI_MODEL`: primary Chart Maker audio model (default `gemini-3.5-flash-lite`).
- `OPENAI_AUDIO_MODEL`: OpenAI audio-understanding model used only when Gemini is unavailable (default `gpt-6.3-astra`). The configured OpenAI API project must have access to this model.
- `OPENAI_MODEL`: text model for Chart Reviewer (default `gpt-4.1`).

The APK sends audio to `POST /api/chart/generate` and Psych Engine JSON to `POST /api/chart/review`. Chart Maker tries Gemini first, retries one time for transient rate-limit/server errors, then uses OpenAI Responses API with audio input when configured. OpenAI audio understanding currently requires `gpt-6.3-astra`; it accepts inline audio data URLs. The fallback returns `provider` and `fallbackUsed` fields alongside the chart.

Gemini audio is limited to 14 MiB combined. OpenAI inline audio has a larger documented limit, but the backend retains the 18 MiB per-file upload limit and the two-file limit to protect Render memory and request size. Calls time out and provider keys remain server-side.

`GET /health` reports whether provider keys are configured and the selected audio model; it does not verify key validity, billing, model access, or live provider availability. Never put provider keys in the APK, repository, or client requests. If Render is managed from this Blueprint, sync the new `OPENAI_AUDIO_MODEL` variable or set it manually in the Render dashboard.
