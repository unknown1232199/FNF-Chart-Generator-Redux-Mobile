import express from "express";
import helmet from "helmet";
import multer from "multer";
import { rateLimit } from "express-rate-limit";

const app = express();
const upload = multer({ storage: multer.memoryStorage(), limits: { fileSize: 18 * 1024 * 1024, files: 2 } });
app.use(helmet());
app.use(express.json({ limit: "4mb" }));
app.use(rateLimit({ windowMs: 60000, limit: 20, standardHeaders: true, legacyHeaders: false }));

function fail(res, status, message) { return res.status(status).json({ error: message }); }
function parseJson(value) {
  const text = String(value || "").trim().replace(/^```(?:json)?\s*/i, "").replace(/\s*```$/, "");
  const first = text.indexOf("{"), last = text.lastIndexOf("}");
  if (first < 0 || last <= first) throw new Error("AI did not return a JSON object.");
  return JSON.parse(text.slice(first, last + 1));
}
function normalizeGeneratedChart(chart) {
  const song = chart?.song && typeof chart.song === "object" ? chart.song : chart;
  // This endpoint only generates Psych Engine 1.0.4 charts. Repair a missing
  // declaration, but leave any explicitly incompatible format for validation.
  if (song && typeof song === "object" && !("format" in song) && Array.isArray(song.notes)) {
    song.format = "psych_v1";
  }
  return chart;
}
function validate(chart) {
  const song = chart?.song && typeof chart.song === "object" ? chart.song : chart;
  if (!song || !Array.isArray(song.notes) || !song.notes.length) throw new Error("Missing Psych Engine song.notes sections.");
  if (typeof song.format !== "string" || !song.format.startsWith("psych_v1")) {
    throw new Error('Psych Engine 1.0.4 charts must declare format: "psych_v1".');
  }
  if (!Number.isFinite(Number(song.bpm)) || Number(song.bpm) <= 0) throw new Error("Song BPM must be a positive number.");
  if (!Array.isArray(song.events)) throw new Error("Psych Engine 1.0.4 charts need an events array (use [] when there are no events).");
  for (const section of song.notes) {
    if (!Array.isArray(section?.sectionNotes)) throw new Error("Every section needs sectionNotes.");
    if (!Number.isFinite(Number(section.sectionBeats)) || Number(section.sectionBeats) <= 0) {
      throw new Error("Every section needs a positive sectionBeats value; Psych v1 does not use lengthInSteps.");
    }
    if (typeof section.mustHitSection !== "boolean") throw new Error("Every section needs a boolean mustHitSection value.");
    if (section.changeBPM === true && (!Number.isFinite(Number(section.bpm)) || Number(section.bpm) <= 0)) {
      throw new Error("A section with changeBPM enabled needs a positive bpm value.");
    }
    for (const note of section.sectionNotes) {
      if (!Array.isArray(note) || note.length < 3 || !note.slice(0, 3).every(v => Number.isFinite(Number(v)))) throw new Error("Invalid note tuple; expected [time, lane, sustain].");
      if (!Number.isInteger(Number(note[1])) || +note[1] < 0 || +note[1] > 7 || +note[2] < 0) {
        throw new Error("Invalid Psych v1 note lane or sustain; lanes must be integers from 0 to 7.");
      }
    }
  }
  return chart;
}
class ProviderError extends Error {
  constructor(provider, status, message) {
    super(message);
    this.name = "ProviderError";
    this.provider = provider;
    this.status = status;
  }
}
async function readProviderError(response, provider) {
  let data = {};
  try { data = await response.json(); } catch { /* Keep the HTTP status if the provider body is not JSON. */ }
  const message = data.error?.message || data.message || provider + " request failed (" + response.status + ").";
  return new ProviderError(provider, response.status, String(message).slice(0, 600));
}
function isRetryable(error) {
  return error instanceof ProviderError && (!error.status || [429, 500, 502, 503, 504].includes(error.status) || (error.provider === "gemini" && error.status === 413));
}
async function waitBeforeRetry(response) {
  const header = response?.headers?.get("retry-after");
  const seconds = header && Number.isFinite(Number(header)) ? Number(header) : 1;
  await new Promise(resolve => setTimeout(resolve, Math.min(Math.max(seconds, 1), 3) * 1000));
}
async function geminiAudio(file, mime, prompt, opponentFile, memory) {
  const key = process.env.GEMINI_API_KEY;
  if (!key) throw new ProviderError("gemini", null, "GEMINI_API_KEY is not configured in Render.");
  const model = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
  const opponentSize = opponentFile?.buffer?.length || 0;
  if (file.length + opponentSize > 14 * 1024 * 1024) {
    throw new ProviderError("gemini", 413, "Combined audio size exceeds 14 MiB. Choose smaller audio files for Gemini Interactions.");
  }
  const sharedMemory = Array.isArray(memory) ? memory.slice(-40) : [];
  const input = [
    { type: "text", text: prompt + "\nShared charting memory: " + JSON.stringify(sharedMemory) },
    { type: "audio", data: file.toString("base64"), mime_type: mime || "audio/mpeg" },
    ...(opponentFile ? [
      { type: "text", text: "Opponent vocal track:" },
      { type: "audio", data: opponentFile.buffer.toString("base64"), mime_type: opponentFile.mimetype || "audio/mpeg" }
    ] : [])
  ];
  for (let attempt = 0; attempt < 2; attempt++) {
    const response = await fetch("https://generativelanguage.googleapis.com/v1beta/interactions", {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": key, "Api-Revision": "2026-05-20" },
      body: JSON.stringify({ model, input, store: false, response_format: { type: "text", mime_type: "application/json" }, generation_config: { temperature: 0.25 } }),
      signal: AbortSignal.timeout(150000)
    });
    if (!response.ok) {
      const error = await readProviderError(response, "Gemini");
      if (attempt === 0 && isRetryable(error)) { await waitBeforeRetry(response); continue; }
      throw error;
    }
    const data = await response.json();
    const output = data.output_text || (data.steps || [])
      .filter(step => step.type === "model_output")
      .flatMap(step => step.content || [])
      .filter(content => content.type === "text")
      .map(content => content.text || "")
      .join("");
    if (!output) throw new ProviderError("gemini", null, "Gemini Interactions returned an empty chart.");
    try { return parseJson(output); }
    catch (error) { throw new ProviderError("gemini", null, "Gemini returned invalid chart JSON: " + error.message); }
  }
  throw new ProviderError("gemini", 503, "Gemini is temporarily unavailable.");
}
function openAIOutputText(data) {
  if (typeof data.output_text === "string" && data.output_text.trim()) return data.output_text;
  return (data.output || []).filter(item => item.type === "message")
    .flatMap(item => item.content || [])
    .filter(part => part.type === "output_text" || part.type === "text")
    .map(part => part.text || "")
    .join("");
}
async function openAIAudio(file, mime, prompt, opponentFile, memory) {
  const key = process.env.OPENAI_API_KEY;
  if (!key) throw new ProviderError("openai", null, "OPENAI_API_KEY is not configured in Render.");
  const model = process.env.OPENAI_AUDIO_MODEL || "gpt-6.3-astra";
  const sharedMemory = Array.isArray(memory) ? memory.slice(-40) : [];
  const content = [
    { type: "input_text", text: prompt + "\nShared charting memory: " + JSON.stringify(sharedMemory) + "\nReturn ONLY a complete valid Psych Engine JSON object. Do not use Markdown fences." },
    { type: "input_audio", audio_url: "data:" + (mime || "audio/mpeg") + ";base64," + file.toString("base64") },
    ...(opponentFile ? [
      { type: "input_text", text: "The following is the separate opponent vocal track. Use it only to help distinguish opponent timing." },
      { type: "input_audio", audio_url: "data:" + (opponentFile.mimetype || "audio/mpeg") + ";base64," + opponentFile.buffer.toString("base64") }
    ] : [])
  ];
  for (let attempt = 0; attempt < 2; attempt++) {
    const response = await fetch("https://api.openai.com/v1/responses", {
      method: "POST",
      headers: { Authorization: "Bearer " + key, "Content-Type": "application/json" },
      body: JSON.stringify({ model, store: false, input: [{ role: "user", content }] }),
      signal: AbortSignal.timeout(150000)
    });
    if (!response.ok) {
      const error = await readProviderError(response, "OpenAI");
      if (attempt === 0 && isRetryable(error)) { await waitBeforeRetry(response); continue; }
      throw error;
    }
    const data = await response.json();
    const output = openAIOutputText(data);
    if (!output) throw new ProviderError("openai", null, "OpenAI returned an empty chart.");
    try { return parseJson(output); }
    catch (error) { throw new ProviderError("openai", null, "OpenAI returned invalid chart JSON: " + error.message); }
  }
  throw new ProviderError("openai", 503, "OpenAI is temporarily unavailable.");
}
async function generateChart(audio, opponent, prompt, memory) {
  let primaryError;
  try {
    const chart = validate(normalizeGeneratedChart(await geminiAudio(audio.buffer, audio.mimetype || "audio/mpeg", prompt, opponent, memory)));
    return { chart, provider: "gemini", fallbackUsed: false };
  } catch (error) {
    primaryError = error;
    if (!isRetryable(error)) throw error;
  }
  if (!process.env.OPENAI_API_KEY) {
    throw new Error("Gemini is unavailable (" + primaryError.message + "). OpenAI fallback is not configured: add OPENAI_API_KEY to Render.");
  }
  try {
    const chart = validate(normalizeGeneratedChart(await openAIAudio(audio.buffer, audio.mimetype || "audio/mpeg", prompt, opponent, memory)));
    return { chart, provider: "openai", fallbackUsed: true };
  } catch (fallbackError) {
    throw new Error("Gemini failed: " + primaryError.message + " OpenAI fallback failed: " + fallbackError.message);
  }
}
function openAIReviewerModel() {
  const configuredModel = process.env.OPENAI_MODEL;
  return configuredModel && configuredModel !== "gpt-4.1" ? configuredModel : "gpt-6-luna";
}
async function reviewWithOpenAI(chart, songName, bpm, memory) {
  const key = process.env.OPENAI_API_KEY;
  if (!key) throw new Error("OPENAI_API_KEY is not configured in Render.");
  const response = await fetch("https://api.openai.com/v1/chat/completions", {
    method: "POST",
    headers: { Authorization: "Bearer " + key, "Content-Type": "application/json" },
    body: JSON.stringify({
      model: openAIReviewerModel(), reasoning_effort: "none", response_format: { type: "json_object" },
      messages: [
        { role: "system", content: "You are a Psych Engine chart QA specialist, never V-Slice. Return JSON keys correctedChart (complete chart JSON), summary, issues (array), lessons (array). Validate timing, lane range 0..7, sustain lengths, section metadata and BPM consistency. Preserve uncertain musical choices; do not invent notes. If unsure, return the original chart unchanged and explain. Return only a complete JSON object." },
        { role: "user", content: JSON.stringify({ songName, bpm, chart, sharedLearningMemory: memory }) }
      ]
    }),
    signal: AbortSignal.timeout(120000)
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.error?.message || "OpenAI request failed (" + response.status + ").");
  const output = data.choices?.[0]?.message?.content;
  if (!output) throw new Error("OpenAI returned an empty review.");
  return parseJson(output);
}
app.get("/health", (_req, res) => res.json({
  status: "ok",
  service: "fnf-chart-generator-backend",
  providers: { gemini: !!process.env.GEMINI_API_KEY, openai: !!process.env.OPENAI_API_KEY },
  capabilities: { chartGenerationFallback: !!process.env.OPENAI_API_KEY, openAIAudioModel: process.env.OPENAI_AUDIO_MODEL || "gpt-6.3-astra", openAIReviewerModel: openAIReviewerModel() }
}));
app.post("/api/chart/generate", upload.fields([{ name: "playerAudio", maxCount: 1 }, { name: "opponentAudio", maxCount: 1 }]), async (req, res) => {
  try {
    const audio = req.files?.playerAudio?.[0];
    if (!audio) return fail(res, 400, "Select a player audio file first.");
    const bpm = Number(req.body.bpm), speed = Number(req.body.speed || 2.6);
    if (!Number.isFinite(bpm) || bpm < 30 || bpm > 400) return fail(res, 400, "BPM must be between 30 and 400.");
    const prompt = "Create a playable Friday Night Funkin' chart specifically for Psych Engine 1.0.4. Song: " + String(req.body.songName || "Untitled").slice(0, 100) + ". BPM: " + bpm + ". Scroll speed: " + speed + ". Analyze the audio rhythm, onsets and phrase structure. Return one complete top-level Psych Engine JSON object (not a nested song wrapper) with song as the song-name string and format exactly psych_v1. Include bpm, speed, needsVoices, offset, player1, player2, gfVersion, stage, events (use [] when empty), and notes. Every section must include sectionNotes, sectionBeats (normally 4), and mustHitSection as a boolean; include changeBPM and bpm when the tempo changes, and optional altAnim/gfSection when appropriate. Do not use lengthInSteps: Psych v1 uses sectionBeats. Use 4K lanes with Psych v1 ownership: lanes 0-3 are BF/player and lanes 4-7 are opponent, independent of mustHitSection. Each note is [strumTimeMs, lane, sustainLengthMs]. No V-Slice and no pre-v1 Psych format. Avoid random note spam, preserve rests, use sustains only when audio supports them. An opponent vocal file may be attached as a second track.";
    const opponent = req.files?.opponentAudio?.[0];
    let memory = [];
    try { memory = JSON.parse(req.body.memory || "[]"); } catch { memory = []; }
    const result = await generateChart(audio, opponent, prompt, Array.isArray(memory) ? memory.slice(-40) : []);
    res.json({ chart: result.chart, provider: result.provider, fallbackUsed: result.fallbackUsed, lessons: ["Generated Psych Engine sections from audio; verify timing in-game before treating it as ground truth."] });
  } catch (error) { fail(res, 502, error.message || "Generation failed."); }
});
app.post("/api/chart/review", async (req, res) => {
  try {
    validate(req.body?.chart);
    const review = await reviewWithOpenAI(req.body.chart, req.body.songName || "Untitled", Number(req.body.bpm) || 0, Array.isArray(req.body.memory) ? req.body.memory.slice(-40) : []);
    const correctedChart = validate(review.correctedChart || req.body.chart);
    res.json({ correctedChart, summary: String(review.summary || "Review completed."), issues: Array.isArray(review.issues) ? review.issues.slice(0, 30).map(String) : [], lessons: Array.isArray(review.lessons) ? review.lessons.slice(0, 20).map(String) : [] });
  } catch (error) { fail(res, 400, error.message || "Review failed."); }
});
const port = Number(process.env.PORT || 10000);
app.listen(port, "0.0.0.0", () => console.log("Psych Engine chart API listening on " + port));
