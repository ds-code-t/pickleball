const {readFileSync} = require("node:fs");
const {runInNewContext} = require("node:vm");
const {test} = require("node:test");
const assert = require("node:assert/strict");

const script = readFileSync("src/main/resources/tools/dscode/store/dashboard/timeline.js", "utf8");
const model = script.slice(0, script.indexOf("const runsById"));
const {HOUR, liveRange, axisScale, intersects, runInterval, eventVisible, styleFor, eventType, indexEvents, firstVisible} =
  runInNewContext(model + "\n({HOUR, liveRange, axisScale, intersects, runInterval, eventVisible, styleFor, eventType, indexEvents, firstVisible})");

test("live uses an hour and adapts to the requested number of retained runs", () => {
  const now = HOUR * 10;
  const starts = [HOUR, HOUR * 8, HOUR * 9.5, now + HOUR];
  assert.deepEqual([...liveRange(now, starts, false, 3)], [now - HOUR, now]);
  assert.deepEqual([...liveRange(now, starts, true, 2)], [HOUR * 8, now]);
  assert.deepEqual([...liveRange(now, [], true, 20)], [now - HOUR, now]);
  assert.deepEqual([...liveRange(now, starts, true, 1)], [now - HOUR, now]);
});

test("scale round-trips the brush fraction and expands the recent half", () => {
  const bounds = [0, 10 * HOUR];
  for (const adaptive of [false, true]) {
    const scale = axisScale(bounds, adaptive);
    for (const position of [0, .1, .5, .9, 1]) {
      assert.ok(Math.abs(scale.x(scale.at(position)) - position) < 1e-10);
    }
  }
  const log = axisScale(bounds, true);
  assert.ok(log.x(9 * HOUR) - log.x(8 * HOUR) > log.x(HOUR));
});

test("finished runs intersect by duration while running and unfinished runs are points", () => {
  const run = {startedAt:"2026-01-01T00:00:00Z", finishedAt:"2026-01-01T00:01:00Z", status:"FAILED"};
  const [start, end] = runInterval(run);
  assert.equal(end - start, 60000);
  assert.equal(intersects(start, end, [end, end + 1]), true);
  assert.equal(intersects(start, end, [end + 1, null]), false);
  assert.deepEqual([...runInterval({...run, status:"RUNNING"})], [start, start]);
  assert.deepEqual([...runInterval({...run, finishedAt:""})], [start, start]);
  assert.deepEqual([...runInterval({...run, finishedAt:"invalid"})], [start, start]);
});

test("event types compose with run selection and the shared bounds", () => {
  const ids = new Set(["kept"]);
  const enabled = new Set(["log"]);
  const event = {runId:"kept", type:eventType.artifact, start:50, end:50};
  assert.equal(eventVisible(event, ids, enabled, [50, 60]), true);
  assert.equal(eventVisible(event, ids, enabled, [51, 60]), false);
  assert.equal(eventVisible({...event, type:eventType.step}, ids, enabled, [50, 60]), false);
  assert.equal(eventVisible({...event, runId:"excluded"}, ids, enabled, [50, 60]), false);
});

test("the viewport index skips old points and keeps tails that reach the window", () => {
  const {ends} = indexEvents([{end:10}, {end:100}, {end:30}]);
  assert.equal(firstVisible(ends, 100), 1);
  assert.equal(firstVisible(ends, 101), 3);
});

test("all statuses have visible labels and distinct accessible styles", () => {
  const statuses = ["PASSED", "FAILED", "RUNNING", "SKIPPED", "PENDING", "UNDEFINED", "unknown"];
  const styles = statuses.map(styleFor);
  assert.equal(new Set(styles.map(style => style.icon)).size, statuses.length);
  assert.equal(new Set(styles.map(style => style.light)).size, statuses.length);
  for (const style of styles) assert.ok(style.label && style.ink);
  assert.equal(styleFor("failure"), styleFor("failed"));
  assert.equal(styleFor("__proto__"), styleFor("unknown"));
});

test("two touch contacts zoom around their moving midpoint and cancel cleanly", () => {
  const {bindPinch, zoomBounds} = runInNewContext(model + "\n({bindPinch, zoomBounds})");
  const surface = new EventTarget();
  const updates = [];
  const captured = [];
  surface.setPointerCapture = id => captured.push(id);
  const send = (type, id, x, y = 0, pointerType = "touch") =>
    surface.dispatchEvent(Object.assign(new Event(type), {pointerType, pointerId:id, clientX:x, clientY:y}));
  bindPinch(surface, point => point.clientX / 100, (start, end, factor) => updates.push([start, end, factor]));
  send("pointerdown", 1, 30);
  send("pointermove", 1, 25);
  assert.equal(updates.length, 0);
  send("pointerdown", 2, 65);
  send("pointerdown", 3, 90, 0, "mouse");
  send("pointermove", 2, 85, Math.sqrt(2800));
  assert.deepEqual(captured, [1, 2]);
  assert.deepEqual(updates, [[.45, .55, .5]]);
  send("pointercancel", 2, 85);
  send("pointermove", 1, 10);
  assert.equal(updates.length, 1);

  for (const adaptive of [false, true]) {
    const basis = [0, 10 * HOUR];
    const bounds = zoomBounds(basis, adaptive, .5, .45, .55);
    assert.equal(bounds[1] - bounds[0], 5 * HOUR);
    assert.ok(Math.abs(axisScale(bounds, adaptive).at(.55) - axisScale(basis, adaptive).at(.45)) < 1);
    const minimum = zoomBounds(basis, adaptive, 0, .5, .5);
    assert.equal(minimum[1] - minimum[0], 1000);
  }
});

test("recorded log classes use the timeline status palette", () => {
  const {logPresentation} = runInNewContext(model + "\n({logPresentation})");
  for (const [status, expected] of [["FAIL", "Failed"], ["RUN", "Running"], ["SKIP", "Skipped"], ["PASS", "Passed"]]) {
    const log = logPresentation(status);
    assert.equal(log.className, "status-" + log.style.label.toLowerCase());
    assert.equal(log.style.ink, styleFor(log.style.label).ink);
    assert.equal(log.label, expected);
  }
  assert.equal(logPresentation("").label, "Recorded");
  assert.equal(logPresentation("").className, "status-other");
});

test("launch aggregates span different runs and use the shared status palette", () => {
  const {launchGroups, styleFor} = runInNewContext(model + "\n({launchGroups, styleFor})");
  const rows = [
    {launchId:"batch", launchName:"@batch", runId:"one", status:"PASSED", start:10, end:40},
    {launchId:"batch", launchName:"@batch", runId:"two", status:"FAILED", start:15, end:50},
    {launchId:"batch", launchName:"@batch", runId:"two", status:"SKIPPED", start:20, end:30},
    {launchId:"ungrouped", launchName:"Ungrouped", runId:"one", status:"RUNNING", start:70, end:70}
  ];
  const [batch] = launchGroups(rows.filter(row => row.launchId === "batch"));
  assert.deepEqual([...batch.runs], ["one", "two"]);
  assert.deepEqual([batch.name, batch.count, batch.passed, batch.failed, batch.skipped, batch.duration],
    ["@batch", 3, 1, 1, 1, 40]);
  assert.equal(styleFor(batch.status), styleFor("FAILED"));
  const [legacy] = launchGroups(rows);
  assert.equal(legacy.id, "ungrouped");
  assert.equal(styleFor(legacy.status), styleFor("RUNNING"));
});
