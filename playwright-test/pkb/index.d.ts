import type { TestType, PlaywrightTestArgs, PlaywrightTestOptions, PlaywrightWorkerArgs, PlaywrightWorkerOptions, Browser, BrowserContext, Page } from '@playwright/test';
export * from '@playwright/test';

export interface PickleballTestFixtures {
  /** The page already open in the pickleball browser, or a new page in its first context. Not closed after the test. */
  pkbPage: Page;
  /** The first context of the pickleball browser. Not closed after the test. */
  pkbContext: BrowserContext;
}

export interface PickleballWorkerFixtures {
  /** Values passed by the pickleball step (PKB_VARS). */
  pkbVars: Readonly<Record<string, unknown>>;
  /** The CDP endpoint of the pickleball browser, or an empty string. */
  pkbCdpEndpoint: string;
  /** The pickleball browser over connectOverCDP. Never closed by pickleball. */
  pkbBrowser: Browser;
}

export declare const test: TestType<PlaywrightTestArgs & PlaywrightTestOptions & PickleballTestFixtures, PlaywrightWorkerArgs & PlaywrightWorkerOptions & PickleballWorkerFixtures>;
export declare const pkb: {
  readonly vars: Readonly<Record<string, unknown>>;
  readonly endpoint: string;
  /** Runs one pickleball step in the scenario that started this run and waits for it. */
  step(text: string, argument?: string): Promise<unknown>;
};
export default test;
