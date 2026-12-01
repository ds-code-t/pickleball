package tools.dscode.store.dashboard;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * One self-contained HTML page. The script is inline. Nothing is loaded from
 * a network, a CDN, or a local server.
 */
public final class DashboardHtml {
    private static final String TIMELINE_SCRIPT = timelineScript();

    private static String timelineScript() {
        try (var resource = DashboardHtml.class.getResourceAsStream("/tools/dscode/store/dashboard/timeline.js")) {
            if (resource == null) throw new IllegalStateException("Missing dashboard timeline script");
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8) + "\n";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private DashboardHtml() {
    }

    public static String render(DashboardSnapshot snapshot) {
        return render(snapshot, "");
    }

    /**
     * {@code linkBase} is the project root as seen from the page's folder,
     * for example {@code ../../}. Project-relative feature, data, and artifact
     * paths are prefixed with it so the links open from the written file.
     */
    public static String render(DashboardSnapshot snapshot, String linkBase) {
        DashboardSnapshot page = snapshot == null
                ? new DashboardSnapshot("", List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
                : snapshot;
        StringBuilder html = new StringBuilder();
        html.append("""
                <!DOCTYPE html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Pickleball dashboard</title>
                <style>
                :root { color-scheme: light; --ink:#1c1915; --muted:#5c564c; --line:#e4ddd2; --paper:#f7f4ee; --card:#fffdf9; --accent:#0f6e56; --bad:#9f2d2d; --warn:#8a5a12; }
                * { box-sizing: border-box; }
                body { margin: 0; font: 15px/1.45 "Segoe UI", "Source Sans 3", sans-serif; color: var(--ink); background: var(--paper); }
                header, main { max-width: 1180px; margin-left: auto; margin-right: auto; }
                header { padding: 28px 32px 8px; }
                h1 { font-size: 28px; font-weight: 650; margin: 0 0 4px; letter-spacing: -0.03em; }
                h2 { font-size: 15px; margin: 0 0 8px; letter-spacing: 0.04em; text-transform: uppercase; color: var(--muted); }
                h3 { font-size: 12px; margin: 12px 0 4px; letter-spacing: 0.04em; text-transform: uppercase; color: var(--muted); }
                .sub { color: var(--muted); margin: 0; }
                main { padding: 8px 32px 48px; display: grid; gap: 16px; }
                .bar, .card { background: var(--card); border: 1px solid var(--line); border-radius: 14px; }
                .bar { position: sticky; top: 0; z-index: 2; padding: 14px 16px; display: flex; flex-wrap: wrap; gap: 12px 16px; align-items: end; box-shadow: 0 8px 20px rgba(28,25,21,.06); }
                label { display: grid; gap: 4px; font-size: 12px; color: var(--muted); }
                input[type=search] { border: 1px solid #958a79; border-radius: 8px; padding: 7px 9px; font: inherit; color: var(--ink); background: #fff; width: 10rem; max-width: 100%; }
                input[type=range] { width: min(220px, 46vw); accent-color: var(--accent); }
                #launch-lanes { max-height: 144px; }
                .launch-lane { position: relative; }
                .launch-lane .title, .launch-lane .meta { position: relative; }
                .launch-bar { position: absolute; bottom: 2px; height: 3px; min-width: 3px; }
                #clear { border: 1px solid var(--line); border-radius: 8px; background: #fff; color: var(--ink); font: inherit; padding: 7px 12px; cursor: pointer; }
                .grid { display: grid; gap: 16px; }
                .cards { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
                .card { padding: 14px 16px; min-width: 0; }
                .legend { display: flex; flex-wrap: wrap; gap: 8px 14px; margin: 0 0 8px; color: var(--muted); font-size: 12px; }
                .legend span, .kind { display: inline-flex; align-items: center; gap: 6px; }
                .legend span::before, .kind::before { content: ""; width: 8px; height: 8px; border-radius: 50%; background: var(--accent); }
                .legend [data-kind=scenario]::before, .kind[data-kind=scenario]::before { background: #2f5f98; }
                .legend [data-kind=case]::before, .kind[data-kind=case]::before { background: var(--warn); }
                .legend [data-kind=entity]::before, .kind[data-kind=entity]::before { background: #5c564c; }
                .legend [data-kind=error]::before, .kind[data-kind=error]::before { background: var(--bad); }
                .viewport { --row-height: 48px; position: relative; height: min(42vh, 440px); overflow: auto; border-top: 1px solid var(--line); }
                .spacer { position: relative; width: 100%; }
                .window { position: absolute; left: 0; right: 0; top: 0; }
                .row { display: flex; align-items: center; gap: 8px; width: 100%; text-align: left; border: 0; border-bottom: 1px solid var(--line); background: transparent; padding: 8px 6px; font: inherit; color: inherit; height: var(--row-height); }
                button.row { cursor: pointer; }
                button.row[aria-current=true], button.row:hover { background: #f3faf6; }
                .row .title, .row .meta { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
                .row .meta { flex: 0 1 auto; }
                .row .kind { flex: none; }
                .meta { color: var(--muted); font-size: 12px; }
                .row > .meta, #count { margin-left: auto; }
                .bad { color: var(--bad); }
                .chip { display: inline-block; border-radius: 999px; padding: 1px 8px; font-size: 12px; font-weight: 650; background: #f3efe8; }
                .links a { color: var(--accent); display: inline-block; margin: 0 12px 6px 0; overflow-wrap: anywhere; }
                .empty { color: var(--muted); padding: 12px 0; }
                #detail { overflow-wrap: anywhere; }
                #detail details { margin: 8px 0; border-top: 1px solid var(--line); padding: 8px 0; }
                #detail summary { cursor: pointer; }
                .evidence-list { max-height: 22rem; overflow: auto; margin: 8px 0; padding: 4px 4px 4px 1.4rem; }
                .evidence-list li { padding: 4px 0; }
                .evidence-list button { margin: 4px 6px 0 0; font: inherit; color: var(--accent); cursor: pointer; }
                .timing { font-variant-numeric: tabular-nums; }
                button:focus-visible, input:focus-visible, a:focus-visible, summary:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
                button.row:focus-visible { outline-offset: -2px; }
                @media (max-width: 900px) { .grid, .cards { grid-template-columns: 1fr; } main, header { padding-left: 16px; padding-right: 16px; } .viewport { height: min(50vh, 360px); } }
                @media (max-width: 900px), (max-height: 640px) { .bar { position: static; } }
                .view-tools, #event-types { display:flex; flex-wrap:wrap; align-items:center; gap:8px 12px; margin: 0 0 12px; }
                .view-tools button, .view-tools select, .view-tools input, .bar input[type=datetime-local] {
                  font:inherit; color:inherit; border:1px solid #958a79; border-radius:7px; background:#fff; padding:4px 8px;
                }
                .view-tools button { cursor:pointer; }
                .view-tools button[aria-pressed=true] { background:#154e47; border-color:#154e47; color:white; }
                .view-tools input[type=number] { width:5rem; }
                .view-tools input[type=range] { width:7rem; padding:0; }
                #event-types { border:0; padding:0; min-width:0; }
                #event-types label { display:flex; align-items:center; }
                #time-axis { display:block; width:100%; height:280px; border-radius:10px; background:#18243a;
                  cursor:grab; touch-action:none; }
                #time-axis[data-brush=true] { cursor:crosshair; }
                #time-axis[data-dragging=true] { cursor:grabbing; }
                #time-axis:focus-visible, select:focus-visible { outline:2px solid var(--accent); outline-offset:3px; }
                #axis-help { margin:8px 0 0; }
                [hidden] { display:none !important; }
                </style>
                </head>
                <body>
                <header>
                  <h1>Run dashboard</h1>
                  <p class="sub">Generated <span id="when"></span></p>
                </header>
                <main>
                  <form class="bar" id="filters">
                    <label>Launch <select id="launch"><option value="">All launches</option></select></label>
                    <label>Status <input id="status" type="search" placeholder="FAILED"></label>
                    <label>Feature <input id="feature" type="search" placeholder="pay.feature"></label>
                    <label>Entity or case <input id="entity" type="search" placeholder="Case#12"></label>
                    <label>Text <input id="text" type="search" placeholder="declined"></label>
                    <label>From (local) <input id="range-from" type="datetime-local" step=".001"></label>
                    <label>To (local) <input id="range-to" type="datetime-local" step=".001"></label>
                    <label>Rewind <input id="rewind" type="range" min="0" max="0" value="0"><span id="rewind-label" class="meta"></span></label>
                    <button type="button" id="clear">Clear</button>
                    <p id="count" class="meta" role="status">Loading runs…</p>
                  </form>
                  <section class="grid">
                    <article class="card">
                      <h2>History</h2>
                      <div class="view-tools" aria-label="History view">
                        <button type="button" id="timeline-view" aria-pressed="true">Timeline</button>
                        <button type="button" id="list-view" aria-pressed="false">List</button>
                      </div>
                      <fieldset id="event-types"><legend class="meta">Event types</legend>
                        <label><input type="checkbox" value="run" checked> Runs</label>
                        <label><input type="checkbox" value="step" checked> Steps</label>
                        <label><input type="checkbox" value="error" checked> Errors and exceptions</label>
                        <label><input type="checkbox" value="log" checked> Logs and artifacts</label>
                        <label><input type="checkbox" value="entity" checked> Entities and cases</label>
                      </fieldset>
                      <div id="graph">
                        <div class="view-tools">
                          <button type="button" id="live" aria-pressed="true">Live</button>
                          <button type="button" id="brush-mode" aria-pressed="false">Select range</button>
                          <button type="button" id="zoom-in" aria-label="Zoom in">+</button>
                          <button type="button" id="zoom-out" aria-label="Zoom out">?</button>
                          <label>Scale <select id="time-scale"><option value="adaptive" selected>Recent runs</option><option value="linear">Linear</option></select></label>
                          <label>Recent runs <input id="recent-runs" type="number" min="1" max="2000" value="20"></label>
                          <label>Height <input id="chart-height" type="range" min="180" max="620" value="280"></label>
                        </div>
                        <p id="legend" class="legend" aria-label="Run and step statuses"></p>
                        <div id="launch-lanes" class="viewport" aria-label="Launch timeline"></div>
                        <canvas id="time-axis" tabindex="0" aria-label="Timeline" aria-describedby="axis-help axis-selection"></canvas>
                        <p id="axis-help" class="meta">Drag or use Left and Right to pan. Wheel or +/? zooms. Home and End jump to the edges. Up and Down choose a mark. Shift-drag selects a range.</p>
                        <p id="axis-selection" class="meta" role="status"></p>
                      </div>
                      <div id="history-list" hidden>
                        <h3>Runs</h3><div id="runs" class="viewport"></div>
                        <h3>Events</h3><div id="timeline" class="viewport"></div>
                      </div>
                    </article>
                    <article class="card"><h2>Run</h2><div id="detail"></div></article>
                  </section>
                  <section class="cards">
                    <article class="card"><h2>Business entities</h2><div id="entities" class="viewport"></div></article>
                    <article class="card"><h2>Case IDs</h2><div id="cases" class="viewport"></div></article>
                    <article class="card"><h2>Common errors</h2><div id="errors" class="viewport"></div></article>
                    <article class="card"><h2>Case types</h2><div id="case-types" class="viewport"></div></article>
                  </section>
                </main>
                <script id="data" type="application/json">
                """);
        html.append(json(page, linkBase));
        html.append("""
                </script>
                <script>
                const data = JSON.parse(document.getElementById("data").textContent);
                const $ = (id) => document.getElementById(id);
                $("filters").addEventListener("submit", event => event.preventDefault());
                $("when").textContent = data.generatedAt || "";
                const times = data.times;
                const rewind = $("rewind");
                rewind.max = String(Math.max(0, times.length - 1));
                rewind.value = rewind.max;
                let selected = data.runs.at(-1)?.id || "";
                function matchesEntity(id, filter) {
                  const split = id.indexOf("#");
                  const type = id.slice(0, split);
                  const key = id.slice(split + 1);
                  const hash = filter.indexOf("#");
                  return hash > 0
                    ? type.toLowerCase() === filter.slice(0, hash).toLowerCase() && key === filter.slice(hash + 1)
                    : type.toLowerCase() === filter.toLowerCase() || key === filter;
                }
                function runsNow() {
                  const launch = $("launch").value;
                  const status = $("status").value.trim().toLowerCase();
                  const feature = $("feature").value.trim().toLowerCase();
                  const entity = $("entity").value.trim();
                  const text = $("text").value.trim().toLowerCase();
                  return data.runs.filter(run => {
                    const markers = run.events;
                    if (launch && !executionRows(run).some(row => row.launchId === launch && inRange(row.start, row.end))) return false;
                    if (!launch && !inRange(run.start, run.end)
                        && !executionRows(run).some(row => inRange(row.start, row.end))) return false;
                    if (status && String(run.status).toLowerCase() !== status) return false;
                    if (feature && !(run.features || []).join("\\n").toLowerCase().includes(feature) && !String(run.featurePath).toLowerCase().includes(feature)) return false;
                    if (text) {
                      const blob = (String(run.note) + " " + String(run.scenario) + " " + (run.scenarios || []).join(" ") + " " + (run.features || []).join(" ")).toLowerCase();
                      const markerHit = markers.some(m => inRange(m.start, m.end) && (m.id + " " + m.label).toLowerCase().includes(text));
                      if (!blob.includes(text) && !markerHit) return false;
                    }
                    if (entity) {
                      const hit = markers.some(m => (m.kind === "entity" || m.kind === "case")
                        && matchesEntity(m.id, entity) && inRange(m.start, m.end));
                      if (!hit) return false;
                    }
                    return true;
                  });
                }
                function markersNow(runs) {
                  const ids = new Set(runs.map(run => run.id));
                  return events.filter(m => eventVisible(m, ids, enabledTypes, range.bounds) && visibleLaunchEvent(m));
                }
                function counts(markers, kind) {
                  const map = new Map();
                  markers.filter(m => m.kind === kind).forEach(m => {
                    const key = kind === "case" ? m.id : (kind === "error" || kind === "entity" ? m.id : m.label);
                    map.set(key, (map.get(key) || 0) + 1);
                  });
                  return [...map.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]));
                }
                function caseTypes(markers) {
                  const map = new Map();
                  markers.filter(m => m.kind === "case").forEach(m => map.set(m.label || "unspecified", (map.get(m.label || "unspecified") || 0) + 1));
                  return [...map.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]));
                }
                function virtualize(host, items, draw) {
                  const row = parseInt(getComputedStyle(host).getPropertyValue("--row-height"), 10);
                  host.onscroll = null;
                  host.onkeydown = null;
                  host.innerHTML = "";
                  if (!items.length) { host.innerHTML = '<p class="empty">Nothing in this range.</p>'; return; }
                  const spacer = document.createElement("div");
                  spacer.className = "spacer";
                  spacer.style.height = (items.length * row) + "px";
                  const window = document.createElement("div");
                  window.className = "window";
                  spacer.appendChild(window);
                  host.appendChild(spacer);
                  let previousStart = -1, previousEnd = -1;
                  const paint = () => {
                    const start = Math.max(0, Math.floor(host.scrollTop / row) - 4);
                    const end = Math.min(items.length, start + Math.ceil(host.clientHeight / row) + 8);
                    if (start === previousStart && end === previousEnd) return;
                    previousStart = start;
                    previousEnd = end;
                    window.style.transform = "translateY(" + (start * row) + "px)";
                    const focused = document.activeElement;
                    const focusIndex = window.contains(focused) ? focused.dataset.index : null;
                    window.replaceChildren();
                    for (let i = start; i < end; i++) {
                      const element = draw(items[i], i);
                      element.dataset.index = i;
                      window.appendChild(element);
                      if (String(i) === focusIndex) element.focus({preventScroll:true});
                    }
                  };
                  host.onscroll = paint;
                  host.onkeydown = event => {
                    if (event.target.tagName !== "BUTTON" || !["ArrowUp", "ArrowDown", "Home", "End"].includes(event.key)) return;
                    event.preventDefault();
                    const current = Number(event.target.dataset.index);
                    const next = event.key === "Home" ? 0 : event.key === "End" ? items.length - 1
                        : Math.max(0, Math.min(items.length - 1, current + (event.key === "ArrowUp" ? -1 : 1)));
                    if (next * row < host.scrollTop) host.scrollTop = next * row;
                    if ((next + 1) * row > host.scrollTop + host.clientHeight) {
                      host.scrollTop = (next + 1) * row - host.clientHeight;
                    }
                    paint();
                    window.querySelector('[data-index="' + next + '"]')?.focus({preventScroll:true});
                  };
                  paint();
                }
                function line(text, meta, bad) {
                  const el = document.createElement("div");
                  el.className = "row";
                  el.innerHTML = '<div class="title' + (bad ? ' bad' : '') + '"></div><div class="meta"></div>';
                  el.title = text;
                  el.firstChild.textContent = text;
                  el.lastChild.textContent = meta || "";
                  return el;
                }
                function pick(text, meta, bad, apply) {
                  const el = document.createElement("button");
                  el.type = "button";
                  el.className = "row";
                  el.innerHTML = '<span class="title' + (bad ? ' bad' : '') + '"></span><span class="meta"></span>';
                  el.title = text;
                  el.firstChild.textContent = text;
                  el.lastChild.textContent = meta || "";
                  el.onclick = apply;
                  return el;
                }
                function filterBy(id, value) {
                  $(id).value = value;
                  render();
                  $(id).focus();
                }
                function render() {
                  const runs = runsNow();
                  $("count").textContent = "Showing " + runs.length + (runs.length === 1 ? " run" : " runs");
                  if (!runs.some(run => run.id === selected)) selected = runs.at(-1)?.id || "";
                  const markers = markersNow(runs);
                  const current = markers.filter(m => m.type !== "run");
                  const groups = launchGroups(runs.flatMap(executionRows).filter(row =>
                    (!$("launch").value || row.launchId === $("launch").value) && inRange(row.start, row.end)));
                  updateGraph(runs, markers, groups);
                  if (!$("history-list").hidden) {
                  virtualize($("timeline"), current, m => {
                    const button = document.createElement("button");
                    button.type = "button";
                    button.className = "row";
                    button.setAttribute("data-kind", m.kind);
                    const dot = document.createElement("span");
                    dot.className = "kind";
                    dot.setAttribute("data-kind", m.kind);
                    const title = document.createElement("span");
                    title.className = "title" + (m.kind === "error" ? " bad" : "");
                    title.textContent = styleFor(m.status).icon + " " + m.kind + " " + m.id;
                    title.style.color = styleFor(m.status).ink;
                    button.title = title.textContent;
                    const meta = document.createElement("span");
                    meta.className = "meta";
                    meta.textContent = m.at || "";
                    button.append(dot, title, meta);
                    button.onclick = () => {
                      selectRun(runs, m.runId);
                      if (m.stepId) revealStep(m.stepId);
                    };
                    return button;
                  });
                  const groupedRows = groups.flatMap(group =>
                    [{group}, ...[...group.runs].map(id => ({run: runsById.get(id)}))]);
                  virtualize($("runs"), enabledTypes.has("run") ? groupedRows : [], ({group, run}) => {
                    if (group) return launchRow(group);
                    const button = document.createElement("button");
                    button.type = "button";
                    button.className = "row";
                    button.setAttribute("aria-current", String(run.id === selected));
                    button.dataset.runId = run.id;
                    button.title = run.id + " " + run.startedAt;
                    button.innerHTML = '<div class="title"></div><div class="meta"></div>';
                    button.firstChild.textContent = styleFor(run.status).icon + " " + run.id + "  " + run.status;
                    button.firstChild.style.color = styleFor(run.status).ink;
                    button.lastChild.textContent = run.startedAt + (run.durationMs == null ? "" : " · " + duration(run.durationMs));
                    button.onclick = () => selectRun(runs, run.id);
                    return button;
                  });
                  }
                  virtualize($("entities"), counts(markers, "entity"), pair => pick(pair[0], String(pair[1]), false, () => filterBy("entity", pair[0])));
                  virtualize($("cases"), counts(markers, "case"), pair => pick(pair[0], String(pair[1]), false, () => filterBy("entity", pair[0])));
                  virtualize($("errors"), counts(markers, "error"), pair => pick(pair[0], String(pair[1]), true, () => filterBy("text", pair[0])));
                  virtualize($("case-types"), caseTypes(markers), pair => line(pair[0], String(pair[1])));
                  showDetail(runs.find(item => item.id === selected));
                }
                function selectRun(runs, id) {
                  selected = id;
                  $("runs").querySelectorAll("[data-run-id]").forEach(button =>
                    button.setAttribute("aria-current", String(button.dataset.runId === selected)));
                  showDetail(runs.find(item => item.id === selected));
                }
                let detailRun;
                function showDetail(run) {
                  if (run === detailRun && $("detail").hasChildNodes()) return;
                  detailRun = run;
                  renderDetail(run);
                }
                function duration(ms) {
                  return ms < 1000 ? ms + " ms" : (ms / 1000).toLocaleString(undefined, {maximumFractionDigits: 3}) + " s";
                }
                const stepTargets = new Map();
                function revealStep(id) {
                  const step = stepTargets.get(id);
                  if (!step) return;
                  step.closest("details").open = true;
                  step.scrollIntoView({block:"nearest"});
                  step.focus({preventScroll:true});
                }
                function openLink(href, label) {
                  const anchor = document.createElement("a");
                  anchor.href = href;
                  anchor.textContent = label;
                  return anchor;
                }
                function local(path) {
                  return Object.hasOwn(data.localLinks, path) ? data.localLinks[path] : "";
                }
                function entityButtons(host, entities) {
                  for (const id of entities) {
                    const button = document.createElement("button");
                    button.type = "button";
                    button.textContent = id;
                    button.onclick = () => filterBy("entity", id);
                    host.appendChild(button);
                  }
                }
                function evidenceList(host, label) {
                  const details = document.createElement("details");
                  const summary = document.createElement("summary");
                  summary.textContent = label;
                  const list = document.createElement("ul");
                  list.className = "evidence-list";
                  details.append(summary, list);
                  host.appendChild(details);
                  return list;
                }
                function renderNested(host, rows) {
                  if (!rows.length) return;
                  const list = evidenceList(host, "Nested run history (" + rows.length + ")");
                  for (const nested of rows) {
                    const item = document.createElement("li");
                    item.style.marginLeft = (nested.depth * 14) + "px";
                    const title = document.createElement("div");
                    title.textContent = styleFor(nested.status).icon + " " + nested.kind + " " + nested.title;
                    title.style.color = styleFor(nested.status).ink;
                    item.appendChild(title);
                    if (nested.error) {
                      const error = document.createElement("div");
                      error.className = "meta";
                      error.textContent = nested.error;
                      item.appendChild(error);
                    }
                    for (const path of nested.artifacts) {
                      if (local(path)) {
                        const link = document.createElement("div");
                        link.appendChild(openLink(local(path), path));
                        item.appendChild(link);
                      }
                    }
                    list.appendChild(item);
                  }
                }
                function renderEvidence(detail, run) {
                  if (Object.keys(run.exception).length) {
                    const heading = document.createElement("h3");
                    heading.textContent = "Recorded exception";
                    const metadata = document.createElement("p");
                    metadata.textContent = Object.entries(run.exception).map(([key, value]) => key + " " + value).join(" · ");
                    detail.append(heading, metadata);
                  }
                  const scenarios = new Map();
                  for (const step of run.steps) {
                    if (!scenarios.has(step.scenarioId)) {
                      scenarios.set(step.scenarioId, evidenceList(detail, step.scenario || "Recorded scenario"));
                    }
                    const row = document.createElement("li");
                    row.tabIndex = -1;
                    stepTargets.set(step.id, row);
                    const description = document.createElement("div");
                    description.textContent = styleFor(step.status).icon + " " + step.text;
                    description.style.color = styleFor(step.status).ink;
                    const meta = document.createElement("div");
                    meta.className = "meta";
                    meta.textContent = step.status + (step.durationMs == null ? "" : " · " + duration(step.durationMs));
                    row.append(description, meta);
                    for (const path of step.artifacts) {
                      if (local(path)) {
                        const link = document.createElement("div");
                        link.appendChild(openLink(local(path), path));
                        row.appendChild(link);
                      }
                    }
                    renderNested(row, step.nested || []);
                    entityButtons(row, step.entities);
                    scenarios.get(step.scenarioId).appendChild(row);
                  }
                  if (run.logs.length) {
                    const logs = evidenceList(detail, "Run logs (" + run.logs.length + ")");
                    logs.closest("details").dataset.logs = "";
                    for (const log of run.logs) {
                      const row = document.createElement("li");
                      const timestamp = document.createElement("div");
                      timestamp.className = "meta";
                      const presentation = logPresentation(log.status);
                      timestamp.classList.add(presentation.className);
                      timestamp.textContent = presentation.style.icon + " " + log.at + " " + presentation.label;
                      timestamp.style.color = presentation.style.ink;
                      row.append(timestamp, document.createTextNode(log.message));
                      entityButtons(row, log.entities);
                      logs.appendChild(row);
                    }
                  }
                }
                function renderDetail(run) {
                  const detail = $("detail");
                  detail.replaceChildren();
                  stepTargets.clear();
                  if (!run) { detail.innerHTML = '<p class="empty">No matching run. Adjust the time range or clear filters.</p>'; return; }
                  const title = document.createElement("p");
                  title.textContent = run.scenario || run.id;
                  detail.appendChild(title);
                  const meta = document.createElement("p");
                  meta.className = "meta";
                  const chip = document.createElement("span");
                  chip.className = "chip";
                  chip.setAttribute("data-status", String(run.status || "").toLowerCase());
                  chip.textContent = styleFor(run.status).icon + " " + (run.status || "Unknown");
                  chip.style.color = styleFor(run.status).ink;
                  meta.append(chip, document.createTextNode("  passed " + run.passed + "  failed " + run.failed + (run.gitCommit ? "  " + run.gitCommit : "")));
                  detail.appendChild(meta);
                  const timing = document.createElement("p");
                  timing.className = "meta timing";
                  timing.textContent = "Started " + (run.startedAt || "unknown")
                    + " · " + (run.durationMs == null ? "Duration unavailable" : "Duration " + duration(run.durationMs));
                  detail.appendChild(timing);
                  let links = null;
                  const add = (href, label) => {
                    if (!href || !links) return;
                    links.appendChild(openLink(href, label));
                  };
                  const section = (name) => {
                    const heading = document.createElement("h3");
                    heading.textContent = name;
                    detail.appendChild(heading);
                    links = document.createElement("p");
                    links.className = "links";
                    detail.appendChild(links);
                  };
                  if ((run.features || []).length) section("Features");
                  (run.features || []).forEach(path => add(local(path), path));
                  if ((run.dataFiles || []).length) section("Data");
                  (run.dataFiles || []).forEach(path => add(local(path), path));
                  if ((run.artifacts || []).length) section("Artifacts");
                  const artifactSteps = new Map();
                  for (const step of run.steps) {
                    for (const path of step.artifacts) {
                      if (!artifactSteps.has(path)) artifactSteps.set(path, []);
                      artifactSteps.get(path).push(step.id);
                    }
                  }
                  for (const path of run.artifacts) {
                    add(local(path), path);
                    (artifactSteps.get(path) || []).forEach((id, index, owners) => {
                      const button = document.createElement("button");
                      button.type = "button";
                      button.textContent = owners.length === 1 ? "Show step" : "Show step " + (index + 1);
                      button.setAttribute("aria-label", button.textContent + " for " + path);
                      button.onclick = () => revealStep(id);
                      links.appendChild(button);
                    });
                  }
                  if (run.commitUrl) section("Commit");
                  if (run.commitUrl) add(run.commitUrl, run.gitCommit || "commit");
                  renderEvidence(detail, run);
                }
                """);
        html.append(TIMELINE_SCRIPT);
        html.append("""
                render();
                $("run-timeline").hidden = true;
                window.addEventListener("resize", () =>
                  document.querySelectorAll(".viewport").forEach(list => list.dispatchEvent(new Event("scroll"))));
                </script>
                </body>
                </html>
                """);
        String built = html.toString();
        int close = built.indexOf("</main>");
        if (close < 0) return built;
        return built.substring(0, close) + staticTimeline(page) + built.substring(close);
    }

    /** Static run list ordered by start time. The JSON array above keeps insertion order. */
    private static String staticTimeline(DashboardSnapshot page) {
        List<DashboardSnapshot.RunView> ordered = new ArrayList<>(page.runs());
        ordered.sort(SqliteDashboardSource.RUN_ORDER);
        StringBuilder section = new StringBuilder();
        section.append("<section id=\"run-timeline\"><h2>Runs by start</h2><ol>");
        for (DashboardSnapshot.RunView run : ordered) {
            section.append("<li>").append(esc(run.id()))
                    .append(' ').append(esc(run.startedAt()))
                    .append(' ').append(esc(run.note()))
                    .append("</li>");
        }
        section.append("</ol></section>");
        return section.toString();
    }

    private static String json(DashboardSnapshot page, String linkBase) {
        StringBuilder out = new StringBuilder();
        out.append("{\"generatedAt\":\"").append(esc(page.generatedAt()))
                .append("\",\"linkBase\":\"").append(esc(linkBase)).append("\",\"localLinks\":");
        appendLocalLinks(out, page, linkBase);
        out.append(",\"runs\":[");
        for (int i = 0; i < page.runs().size(); i++) {
            if (i > 0) out.append(',');
            DashboardSnapshot.RunView run = page.runs().get(i);
            out.append("{\"id\":\"").append(esc(run.id()))
                    .append("\",\"startedAt\":\"").append(esc(run.startedAt()))
                    .append("\",\"finishedAt\":\"").append(esc(run.finishedAt()))
                    .append("\",\"durationMs\":").append(durationMs(run.startedAt(), run.finishedAt()))
                    .append(",\"status\":\"").append(esc(run.status()))
                    .append("\",\"scenario\":\"").append(esc(run.scenario()))
                    .append("\",\"passed\":").append(run.passed())
                    .append(",\"failed\":").append(run.failed())
                    .append(",\"note\":\"").append(esc(run.note()))
                    .append("\",\"gitCommit\":\"").append(esc(run.gitCommit()))
                    .append("\",\"featurePath\":\"").append(esc(run.featurePath()))
                    .append("\",\"commitUrl\":\"").append(esc(run.commitUrl()))
                    .append("\",\"features\":").append(array(run.features()))
                    .append(",\"dataFiles\":").append(array(run.dataFiles()))
                    .append(",\"artifacts\":").append(array(run.artifacts()))
                    .append(",\"scenarios\":").append(array(run.scenarios()));
            appendEvidence(out, page.evidence().get(run.id()));
            out.append('}');
        }
        out.append("],\"executions\":[");
        for (int i = 0; i < page.executions().size(); i++) {
            if (i > 0) out.append(',');
            DashboardSnapshot.ExecutionView row = page.executions().get(i);
            out.append("{\"id\":\"").append(esc(row.id()))
                    .append("\",\"runId\":\"").append(esc(row.runId()))
                    .append("\",\"launchId\":\"").append(esc(row.launchId()))
                    .append("\",\"launchName\":\"").append(esc(row.launchName()))
                    .append("\",\"status\":\"").append(esc(row.status()))
                    .append("\",\"startedAt\":\"").append(esc(row.startedAt()))
                    .append("\",\"finishedAt\":\"").append(esc(row.finishedAt())).append("\"}");
        }
        out.append(']');
        List<DashboardSnapshot.Marker> markers = page.markers().stream().sorted(
                Comparator.comparing(DashboardSnapshot.Marker::at, DashboardQuery.TIME_ORDER)).toList();
        out.append(",\"markers\":[");
        for (int i = 0; i < markers.size(); i++) {
            if (i > 0) out.append(',');
            DashboardSnapshot.Marker marker = markers.get(i);
            out.append("{\"at\":\"").append(esc(marker.at()))
                    .append("\",\"kind\":\"").append(esc(marker.kind()))
                    .append("\",\"id\":\"").append(esc(marker.id()))
                    .append("\",\"label\":\"").append(esc(marker.label()))
                    .append("\",\"runId\":\"").append(esc(marker.runId()))
                    .append("\",\"stepId\":\"").append(esc(marker.stepId()))
                    .append("\"}");
        }
        out.append(']');
        appendTimeIndex(out, page);
        out.append('}');
        return out.toString();
    }

    private static void appendTimeIndex(StringBuilder out, DashboardSnapshot page) {
        List<String> ordered = Stream.concat(page.runs().stream().map(DashboardSnapshot.RunView::startedAt),
                        page.markers().stream().map(DashboardSnapshot.Marker::at))
                .filter(at -> at != null && !at.isBlank())
                .distinct().sorted(DashboardQuery.TIME_ORDER).toList();
        List<String> positions = new ArrayList<>();
        out.append(",\"timeIndex\":{");
        for (int i = 0; i < ordered.size(); i++) {
            String at = ordered.get(i);
            if (positions.isEmpty() || DashboardQuery.TIME_ORDER.compare(at, positions.getLast()) != 0) {
                positions.add(at);
            }
            if (i > 0) out.append(',');
            out.append('"').append(esc(at)).append("\":").append(positions.size() - 1);
        }
        out.append("},\"times\":").append(array(positions));
    }

    private static void appendEvidence(StringBuilder out, DashboardSnapshot.RunEvidence evidence) {
        out.append(",\"steps\":[");
        if (evidence != null) {
            for (int i = 0; i < evidence.steps().size(); i++) {
                if (i > 0) out.append(',');
                var step = evidence.steps().get(i);
                out.append("{\"id\":\"").append(esc(step.id()))
                        .append("\",\"scenarioId\":\"").append(esc(step.scenarioId()))
                        .append("\",\"scenario\":\"").append(esc(step.scenario()))
                        .append("\",\"text\":\"").append(esc(step.text()))
                        .append("\",\"at\":\"").append(esc(step.startedAt()))
                        .append("\",\"status\":\"").append(esc(step.status()))
                        .append("\",\"durationMs\":").append(durationMs(step.startedAt(), step.finishedAt()))
                        .append(",\"entities\":").append(array(step.entities()))
                        .append(",\"artifacts\":").append(array(step.artifacts()))
                        .append(",\"nested\":[");
                for (int n = 0; n < step.nested().size(); n++) {
                    if (n > 0) out.append(',');
                    var row = step.nested().get(n);
                    out.append("{\"depth\":").append(row.depth())
                            .append(",\"kind\":\"").append(esc(row.kind()))
                            .append("\",\"title\":\"").append(esc(row.title()))
                            .append("\",\"status\":\"").append(esc(row.status()))
                            .append("\",\"error\":\"").append(esc(row.error()))
                            .append("\",\"artifacts\":").append(array(row.artifacts())).append('}');
                }
                out.append("]}");
            }
        }
        out.append("],\"logs\":[");
        if (evidence != null) {
            for (int i = 0; i < evidence.logs().size(); i++) {
                if (i > 0) out.append(',');
                var log = evidence.logs().get(i);
                out.append("{\"status\":\"").append(esc(log.status()))
                        .append("\",\"message\":\"").append(esc(log.message()))
                        .append("\",\"at\":\"").append(esc(log.at()))
                        .append("\",\"entities\":").append(array(log.entities())).append('}');
            }
        }
        out.append("],\"artifactEvents\":[");
        if (evidence != null) {
            for (int i = 0; i < evidence.artifacts().size(); i++) {
                if (i > 0) out.append(',');
                var artifact = evidence.artifacts().get(i);
                out.append("{\"path\":\"").append(esc(artifact.path()))
                        .append("\",\"at\":\"").append(esc(artifact.at()))
                        .append("\",\"stepId\":\"").append(esc(artifact.stepId())).append("\"}");
            }
        }
        out.append("],\"exception\":{");
        if (evidence != null) {
            boolean first = true;
            for (var attribute : evidence.exception().entrySet()) {
                if (!first) out.append(',');
                first = false;
                out.append('"').append(esc(attribute.getKey())).append("\":\"")
                        .append(esc(attribute.getValue())).append('"');
            }
        }
        out.append('}');
    }

    private static Long durationMs(String start, String finish) {
        if (start == null || finish == null || start.isBlank() || finish.isBlank()) return null;
        try {
            Duration duration = Duration.between(OffsetDateTime.parse(start), OffsetDateTime.parse(finish));
            return duration.isNegative() ? null : duration.toMillis();
        } catch (DateTimeParseException | ArithmeticException ignored) {
            return null;
        }
    }

    private static void appendLocalLinks(StringBuilder out, DashboardSnapshot page, String base) {
        Map<String, String> links = new LinkedHashMap<>();
        for (DashboardSnapshot.RunView run : page.runs()) {
            for (List<String> paths : List.of(run.features(), run.dataFiles(), run.artifacts())) {
                for (String path : paths) {
                    if (!path.isBlank() && path.equals(shown(path))) {
                        links.computeIfAbsent(path, key -> localHref(base, key));
                    }
                }
            }
        }
        out.append('{');
        boolean first = true;
        for (var link : links.entrySet()) {
            if (!first) out.append(',');
            first = false;
            out.append('"').append(esc(link.getKey())).append("\":\"").append(esc(link.getValue())).append('"');
        }
        out.append('}');
    }

    static String localHref(String base, String raw) {
        String path = raw.replace('\\', '/');
        try {
            if (path.matches("(?i)^[a-z]:/.*")) return new URI("file", "", "/" + path, null).toASCIIString();
            if (path.startsWith("//")) return null;
            if (path.regionMatches(true, 0, "file:", 0, 5)) {
                URI file = new URI(path);
                return file.getAuthority() == null && !file.isOpaque() && file.getRawQuery() == null
                        && file.getRawFragment() == null ? file.toASCIIString() : null;
            }
            if (path.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")) return null;
            if (path.startsWith("/")) return new URI("file", "", path, null).toASCIIString();
            String relative = new URI(null, null, "./" + path, null).toASCIIString().substring(2);
            if (base.startsWith("file:")) return URI.create(base).resolve("./" + relative).toASCIIString();
            return new URI(null, null, "./" + base + path, null).toASCIIString().substring(2);
        } catch (IllegalArgumentException | URISyntaxException ignored) {
            return null;
        }
    }

    private static String array(List<String> values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(',');
            out.append('"').append(esc(values.get(i))).append('"');
        }
        return out.append(']').toString();
    }

    private static String esc(String value) {
        value = shown(value);
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\r' -> out.append("\\r");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '<' -> out.append("\\u003c");
                case '>' -> out.append("\\u003e");
                case '&' -> out.append("\\u0026");
                default -> {
                    // JSON.parse rejects raw control characters; U+2028/2029 break older script parsers.
                    if (c < 0x20 || c == '\u2028' || c == '\u2029') {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    /** A secret assignment never reaches the page. The whole string becomes {@code ~MASK;}. */
    static String shown(String value) {
        if (value == null || value.isBlank()) return value;
        try {
            tools.dscode.store.StoreSecrets.rejectAssignment(null, value);
            return value;
        } catch (RuntimeException ignored) {
            return "~MASK;";
        }
    }
}
