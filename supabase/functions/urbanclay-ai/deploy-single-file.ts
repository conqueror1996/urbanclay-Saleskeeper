// UrbanClay cloud AI (Supabase Edge Function).
// Called by the database the moment a call/message arrives, and every minute by a schedule.
// Turns calls into sales notes, writes reply alerts, and keeps a health record. No server or Mac needed.
// deno-lint-ignore-file no-explicit-any
import { createClient } from "npm:@supabase/supabase-js@2";

// ---------------------------------------------------------------- shared logic
type Static = {
  card_schema: Record<string, any>;
  catalog_text: string;
  playbook_text: string;
  stages: string[];
  series: { name: string; category: string; website_range: number[] | null; rate_per_sqft: number | null;
    price_unit?: string | null; pieces_per_sqft?: number | null }[];
};

/** One row of public.product_knowledge (editable in Supabase). */
type Product = {
  series: string; category: string | null; what_it_is: string | null; size_mm: string | null; thickness_mm: string | null;
  weight_kg_m2: string | null; pieces_per_sqft: number | string | null; water_absorption: string | null; firing_c: string | null;
  price_low: number | string | null; price_high: number | string | null; price_unit: string | null; finishes: string | null;
  best_for: string | null; avoid_for: string | null; installation: string | null; maintenance: string | null;
  selling_points: string | null; compare_with: string | null; faq: string | null; keywords: string | null; active?: boolean;
};

const HEATS = ["hot", "warm", "cold"];
const CHANNELS = ["call", "whatsapp", "visit", "email"];

function parseJson(text: string): any {
  let t = (text || "").trim();
  const fence = t.match(/```(?:json)?\s*([\s\S]*?)```/);
  if (fence) t = fence[1].trim();
  try {
    return JSON.parse(t);
  } catch {
    const a = t.indexOf("{"), b = t.lastIndexOf("}");
    if (a !== -1 && b > a) return JSON.parse(t.slice(a, b + 1));
    throw new Error("Model did not return JSON: " + t.slice(0, 200));
  }
}

function dateOrNull(v: any): string | null {
  if (!v || typeof v !== "string") return null;
  const d = v.slice(0, 10);
  return /^\d{4}-\d{2}-\d{2}$/.test(d) && !isNaN(Date.parse(d)) ? d : null;
}

function asBool(v: any): boolean | null {
  if (typeof v === "boolean") return v;
  if (typeof v === "string") {
    const s = v.toLowerCase();
    if (["true", "yes", "haan"].includes(s)) return true;
    if (["false", "no", "nahi"].includes(s)) return false;
  }
  return null;
}

function asNumber(v: any): number | null {
  if (typeof v === "number" && v > 0) return v;
  if (typeof v === "string") {
    const n = parseFloat(v.replace(/[^\d.]/g, ""));
    return isFinite(n) && n > 0 ? n : null;
  }
  return null;
}

function toInt(v: any): number | null {
  const n = typeof v === "number" ? v : parseFloat(String(v ?? ""));
  return isFinite(n) ? Math.trunc(n) : null;
}

function findSeries(st: Static, category?: string | null, series?: string | null) {
  const ws = (series || "").toLowerCase().trim();
  const wc = (category || "").toLowerCase().trim();
  let best: Static["series"][number] | null = null;
  for (const s of st.series) {
    const n = s.name.toLowerCase();
    if (ws && (n.includes(ws) || ws.includes(n))) return s;
    if (!best && wc && s.category.toLowerCase().includes(wc)) best = s;
  }
  return best;
}

function computeQuote(card: any, st: Static, rates: Record<string, number>) {
  const area = card.site?.area_sqft;
  const m = card.product_match || {};
  const s = findSeries(st, m.category, m.series);
  if (!area || !s) return { area_sqft: area ?? null, series: s?.name ?? null, total: null, note: "Need area and product to quote" };
  const pcs = s.pieces_per_sqft ? Number(s.pieces_per_sqft) : null;
  // Extra for cuts and breakage: 10% for roof and floor tiles (more cutting at edges), 5% for walls
  const extraPct = /roof|floor/i.test(`${s.category} ${s.name}`) ? 10 : 5;
  const pieces = pcs ? Math.ceil(area * pcs * (1 + extraPct / 100)) : null;
  const pieceNote = pieces ? `; about ${pieces.toLocaleString("en-IN")} pieces incl. ${extraPct}% extra` : "";
  const rate = rates[s.name.toLowerCase()] || (s.rate_per_sqft ? Number(s.rate_per_sqft) : null);
  if (rate) {
    const wastage = rates["wastage %"] || 0, transport = rates["transport per sq ft"] || 0;
    const install = rates["installation per sq ft"] || 0, gst = rates["gst %"];
    const orderArea = area * (1 + wastage / 100);
    const material = orderArea * rate;
    const subtotal = material + area * transport + area * install;
    const total = subtotal * (1 + (gst || 0) / 100);
    const parts = [`${Math.round(orderArea)} sq ft x Rs ${rate}` + (wastage ? ` (incl. ${wastage}% wastage)` : "")];
    if (transport) parts.push(`transport Rs ${Math.round(area * transport).toLocaleString("en-IN")}`);
    if (install) parts.push(`installation Rs ${Math.round(area * install).toLocaleString("en-IN")}`);
    parts.push(gst ? `GST ${gst}%` : "+ GST");
    return { area_sqft: area, order_area_sqft: Math.round(orderArea), series: s.name, rate, material: Math.round(material),
      total: Math.round(total), gst_included: !!gst, pieces, note: "Rate card: " + parts.join(", ") + pieceNote };
  }
  // Exposed bricks: the count is for a 4.5-inch wall; a 9-inch wall needs twice as many
  const brickNote = /elevation brick|exposed brick/i.test(`${s.name} ${s.category}`) ? " (4.5-inch wall; double the bricks for a 9-inch wall)" : "";
  if (s.website_range) {
    let [lo, hi] = s.website_range;
    let unitNote = "";
    if (s.price_unit === "per piece") {
      if (!pcs) {
        return { area_sqft: area, series: s.name, total: null, rate_range: [lo, hi], price_unit: "per piece",
          note: `Website price Rs ${lo}-${hi} per piece; pieces per sq ft not known yet, confirm with the office` };
      }
      unitNote = ` (Rs ${lo === hi ? lo : lo + "-" + hi} per piece x ${pcs} pieces per sq ft)`;
      lo = Math.round(lo * pcs); hi = Math.round(hi * pcs);
    }
    return { area_sqft: area, series: s.name, rate_range: [lo, hi], pieces,
      total_range: [Math.round(area * lo), Math.round(area * hi)],
      note: `Indicative price Rs ${lo === hi ? lo : lo + "-" + hi} per sq ft${unitNote}${pieceNote}${brickNote}. Add your rate in the rate card` };
  }
  return { area_sqft: area, series: s.name, total: null, pieces, note: "Rate pending in the rate card" + pieceNote };
}

