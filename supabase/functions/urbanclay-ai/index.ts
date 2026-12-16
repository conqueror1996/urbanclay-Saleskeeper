// UrbanClay cloud AI (Supabase Edge Function).
// Called by the database the moment a call/message arrives, and every minute by a schedule.
// Turns calls into sales notes, writes reply alerts, and keeps a health record. No server or Mac needed.
// deno-lint-ignore-file no-explicit-any
import { createClient } from "npm:@supabase/supabase-js@2";
import {
  addQuestionToBrief, approxTokens, buildBrief, trimTranscript, buildCardPrompt, buildReplyPrompt, isAcknowledgement, knowledgeText, mergeProfile, normalizeCard, normalizePhone,
  parseJson, seriesFromProducts, type Guide, type Product, type Static,
} from "./core.ts";
import STATIC from "./static.json" with { type: "json" };

const st = STATIC as unknown as Static;
const env = (k: string, d = "") => Deno.env.get(k) ?? d;
const db = createClient(env("SUPABASE_URL"), env("SUPABASE_SERVICE_ROLE_KEY") || env("SUPABASE_SECRET_KEY"),
  { auth: { persistSession: false } });

const GROQ_KEY = env("GROQ_API_KEY");
const AI_BASE = env("AI_BASE_URL", "https://api.groq.com/openai/v1");
const CARD_MODELS = env("LLM_MODELS", "openai/gpt-oss-120b,qwen/qwen3.8-27b").split(",").map((s) => s.trim()).filter(Boolean);
const REPLY_MODELS = env("LLM_REPLY_MODELS", "openai/gpt-oss-20b,qwen/qwen3.8-27b").split(",").map((s) => s.trim()).filter(Boolean);
const STT_MODEL = env("STT_MODEL", "whisper-large-v3");
const REPLY_ALERT_MIN = Number(env("REPLY_ALERT_MINUTES", "30"));
const OVERDUE_MIN = Number(env("OVERDUE_MINUTES", "120"));
const WORK_START = Number(env("WORK_START_HOUR", "9")), WORK_END = Number(env("WORK_END_HOUR", "20"));
const WORK_DAYS = env("WORK_DAYS", "1,2,3,4,5,6").split(",").map(Number); // JS: Sunday=0, Monday=1
// Short, natural sentence. The old word-list hint was being copied into transcripts of silent/short
// calls ("Flexible brick tile, wirecut, handmade, jali, terracotta panel, site visit, quote").
const STT_HINT = "UrbanClay ke saath call: brick tile, jaali, terracotta ka sample aur rate.";
const LEAKED_HINTS = [
  /UrbanClay call\.?/gi, /Hindi aur English mix\.?/gi,
  /Flexible brick tile,? wirecut,? handmade,? jali,? terracotta panel,?( facade,? sq ft,? rate,? sample,?)? site visit,? quote\.?/gi,
  /UrbanClay ke saath call: brick tile, jaali, terracotta ka sample aur rate\.?/gi,
];
const stripHint = (t: string) => LEAKED_HINTS.reduce((x, re) => x.replace(re, " "), t).replace(/\s{2,}/g, " ").trim();
// Whisper often writes Hindi speech in Urdu script; those transcripts are redone forced to Hindi.
const mostlyUrduScript = (t: string) => {
  const ar = (t.match(/[\u0600-\u06FF]/g) || []).length;
  const letters = (t.match(/[\p{L}]/gu) || []).length;
  return letters > 20 && ar / letters > 0.3;
};

// ---------------------------------------------------------------- time (India)
const IST_MS = 5.5 * 3600 * 1000;
const istNow = () => new Date(Date.now() + IST_MS);
const todayIst = () => istNow().toISOString().slice(0, 10);
const weekdayIst = () => ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"][istNow().getUTCDay()];
const isWorkTime = () => { const n = istNow(); return WORK_DAYS.includes(n.getUTCDay()) && n.getUTCHours() >= WORK_START && n.getUTCHours() < WORK_END; };
const nowIso = () => new Date().toISOString();

