// UrbanClay cloud AI: pure logic (no network). Same behaviour as the tested Python office AI.
// deno-lint-ignore-file no-explicit-any

export type Static = {
  card_schema: Record<string, any>;
  catalog_text: string;
  playbook_text: string;
  stages: string[];
  series: { name: string; category: string; website_range: number[] | null; rate_per_sqft: number | null;
    price_unit?: string | null; pieces_per_sqft?: number | null }[];
};

/** One row of public.product_knowledge (editable in Supabase). */
export type Product = {
  series: string; category: string | null; what_it_is: string | null; size_mm: string | null; thickness_mm: string | null;
  weight_kg_m2: string | null; pieces_per_sqft: number | string | null; water_absorption: string | null; firing_c: string | null;
  price_low: number | string | null; price_high: number | string | null; price_unit: string | null; finishes: string | null;
  best_for: string | null; avoid_for: string | null; installation: string | null; maintenance: string | null;
  selling_points: string | null; compare_with: string | null; faq: string | null; keywords: string | null; active?: boolean;
};

const HEATS = ["hot", "warm", "cold"];
const CHANNELS = ["call", "whatsapp", "visit", "email"];

export function parseJson(text: string): any {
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

export function dateOrNull(v: any): string | null {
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

export function findSeries(st: Static, category?: string | null, series?: string | null) {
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

export function computeQuote(card: any, st: Static, rates: Record<string, number>) {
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
export function seriesFromProducts(rows: Product[], fallback: Static["series"]): Static["series"] {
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
export type Guide = { place: string; keywords: string | null; use_products: string | null; avoid_products: string | null;
  note: string | null; active?: boolean };

function hayOf(text: string, profile: any): string {
  return words(text + " " + JSON.stringify(profile?.product_match || "") + " " + JSON.stringify(profile?.design_intent || "") +
    " " + JSON.stringify(profile?.project || "") + " " + JSON.stringify(profile?.brief?.products?.plan || ""));
}
const hits = (hay: string, list: string | null | undefined, sep = ",") =>
  (list || "").split(sep).map((k) => words(k).trim()).filter((kw) => kw.length > 2 && hay.includes(" " + kw + " "));

/** Places (front elevation, bathroom, round column...) this conversation is about. */
export function matchGuides(guides: Guide[], text: string, profile: any): Guide[] {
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
export function pickProducts(rows: Product[], text: string, profile: any, max = 4, guides: Guide[] = []): Product[] {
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
export function colourIndex(rows: Product[]): string {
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

export function productLine(r: Product): string {
  const pcs = r.pieces_per_sqft !== null && r.pieces_per_sqft !== undefined && r.pieces_per_sqft !== "" ? `${r.pieces_per_sqft} pcs per sq ft` : null;
  const bits = [r.size_mm ? `${r.size_mm.split(" (")[0]} mm` : null, pcs, priceText(r).replace(" (website)", "")];
  return `- ${r.series} [${r.category}]: ${bits.filter(Boolean).join(", ")}`;
}

export function productDetail(r: Product): string {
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
export const QUANTITY_RULES = [
  "HOW TO WORK OUT QUANTITY (use the product's 'HOW MUCH' line when given):",
  "- Wall/screen area = width x height in ft, minus doors and windows. 1 sq m = 10.76 sq ft. Round columns: 3.14 x diameter x height.",
  "- Pieces = area x pieces per sq ft, then add 5% for cuts and breakage (10% for floor tiles and roof tiles).",
  "- Roof and roof ceilings: use the SLOPING area, not the floor area: floor area x 1.15 at 30 deg, x 1.41 at 45 deg. Ridge tiles about 3 per running metre.",
  "- Exposed brick walls: about 4.6 bricks per sq ft of wall face for a 4.5-inch wall, 9.2 for a 9-inch wall.",
  "- Per-sq-ft products: quote area x rate. Per-piece products: pieces x price (cost per sq ft = price x pieces per sq ft).",
  "- If the client has not given the area, ask for width and height (or a drawing/photo with sizes). Never assume an area.",
].join("\n");

/** Catalogue text for the AI: every product in one line, full detail for the ones this conversation is about. */
export function knowledgeText(st: Static, rows: Product[], text: string, profile: any, companyFacts = "",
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

export function normalizeCard(raw: any, st: Static, currentStage = "Enquiry", rates: Record<string, number> = {}) {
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

export function mergeProfile(old: any, card: any, nowIso: string) {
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
export function missingFacts(profile: any): string[] {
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

export function buildBrief(old: any, card: any, profile: any, nowIso: string, source: string): any {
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
export function addQuestionToBrief(old: any, question: string, answer: string, nowIso: string): any {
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

export function isAcknowledgement(text: string | null | undefined): boolean {
  const t = (text || "").trim().toLowerCase();
  if (!t) return true;
  if (t.includes("?")) return false;
  const words = t.match(/[a-z]+|[ऀ-ॿ]+/g) || [];
  if (words.length === 0) return true;
  return words.length <= 6 && words.every((w) => ACK_WORDS.has(w));
}

/** JSON written the way Python's json.dumps(ensure_ascii=False) writes it, so prompts match the office AI. */
export function pyJson(v: any): string {
  if (v === null || v === undefined) return "null";
  if (Array.isArray(v)) return "[" + v.map(pyJson).join(", ") + "]";
  if (typeof v === "object") return "{" + Object.entries(v).map(([k, x]) => JSON.stringify(k) + ": " + pyJson(x)).join(", ") + "}";
  return JSON.stringify(v);
}

const KIND_LABEL: Record<string, string> = { call: "phone call", voice_note: "salesperson voice note",
  web_lead: "website enquiry form (claytile.in). The client has not spoken to us yet: plan the first call" };

/** Rough token count (Hinglish and JSON run about 3.2 characters per token). */
export const approxTokens = (t: string) => Math.ceil((t || "").length / 3.2);

/** Keep a long transcript inside the budget: keep the start and the end, shorten the middle. */
export function trimTranscript(t: string, maxTokens: number): string {
  if (approxTokens(t) <= maxTokens) return t;
  const keep = Math.floor(maxTokens * 3.2);
  const head = Math.floor(keep * 0.6), tail = keep - head;
  return t.slice(0, head) + "\n[... middle of the conversation shortened ...]\n" + t.slice(-tail);
}

function profileWithoutBrief(p: any): any {
  const { brief: _b, ...rest } = p || {};
  return rest;
}

export function buildCardPrompt(st: Static, transcript: string, kind: string, client: any, requirement: any,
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

export function buildReplyPrompt(st: Static, client: any, profile: any, messages: string[], promises: any[],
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

export function normalizePhone(p: string | null | undefined): string | null {
  const d = (p || "").replace(/\D/g, "");
  return d.length >= 10 ? d.slice(-10) : (d || null);
}

export function noteText(c: any): string {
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