/** Product list used for quotes, built from the knowledge table (falls back to the built-in list). */
function seriesFromProducts(rows: Product[], fallback: Static["series"]): Static["series"] {
  if (!rows?.length) return fallback;
  const num = (v: any) => (v === null || v === undefined || v === "" || isNaN(Number(v)) ? null : Number(v));
  return rows.filter((r) => r.active !== false).map((r) => {
    const lo = num(r.price_low), hi = num(r.price_high);
    return { name: r.series, category: r.category || "", rate_per_sqft: null,
      website_range: lo !== null ? [lo, hi ?? lo] : null, price_unit: r.price_unit || "per sqft",
      pieces_per_sqft: num(r.pieces_per_sqft) };
  });
}

function words(t: string): string { return " " + (t || "").toLowerCase().replace(/[^a-z0-9\u0900-\u097f]+/g, " ") + " "; }

/** One row of public.application_guide: a place clients talk about and what to use there. */
type Guide = { place: string; keywords: string | null; use_products: string | null; avoid_products: string | null;
  note: string | null; active?: boolean };

function hayOf(text: string, profile: any): string {
  return words(text + " " + JSON.stringify(profile?.product_match || "") + " " + JSON.stringify(profile?.design_intent || "") +
    " " + JSON.stringify(profile?.project || "") + " " + JSON.stringify(profile?.brief?.products?.plan || ""));
}
const hits = (hay: string, list: string | null | undefined, sep = ",") =>
  (list || "").split(sep).map((k) => words(k).trim()).filter((kw) => kw.length > 2 && hay.includes(" " + kw + " "));

/** Places (front elevation, bathroom, round column...) this conversation is about. */
function matchGuides(guides: Guide[], text: string, profile: any): Guide[] {
  const hay = hayOf(text, profile);
  // "12 floor ki building", "G+7", "15 storey": a tall building, not a floor tile
  const tall = /\b([4-9]|[1-9]\d)\s*(floor|floors|storey|storeys|story|manzil|mala)\b|\bg\s*\d{1,2}\b/.test(hay);
  return (guides || []).filter((g) => g.active !== false)
    .map((g) => {
      let n = hits(hay, g.keywords).length + (hay.includes(" " + words(g.place).trim() + " ") ? 3 : 0);
      if (tall && /high-rise/i.test(g.place)) n += 4;
      if (tall && /indoor floor/i.test(g.place)) n -= 2;
      return { g, n };
    })
    .filter((x) => x.n > 0).sort((a, b) => b.n - a.n).slice(0, 4).map((x) => x.g);
}

/** The products a conversation is about: product names, colour/finish names, nicknames, and the places discussed. */
function pickProducts(rows: Product[], text: string, profile: any, max = 4, guides: Guide[] = []): Product[] {
  const hay = hayOf(text, profile);
  const placeBoost = new Map<string, number>();
  matchGuides(guides, text, profile).forEach((g, rank) => {
    for (const p of (g.use_products || "").split(",")) {
      const k = p.trim().toLowerCase();
      if (k) placeBoost.set(k, (placeBoost.get(k) || 0) + (rank === 0 ? 6 : 2));   // the main place counts most
    }
  });
  const scored = rows.filter((r) => r.active !== false).map((r) => {
    let score = placeBoost.get(r.series.toLowerCase()) || 0;
    const name = words(r.series).trim();
    if (name && hay.includes(" " + name + " ")) score += 10;
    for (const kw of hits(hay, r.keywords)) score += kw.includes(" ") ? 3 : 2;
    // colour / finish names, e.g. "Heritage Red", "Woodbark", "Clay Amber"
    const finishes = (r.finishes || "").replace(/[;:]/g, ",").replace(/([a-z])([A-Z])/g, "$1 $2");
    for (const f of hits(hay, finishes)) if (f.split(" ").length >= 1 && f.length > 4) score += 6;
    return { r, score };
  }).filter((x) => x.score > 0).sort((a, b) => b.score - a.score);
  return scored.slice(0, max).map((x) => x.r);
}

const spaced = (t: string | null | undefined) => (t || "").replace(/([a-z])([A-Z])/g, "$1 $2");

/** Every colour / finish name -> its product, so "Heritage Red" or "Woodbark" maps to the right series. */
function colourIndex(rows: Product[]): string {
  return rows.filter((r) => r.active !== false && r.finishes).map((r) => {
    const names = spaced(r.finishes).replace(/[;:]/g, ",").split(",").map((x) => x.replace(/^\s*(Drag Face)\s*/i, "").trim())
      .filter(Boolean);
    return `- ${names.join(", ")} => ${r.series}`;
  }).join("\n");
}

function guideLine(g: Guide): string {
  return `- ${g.place}: use ${g.use_products || "none of our products"}` + (g.avoid_products ? `; NOT ${g.avoid_products}` : "") + ".";
}

function priceText(r: Product): string {
  if (r.price_low === null || r.price_low === undefined || r.price_low === "") return "price on request";
  const lo = r.price_low, hi = r.price_high ?? r.price_low;
  return `Rs ${lo}${hi !== lo ? "-" + hi : ""} ${r.price_unit || "per sqft"} (website)`;
}