// ---------------------------------------------------------------- AI
async function chat(system: string, user: string, models: string[], json = true): Promise<string> {
  if (!GROQ_KEY) throw new Error("GROQ_API_KEY secret is not set");
  let last = "no model";
  for (const model of models) {
    for (let attempt = 0; attempt < 2; attempt++) {
      let r: Response;
      try {
        r = await fetch(`${AI_BASE}/chat/completions`, {
          method: "POST",
          headers: { "Authorization": `Bearer ${GROQ_KEY}`, "Content-Type": "application/json" },
          body: JSON.stringify({ model, temperature: 0.2, messages: [{ role: "system", content: system }, { role: "user", content: user }],
            ...(json ? { response_format: { type: "json_object" } } : {}) }),
        });
      } catch (e) { last = `${model}: ${e}`; break; }
      const text = await r.text();
      if (r.status === 429 && attempt === 0 && !/day/i.test(text)) {           // per-minute limit: wait once
        await new Promise((ok) => setTimeout(ok, Math.min(Number(r.headers.get("retry-after") || 15), 20) * 1000));
        continue;
      }
      if (!r.ok) { last = `${model}: error ${r.status}: ${text.slice(0, 200)}`; break; }
      return JSON.parse(text).choices[0].message.content;
    }
    console.warn("AI model unavailable, trying next:", last);
  }
  throw new Error(last);
}

async function chatJson(system: string, user: string, models: string[]) {
  try { return parseJson(await chat(system, user, models)); }
  catch (e) {
    if (!String(e).includes("did not return JSON")) throw e;
    return parseJson(await chat(system + "\nReply with ONE valid JSON object only.", user, models));
  }
}

async function transcribeOnce(audio: Blob, name: string, language?: string): Promise<string> {
  const form = new FormData();
  form.append("file", audio, name);
  form.append("model", STT_MODEL);
  form.append("prompt", STT_HINT);
  form.append("response_format", "json");
  form.append("temperature", "0");
  if (language) form.append("language", language);
  const r = await fetch(`${AI_BASE}/audio/transcriptions`, { method: "POST", headers: { "Authorization": `Bearer ${GROQ_KEY}` }, body: form });
  if (!r.ok) throw new Error(`Speech-to-text error ${r.status}: ${(await r.text()).slice(0, 200)}`);
  return stripHint((await r.json()).text || "");
}

async function transcribe(audio: Blob, name: string): Promise<string> {
  const first = await transcribeOnce(audio, name);
  if (!mostlyUrduScript(first)) return first;
  try { return await transcribeOnce(audio, name, "hi"); }
  catch (e) { console.warn("Hindi re-transcription failed, keeping first result", e); return first; }
}

// ---------------------------------------------------------------- database helpers
async function q<T = any>(p: PromiseLike<{ data: T; error: any }>): Promise<T> {
  const { data, error } = await p;
  if (error) throw new Error(error.message || JSON.stringify(error));
  return data;
}

async function rates(): Promise<Record<string, number>> {
  const rows = await q<any[]>(db.from("rates").select("name,value"));
  const out: Record<string, number> = {};
  for (const r of rows || []) if (r.value !== null && r.value !== undefined) out[String(r.name).toLowerCase()] = Number(r.value);
  return out;
}

