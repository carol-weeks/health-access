// Health Access for Android. Everything stays on the phone. Copyright (C) 2026 carol. GNU AGPL v3 or later.
"use strict";
const MOODS = ["", "Very low", "Low", "Okay", "Good", "Great"];
const FIELDS = [["weight","Weight",1000,.1],["pulse","Pulse, beats per minute",250,1],["bp_sys","Blood pressure, top number",300,1],["bp_dia","Blood pressure, bottom number",200,1],["sleep","Sleep, hours",24,.5],["water","Water, glasses",30,1]];
let entries = store.get("entries", {}), settings = Object.assign({ unit: "lb", trackers: [] }, store.get("settings", {}));
const main = $("main");
let dirty = false, page = "Today", form = null, msgOffset = 0;
const iso = d => `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,"0")}-${String(d.getDate()).padStart(2,"0")}`;
const day = s => { const [y,m,d] = s.split("-").map(Number); return new Date(y, m-1, d); };
const today = () => iso(new Date());
const shift = (s, n) => { const d = day(s); d.setDate(d.getDate() + n); return iso(d); };
const nice = s => day(s).toLocaleDateString("en-US", { weekday: "long", month: "long", day: "numeric", year: "numeric" });
const num = x => String(Math.round(x * 10) / 10);
const avg = a => a.reduce((x, y) => x + y, 0) / a.length;
function message(n) { const d = day(today()); return MESSAGES[(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 864e5 + 719163 + n) % MESSAGES.length]; }
function describe(d, e) {
  const p = [nice(d) + "."];
  if (e.mood) p.push(`Mood: ${MOODS[e.mood]}.`);
  if (e.weight) p.push(`Weight: ${num(e.weight)} ${e.weight_unit}.`);
  if (e.pulse) p.push(`Pulse: ${num(e.pulse)} beats per minute.`);
  if (e.bp_sys && e.bp_dia) p.push(`Blood pressure: ${num(e.bp_sys)} over ${num(e.bp_dia)}.`);
  if (e.sleep) p.push(`Sleep: ${num(e.sleep)} hours.`);
  if (e.water) p.push(`Water: ${num(e.water)} glasses.`);
  for (const [k, v] of Object.entries(e.custom || {})) if (v) p.push(`${k}: ${v}.`);
  if (e.journal) p.push("Journal: " + e.journal);
  if (p.length === 1) p.push("Nothing recorded.");
  return p.join(" ");
}
function weekly() {
  const end = today(), start = shift(end, -6), es = Object.keys(entries).filter(d => d >= start && d <= end).sort().map(d => entries[d]);
  if (!es.length) return "You have no check-ins in the last 7 days yet.";
  const out = [`In the last 7 days you checked in ${es.length} time${es.length === 1 ? "" : "s"}. Well done.`];
  const m = es.map(e => e.mood).filter(Boolean);
  if (m.length) {
    out.push(`Your average mood was ${MOODS[Math.round(avg(m))].toLowerCase()}.`);
    if (m.length >= 3) { const h = m.length >> 1, c = avg(m.slice(-h)) - avg(m.slice(0, h));
      out.push(c >= .5 ? "Your mood has been going up." : c <= -.5 ? "Your mood has been lower lately. Be gentle with yourself, and reach out to someone if you need to." : "Your mood has been steady."); }
  }
  // Only compare weights recorded in the same unit as the latest one.
  let w = es.filter(e => e.weight);
  if (w.length) { const u = w[w.length-1].weight_unit; w = w.filter(e => e.weight_unit === u);
    const a = w[0].weight, b = w[w.length-1].weight, c = b - a;
    out.push(w.length < 2 ? `Your weight was ${num(b)} ${u}.` : Math.abs(c) < .05 ? `Your weight stayed the same at ${num(b)} ${u}.` : `Your weight went ${c > 0 ? "up" : "down"} by ${num(Math.abs(c))} ${u}, from ${num(a)} to ${num(b)}.`); }
  for (const [k, u] of [["pulse","beats per minute"],["sleep","hours a night"],["water","glasses a day"]]) { const v = es.map(e => e[k]).filter(Boolean); if (v.length) out.push(`Average ${k}: ${num(avg(v))} ${u}.`); }
  return out.join(" ");
}
const PAGES = { Today: todayPage, "Check-in": () => checkin(today()), History: historyPage, Settings: settingsPage };
function leave() { return !dirty || confirm("You have changes that are not saved. Leave without saving?"); }
function go(name, fn) {
  if (!leave()) return false;
  dirty = false; form = null; page = name; main.textContent = ""; $("status").textContent = "";
  $("title").textContent = name === "Today" ? "Health Access" : "Health Access: " + name;
  for (const b of $("nav").children) b.setAttribute("aria-current", b.textContent === name ? "page" : "false");
  (fn || PAGES[name])(); $("title").focus(); scrollTo(0, 0); return true;
}
function todayPage() {
  const p = el("p", { textContent: message(0), style: "font-size:1.4em;font-weight:bold" });
  main.append(el("p", { textContent: nice(today()) }), el("h2", { textContent: "Your message for today" }), p,
    button("Hear message", () => say(p.textContent)), button("Another message", () => { p.textContent = message(++msgOffset); say(p.textContent); }),
    button("Check in now", () => go("Check-in")), button("Hear my week", () => say(weekly())), el("h2", { textContent: "Your week" }), el("p", { textContent: weekly() }));
}
function checkin(d) {
  const e = entries[d] || {}, mark = () => { dirty = true; };
  const go2 = x => { if (x) go("Check-in", () => checkin(x)); };
  const date = el("input", { type: "date", value: d, onchange: () => { if (date.value) { const want = date.value; date.value = d; go2(want); } } });
  main.append(el("h2", { textContent: (d === today() ? "Today, " : "") + nice(d) + (entries[d] ? ", saved" : ", no check-in yet") }), field("Date", date),
    button("Previous day", () => go2(shift(d, -1))), button("Next day", () => go2(shift(d, 1))));
  const mood = el("select", { onchange: mark }, ...MOODS.map((m, i) => el("option", { value: i, textContent: i ? `${i}, ${m}` : "Not chosen" })));
  mood.value = e.mood || 0; main.append(field("How is your mood?", mood));
  const unit = e.weight_unit || settings.unit, inputs = {}, custom = {}, note = el("p");
  for (const [k, label, max, step] of FIELDS) {
    inputs[k] = el("input", { type: "number", inputMode: "decimal", min: 0, max, step, value: e[k] || "", oninput: () => { mark(); const v = Number(inputs.pulse.value); note.textContent = v && (v < 40 || v > 120) ? `Note: a resting pulse of ${v} is outside the usual range. If you feel unwell, please contact a doctor.` : ""; } });
    main.append(field(label + (k === "weight" ? ", " + unit : "") + " (leave empty to skip)", inputs[k]));
  }
  main.append(note);
  for (const t of settings.trackers) { custom[t] = el("input", { type: "text", value: (e.custom || {})[t] || "", oninput: mark }); main.append(field(t, custom[t])); }
  const j = el("textarea", { rows: 6, value: e.journal || "", oninput: mark }); main.append(field("Journal: how was your day?", j));
  form = () => {
    const n = {}; if (+mood.value) n.mood = +mood.value;
    for (const [k,,max] of FIELDS) { const v = Number(inputs[k].value); if (v < 0 || v > max) { inputs[k].focus(); say("Please check this number."); return null; } if (v) n[k] = Math.round(v * 10) / 10; }
    if (n.weight) n.weight_unit = unit;
    const c = Object.assign({}, e.custom); for (const t in custom) { delete c[t]; if (custom[t].value.trim()) c[t] = custom[t].value.trim(); }
    if (Object.keys(c).length) n.custom = c;
    if (j.value.trim()) n.journal = j.value.trim();
    return n;
  };
  main.append(button("Save check-in", () => {
    const n = form(); if (!n) return;
    if (!Object.keys(n).length) return say("Nothing to save yet. Choose a mood or fill in a box first.");
    n.saved_at = new Date().toISOString(); const old = entries[d]; entries[d] = n;
    if (!store.set("entries", entries)) { if (old) entries[d] = old; else delete entries[d]; return; }
    dirty = false; tone([[660,.1],[880,.15]]);
    say("Saved. Thank you for checking in." + (n.mood && n.mood <= 2 ? " I'm sorry today is hard. You matter. If you are struggling, please reach out to someone you trust or a support line." : n.mood >= 4 ? " It's good to hear you're doing well!" : ""));
  }), button("Read this day aloud", () => { const n = form(); if (n) say(describe(d, n)); }));
}
function historyPage() {
  const ds = Object.keys(entries).sort().reverse();
  main.append(el("p", { textContent: ds.length + (ds.length === 1 ? " day saved, " : " days saved, ") + "newest first." }));
  if (ds.length) main.append(button("Share as spreadsheet (CSV)", () => {
    const q = v => '"' + String(v === undefined ? "" : v).replace(/"/g, '""') + '"', T = settings.trackers, K = ["mood","weight","weight_unit","pulse","bp_sys","bp_dia","sleep","water"];
    shareText("Health journal", [["date", ...K, ...T, "journal"].map(q).join(","), ...ds.slice().reverse().map(d => [d, ...K.map(k => entries[d][k]), ...T.map(t => (entries[d].custom || {})[t]), entries[d].journal].map(q).join(","))].join("\n"));
  }));
  for (const d of ds) main.append(el("section", {}, el("h2", { textContent: nice(d) }), el("p", { textContent: describe(d, entries[d]) }),
    button("Open " + nice(d), () => go("Check-in", () => checkin(d))), button("Delete " + nice(d), () => {
      if (!confirm(`Delete the check-in for ${nice(d)}? This cannot be undone.`)) return;
      delete entries[d]; store.set("entries", entries); go("History"); say("Deleted."); })));
}
function settingsPage() {
  const u = el("select", { onchange: () => { settings.unit = u.value; store.set("settings", settings); } }, ...[["lb","Pounds"],["kg","Kilograms"],["st","Stone"]].map(([v, t]) => el("option", { value: v, textContent: t })));
  u.value = settings.unit;
  const n = el("input", { type: "text" }), box = settingsPanel(); box.open = true;
  main.append(box, field("Weight unit", u), el("h2", { textContent: "My own trackers" }), field("New tracker name, for example blood sugar", n), button("Add tracker", () => {
    const t = n.value.trim(); if (!t) return say("Type a name for the tracker first.");
    if (settings.trackers.some(x => x.toLowerCase() === t.toLowerCase())) return say("You already have that tracker.");
    settings.trackers.push(t); store.set("settings", settings); go("Settings"); say(`Added tracker ${t}. It is now in Check-in.`); }));
  for (const t of settings.trackers) main.append(button("Remove " + t, () => { settings.trackers = settings.trackers.filter(x => x !== t); store.set("settings", settings); go("Settings"); say("Removed. Values you already saved are kept."); }));
  main.append(el("p", { textContent: "Your journal is private and stays on this phone." }));
}
for (const n in PAGES) $("nav").append(button(n, () => go(n)));
window.appBack = () => { if (page === "Today") return false; go("Today"); return true; };
go("Today"); say(message(0));
