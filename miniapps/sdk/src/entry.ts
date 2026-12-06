/**
 * Alline Mini App SDK — the bundle entry point injected into the sandbox.
 *
 * Runs before the Mini App's own code, so `Alline` and the `Alline*` classes already
 * exist by the developer's first line. Nothing is exported: this bundle is a script
 * Alline runs, not a module a developer imports.
 */

import { startInFrame } from './guest';

startInFrame();