// Product knowledge (public.product_knowledge), re-read at most once a minute so edits show up quickly.
let kbCache: { at: number; rows: Product[]; facts: string; guides: Guide[] } | null = null;
async function knowledge(): Promise<{ rows: Product[]; facts: string; guides: Guide[] }> {
  if (kbCache && Date.now() - kbCache.at < 60_000) return kbCache;
  try {
    const rows = await q<Product[]>(db.from("product_knowledge").select("*").eq("active", true).order("category"));
    const f = await q<any[]>(db.from("settings").select("value").eq("key", "company_facts"));
    let guides: Guide[] = [];
    try { guides = await q<Guide[]>(db.from("application_guide").select("*").eq("active", true)); }
    catch (e) { console.warn("Application guide not available", e); }
    kbCache = { at: Date.now(), rows: rows || [], facts: f[0]?.value || "", guides };
  } catch (e) {
    console.warn("Product knowledge not available, using built-in catalogue", e);
    kbCache = { at: Date.now(), rows: [], facts: "", guides: [] };
  }
  return kbCache;
}

async function getOrCreateClient(it: any) {
  if (it.client_id) {
    const c = await q<any[]>(db.from("clients").select("*").eq("id", it.client_id));
    if (c.length) return c[0];
  }
  const phone = normalizePhone(it.phone);
  if (phone) {
    const c = await q<any[]>(db.from("clients").select("*").eq("phone", phone));
    if (c.length) {
      if (!c[0].name && it.contact_name) await q(db.from("clients").update({ name: it.contact_name }).eq("id", c[0].id));
      return c[0];
    }
  } else if (it.contact_name) {
    const c = await q<any[]>(db.from("clients").select("*").eq("name", it.contact_name).eq("owner_id", it.salesperson_id));
    if (c.length) return c[0];
  }
  return (await q<any[]>(db.from("clients").insert({ phone, name: it.contact_name, owner_id: it.salesperson_id }).select()))[0];
}

async function analyse(it: any, client: any, text: string, kind: string) {
  const req = (await q<any[]>(db.from("requirements").select("*").eq("client_id", client.id)))[0] ?? null;
  const history = await q<any[]>(db.from("call_cards").select("summary,created_at").eq("client_id", client.id).order("created_at", { ascending: false }).limit(5));
  const promises = await q<any[]>(db.from("promises").select("*").eq("client_id", client.id).eq("done", false));
  const kb = await knowledge();
  const stRun: Static = { ...st, series: seriesFromProducts(kb.rows, st.series) };
  // Groq free tier allows about 7,000 input tokens a minute: keep every request under ~6,000.
  const BUDGET = Number(env("PROMPT_TOKEN_BUDGET", "6000"));
  let catalog = knowledgeText(st, kb.rows, text, req?.profile, kb.facts, kb.guides);
  let [system, user] = buildCardPrompt(stRun, text, kind, client, req, history, promises, todayIst(), weekdayIst(), catalog);
  for (const n of [2, 1]) {                           // 0) fewer detailed product sheets before dropping them all
    if (approxTokens(system + user) <= BUDGET) break;
    catalog = knowledgeText(st, kb.rows, text, req?.profile, kb.facts, kb.guides, n);
    [system, user] = buildCardPrompt(stRun, text, kind, client, req, history, promises, todayIst(), weekdayIst(), catalog);
  }
  if (approxTokens(system + user) > BUDGET) {        // 1) drop the detailed product sheets, keep the guide and colours
    catalog = knowledgeText(st, kb.rows.map((r) => ({ ...r, keywords: "" })), "", {}, kb.facts, kb.guides);
    [system, user] = buildCardPrompt(stRun, text, kind, client, req, history, promises, todayIst(), weekdayIst(), catalog);
  }
  if (approxTokens(system + user) > BUDGET) {        // 2) shorten the middle of a very long conversation
    const room = BUDGET - approxTokens(system + user) + approxTokens(text);
    const short = trimTranscript(text, Math.max(800, room - 100));
    [system, user] = buildCardPrompt(stRun, short, kind, client, req, history, promises, todayIst(), weekdayIst(), catalog);
  }
  const card = normalizeCard(await chatJson(system, user, CARD_MODELS), stRun, client.stage || "Enquiry", await rates());
  const nba = card.next_best_action;
  await q(db.from("call_cards").upsert({
    interaction_id: it.id, client_id: client.id, salesperson_id: it.salesperson_id, card, summary: card.summary,
    heat: card.seriousness.heat, score: card.seriousness.score,
    next_action: nba.action || card.next_step.action, next_action_due: nba.when || card.next_step.due,
    suggested_stage: card.suggested_stage,
  }, { onConflict: "interaction_id" }));
  const profile = mergeProfile(req?.profile, card, nowIso());
  const source = { call: "Phone call", voice_note: "Voice note", wa_export: "WhatsApp chat", web_lead: "Website form" }[kind] || "Conversation";
  profile.brief = buildBrief(req?.profile?.brief, card, profile, nowIso(), source);
  await q(db.from("requirements").upsert({
    client_id: client.id, profile, ask_next: profile.brief.to_ask, updated_at: nowIso(),
  }, { onConflict: "client_id" }));
  if (card.promises.length) {
    await q(db.from("promises").insert(card.promises.map((p: any) => ({
      client_id: client.id, by_party: p.by, what: p.what, due_date: p.due, source_interaction: it.id }))));
  }
  const updates: any = { heat: card.seriousness.heat, lead_score: card.seriousness.score, last_contact_at: it.occurred_at, updated_at: nowIso() };
  for (const [f, v] of [["name", card.client.name], ["client_type", card.client.role], ["city", card.client.city]]) {
    if (v && v !== "unknown" && !client[f as string]) updates[f as string] = v;
  }
  await q(db.from("clients").update(updates).eq("id", client.id));
  return card;
}