function productLine(r: Product): string {
  const pcs = r.pieces_per_sqft !== null && r.pieces_per_sqft !== undefined && r.pieces_per_sqft !== "" ? `${r.pieces_per_sqft} pcs per sq ft` : null;
  const bits = [r.size_mm ? `${r.size_mm.split(" (")[0]} mm` : null, pcs, priceText(r).replace(" (website)", "")];
  return `- ${r.series} [${r.category}]: ${bits.filter(Boolean).join(", ")}`;
}

function productDetail(r: Product): string {
  const f = (label: string, v: any) => (v === null || v === undefined || v === "" ? `${label}: not known, say you will confirm` : `${label}: ${v}`);
  return [
    `### ${r.series} (${r.category})`,
    r.what_it_is,
    f("Size (mm)", r.size_mm), f("Thickness (mm)", r.thickness_mm), f("Weight (kg/m2)", r.weight_kg_m2),
    f("Pieces per sq ft", r.pieces_per_sqft), f("Water absorption", r.water_absorption), f("Firing temperature (C)", r.firing_c),
    `Price: ${priceText(r)}`, f("Colours / finishes", spaced(r.finishes)), f("Best for", r.best_for), f("Do not use for", r.avoid_for),
    f("Installation", r.installation), f("Maintenance", r.maintenance), f("Why clients buy it", r.selling_points),
    f("Compared with others", r.compare_with), r.faq ? `Known answers: ${r.faq}` : null,
  ].filter(Boolean).join("\n");
}

/** How to work out quantities. Always in the prompt so every quote and reply uses the same maths. */
const QUANTITY_RULES = [
  "HOW TO WORK OUT QUANTITY (use the product's 'HOW MUCH' line when given):",
  "- Wall/screen area = width x height in ft, minus doors and windows. 1 sq m = 10.76 sq ft. Round columns: 3.14 x diameter x height.",
  "- Pieces = area x pieces per sq ft, then add 5% for cuts and breakage (10% for floor tiles and roof tiles).",
  "- Roof and roof ceilings: use the SLOPING area, not the floor area: floor area x 1.15 at 30 deg, x 1.41 at 45 deg. Ridge tiles about 3 per running metre.",
  "- Exposed brick walls: about 4.6 bricks per sq ft of wall face for a 4.5-inch wall, 9.2 for a 9-inch wall.",
  "- Per-sq-ft products: quote area x rate. Per-piece products: pieces x price (cost per sq ft = price x pieces per sq ft).",
  "- If the client has not given the area, ask for width and height (or a drawing/photo with sizes). Never assume an area.",
].join("\n");

/** Catalogue text for the AI: every product in one line, full detail for the ones this conversation is about. */
function knowledgeText(st: Static, rows: Product[], text: string, profile: any, companyFacts = "",
  guides: Guide[] = [], maxDetails = 3): string {
  if (!rows?.length) return st.catalog_text;
  const active = rows.filter((r) => r.active !== false);
  // The newest conversation decides first; the older client file only fills the remaining slots
  const fromText = maxDetails > 0 ? pickProducts(active, text, {}, maxDetails, guides) : [];
  const picked = maxDetails > 0 ? [...fromText, ...pickProducts(active, text, profile, maxDetails, guides)
    .filter((r) => !fromText.includes(r))].slice(0, maxDetails) : [];
  const newPlaces = matchGuides(guides, text, {});
  const places = [...newPlaces, ...matchGuides(guides, text, profile).filter((g) => !newPlaces.includes(g))].slice(0, 4);
  const rules = st.catalog_text.includes("Selection rules:") ? st.catalog_text.slice(st.catalog_text.indexOf("Selection rules:")) : "";
  return [
    "Company: UrbanClay (claytile.in). Clay Series product catalogue (every product, one line each):",
    active.map(productLine).join("\n"),
    picked.length ? "\nFULL PRODUCT DETAILS for the products this conversation is about. Answer product questions " +
      "(size, thickness, weight, pieces per sq ft, absorption, where to use, installation, colours, price unit) exactly from " +
      "these facts. If a fact says 'not known', say you will confirm. Never invent specifications.\n" +
      picked.map(productDetail).join("\n\n") : "",
    places.length ? "\nWHERE TO USE WHAT for the places in this conversation (follow this when matching products to places):\n" +
      places.map((g) => guideLine(g) + (g.note ? " " + g.note : "")).join("\n") : "",
    "\n" + QUANTITY_RULES,
    "\nCOLOUR / FINISH NAME -> PRODUCT (a client naming a colour means that product):\n" + colourIndex(active),
    companyFacts ? "\n" + companyFacts : "",
    "\n" + rules,
  ].filter(Boolean).join("\n");
}

