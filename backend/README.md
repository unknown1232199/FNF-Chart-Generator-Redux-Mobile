# Render backend

Deploy as a Render Web Service with Root Directory `backend`, Build Command `npm install`, Start Command `npm start`. Set `GEMINI_API_KEY` and `OPENAI_API_KEY` in the Render service environment. Optional model variables: `GEMINI_MODEL` (default gemini-3.5-flash-lite) and `OPENAI_MODEL` (default gpt-4.1).

The APK sends audio to `POST /api/chart/generate` and Psych Engine JSON to `POST /api/chart/review`. `GET /health` reports provider configuration without revealing keys. Combined audio is limited to 14 MiB to fit the Interactions API inline-audio request limit; endpoints are rate limited and provider calls time out. Never put provider keys in the APK or client requests.
