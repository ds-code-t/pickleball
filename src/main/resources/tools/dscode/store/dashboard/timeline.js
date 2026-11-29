const HOUR = 3600000;
const MIN_SPAN = 1000;
const palette = {
  passed:    {icon:"✓", label:"Passed",    ink:"#126553", light:"#78dfbc"},
  failed:    {icon:"×", label:"Failed",    ink:"#a62d37", light:"#ff998e"},
  running:   {icon:"▶", label:"Running",   ink:"#245ea1", light:"#87baff"},
  skipped:   {icon:"–", label:"Skipped",   ink:"#665b74", light:"#bdb3cc"},
  pending:   {icon:"◷", label:"Pending",   ink:"#795317", light:"#f4cf80"},
  undefined: {icon:"?", label:"Undefined", ink:"#773c79", light:"#e8adea"},
  other:     {icon:"•", label:"Other",     ink:"#515c6b", light:"#bcc8d7"}
};
const aliases = {pass:"passed", success:"passed", fail:"failed", failure:"failed",
  error:"failed", ambiguous:"failed", warn:"pending", warning:"pending", run:"running", skip:"skipped"};
function styleFor(status) {
  const key = String(status || "").toLowerCase();
  return (Object.hasOwn(palette, key) && palette[key]) ||
    (Object.hasOwn(aliases, key) && palette[aliases[key]]) || palette.other;
}
function logPresentation(status) {
  const style = styleFor(status);
  return {style, className:"status-" + style.label.toLowerCase(), label:status ? style.label : "Recorded"};
}
function runInterval(run) {
  const start = Date.parse(run.startedAt);
  const finish = Date.parse(run.finishedAt);
  const running = String(run.status).toLowerCase() === "running";
  return [start, !running && finish >= start ? finish : start];
}
function liveRange(now, starts, adaptive, count) {
  const previous = starts.filter(start => start <= now);
  const oldest = previous[Math.max(0, previous.length - count)] ?? now;
  return [adaptive ? Math.min(now - HOUR, oldest) : now - HOUR, now];
}
function axisScale([start, end], adaptive) {
  const span = end - start;
  const units = Math.log1p(span / HOUR);
  return {
    x: at => adaptive ? 1 - Math.log1p((end - at) / HOUR) / units : (at - start) / span,
    at: x => adaptive ? end - HOUR * Math.expm1((1 - x) * units) : start + x * span
  };
}
function intersects(start, end, [from, to]) {
  return Number.isFinite(start) && end >= (from ?? -Infinity) && start <= (to ?? Infinity);
}
function zoomBounds(basis, adaptive, factor, anchor, midpoint) {
  const span = Math.max(MIN_SPAN, Math.min(100 * 365 * 24 * HOUR, (basis[1] - basis[0]) * factor));
  const at = axisScale(basis, adaptive).at(anchor);
  const end = adaptive ? at + HOUR * Math.expm1((1 - midpoint) * Math.log1p(span / HOUR)) :
    at + (1 - midpoint) * span;
  return [Math.round(end - span), Math.round(end)];
}
function bindPinch(surface, fraction, update, begin = () => {}) {
  const contacts = new Map();
  let origin;
  const measure = () => {
    const [a, b] = contacts.values();
    return {
      midpoint:fraction({clientX:(a.clientX + b.clientX) / 2}),
      distance:Math.max(1, Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY))
    };
  };
  surface.addEventListener("pointerdown", event => {
    if (event.pointerType !== "touch" || contacts.size === 2) return;
    surface.setPointerCapture(event.pointerId);
    contacts.set(event.pointerId, event);
    if (contacts.size === 2) {
      origin = measure();
      begin();
    }
  });
  surface.addEventListener("pointermove", event => {
    if (!contacts.has(event.pointerId)) return;
    contacts.set(event.pointerId, event);
    if (origin) {
      const next = measure();
      update(origin.midpoint, next.midpoint, origin.distance / next.distance);
    }
  });
  for (const type of ["pointerup", "pointercancel", "lostpointercapture"]) {
    surface.addEventListener(type, event => {
      if (contacts.delete(event.pointerId)) origin = undefined;
    });
  }
}

const eventType = {run:"run", step:"step", scenario:"step", error:"error",
  exception:"error", log:"log", artifact:"log", case:"entity", entity:"entity"};