// ---------------------------------------------------------------- website enquiry: "call now" alert
async function webLeadAlert(it: any, client: any, card: any) {
  const what = [card?.product_match?.series, card?.site?.area_sqft ? `${card.site.area_sqft} sq ft` : null,
    client.city || card?.client?.city].filter((x: any) => x && x !== "unknown").join(", ");
  const values = { kind: "waiting_reply", status: "open", waiting_since: it.occurred_at, updated_at: nowIso(),
    question: "New website enquiry" + (what ? ": " + what : "") + ". Call within 10 minutes.",
    suggested_reply: card?.next_best_action?.say_this || null, salesperson_id: it.salesperson_id };
  const open = await q<any[]>(db.from("alerts").select("id").eq("client_id", client.id).eq("kind", "waiting_reply").neq("status", "handled"));
  if (open.length) await q(db.from("alerts").update(values).eq("id", open[0].id));
  else await q(db.from("alerts").insert({ ...values, client_id: client.id }));
}

// Website lead alert closes itself once someone calls or replies to that client.
async function closeAnsweredWebLeads() {
  const open = await q<any[]>(db.from("alerts").select("id,client_id,waiting_since").eq("kind", "waiting_reply")
    .neq("status", "handled").like("question", "New website enquiry%"));
  for (const a of open) {
    const answered = await q<any[]>(db.from("interactions").select("id").eq("client_id", a.client_id)
      .in("kind", ["call", "voice_note", "wa_reply"]).gt("occurred_at", a.waiting_since).limit(1));
    if (answered.length) await q(db.from("alerts").update({ status: "handled", updated_at: nowIso() }).eq("id", a.id));
  }
}

