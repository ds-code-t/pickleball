// Loaded with node --import by pickleball. A bare import of a package pickleball ships
// (@playwright/test, playwright, playwright-core, @pickleball/playwright) resolves from the
// shipped tree when the project does not have it. Other specifiers are untouched.
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const SHIPPED = ['@playwright/test', 'playwright', 'playwright-core', '@pickleball/playwright'];
const root = process.env.PKB_PW_ROOT;
const parent = root ? pathToFileURL(path.join(root, 'package.json')).href : '';

function shipped(specifier) {
  return SHIPPED.some((name) => specifier === name || specifier.startsWith(name + '/'));
}

if (parent) {
  registerHooks({
    resolve(specifier, context, nextResolve) {
      try {
        return nextResolve(specifier, context);
      } catch (failure) {
        if (!shipped(specifier)) throw failure;
        return nextResolve(specifier, { ...context, parentURL: parent });
      }
    },
  });
}