function eventVisible(event, ids, enabled, bounds) {
  return ids.has(event.runId) && enabled.has(event.type) &&
    (bounds.every(at => at == null) || intersects(event.start, event.end, bounds));
}
function indexEvents(items) {
  let latestEnd = -Infinity;
  return {items, ends:items.map(item => latestEnd =
    Math.max(latestEnd, Number.isFinite(item.end) ? item.end : -Infinity))};
}
function firstVisible(ordered, from) {
  let low = 0, high = ordered.length;
  while (low < high) {
    const mid = (low + high) >>> 1;
    if (ordered[mid] < from) low = mid + 1;
    else high = mid;
  }
  return low;
}
function launchGroups(rows) {
  const groups = new Map();
  for (const row of rows) {
    const group = groups.get(row.launchId) || {
      id:row.launchId, name:row.launchName || row.launchId, count:0,
      passed:0, failed:0, skipped:0, running:0, start:Infinity, end:-Infinity, runs:new Set()
    };
    group.runs.add(row.runId);
    if (!row.placeholder) {
      group.count++;
      const outcome = styleFor(row.status).label.toLowerCase();
      if (outcome === "passed" || outcome === "skipped" || outcome === "running") group[outcome]++;
      if (["failed", "undefined", "pending"].includes(outcome)) group.failed++;
    }
    if (Number.isFinite(row.start)) {
      group.start = Math.min(group.start, row.start);
      group.end = Math.max(group.end, row.end);
    }
    groups.set(group.id, group);
  }
  for (const group of groups.values()) {
    group.status = group.failed ? "failed" : group.running ? "running" : group.passed ? "passed"
      : group.skipped ? "skipped" : "";
    group.duration = Number.isFinite(group.start) ? group.end - group.start : null;
  }
  return [...groups.values()].sort((a, b) => b.start - a.start || a.id.localeCompare(b.id));
}

const runsById = new Map();
const executionsByRun = new Map();
const executionsById = new Map();
for (const row of data.executions) {
  [row.start, row.end] = runInterval(row);
  if (!executionsByRun.has(row.runId)) executionsByRun.set(row.runId, []);
  executionsByRun.get(row.runId).push(row);
  executionsById.set(row.id, row);
}
function executionRows(run) {
  return executionsByRun.get(run.id) || [{
    launchId:"ungrouped", launchName:"Ungrouped", runId:run.id, start:run.start, end:run.end, placeholder:true
  }];
}
function eventMatchesLaunch(event) {
  const launch = $("launch").value;
  if (!launch) return true;
  if (event.launchId) return event.launchId === launch;
  const run = runsById.get(event.runId);
  return executionRows(run).some(row => row.launchId === launch
    && intersects(event.start, event.end, [row.start, row.end]));
}
function visibleLaunchEvent(event) {
  if (event.kind === "run" && executionsByRun.has(event.runId)) {
    if (!$("launch").value) return !event.launchId;
    if (!event.launchId) return false;
  }
  return eventMatchesLaunch(event);
}
function launchRow(group, plot = false) {
  const style = styleFor(group.status);
  const totals = group.count + " scenarios ? " + group.passed + " passed ? " + group.failed
    + " failed ? " + group.skipped + " skipped" + (group.duration == null ? "" : " ? " + duration(group.duration));
  const button = pick(style.icon + " " + group.name, totals, false, () => filterBy("launch", group.id));
  button.firstChild.style.color = style.ink;
  button.dataset.launchId = group.id;
  button.classList.add("launch-lane");
  button.title = group.name + " ? " + totals;
  if (plot) {
    const bar = document.createElement("span");
    bar.className = "launch-bar";
    bar.style.backgroundColor = style.ink;
    bar.dataset.start = group.start;
    bar.dataset.end = group.end;
    button.appendChild(bar);
  }
  return button;
}