// ---------------------------------------------------------------- one interaction
async function processNext(): Promise<string | null> {
  const next = await q<any[]>(db.from("interactions").select("id").in("status", ["new", "uploaded"]).order("created_at").limit(1));
  if (!next.length) return null;
  const claimed = await q<any[]>(db.from("interactions").update({ status: "processing" }).eq("id", next[0].id).in("status", ["new", "uploaded"]).select());
  if (!claimed.length) return "skipped";               // another run took it
  const it = claimed[0];
  // Same call uploaded twice by the phone: keep the first, drop the copy (and its audio).
  if (it.kind === "call" || it.kind === "voice_note") {
    const twins = await q<any[]>(db.from("interactions").select("id").neq("id", it.id).eq("salesperson_id", it.salesperson_id)
      .eq("kind", it.kind).eq("occurred_at", it.occurred_at).in("status", ["processing", "ready", "done", "uploaded", "new"])
      .lt("created_at", it.created_at));
    const done = await q<any[]>(db.from("interactions").select("id").neq("id", it.id).eq("salesperson_id", it.salesperson_id)
      .eq("kind", it.kind).eq("occurred_at", it.occurred_at).in("status", ["processing", "ready", "done"]));
    if (twins.length || done.length) {
      if (it.audio_path) await db.storage.from("inbox").remove([it.audio_path]);
      await q(db.from("interactions").update({ status: "done", audio_path: null, error: "Duplicate upload (ignored)" }).eq("id", it.id));
      return "duplicate";
    }
  }
  try {
    const client = await getOrCreateClient(it);
    if (client.blocked) {                              // "Not a client": keep nothing
      if (it.audio_path) await db.storage.from("inbox").remove([it.audio_path]);
      await q(db.from("interactions").delete().eq("id", it.id));
      return "blocked";
    }
    const patch: any = { client_id: client.id };
    if (it.kind === "call" || it.kind === "voice_note") {
      if (!it.audio_path) throw new Error("No audio uploaded");
      const { data: audio, error } = await db.storage.from("inbox").download(it.audio_path);
      if (error || !audio) throw new Error("Could not download recording: " + (error?.message ?? ""));
      const text = await transcribe(audio, it.audio_path.split("/").pop() || "call.m4a");
      if (!text.trim()) throw new Error("No speech found in the recording");
      patch.transcript = text;
      await analyse(it, client, text, it.kind);
      await db.storage.from("inbox").remove([it.audio_path]);   // transcript kept; audio not stored
      patch.audio_path = null;
      patch.status = "ready";
    } else if (it.kind === "wa_export") {
      await analyse(it, client, it.body || "", it.kind);
      patch.status = "ready";
    } else if (it.kind === "web_lead") {
      const card: any = await analyse(it, client, it.body || "", it.kind);
      await webLeadAlert(it, client, card);
      patch.status = "ready";
    } else {
      await q(db.from("clients").update({ last_contact_at: it.occurred_at }).eq("id", client.id));
      patch.status = "done";
    }
    await q(db.from("interactions").update(patch).eq("id", it.id));
    return `${it.kind} ok`;
  } catch (e) {
    const msg = String(e);
    if (/error 429|rate limit/i.test(msg)) {          // AI busy: put it back in the queue, try again next minute
      await db.from("interactions").update({ status: "uploaded", error: "AI busy, retrying: " + msg.slice(0, 200) }).eq("id", it.id);
      return "busy";
    }
    await db.from("interactions").update({ status: "failed", error: msg.slice(0, 500) }).eq("id", it.id);
    console.error("Failed", it.id, e);
    return `${it.kind} failed`;
  }
}

// ---------------------------------------------------------------- every minute
async function applyConfirmed() {
  const cards = await q<any[]>(db.from("call_cards").select("id,client_id,suggested_stage").eq("confirmed", true).is("zoho_synced_at", null).limit(20));
  for (const c of cards) {
    if (c.suggested_stage) await q(db.from("clients").update({ stage: c.suggested_stage, updated_at: nowIso() }).eq("id", c.client_id));
    await q(db.from("call_cards").update({ zoho_synced_at: nowIso() }).eq("id", c.id));
  }
  return cards.length;
}

async function purgeBlocked() {
  const blocked = (await q<any[]>(db.from("clients").select("id").eq("blocked", true))).map((c) => c.id);
  if (!blocked.length) return;
  await q(db.from("interactions").delete().in("client_id", blocked).in("kind", ["wa_message", "wa_reply"]));
  await q(db.from("alerts").update({ status: "handled", updated_at: nowIso() }).in("client_id", blocked).neq("status", "handled"));
}