function normalizeCard(raw: any, st: Static, currentStage = "Enquiry", rates: Record<string, number> = {}) {
  const card: any = {};
  for (const [key, tmpl] of Object.entries(st.card_schema)) {
    const v = raw?.[key];
    if (tmpl && typeof tmpl === "object" && !Array.isArray(tmpl)) {
      card[key] = {};
      for (const k of Object.keys(tmpl)) card[key][k] = v && typeof v === "object" && !Array.isArray(v) ? (v[k] ?? null) : null;
    } else if (Array.isArray(tmpl)) card[key] = Array.isArray(v) ? v : [];
    else card[key] = typeof v === "string" ? v : "";
  }
  card.site.area_sqft = asNumber(card.site.area_sqft);
  card.commercial.decision_maker = asBool(card.commercial.decision_maker);

  const s = card.seriousness;
  s.score = Math.max(0, Math.min(100, toInt(s.score) ?? 0));
  let heat = String(s.heat || "").toLowerCase();
  if (!HEATS.includes(heat)) heat = s.score >= 70 ? "hot" : s.score >= 40 ? "warm" : "cold";
  s.heat = heat;
  s.reasons = (Array.isArray(s.reasons) ? s.reasons : []).filter((r: any) => typeof r === "string" && r.trim());

  card.suggested_stage = st.stages.includes(card.suggested_stage) ? card.suggested_stage : currentStage;
  card.promises = card.promises
    .filter((p: any) => p && typeof p === "object" && String(p.what || "").trim())
    .map((p: any) => ({ by: p.by === "client" ? "client" : "us", what: String(p.what).trim(), due: dateOrNull(p.due) }));
  card.questions = card.questions.filter((q: any) => q && typeof q === "object" && q.q)
    .map((q: any) => ({ q: String(q.q).trim(), answered: asBool(q.answered) === true, answer: typeof q.answer === "string" ? q.answer.trim() : "" }));
  card.products_interested = card.products_interested.filter((x: any) => typeof x === "string" && x.trim()).slice(0, 5);
  card.product_plan = card.product_plan.filter((p: any) => p && typeof p === "object" && p.place && p.product)
    .map((p: any) => ({ place: String(p.place).trim(), product: String(p.product).trim(), finish: p.finish || "", why: p.why || "" })).slice(0, 8);
  card.objections = card.objections.filter((o: any) => o && typeof o === "object" && o.detail);
  card.ask_next_call = card.ask_next_call.filter((a: any) => typeof a === "string" && a.trim()).slice(0, 6);
  card.next_step.due = dateOrNull(card.next_step.due);
  card.next_decision.by_when = dateOrNull(card.next_decision.by_when);

  const nba = card.next_best_action;
  const ch = String(nba.channel || "").toLowerCase();
  nba.channel = CHANNELS.includes(ch) ? ch : "call";
  nba.when = dateOrNull(nba.when);
  for (const k of ["action", "say_this", "why"]) nba[k] = typeof nba[k] === "string" ? nba[k] : "";
  if (!nba.action) {
    nba.action = card.next_step.action || "";
    nba.when = nba.when || card.next_step.due;
  }
  if (!nba.say_this.trim()) {      // the model sometimes leaves it blank: never show an empty script
    const ans = card.questions.filter((q: any) => q.answer && !q.answered).slice(0, 3).map((q: any) => q.answer);
    nba.say_this = ans.join(" ");
  }
  card.close_plan = card.close_plan.filter((c: any) => typeof c === "string" && c.trim()).slice(0, 5);
  card.deal_risks = card.deal_risks.filter((r: any) => typeof r === "string" && r.trim()).slice(0, 4);
  const wp = toInt(raw?.win_probability);
  card.win_probability = wp === null ? null : Math.max(0, Math.min(100, wp));
  card.quote = computeQuote(card, st, rates);
  return card;
}

function mergeProfile(old: any, card: any, nowIso: string) {
  const profile: any = { ...(old || {}) };
  for (const section of ["client", "project", "site", "design_intent", "commercial", "product_match"]) {
    const merged: any = { ...(profile[section] || {}) };
    for (const [k, v] of Object.entries(card[section] || {})) {
      if (v !== null && v !== "" && v !== "unknown" && !(Array.isArray(v) && v.length === 0)) merged[k] = v;
    }
    profile[section] = merged;
  }
  profile.next_decision = card.next_decision;
  profile.updated = nowIso;
  return profile;
}

// ---------------------------------------------------------------- client brief
// One always-current page per client: what they asked (answered or not), what we still need to ask,
// which products fit, and the next message to send. Rebuilt after every call, chat or website enquiry.

function qKey(t: string): Set<string> {
  const stop = new Set("the a an is are do does can you your we our for of to in on it this that what how much many kya hai ka ki ke".split(" "));
  return new Set((t || "").toLowerCase().replace(/[^a-z0-9\u0900-\u097f ]+/g, " ").split(/\s+/).filter((w) => w.length > 1 && !stop.has(w)));
}
function sameQuestion(a: string, b: string): boolean {
  const x = qKey(a), y = qKey(b);
  if (!x.size || !y.size) return false;
  let both = 0;
  for (const w of x) if (y.has(w)) both++;
  return both / Math.min(x.size, y.size) >= 0.6;
}

/** Facts every quote or decision needs; returns the ones still missing, as questions. */
function missingFacts(profile: any): string[] {
  const p = profile || {};
  const has = (v: any) => v !== null && v !== undefined && v !== "" && v !== "unknown" && !(Array.isArray(v) && (!v.length || v.every((x: any) => !x || String(x).includes("|"))));
  const surfaces = (p.project?.surfaces || []).join(" ").toLowerCase();
  const walls = /wall|facade|elevation|column|interior/.test(surfaces);
  const out: string[] = [];
  if (!has(p.project?.surfaces)) out.push("Where will it go: front elevation, interior wall, column, floor, roof, ceiling or jaali screen?");
  if (!has(p.site?.area_sqft)) out.push("Approximate area in sq ft (or wall length x height)");
  if (!has(p.client?.city)) out.push("Site city / delivery location");
  if (!has(p.design_intent?.look) && !has(p.design_intent?.colours_liked)) out.push("Look and colours they like: ask for reference photos on WhatsApp");
  if (walls && !has(p.site?.wall_condition)) out.push("Wall condition: new plaster, painted, or existing tiles? Inside or outside?");
  if (!has(p.commercial?.timeline)) out.push("When do they need the material on site?");
  if (!has(p.commercial?.budget)) out.push("Budget range");
  if (p.commercial?.decision_maker !== true && p.commercial?.decision_maker !== false) out.push("Who takes the final decision (owner, architect, builder)?");
  if (!has(p.client?.role)) out.push("Are they the homeowner, architect, builder or contractor?");
  return out;
}