const events = [];
function addEvent(run, kind, id, label, at, status, stepId, start = Date.parse(at), end = start, launchId) {
  const event = {kind, type:eventType[kind], id, label, at, status, stepId, runId:run.id, start, end, launchId};
  run.events.push(event);
  events.push(event);
}
for (const run of data.runs) {
  [run.start, run.end] = runInterval(run);
  run.events = [];
  runsById.set(run.id, run);
  addEvent(run, "run", run.id, run.scenario, run.startedAt, run.status, "", run.start, run.end);
  for (const row of executionsByRun.get(run.id) || []) {
    addEvent(run, "run", run.id, run.scenario, row.startedAt, row.status || run.status, "", row.start, row.end, row.launchId);
  }
  for (const step of run.steps) addEvent(run, "step", step.text, step.scenario, step.at, step.status, step.id, undefined, undefined, executionsById.get(step.scenarioId)?.launchId);
  for (const log of run.logs) addEvent(run, "log", log.message, "", log.at, log.status, "");
  const steps = new Map(run.steps.map(step => [step.id, step]));
  for (const artifact of run.artifactEvents) {
    addEvent(run, "artifact", artifact.path, "", artifact.at, steps.get(artifact.stepId)?.status, artifact.stepId,
      undefined, undefined, executionsById.get(steps.get(artifact.stepId)?.scenarioId)?.launchId);
  }
  if (Object.keys(run.exception).length) {
    addEvent(run, "exception", run.exception.signature || "Recorded exception", "",
      run.finishedAt || run.startedAt, "failed", "");
  }
}
for (const mark of data.markers) {
  const run = runsById.get(mark.runId);
  if (!run || mark.kind === "run" || (mark.kind === "scenario" && run.steps.length)) continue;
  addEvent(run, mark.kind, mark.id, mark.label, mark.at, mark.kind === "error" ? "failed" : "", mark.stepId);
}
events.sort((a, b) => (a.start || 0) - (b.start || 0));
for (const group of launchGroups(data.runs.flatMap(executionRows))) {
  const option = document.createElement("option");
  option.value = group.id;
  option.textContent = group.id === "ungrouped" ? group.name : group.name + " (" + group.id.slice(0, 12) + ")";
  $("launch").appendChild(option);
}
$("launch").onchange = () => render();
const starts = data.runs.map(run => run.start).filter(Number.isFinite).sort((a, b) => a - b);
const rewindTimes = times.map(value => {
  const at = Date.parse(value);
  return Number.isNaN(at) ? -Infinity : at;
});
const oldest = starts[0];
const newest = [...data.runs, ...data.executions].reduce((latest, run) => Number.isFinite(run.end) ? Math.max(latest, run.end) : latest, -Infinity);
const enabledTypes = new Set(Object.values(eventType));
const adaptive = () => $("time-scale").value === "adaptive";
const axis = $("time-axis");
const ctx = axis.getContext("2d");
const localDate = new Intl.DateTimeFormat(undefined, {month:"short", day:"numeric", hour:"numeric", minute:"2-digit", second:"2-digit"});
const reducedMotion = matchMedia("(prefers-reduced-motion: reduce)");
const range = {live:true, bounds:[], viewport:[]};
let graphEvents = indexEvents([]);
let graphRuns = [];
let painted = [];
let active = null;
let drag = null;
let frame = 0;
let animation = null;
let width = 0, height = 0;
let pendingRender = 0;

