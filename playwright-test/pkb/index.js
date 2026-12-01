'use strict';
// Pickleball fixtures for Playwright Test. Import test and expect from here instead of
// @playwright/test to get pkbPage, pkbContext, pkbVars, and pkb.step. Plain @playwright/test
// specs still run; they just do not see these fixtures.

const fs = require('node:fs');
// The runner's own @playwright/test. Two copies cannot load in one run, so a project that has its own
// 1.65.1 copy and pickleball's shipped copy both point here.
const base = require(process.env.PKB_PW_TEST_MODULE || '@playwright/test');

const NO_ENDPOINT = 'error: pkbPage and pkbContext need the pickleball browser, and no CDP endpoint was passed\n'
  + 'fix: run these tests from a pickleball step while a pickleball Chrome is open, or set pkb_cdp_endpoint';
const NO_BRIDGE = 'error: pkb.step needs the pickleball step that started this run\n'
  + 'fix: start the tests with a pickleball step such as: When I run playwright tests <path>';

function readVars() {
  try {
    if (process.env.PKB_VARS_FILE) return JSON.parse(fs.readFileSync(process.env.PKB_VARS_FILE, 'utf8')) || {};
    if (process.env.PKB_VARS) return JSON.parse(process.env.PKB_VARS) || {};
  } catch (failure) {
    process.stderr.write('pickleball: PKB_VARS is not JSON: ' + failure.message + '\n');
  }
  return {};
}

const vars = Object.freeze(readVars());
const endpoint = process.env.PKB_CDP_ENDPOINT || '';
const owned = process.env.PKB_BROWSER_OWNED === '1';

function guard(browser) {
  // The browser belongs to the pickleball scenario. Closing it would end the Java steps that
  // run after this one, so close() only disconnects this worker.
  browser.close = async () => {
    process.stderr.write('pickleball: browser.close() was not sent; this browser belongs to the pickleball scenario. '
      + 'Close the contexts or pages you created instead.\n');
  };
  return browser;
}

const CHROMIUM_CHANNEL = /^(chromium|chrome|msedge)(-|$)/;
const OTHER_BINARY = /firefox|webkit|safari|playwright\.(exe|sh|cmd)$/i;

// The shared browser is pickleball's Chrome. A project that asks for another browser would run on that
// Chrome and report a result under the wrong label, so it fails before connecting.
function refuseOtherBrowser(project, browserName, channel, launchOptions) {
  const options = launchOptions || {};
  let asked = '';
  if (browserName && browserName !== 'chromium') asked = "browserName '" + browserName + "'";
  for (const value of [channel, options.channel]) {
    if (!asked && value && !CHROMIUM_CHANNEL.test(value)) asked = "channel '" + value + "'";
  }
  const executable = String(options.executablePath || '').split(/[\\/]/).pop();
  if (!asked && OTHER_BINARY.test(executable)) asked = "executablePath '" + options.executablePath + "'";
  if (!asked) return;
  throw new Error("error: playwright project '" + project + "' asks for " + asked
    + ', but this run shares the pickleball Chrome over CDP, so its tests would run on that Chrome\n'
    + 'fix: select a chromium or chrome project (in project <name>), or run this project in a scenario '
    + 'with no open pickleball browser and no pkb_cdp_endpoint');
}

const fixtures = {
  pkbVars: [async ({}, use) => { await use(vars); }, { scope: 'worker' }],
  pkbCdpEndpoint: [async ({}, use) => { await use(endpoint); }, { scope: 'worker' }],
  pkbBrowser: [async ({ playwright, browserName, channel, launchOptions }, use, workerInfo) => {
    if (!endpoint) throw new Error(NO_ENDPOINT);
    refuseOtherBrowser(workerInfo.project.name, browserName, channel, launchOptions);
    const browser = await playwright.chromium.connectOverCDP(endpoint);
    if (owned) guard(browser);
    await use(browser);
    // The CDP connection ends with this worker. The browser keeps running.
  }, { scope: 'worker', timeout: 0 }],
  pkbContext: async ({ pkbBrowser }, use) => {
    const contexts = pkbBrowser.contexts();
    const context = contexts.length ? contexts[0] : await pkbBrowser.newContext();
    await use(context);
  },
  pkbPage: async ({ pkbContext }, use) => {
    const open = pkbContext.pages().filter((page) => !page.isClosed());
    const page = open.length ? open[0] : await pkbContext.newPage();
    await use(page);
  },
};

if (endpoint) {
  // Mid-scenario: Playwright's own browser, context, and page fixtures use the pickleball browser
  // too. A new context is made in that browser for each test and closed after it.
  fixtures.browser = [async ({ pkbBrowser }, use) => { await use(pkbBrowser); }, { scope: 'worker', timeout: 0 }];
}

const test = base.test.extend(fixtures);

async function call(text, argument) {
  const url = process.env.PKB_BRIDGE_URL;
  if (!url) throw new Error(NO_BRIDGE);
  const response = await fetch(url + '/step', {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-pkb-token': process.env.PKB_BRIDGE_TOKEN || '' },
    body: JSON.stringify({ text: String(text), argument: argument == null ? '' : String(argument) }),
  });
  const body = await response.json();
  if (!response.ok || body.status !== 'PASSED') {
    throw new Error(body.error || ('pickleball step ' + (body.status || response.status) + ': ' + text));
  }
  return body.value;
}

const pkb = Object.freeze({
  vars,
  endpoint,
  /** Runs one pickleball step in the scenario that started this run and waits for it. */
  async step(text, argument) {
    let inTest = true;
    try {
      base.test.info();
    } catch (failure) {
      inTest = false;
    }
    if (!inTest) return call(text, argument);
    return base.test.step('pkb.step ' + text, () => call(text, argument));
  },
});

module.exports = { ...base, test, pkb, default: test };
