'use strict';
// The pickleball reporter. Pickleball adds it with --add-reporter, so the reporters in the
// project's playwright.config stay. It writes one JSON object per line to PKB_PW_EVENTS and
// never prints. Pickleball reads that file while the run is going and records nested steps.

const fs = require('node:fs');
const path = require('node:path');

const ANSI = /\u001b\[[0-9;]*m/g;

function clean(text) {
  return typeof text === 'string' ? text.replace(ANSI, '') : '';
}

function errorOf(error) {
  if (!error) return null;
  const location = error.location ? { file: error.location.file, line: error.location.line, column: error.location.column } : null;
  return { message: clean(error.message || error.value || ''), stack: clean(error.stack || ''), location };
}

function location(item) {
  const at = item && item.location;
  return at ? { file: at.file, line: at.line, column: at.column } : null;
}

class PickleballReporter {
  constructor(options) {
    this.file = (options && options.outputFile) || process.env.PKB_PW_EVENTS || '';
    this.attachDir = process.env.PKB_PW_ATTACH || '';
    this.stepIds = new WeakMap();
    this.nextStep = 0;
    this.nextBody = 0;
    this.tests = [];
  }

  printsToStdio() {
    return false;
  }

  write(event) {
    if (!this.file) return;
    try {
      fs.appendFileSync(this.file, JSON.stringify(event) + '\n', 'utf8');
    } catch (failure) {
      process.stderr.write('pickleball reporter: ' + failure.message + '\n');
    }
  }

  stepId(step) {
    if (!step) return null;
    let id = this.stepIds.get(step);
    if (!id) {
      id = 's' + (++this.nextStep);
      this.stepIds.set(step, id);
    }
    return id;
  }

  attachments(list) {
    const out = [];
    for (const attachment of list || []) {
      let file = attachment.path || '';
      if (!file && attachment.body && this.attachDir) {
        try {
          fs.mkdirSync(this.attachDir, { recursive: true });
          const safe = String(attachment.name || 'attachment').replace(/[^A-Za-z0-9._-]+/g, '_').slice(0, 60);
          file = path.join(this.attachDir, (++this.nextBody) + '-' + safe);
          fs.writeFileSync(file, attachment.body);
        } catch (failure) {
          file = '';
        }
      }
      out.push({ name: attachment.name || '', contentType: attachment.contentType || '', path: file });
    }
    return out;
  }

  onBegin(config, suite) {
    const tests = suite.allTests();
    this.tests = tests;
    this.write({
      e: 'begin',
      version: config.version,
      rootDir: config.rootDir,
      configFile: config.configFile || '',
      workers: config.workers,
      globalTimeout: config.globalTimeout || 0,
      failOnFlakyTests: !!config.failOnFlakyTests,
      reporter: (config.reporter || []).map((entry) => ({
        name: typeof entry[0] === 'string' ? entry[0] : '',
        outputFolder: entry[1] && typeof entry[1].outputFolder === 'string' ? entry[1].outputFolder : '',
      })),
      projects: (config.projects || []).map((project) => ({ name: project.name, timeout: project.timeout, retries: project.retries, testDir: project.testDir })),
      tests: tests.map((test) => {
        const titles = test.titlePath();
        const project = test.parent && test.parent.project ? test.parent.project() : null;
        return {
          id: test.id,
          project: project ? project.name : '',
          file: test.location.file,
          line: test.location.line,
          column: test.location.column,
          titles: titles.slice(3),
          title: test.title,
          tags: test.tags || [],
          expectedStatus: test.expectedStatus,
          annotations: (test.annotations || []).map((note) => ({ type: note.type, description: note.description || '' })),
          retries: test.retries,
          timeout: test.timeout,
        };
      }),
    });
  }

  onTestBegin(test, result) {
    this.write({ e: 'testBegin', test: test.id, retry: result.retry, worker: result.workerIndex, start: result.startTime.toISOString() });
  }

  onStepBegin(test, result, step) {
    this.write({
      e: 'stepBegin', test: test.id, retry: result.retry, step: this.stepId(step), parent: this.stepId(step.parent),
      category: step.category, title: clean(step.title), location: location(step), start: step.startTime.toISOString(),
    });
  }

  onStepEnd(test, result, step) {
    this.write({
      e: 'stepEnd', test: test.id, retry: result.retry, step: this.stepId(step), duration: step.duration,
      error: errorOf(step.error), attachments: this.attachments(step.attachments),
    });
  }

  onTestEnd(test, result) {
    this.write({
      e: 'testEnd', test: test.id, retry: result.retry, status: result.status, expectedStatus: test.expectedStatus,
      outcome: test.outcome(), duration: result.duration,
      errors: (result.errors || []).map(errorOf),
      attachments: this.attachments(result.attachments),
      annotations: (result.annotations || test.annotations || []).map((note) => ({ type: note.type, description: note.description || '' })),
    });
  }

  onStdOut(chunk, test, result) {
    this.write({ e: 'stdout', test: test ? test.id : null, retry: result ? result.retry : null, text: clean(String(chunk)) });
  }

  onStdErr(chunk, test, result) {
    this.write({ e: 'stderr', test: test ? test.id : null, retry: result ? result.retry : null, text: clean(String(chunk)) });
  }

  onError(error) {
    this.write({ e: 'error', error: errorOf(error) });
  }

  onEnd(result) {
    const outcomes = this.tests.map((test) => ({ test: test.id, outcome: test.outcome() }));
    this.write({ e: 'end', status: result.status, duration: result.duration, outcomes });
  }

  onExit() {
    this.write({ e: 'exit' });
  }
}

module.exports = PickleballReporter;