async function replyAlerts() {
  const since = new Date(Date.now() - 3 * 86400_000).toISOString();
  const msgs = await q<any[]>(db.from("interactions").select("*").eq("kind", "wa_message").eq("direction", "in")
    .not("client_id", "is", null).gte("occurred_at", since).order("occurred_at"));
  const blocked = new Set((await q<any[]>(db.from("clients").select("id").eq("blocked", true))).map((c) => c.id));
  const byClient = new Map<string, any[]>();
  for (const m of msgs) if (!blocked.has(m.client_id)) byClient.set(m.client_id, [...(byClient.get(m.client_id) || []), m]);
  const now = new Date();
  for (const [clientId, list] of byClient) {
    const answers = await q<any[]>(db.from("interactions").select("occurred_at").eq("client_id", clientId).gte("occurred_at", since)
      .in("kind", ["wa_reply", "call", "voice_note"]));
    const handled = await q<any[]>(db.from("alerts").select("updated_at").eq("client_id", clientId).eq("status", "handled")
      .in("kind", ["waiting_reply", "overdue"]).order("updated_at", { ascending: false }).limit(1));
    const marks = [...answers.map((a) => Date.parse(a.occurred_at)), ...handled.map((h) => Date.parse(h.updated_at))];
    const lastMark = marks.length ? Math.max(...marks) : 0;
    const pending = list.filter((m) => Date.parse(m.occurred_at) > lastMark && !isAcknowledgement(m.body));
    const existing = await q<any[]>(db.from("alerts").select("*").eq("client_id", clientId).in("kind", ["waiting_reply", "overdue"]).in("status", ["open", "snoozed"]));
    const close = async () => { for (const a of existing) await q(db.from("alerts").update({ status: "handled", updated_at: nowIso() }).eq("id", a.id)); };
    if (!pending.length) { await close(); continue; }
    const first = Date.parse(pending[0].occurred_at);
    const waited = (now.getTime() - first) / 60000;
    if (waited < REPLY_ALERT_MIN || !isWorkTime()) continue;
    const kind = waited >= OVERDUE_MIN ? "overdue" : "waiting_reply";
    const alert = existing[0];
    if (alert?.status === "snoozed" && alert.snoozed_until && Date.parse(alert.snoozed_until) > now.getTime()) continue;
    const latest = Date.parse(pending[pending.length - 1].occurred_at);
    const needsNew = !alert || !alert.suggested_reply || latest > Date.parse(alert.updated_at);
    const values: any = { kind, status: "open", waiting_since: new Date(first).toISOString(), updated_at: nowIso() };
    if (needsNew) {
      const texts = pending.slice(-5).map((m) => m.body || "");
      const client = (await q<any[]>(db.from("clients").select("*").eq("id", clientId)))[0];
      const req = (await q<any[]>(db.from("requirements").select("profile").eq("client_id", clientId)))[0];
      const promises = await q<any[]>(db.from("promises").select("*").eq("client_id", clientId).eq("done", false));
      let out: any = {};
      const kb = await knowledge();
      const catalog = knowledgeText(st, kb.rows, texts.join("\n"), req?.profile, kb.facts, kb.guides, 2);  // replies: 2 sheets keep the prompt small
      try { out = await chatJson(...buildReplyPrompt(st, client, req?.profile || {}, texts, promises, catalog), REPLY_MODELS); }
      catch (e) { console.warn("Suggested reply failed", e); }
      if (out.needs_reply !== false && out.question_summary) {
        const full = (await q<any[]>(db.from("requirements").select("profile").eq("client_id", clientId)))[0];
        const prof = full?.profile || {};
        prof.brief = addQuestionToBrief(prof.brief, out.question_summary, out.reply || "", nowIso());
        await q(db.from("requirements").upsert({ client_id: clientId, profile: prof, updated_at: nowIso() }, { onConflict: "client_id" }));
      }
      const asked = texts.some((t) => t.includes("?"));
      if (out.needs_reply === false && !asked) {        // e.g. "Theek hai, kal site pe milte hain"
        await close();
        await q(db.from("alerts").insert({ client_id: clientId, salesperson_id: client.owner_id, kind: "waiting_reply",
          status: "handled", question: "No reply needed: " + (out.question_summary || ""), updated_at: nowIso() }));
        continue;
      }
      values.question = out.question_summary || texts.join(" / ").slice(0, 300);
      values.suggested_reply = out.reply || null;
    }
    if (alert) {
      if (needsNew || alert.kind !== kind || alert.status !== "open") await q(db.from("alerts").update(values).eq("id", alert.id));
    } else {
      const owner = (await q<any[]>(db.from("clients").select("owner_id").eq("id", clientId)))[0]?.owner_id;
      await q(db.from("alerts").insert({ ...values, client_id: clientId, salesperson_id: owner || pending[pending.length - 1].salesperson_id }));
    }
  }
}