for (const style of Object.values(palette)) {
  const label = document.createElement("b");
  label.textContent = style.icon + " " + style.label;
  label.style.color = style.ink;
  $("legend").appendChild(label);
}
function inRange(start, end) {
  return range.bounds.every(at => at == null) || intersects(start, end, range.bounds);
}
function liveBounds() {
  return liveRange(Date.now(), starts, adaptive(), Math.max(1, Number($("recent-runs").value) || 20));
}
function localInput(at) {
  if (at == null) return "";
  const date = new Date(at);
  return new Date(at - date.getTimezoneOffset() * 60000).toISOString().slice(0, 23);
}
function syncControls() {
  $("live").setAttribute("aria-pressed", String(range.live));
  $("range-from").value = localInput(range.bounds[0]);
  $("range-to").value = localInput(range.bounds[1]);
  const to = range.bounds[1];
  $("rewind-label").textContent = to == null ? "All" : "Through " + localDate.format(to);
  const i = to == null ? times.length - 1 : firstVisible(rewindTimes, to + 1) - 1;
  rewind.value = String(Math.max(0, i));
}
function currentView() {
  return range.viewport;
}
function setWindow(bounds, {move = true, smooth = true, live = false, defer = false} = {}) {
  range.bounds = bounds;
  range.live = live;
  if (move) {
    const end = bounds[1] ?? Math.max(newest, Date.now());
    const start = bounds[0] ?? Math.min(oldest ?? end - HOUR, end - HOUR);
    moveViewport([start, Math.max(end, start + MIN_SPAN)], smooth);
  }
  syncControls();
  clearTimeout(pendingRender);
  pendingRange = defer;
  if (defer) {
    pendingRender = setTimeout(() => {
      pendingRange = false;
      render();
    }, 110);
  } else render();
}
function moveViewport(target, smooth) {
  const previous = currentView();
  animation = smooth && !reducedMotion.matches && previous.length
    ? {previous, target, since:performance.now()} : null;
  if (!animation) range.viewport = target;
  queuePaint();
}
function updateGraph(runs, markers, groups) {
  const lanes = $("launch-lanes");
  lanes.hidden = !enabledTypes.has("run") || !groups.length;
  if (!lanes.hidden) {
    virtualize(lanes, groups, group => launchRow(group, true));
    const scroll = lanes.onscroll;
    lanes.onscroll = () => { scroll(); queuePaint(); };
  }
  graphRuns = runs;
  graphEvents = indexEvents(markers);
  if (!markers.includes(active)) {
    active = null;
    $("axis-selection").textContent = "";
  }
  queuePaint();
}
function queuePaint() {
  if (!frame) frame = requestAnimationFrame(paintGraph);
}
function paintGraph(now) {
  frame = 0;
  if (!width || !height || $("graph").hidden || !ctx) return;
  if (animation) {
    const t = Math.min(1, (now - animation.since) / 180);
    const ease = 1 - (1 - t) ** 3;
    range.viewport = animation.previous.map((at, i) => at + (animation.target[i] - at) * ease);
    if (t === 1) animation = null;
    else queuePaint();
  }
  const viewport = currentView();
  const scale = axisScale(viewport, adaptive());
  for (const bar of $("launch-lanes").querySelectorAll(".launch-bar")) {
    const start = Number(bar.dataset.start), end = Number(bar.dataset.end);
    bar.hidden = !Number.isFinite(start) || !intersects(start, end, viewport);
    if (!bar.hidden) {
      const from = Math.max(0, scale.x(start));
      const to = Math.min(1, scale.x(end));
      bar.style.left = (100 * from) + "%";
      bar.style.width = (100 * (to - from)) + "%";
    }
  }
  const pad = Math.min(18, width / 4);
  const inner = width - 2 * pad;
  const x = at => pad + scale.x(at) * inner;
  const left = at => x(Math.max(viewport[0], Math.min(viewport[1], at)));
  const footer = 33;
  const track = height - footer;
  ctx.clearRect(0, 0, width, height);
  ctx.fillStyle = "#22314b";
  ctx.fillRect(0, track, width, footer);
  const band = drag?.brush && drag.moved ? [scale.at(drag.start), scale.at(drag.now)].sort((a,b) => a-b) : range.bounds;
  if (!range.live && band.some(at => at != null)) {
    const from = left(band[0] ?? viewport[0]);
    const to = left(band[1] ?? viewport[1]);
    ctx.fillStyle = "#395678";
    ctx.fillRect(from, 0, to - from, track);
  }
  const ticks = Math.max(1, Math.floor(inner / 130));
  ctx.font = "11px Segoe UI, sans-serif";
  ctx.textAlign = "center";
  for (let i = 0; i < ticks; i++) {
    const fraction = (i + .5) / ticks;
    const px = pad + fraction * inner;
    ctx.fillStyle = "#34435e";
    ctx.fillRect(px, 0, 1, track);
    ctx.fillStyle = "#d7e2f1";
    ctx.fillText(localDate.format(scale.at(fraction)), px, track + 21, inner / ticks - 4);
  }
  painted = [];
  const lanes = Math.max(1, Math.floor((track - 20) / 26));
  const laneEnds = Array(lanes).fill(-Infinity);
  const browsing = drag?.moved && !drag.brush || animation || pendingRange;
  const {items, ends} = browsing ? previewEvents : graphEvents;
  for (let i = firstVisible(ends, viewport[0]); i < items.length; i++) {
    const event = items[i];
    if (event.start > viewport[1]) break;
    if (!intersects(event.start, event.end, viewport)) continue;
    const start = left(event.start), end = left(event.end);
    let lane = laneEnds.findIndex(edge => edge + 20 <= start);
    if (lane < 0) lane = laneEnds.indexOf(Math.min(...laneEnds));
    laneEnds[lane] = end;
    const y = 16 + lane * 26;
    const style = styleFor(event.status);
    ctx.fillStyle = style.light;
    if (end > start) {
      ctx.globalAlpha = .65;
      ctx.fillRect(start, y - 3, end - start, 6);
      ctx.globalAlpha = 1;
    }
    ctx.beginPath();
    ctx.arc(start, y, event.type === "run" ? 8 : 6, 0, 2 * Math.PI);
    ctx.fill();
    if (event.type === "run" && event.runId === selected || event === active) {
      ctx.strokeStyle = "#fff";
      ctx.lineWidth = 2;
      ctx.stroke();
    }
    ctx.fillStyle = "#18243a";
    const icon = style.icon === "•" ? ({step:"›", log:"≡", entity:"◇"}[event.type] || "•") : style.icon;
    ctx.fillText(icon, start, y + 4);
    painted.push({event, start, end, y});
  }
  if (!painted.length) {
    ctx.fillStyle = "#d7e2f1";
    ctx.fillText("No events in this window", width / 2, track / 2);
  }
}