function buildBrief(old: any, card: any, profile: any, nowIso: string, source: string): any {
  const b: any = { asked: [...(old?.asked || [])], products: { ...(old?.products || {}) } };
  for (const q of card.questions || []) {
    const hit = b.asked.find((a: any) => sameQuestion(a.q, q.q));
    if (hit) {
      hit.last_asked = nowIso;
      if (q.answered) hit.answered = true;
      if (q.answer) hit.answer = q.answer;          // newest answer wins (product facts may have been corrected)
    } else {
      b.asked.push({ q: q.q, answered: !!q.answered, answer: q.answer || "", first_asked: nowIso, last_asked: nowIso, source });
    }
  }
  b.asked = b.asked.slice(-25);
  const pm = card.product_match || {};
  const interested = new Set<string>([...(b.products.interested || []), ...(card.products_interested || [])]);
  const plan: any[] = [...(old?.products?.plan || [])];
  for (const p of card.product_plan || []) {
    const i = plan.findIndex((x) => sameQuestion(x.place, p.place));
    if (i >= 0) plan[i] = { ...plan[i], ...p }; else plan.push(p);
  }
  b.products = {
    plan: plan.slice(-8),
    interested: [...interested].slice(-6),
    recommended: pm.series || b.products.recommended || "",
    finish: pm.finish || b.products.finish || "",
    reason: pm.reason || b.products.reason || "",
    alternative: pm.alternative || b.products.alternative || "",
    colours_liked: profile?.design_intent?.colours_liked || "",
    colours_disliked: profile?.design_intent?.colours_disliked || "",
  };
  const missing = missingFacts(profile);
  const topics: [string, RegExp][] = [["surface", /surface|where will|which wall|elevation|location of/i], ["area", /area|sq ?ft|size of (the )?wall|measure/i],
    ["city", /city|deliver(y)? (location|address)|site address/i], ["look", /colou?r|look|finish|shade|reference|photo/i],
    ["wall", /wall condition|plaster|existing tile|substrate|surface prep/i], ["timeline", /timeline|when do|on site|schedule|by when/i],
    ["budget", /budget/i], ["decision", /decision|decide|decision.?maker/i], ["role", /homeowner|architect|builder|contractor/i]];
  const topicOf = (t: string) => topics.find(([, re]) => re.test(t))?.[0];
  const covered = new Set(missing.map(topicOf).filter(Boolean));
  const extra: string[] = [];
  for (const a of card.ask_next_call || []) {
    const t = topicOf(a);
    if (missing.some((m) => sameQuestion(m, a)) || (t && covered.has(t))) continue;
    if (t) covered.add(t);
    extra.push(a);
  }
  b.to_ask = [...missing, ...extra].slice(0, 8);
  b.client_wants = card.client_wants || old?.client_wants || "";
  const nba = card.next_best_action || {};
  b.connect = { message: nba.say_this || "", action: nba.action || "", channel: nba.channel || "call", when: nba.when || null, why: nba.why || "" };
  b.open_questions = b.asked.filter((a: any) => !a.answered).length;
  b.updated = nowIso;
  return b;
}

/** A WhatsApp question that has not been answered yet goes into the brief with the suggested answer. */
function addQuestionToBrief(old: any, question: string, answer: string, nowIso: string): any {
  const b: any = { ...(old || {}), asked: [...(old?.asked || [])] };
  if (!question) return b;
  const hit = b.asked.find((a: any) => sameQuestion(a.q, question));
  if (hit) { hit.last_asked = nowIso; if (answer && !hit.answer) hit.answer = answer; }
  else b.asked.push({ q: question, answered: false, answer: answer || "", first_asked: nowIso, last_asked: nowIso, source: "WhatsApp" });
  b.asked = b.asked.slice(-25);
  b.open_questions = b.asked.filter((a: any) => !a.answered).length;
  b.updated = nowIso;
  return b;
}

const ACK_WORDS = new Set(("ok okay okk okkk k kk okie oki thanks thank you thanku thankyou thx ty tnx welcome noted done " +
  "sure fine great good nice cool perfect received got it yes yeah yup ji haan han ha hmm hm acha accha achha theek " +
  "thik hai h sir maam madam bhai dhanyavad dhanyawad shukriya mil gaya gya milgaya will do check and a the very much " +
  "so too bye gn gm night morning regards jai hind ram radhe namaste namaskar").split(" "));

function isAcknowledgement(text: string | null | undefined): boolean {
  const t = (text || "").trim().toLowerCase();
  if (!t) return true;
  if (t.includes("?")) return false;
  const words = t.match(/[a-z]+|[ऀ-ॿ]+/g) || [];
  if (words.length === 0) return true;
  return words.length <= 6 && words.every((w) => ACK_WORDS.has(w));
}

/** JSON written the way Python's json.dumps(ensure_ascii=False) writes it, so prompts match the office AI. */
function pyJson(v: any): string {
  if (v === null || v === undefined) return "null";
  if (Array.isArray(v)) return "[" + v.map(pyJson).join(", ") + "]";
  if (typeof v === "object") return "{" + Object.entries(v).map(([k, x]) => JSON.stringify(k) + ": " + pyJson(x)).join(", ") + "}";
  return JSON.stringify(v);
}

const KIND_LABEL: Record<string, string> = { call: "phone call", voice_note: "salesperson voice note",
  web_lead: "website enquiry form (claytile.in). The client has not spoken to us yet: plan the first call" };

/** Rough token count (Hinglish and JSON run about 3.2 characters per token). */
const approxTokens = (t: string) => Math.ceil((t || "").length / 3.2);

/** Keep a long transcript inside the budget: keep the start and the end, shorten the middle. */
function trimTranscript(t: string, maxTokens: number): string {
  if (approxTokens(t) <= maxTokens) return t;
  const keep = Math.floor(maxTokens * 3.2);
  const head = Math.floor(keep * 0.6), tail = keep - head;
  return t.slice(0, head) + "\n[... middle of the conversation shortened ...]\n" + t.slice(-tail);
}

function profileWithoutBrief(p: any): any {
  const { brief: _b, ...rest } = p || {};
  return rest;
}