async function promiseAlerts() {
  const today = todayIst();
  const due = await q<any[]>(db.from("promises").select("*").eq("by_party", "us").eq("done", false).lte("due_date", today));
  const byClient = new Map<string, any[]>();
  for (const p of due) byClient.set(p.client_id, [...(byClient.get(p.client_id) || []), p]);
  for (const [clientId, items] of byClient) {
    const existing = await q<any[]>(db.from("alerts").select("id").eq("client_id", clientId).eq("kind", "promise_due").neq("status", "handled"));
    const handledToday = await q<any[]>(db.from("alerts").select("id").eq("client_id", clientId).eq("kind", "promise_due").eq("status", "handled").gte("updated_at", today));
    if (existing.length || handledToday.length) continue;
    const owner = (await q<any[]>(db.from("clients").select("owner_id").eq("id", clientId)))[0]?.owner_id;
    await q(db.from("alerts").insert({ client_id: clientId, kind: "promise_due", salesperson_id: owner, status: "open",
      question: items.map((p) => p.what).join("; "), updated_at: nowIso() }));
  }
}

async function health(fields: Record<string, unknown>) {
  await db.from("health").upsert({ name: "cloud_ai", last_run: nowIso(), ...fields }, { onConflict: "name" });
}

// ---------------------------------------------------------------- entry point
Deno.serve(async (req) => {
  const started = Date.now();
  let task = "tick";
  try { task = (await req.json())?.task ?? "tick"; } catch { /* schedule may send no body */ }
  const done: string[] = [];
  const errors: string[] = [];
  if (!GROQ_KEY) {
    // Until the AI key is added, leave every call untouched (the office Mac keeps handling them).
    await health({ last_ok: nowIso(), last_error: "Waiting for GROQ_API_KEY secret", processed: 0, ai_ready: false });
    return new Response(JSON.stringify({ task, done, errors: ["GROQ_API_KEY not set"] }), { headers: { "Content-Type": "application/json" } });
  }
  try {
    // Process waiting calls/messages for up to ~100 s (the platform allows 150 s).
    while (Date.now() - started < 100_000) {
      const r = await processNext();
      if (!r) break;
      done.push(r);
      if (r === "busy") break;                         // rate limit: stop for this minute
    }
    if (task === "tick") {
      for (const [name, fn] of [["confirm", applyConfirmed], ["blocked", purgeBlocked], ["replies", replyAlerts], ["promises", promiseAlerts], ["webleads", closeAnsweredWebLeads]] as const) {
        try { await fn(); } catch (e) { errors.push(`${name}: ${String(e).slice(0, 200)}`); }
      }
    }
    await health({ last_ok: nowIso(), last_error: errors.join(" | ") || null, processed: done.length,
      ai_ready: !!GROQ_KEY });
  } catch (e) {
    errors.push(String(e).slice(0, 300));
    await health({ last_error: errors.join(" | ") });
  }
  return new Response(JSON.stringify({ task, done, errors }), { headers: { "Content-Type": "application/json" } });
});