let previewEvents = indexEvents([]);
let pendingRange = false;
function preview() {
  // Cache one pass for the entire gesture. The animation loop only lays out marks that touch the viewport.
  const saved = range.bounds;
  range.bounds = [null, null];
  const ids = new Set(runsNow().map(run => run.id));
  range.bounds = saved;
  previewEvents = indexEvents(events.filter(event => enabledTypes.has(event.type) && ids.has(event.runId) && visibleLaunchEvent(event)));
}
function activate(event) {
  if (pendingRange || !graphRuns.includes(runsById.get(event.runId))) return;
  active = event;
  const run = runsById.get(event.runId);
  $("axis-selection").textContent = event.kind + " " + event.id + " · " + (event.status || run.status);
  selectRun(graphRuns, run.id);
  if (event.stepId) revealStep(event.stepId);
  if (event.type === "log") $("detail").querySelector("details[data-logs]")?.setAttribute("open", "");
  queuePaint();
}
function fraction(event, rect) {
  const pad = Math.min(18, rect.width / 4);
  return Math.max(0, Math.min(1, (event.clientX - rect.left - pad) / (rect.width - pad * 2)));
}
function zoom(factor, anchor, defer = false) {
  const basis = animation?.target || currentView();
  if (!animation) preview();
  setWindow(zoomBounds(basis, adaptive(), factor, anchor, anchor), {defer});
}
new ResizeObserver(([entry]) => {
  width = entry.contentRect.width;
  height = entry.contentRect.height;
  if (!width || !height || !ctx) return;
  const ratio = devicePixelRatio || 1;
  axis.width = Math.round(width * ratio);
  axis.height = Math.round(height * ratio);
  ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
  queuePaint();
}).observe(axis);
let pinchBasis;
bindPinch(axis, point => fraction(point, axis.getBoundingClientRect()), (anchor, midpoint, factor) => {
  setWindow(zoomBounds(pinchBasis, adaptive(), factor, anchor, midpoint), {defer:true, smooth:false});
}, () => {
  pinchBasis = currentView();
  drag = null;
  axis.dataset.dragging = "false";
  preview();
  queuePaint();
});
axis.addEventListener("pointerdown", event => {
  if (!event.isPrimary || event.button !== 0) return;
  axis.focus({preventScroll:true});
  axis.setPointerCapture(event.pointerId);
  const rect = axis.getBoundingClientRect();
  const start = fraction(event, rect);
  animation = null;
  drag = {id:event.pointerId, rect, start, now:start, clientX:event.clientX, moved:false, live:range.live,
    brush:event.shiftKey || axis.dataset.brush === "true", viewport:currentView()};
});
axis.addEventListener("pointermove", event => {
  if (drag?.id !== event.pointerId) return;
  if (!drag.moved && Math.abs(event.clientX - drag.clientX) < 4) return;
  if (!drag.moved) {
    preview();
    drag.moved = true;
    range.live = false;
    $("live").setAttribute("aria-pressed", "false");
    axis.dataset.dragging = String(!drag.brush);
  }
  drag.now = fraction(event, drag.rect);
  if (!drag.brush) {
    const scale = axisScale(drag.viewport, adaptive());
    const delta = scale.at(drag.start) - scale.at(drag.now);
    range.viewport = drag.viewport.map(at => at + delta);
  }
  queuePaint();
});
function finishDrag(event, cancelled) {
  if (drag?.id !== event.pointerId) return;
  const gesture = drag;
  drag = null;
  axis.dataset.dragging = "false";
  if (gesture.moved) {
    if (cancelled) {
      range.live = gesture.live;
      moveViewport(gesture.viewport, false);
      syncControls();
    } else if (gesture.brush) {
      const scale = axisScale(currentView(), adaptive());
      setWindow([scale.at(gesture.start), scale.at(gesture.now)].map(Math.round).sort((a,b) => a-b), {move:false});
    } else {
      setWindow(currentView().map(Math.round), {smooth:false});
    }
  } else if (!cancelled) {
    const x = event.clientX - gesture.rect.left, y = event.clientY - gesture.rect.top;
    const mark = painted.findLast(item => Math.abs(item.y - y) <= 11 && x >= item.start - 10 && x <= item.end + 10);
    if (mark) activate(mark.event);
  }
  queuePaint();
}
axis.addEventListener("pointerup", event => finishDrag(event, false));
axis.addEventListener("pointercancel", event => finishDrag(event, true));
axis.addEventListener("lostpointercapture", event => finishDrag(event, true));
axis.addEventListener("wheel", event => {
  event.preventDefault();
  const unit = event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? 400 : 1;
  zoom(Math.exp(Math.max(-.5, Math.min(.5, event.deltaY * unit * .002))), fraction(event, axis.getBoundingClientRect()), true);
}, {passive:false});
axis.addEventListener("keydown", event => {
  const basis = animation?.target || currentView();
  const span = basis[1] - basis[0];
  switch (event.key) {
    case "+": case "=": zoom(.65, .5); break;
    case "-": case "−": zoom(1.5, .5); break;
    case "ArrowLeft": case "ArrowRight": {
      const shift = span * (event.key === "ArrowLeft" ? -.2 : .2);
      preview();
      setWindow(basis.map(at => Math.round(at + shift)));
      break;
    }
    case "Home": case "End": {
      const edge = event.key === "Home" ? (oldest ?? basis[0]) : Math.max(newest, Date.now());
      preview();
      setWindow(event.key === "Home" ? [edge, edge + span] : [edge - span, edge]);
      break;
    }
    case "ArrowUp": case "ArrowDown": {
      if (!painted.length) break;
      const index = painted.findIndex(mark => mark.event === active);
      const next = index < 0 ? 0 : Math.max(0, Math.min(painted.length - 1, index + (event.key === "ArrowUp" ? -1 : 1)));
      activate(painted[next].event);
      break;
    }
    default: return;
  }
  event.preventDefault();
});
function changeView(list) {
  $("graph").hidden = list;
  $("history-list").hidden = !list;
  $("list-view").setAttribute("aria-pressed", String(list));
  $("timeline-view").setAttribute("aria-pressed", String(!list));
  render();
}
function goLive(smooth = true) {
  preview();
  setWindow(liveBounds(), {live:true, smooth});
}
$("list-view").onclick = () => changeView(true);
$("timeline-view").onclick = () => changeView(false);
$("live").onclick = () => goLive();
$("brush-mode").onclick = () => {
  axis.dataset.brush = String(axis.dataset.brush !== "true");
  $("brush-mode").setAttribute("aria-pressed", axis.dataset.brush);
};
$("zoom-in").onclick = () => zoom(.65, .5);
$("zoom-out").onclick = () => zoom(1.5, .5);
$("time-scale").onchange = () => range.live ? goLive() : queuePaint();
$("recent-runs").onchange = () => { if (range.live && adaptive()) goLive(); };
$("chart-height").oninput = event => { axis.style.height = event.target.value + "px"; };
$("event-types").onchange = event => {
  const {checked, value} = event.target;
  if (checked) enabledTypes.add(value);
  else enabledTypes.delete(value);
  render();
};
function editDates() {
  const from = $("range-from"), to = $("range-to");
  const bounds = [from, to].map(input => input.value ? Date.parse(input.value) : null);
  to.setCustomValidity(bounds.every(at => at != null) && bounds[0] > bounds[1] ? "End must follow start." : "");
  if (!to.reportValidity()) return;
  preview();
  setWindow(bounds);
}
$("range-from").onchange = $("range-to").onchange = editDates;
rewind.oninput = () => {
  const end = Date.parse(times[Number(rewind.value)]);
  if (Number.isFinite(end)) {
    preview();
    setWindow([null, end]);
  }
};
const textInputs = ["status", "feature", "entity", "text"];
for (const id of textInputs) $(id).oninput = () => {
  clearTimeout(pendingRender);
  pendingRender = setTimeout(() => {
    pendingRange = false;
    render();
  }, 80);
};
$("clear").onclick = () => {
  for (const id of [...textInputs, "launch"]) $(id).value = "";
  for (const input of $("event-types").querySelectorAll("input")) {
    input.checked = true;
    enabledTypes.add(input.value);
  }
  $("range-to").setCustomValidity("");
  preview();
  setWindow([null, null]);
};
range.bounds = liveBounds();
range.viewport = range.bounds;
syncControls();
setInterval(() => { if (range.live && !document.hidden && !drag) goLive(false); }, 15000);