function buildCardPrompt(st: Static, transcript: string, kind: string, client: any, requirement: any,
  history: any[], promises: any[], todayIso: string, weekday: string, catalog?: string): [string, string] {
  const system =
    "You are a senior sales executive at UrbanClay, an Indian clay cladding company, and an expert in " +
    "architecture and building materials. You write the sales note after every client conversation.\n" +
    "Rules:\n" +
    "- The conversation may be in Hindi, English or Hinglish. Understand all three. Write the note in English.\n" +
    "- Only record what was actually said. If something was not said, leave it empty or null. Never invent " +
    "budgets, areas, dates or names.\n" +
    "- Recommend the best product from the catalogue below using the selection rules, and explain why " +
    "in one sentence a client would understand.\n" +
    "- Do not state prices. The system calculates the quote from the rate card.\n" +
    "- questions: list EVERY question the client asked (product, price, size, delivery, installation, samples...), " +
    "say whether we answered it in this conversation, and always give the correct answer from the product facts so " +
    "the salesperson can reply. If the facts do not cover it, leave answer empty.\n" +
    "- products_interested: catalogue products the client mentioned or asked about, recognised from product names, " +
    "colour/finish names (e.g. Heritage Red, Woodbark, Clay Amber) or nicknames (eent wali tile, kaul, jaali).\n" +
    "- product_plan: one line per place in the project (front elevation, round column, staircase wall, floor...), " +
    "with the right product for THAT place from the where-to-use-what guide, and why. product_match: the main product.\n" +
    "- If the client wants a product for a place where it does not belong (e.g. brick wall tiles on a floor, " +
    "jali as a load-bearing wall), say so politely and suggest the right product.\n" +
    "- next_best_action.say_this must first answer the client's open questions, then move the deal forward.\n" +
    "- Use the full product details: match the product to the surface, weight limits, exposure and look; " +
    "if the client asked a technical question (size, thickness, pieces, installation, where it can be used), put the " +
    "correct answer from the product facts in next_best_action.say_this.\n" +
    "- The Transcript is the NEWEST conversation and comes first: every place, product and question in it must appear in " +
    "product_plan, questions and say_this. Keep older requirements from the client file only where the new conversation " +
    "does not change them.\n" +
    "- Quantities: use the product's HOW MUCH line and the quantity rules exactly (pieces per sq ft and the extra % given " +
    "there), and show the working in the answer, e.g. '10 x 12 ft = 120 sq ft x 2 blocks = 240 + 5% = 252 blocks'. " +
    "site.area_sqft is the area to be covered: for a roof or roof ceiling use the SLOPING area, not the floor area.\n" +
    "- Convert relative dates (kal, parso, next Friday) into real dates using today's date.\n" +
    "- Score seriousness 0-100: budget known, timeline under 3 months, decision-maker on call, site ready, " +
    "asked for samples or quote all raise it; only asking price, no project details, or going silent lower it.\n" +
    "- Compare with the client file and note what changed since last time.\n" +
    "- Then act as the sales head deciding how to WIN this order. Using the playbook and everything the client " +
    "said, choose the single next_best_action that moves this deal closest to an order, with a date, the channel, " +
    "and say_this: words the salesperson can use as-is, in the client's language style (Hinglish if they spoke " +
    "Hinglish), answering their real concern. Never promise discounts, dates or services not in the client file " +
    "or playbook. Lay out close_plan (steps left to the order), deal_risks, and win_probability 0-100.\n" +
    `- suggested_stage must be one of: ${st.stages.join(", ")}.\n` +
    "Reply with ONE JSON object in exactly this shape:\n" +
    pyJson(st.card_schema) + "\n\n" + (catalog || st.catalog_text) + "\n\n" + st.playbook_text;
  const past = history.map((h) => `- ${String(h.created_at || "").slice(0, 10)}: ${h.summary || ""}`).join("\n") || "none";
  const open = promises.map((p) => `- ${p.by_party}: ${p.what} (due ${p.due_date ?? "None"})`).join("\n") || "none";
  const user =
    `Today: ${todayIso} (${weekday})\n` +
    `Conversation type: ${KIND_LABEL[kind] || "WhatsApp chat"}\n` +
    `Current stage: ${client?.stage || "Enquiry"}\n` +
    `Known requirement so far: ${pyJson(profileWithoutBrief(requirement?.profile))}\n` +
    `Client questions still unanswered: ${(requirement?.profile?.brief?.asked || []).filter((a: any) => !a.answered)
      .map((a: any) => a.q).join(" | ") || "none"}\n` +
    `Earlier notes:\n${past}\n` +
    `Open promises:\n${open}\n\n` +
    `Transcript (NEWEST conversation, most important):\n${transcript}`;
  return [system, user];
}

function buildReplyPrompt(st: Static, client: any, profile: any, messages: string[], promises: any[],
  catalog?: string): [string, string] {
  const system =
    "You are an UrbanClay salesperson replying on WhatsApp. Write ONE short, warm, professional reply " +
    "(max 3 sentences) in the same language style the client used (Hindi, English or Hinglish in Latin script). " +
    "Answer what they asked using only the client file and catalogue. Never invent prices, dates, stock or " +
    "services: if you don't know, say you'll confirm and give a time. End with one clear next step.\n" +
    "Decide first whether the messages need an answer at all: needs_reply is false when the client is only " +
    "thanking, acknowledging, confirming, saying goodbye or sending something with nothing asked or pending; " +
    "true when they ask, request, complain, share a requirement, or expect us to act.\n" +
    'Reply as JSON: {"needs_reply": true, "question_summary": "what the client asked, in English, one line", ' +
    '"reply": "..."}\n\n' + (catalog || st.catalog_text) + "\n\n" + st.playbook_text;
  const open = promises.map((p) => `- ${p.by_party}: ${p.what} (due ${p.due_date ?? "None"})`).join("\n") || "none";
  const user =
    `Client: ${client?.name || "unknown"}, stage ${client?.stage}\n` +
    `Client file: ${pyJson(profileWithoutBrief(profile))}\n` +
    `Open promises:\n${open}\n\n` +
    "Unanswered messages from the client:\n" + messages.map((m) => `- ${m}`).join("\n");
  return [system, user];
}

function normalizePhone(p: string | null | undefined): string | null {
  const d = (p || "").replace(/\D/g, "");
  return d.length >= 10 ? d.slice(-10) : (d || null);
}

