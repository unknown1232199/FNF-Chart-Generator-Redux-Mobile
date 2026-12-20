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
function validate(chart) {
  const song = chart?.song && typeof chart.song === "object" ? chart.song : chart;
  if (!song || !Array.isArray(song.notes) || !song.notes.length) throw new Error("Missing Psych Engine song.notes sections.");
  for (const section of song.notes) {
    if (!Array.isArray(section?.sectionNotes)) throw new Error("Every section needs sectionNotes.");
    for (const note of section.sectionNotes) {
      if (!Array.isArray(note) || note.length < 3 || !note.slice(0, 3).every(v => Number.isFinite(Number(v)))) throw new Error("Invalid note tuple; expected [time, lane, sustain].");
      if (+note[1] < 0 || +note[1] > 7 || +note[2] < 0) throw new Error("Invalid note lane or sustain.");
    }
  }
  return chart;
}
async function geminiAudio(file, mime, prompt, opponentFile, memory) {
  const key = process.env.GEMINI_API_KEY;
  if (!key) throw new Error("GEMINI_API_KEY is not configured in Render.");
  const model = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
  const opponentSize = opponentFile?.buffer?.length || 0;
  if (file.length + opponentSize > 14 * 1024 * 1024) {
    throw new Error("Combined audio size exceeds 14 MiB. Choose smaller audio files for Gemini Interactions.");
  }
  const sharedMemory = Array.isArray(memory) ? memory.slice(-40) : [];
  const input = [
    { type: "text", text: prompt + "\\nShared charting memory: " + JSON.stringify(sharedMemory) },
    { type: "audio", data: file.toString("base64"), mime_type: mime || "audio/mpeg" },
    ...(opponentFile ? [
      { type: "text", text: "Opponent vocal track:" },
      { type: "audio", data: opponentFile.buffer.toString("base64"), mime_type: opponentFile.mimetype || "audio/mpeg" }
    ] : [])
  ];
  const response = await fetch("https://generativelanguage.googleapis.com/v1beta/interactions", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-goog-api-key": key,
      "Api-Revision": "2026-05-20"
    },
    body: JSON.stringify({
      model,
      input,
      store: false,
      response_format: { type: "text", mime_type: "application/json" },
      generation_config: { temperature: 0.25 }
    }),
    signal: AbortSignal.timeout(180000)
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.error?.message || "Gemini Interactions request failed (" + response.status + ").");
  const output = data.output_text || (data.steps || [])
    .filter(step => step.type === "model_output")
    .flatMap(step => step.content || [])
    .filter(content => content.type === "text")
    .map(content => content.text || "")
    .join("");
  if (!output) throw new Error("Gemini Interactions returned an empty chart.");
  return parseJson(output);
}
async function reviewWithOpenAI(chart, songName, bpm, memory) {
  const key = process.env.OPENAI_API_KEY;
  if (!key) throw new Error("OPENAI_API_KEY is not configured in Render.");
  const response = await fetch("https://api.openai.com/v1/chat/completions", {
    method: "POST",
    headers: { Authorization: "Bearer " + key, "Content-Type": "application/json" },
    body: JSON.stringify({
      model: process.env.OPENAI_MODEL || "gpt-4.1", temperature: 0.2, response_format: { type: "json_object" },
      messages: [
        { role: "system", content: "You are a Psych Engine chart QA specialist, never V-Slice. Return JSON keys correctedChart (complete chart JSON), summary, issues (array), lessons (array). Validate timing, lane range 0..7, sustain lengths, section metadata and BPM consistency. Preserve uncertain musical choices; do not invent notes. If unsure, return the original chart unchanged and explain." },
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
app.get("/health", (_req, res) => res.json({ status: "ok", service: "fnf-chart-generator-backend", providers: { gemini: !!process.env.GEMINI_API_KEY, openai: !!process.env.OPENAI_API_KEY } }));
app.post("/api/chart/generate", upload.fields([{ name: "playerAudio", maxCount: 1 }, { name: "opponentAudio", maxCount: 1 }]), async (req, res) => {
  try {
    const audio = req.files?.playerAudio?.[0];
    if (!audio) return fail(res, 400, "Select a player audio file first.");
    const bpm = Number(req.body.bpm), speed = Number(req.body.speed || 2.6);
    if (!Number.isFinite(bpm) || bpm < 30 || bpm > 400) return fail(res, 400, "BPM must be between 30 and 400.");
    const prompt = "Create a playable Friday Night Funkin' chart for Psych Engine only. Song: " + String(req.body.songName || "Untitled").slice(0, 100) + ". BPM: " + bpm + ". Scroll speed: " + speed + ". Analyze the audio rhythm, onsets and phrase structure. Use 4K lanes: player 0-3, opponent 4-7. Return a complete Psych Engine JSON object with top-level song object containing song, notes (sections with sectionNotes tuples [strumTimeMs,lane,sustainLengthMs], mustHitSection, lengthInSteps, bpm, changeBPM, altAnim), bpm, speed, needsVoices, player1, player2, gfVersion, stage and validScore. No V-Slice. Avoid random note spam, preserve rests, use sustains only when audio supports them. An opponent vocal file may be attached as a second track.";
    const opponent = req.files?.opponentAudio?.[0];
    let memory = [];
    try { memory = JSON.parse(req.body.memory || "[]"); } catch { memory = []; }
    const chart = validate(await geminiAudio(audio.buffer, audio.mimetype || "audio/mpeg", prompt, opponent, Array.isArray(memory) ? memory.slice(-40) : []));
    res.json({ chart, lessons: ["Generated Psych Engine sections from audio; verify timing in-game before treating it as ground truth."] });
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