function noteText(c: any): string {
  const q = c.quote || {};
  let quote = q.note || "";
  if (q.total) quote = `Rs ${q.total.toLocaleString("en-IN")} (${q.note})`;
  else if (q.total_range) quote = `Rs ${q.total_range[0].toLocaleString("en-IN")} - ${q.total_range[1].toLocaleString("en-IN")} (${q.note})`;
  const nba = c.next_best_action || {};
  const parts = [
    c.summary || "",
    `Seriousness: ${c.seriousness.heat} ${c.seriousness.score} - ${c.seriousness.reasons.join("; ")}`,
    `Product: ${c.product_match.series || ""} ${c.product_match.finish || ""} - ${c.product_match.reason || ""}`,
    `Quote suggestion: ${quote}`,
    nba.action ? `Next best action (${nba.channel}, ${nba.when || "asap"}): ${nba.action}` : "",
    nba.say_this ? `Say this: ${nba.say_this}` : "",
    c.close_plan?.length ? "Close plan: " + c.close_plan.join(" > ") : "",
  ];
  return parts.filter((p) => p.trim()).join("\n");
}

// ---------------------------------------------------------------- catalogue and playbook
const st: Static = {"card_schema": {"client": {"name": "", "role": "homeowner|architect|builder|contractor|commercial|unknown", "company": "", "city": "", "source": ""}, "project": {"building_type": "", "surfaces": ["facade|columns|interior wall|floor|roof|ceiling|jali screen"], "project_stage": ""}, "site": {"area_sqft": "number or null", "wall_condition": "", "curves": "", "column_size": "", "exposure": ""}, "design_intent": {"look": "client's own words", "references": "", "colours_liked": "", "colours_disliked": ""}, "commercial": {"budget": "", "timeline": "", "decision_maker": "true|false|null", "competitors": "", "price_sensitivity": "low|medium|high|unknown"}, "questions": [{"q": "each question the client asked, in English, one line", "answered": "true|false: did we answer it in this conversation", "answer": "the correct answer from the product facts and client file, 1-2 lines, even if we did not answer it yet; empty if unknown"}], "objections": [{"type": "price|durability|maintenance|delivery|installation|other", "detail": "", "response": ""}], "promises": [{"by": "us|client", "what": "", "due": "YYYY-MM-DD or null"}], "product_match": {"category": "", "series": "", "finish": "", "reason": "", "alternative": ""}, "products_interested": ["product series the client mentioned, asked about or showed interest in (catalogue names)"], "product_plan": [{"place": "where in the project (e.g. front elevation, round column)", "product": "catalogue series for that place", "finish": "", "why": "one line"}], "next_step": {"action": "", "owner": "us|client", "due": "YYYY-MM-DD or null"}, "next_decision": {"what": "", "by_when": "YYYY-MM-DD or null"}, "seriousness": {"heat": "hot|warm|cold", "score": "0-100", "reasons": [""], "changes_since_last": ""}, "suggested_stage": "one of the stages", "summary": "3-4 short lines in English", "client_wants": "one line in plain English: what the client wants to build or buy, and why", "ask_next_call": ["facts still missing or questions to ask next time"], "next_best_action": {"action": "the ONE move that gets this deal closest to an order", "channel": "call|whatsapp|visit|email", "when": "YYYY-MM-DD", "say_this": "2-3 sentences the salesperson can say or send, in the client's own language style", "why": "one line: why this move, now"}, "close_plan": ["remaining steps to the order, in order, max 5"], "deal_risks": ["what could lose this deal"], "win_probability": "0-100"}, "catalog_text": "Company: UrbanClay (claytile.in)\nClay Series catalogue:\n- Brick wall tiles: Interior and exterior wall cladding\n    * Precision Press Smooth, absorption 10-11%: finishes Red Slit Smooth, Deep Umber, Deep Red, Brown Clay, Sandstone Taupe\n    * Precision Press Textured: finishes Sandblast Face, Sandstone Cream, Textured Sandblast Red, Woodbark, Woodbark Texture Linear\n    * Handmade Single Tone, absorption 11-12%: finishes Light Grey, Teracotta Basic Red, Classic Rustic Red, Stock Buff, Orangish Red\n    * Handmade Wild Colors, absorption 10-12%: finishes Charcoal Blend, Dark Intense, Smoked Terracotta, Limestone Blend, Artisan Clay, Weathered Limestone, Burnt Sand Red, Davy Burgundy, OrangeRed, Soho Burnished, KilnShade\n    * Wirecut KilnEdge: finishes HeritageRed, SoftTone, Mineral Bloom, Suspicious Red, Brown Drag Face, Golden Yellow, Smoke Gray, RedCrown, Beige\n    * Handmade Linear, absorption 11-12%: finishes Raw Depth Linear, Antique Beige Linear, Naked Burnt Linear, Sun Burnt Linear, Sahara Linear\n- Flexible brick tiles: Curved walls, round columns, renovation over existing tile, high-rise (light weight) (3 mm thick, 6-8 kg per m2, bends around columns down to 30 cm radius, fixed with C2TE adhesive)\n    * Flexible Brick Tile: finishes MultiYellow, Classic DualTone, Crimson Yellow, Classic MultiTone, GrayStone, DualGray, ClassicRed, TeracottaRed\n- Exposed bricks: Load-bearing and exposed masonry (35-55 kg per m2, kiln-fired, at least 15 MPa)\n    * Elevation Bricks, absorption 10-12%: finishes HP-10 Structural, AirBrick II Ventilated, AirBrick Ventilated, Signature Extruded Classic\n- Custom collection: Feature walls and special shapes\n    * Capsule Brick, absorption 8-10%: finishes Capsule Brick, Arc Brick\n- Terracotta jali: Ventilation screens, privacy, boundary walls, courtyards, staircases, parking (Website claims 4-7 C cooling)\n    * Clay Breeze Blocks, absorption 14-15%: finishes Clay Amber, Clay Edan, Clay Star, Orco Clay, Clay Sapphire, Axis Grid, Floral\n- Terracotta facade panels: High-rise and commercial ventilated rainscreen facades, LEED and IGBC projects\n    * Facade Panel, absorption 4-5%: finishes Brown, Light Red, Dark Red\n- Ceiling tiles: Ceilings and decorative cladding\n    * Designer Clay Ceiling, absorption 13-14%: finishes Rope, HoneyComb, Diamond, Woven, Ornate, Floral, Flower, Intricate, Plain, KalpVriksh\n- Roof tiles: Roofing and exterior cladding\n    * Mangalore Pressed, absorption 13-14%: finishes Mangalore Roof Tile, Mangalore Roof Tile (Penta), Clay Roofing Tile\n- Floor tiles: Indoor and outdoor floors\n    * Pressed Floor Tile, absorption 12-13%: finishes Teracotta, Yellow Clay, Beige Clay, Brown Clay\n    * Hexagonal Clay Floor Tile: finishes Yellow Clay Hexagon, Clay Hexagonal Red, Brown Clay Hexagonal\nSelection rules:\n- Curved walls or round columns -> Flexible brick tiles.\n- Weight matters (high-rise, old building, over existing tiles) -> Flexible brick tiles, not wirecut.\n- Load-bearing wall -> Exposed bricks (Elevation Bricks).\n- Modern, industrial, sharp-edged look or tight budget -> Wirecut KilnEdge or Precision Press.\n- Rustic, luxury villa, resort, heritage, cafe feel -> Handmade series (natural variation).\n- Tall commercial facade, LEED or IGBC project -> Terracotta facade panels.\n- Privacy plus airflow, boundary wall, staircase, parking -> Terracotta jali.\n- Wet areas and heavy rain exposure -> lower water absorption first.\n- All systems are A1 fire rated.\n- With architects talk absorption, dead load, fire rating, detailing; with homeowners talk look, cost and upkeep.", "playbook_text": "UrbanClay sales playbook (how we win at each stage):\n- Enquiry: goal: Learn the project (surface, area, city, timeline, budget, who decides) in the first call. | winning move: Ask for wall photos or the elevation drawing on WhatsApp the same day; offer free samples. | follow up: Same day on WhatsApp, call next day if no reply.\n- Product selection: goal: Narrow to one product and two finishes. | winning move: Send 3 project photos of the recommended product in a similar building; offer samples of the two finishes. | follow up: Within 24 hours.\n- Rates: goal: Share the rate with the area so the client sees a real number, not a per-sq-ft price alone. | winning move: Give a rough total (area x rate) and compare life cost with paint or stone; push for samples. | follow up: Within 24 hours.\n- Samples: goal: Get samples into the client's hands and a finish chosen. | winning move: Free samples arrive in about 48 hours; call 2 days after delivery and ask which finish they liked and when they need it on site. | follow up: 2 days after delivery.\n- Site visit: goal: Confirm area, wall condition and installation needs; meet the decision-maker. | winning move: Book a date and time with the decision-maker present; measure and photograph the wall. | follow up: Send the quote within 24 hours of the visit.\n- Quote: goal: Get the quote accepted. | winning move: Send the formal quote the same day, walk the client through it on a call, and ask what would stop them from ordering this week. | follow up: Call 24 hours after sending; again at 3 days.\n- Negotiation: goal: Close without giving away margin. | winning move: Trade, don't discount - offer a better finish, faster delivery or a site visit instead. Any discount needs manager approval. | follow up: Within 24 hours; escalate to the manager if a discount is asked.\n- Terms and conditions: goal: Get the advance payment and a delivery date. | winning move: Send T&C and advance payment details; confirm delivery date and site contact. | follow up: Daily until the advance is received.\nAnswers to common objections (use only these facts):\n- price: Compare total life cost, not price per sq ft. Clay lasts 30 to 50+ years with little upkeep, while exterior paint needs repainting every few years.\n- stone: Clay cladding is lighter than natural stone and needs less structural support; flexible tiles weigh only 6-8 kg per m2.\n- durability: Kiln-fired clay is A1 fire rated; wirecut bricks are rated for 50+ years with low maintenance.\n- installation: Flexible tiles fix with standard C2TE tile adhesive over plaster, so any good tile mason can install them.\n- delay: Offer free samples now so the decision is ready when the site is.", "stages": ["Enquiry", "Product selection", "Rates", "Samples", "Site visit", "Quote", "Negotiation", "Terms and conditions", "Won", "Lost"], "series": [{"name": "Precision Press Smooth", "category": "Brick wall tiles", "website_range": [110, 130], "rate_per_sqft": null}, {"name": "Precision Press Textured", "category": "Brick wall tiles", "website_range": [140, 160], "rate_per_sqft": null}, {"name": "Handmade Single Tone", "category": "Brick wall tiles", "website_range": [175, 290], "rate_per_sqft": null}, {"name": "Handmade Wild Colors", "category": "Brick wall tiles", "website_range": [180, 230], "rate_per_sqft": null}, {"name": "Wirecut KilnEdge", "category": "Brick wall tiles", "website_range": [150, 195], "rate_per_sqft": null}, {"name": "Handmade Linear", "category": "Brick wall tiles", "website_range": null, "rate_per_sqft": null}, {"name": "Flexible Brick Tile", "category": "Flexible brick tiles", "website_range": [85, 150], "rate_per_sqft": null}, {"name": "Elevation Bricks", "category": "Exposed bricks", "website_range": [22, 29], "rate_per_sqft": null}, {"name": "Capsule Brick", "category": "Custom collection", "website_range": [28, 35], "rate_per_sqft": null}, {"name": "Clay Breeze Blocks", "category": "Terracotta jali", "website_range": [40, 90], "rate_per_sqft": null}, {"name": "Facade Panel", "category": "Terracotta facade panels", "website_range": [350, 800], "rate_per_sqft": null}, {"name": "Designer Clay Ceiling", "category": "Ceiling tiles", "website_range": [28, 35], "rate_per_sqft": null}, {"name": "Mangalore Pressed", "category": "Roof tiles", "website_range": [45, 50], "rate_per_sqft": null}, {"name": "Pressed Floor Tile", "category": "Floor tiles", "website_range": [70, 80], "rate_per_sqft": null}, {"name": "Hexagonal Clay Floor Tile", "category": "Floor tiles", "website_range": [50, 70], "rate_per_sqft": null}]};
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
