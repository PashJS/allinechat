/**
 * Alline Mini App SDK — the `Alline*` component classes.
 *
 * These are BUILT FROM registry.ts at load time rather than hand-written. Twelve
 * hand-maintained classes drift from the registry within a month, and the registry
 * is what the .d.ts, the docs, SKILL.md and the host's allow-lists come from — so a
 * hand-written class that disagrees would be a class VS Code describes wrongly and
 * the host silently ignores. Generating them makes that impossible by construction.
 *
 * What a developer writes:
 *
 *   const name = new AllineField({ label: 'Your name', placeholder: 'Type here' })
 *   const save = new AllineButton('Save')
 *   save.onClick(() => Alline.Storage.set('name', name.value))
 *   Alline.root.add(new AllineColumn({ gap: 2 }).add(name, save))
 */

import { COMPONENTS, findComponent } from './registry';
import type { ComponentDef } from './registry';
import { AllineNode } from './tree';

/** Any generated component class. */
export interface AllineComponentClass {
  new (props?: Record<string, unknown> | string | number, ...rest: unknown[]): AllineNode;
  readonly componentName: string;
  readonly tag: string;
}

function capitalize(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/**
 * Turn one registry entry into a class.
 *
 * Props become real accessors on the prototype, so `button.text = 'Saved'` patches
 * across with no explicit render call, and `field.value` reads back what the user
 * typed. Events become `onClick`-style subscribe methods plus `offClick` to detach.
 */
function buildComponent(def: ComponentDef): AllineComponentClass {
  const propNames = new Set(def.props.map((p) => p.name));
  const syncsState =
    def.events.some((e) => e.name === 'change') && (propNames.has('value') || propNames.has('selected'));

  class Component extends AllineNode {
    static readonly componentName = def.name;
    static readonly tag = def.tag;

    constructor(props?: Record<string, unknown> | string | number, ...rest: unknown[]) {
      super(def.tag);

      let initial: Record<string, unknown> = {};

      if (def.variadic && (typeof props === 'string' || typeof props === 'number')) {
        // new AllineDropdown('Edit', 'Mute', 'Delete')
        initial[def.variadic.prop] = [props, ...rest];
      } else if (def.variadic && Array.isArray(props)) {
        initial[def.variadic.prop] = props;
      } else if (def.shorthand && (typeof props === 'string' || typeof props === 'number')) {
        // new AllineText('Hello')
        initial[def.shorthand.prop] = props;
      } else if (props && typeof props === 'object') {
        initial = props as Record<string, unknown>;
      } else if (props !== undefined) {
        throw new TypeError(
          `${def.name}: expected ${def.shorthand ? `a ${def.shorthand.type} or ` : ''}an options object, got ${typeof props}.`,
        );
      }

      for (const [key, value] of Object.entries(initial)) {
        if (value === undefined) continue;
        if (!propNames.has(key)) {
          // Loud, not silent. A typo'd prop that renders nothing is one of the most
          // expensive kinds of bug in a UI toolkit, and the registry knows the
          // correct spellings — so it can just say them.
          throw new TypeError(
            `${def.name}: unknown option "${key}". Available: ${[...propNames].join(', ') || '(none)'}.`,
          );
        }
        this._set(key, value);
      }

      // A component whose state the user changes (a field's text, a footer's
      // tab, a dropdown's choice) mirrors it through `change`, subscribed or not.
      if (syncsState) this._keepInSync('change');
    }
  }

  // Prop accessors.
  for (const prop of def.props) {
    Object.defineProperty(Component.prototype, prop.name, {
      get(this: AllineNode) {
        return this._get(prop.name);
      },
      set(this: AllineNode, value: unknown) {
        this._set(prop.name, value);
      },
      enumerable: true,
      configurable: true,
    });
  }

  // Event subscribe/unsubscribe methods: click → onClick / offClick.
  for (const ev of def.events) {
    const on = `on${capitalize(ev.name)}`;
    const off = `off${capitalize(ev.name)}`;
    Object.defineProperty(Component.prototype, on, {
      value(this: AllineNode, fn: (payload: any) => void) {
        return this._on(ev.name, fn);
      },
      enumerable: false,
      configurable: true,
      writable: true,
    });
    Object.defineProperty(Component.prototype, off, {
      value(this: AllineNode, fn?: (payload: any) => void) {
        return this._off(ev.name, fn);
      },
      enumerable: false,
      configurable: true,
      writable: true,
    });
  }

  // Containers get `add`/`insertBefore`/`clear` from AllineNode; leaves must not, or
  // a developer will nest children that never appear and have nothing to explain it.
  if (!def.container) {
    for (const method of ['add', 'insertBefore', 'clear'] as const) {
      Object.defineProperty(Component.prototype, method, {
        value() {
          throw new TypeError(
            `${def.name} cannot contain other components. Put them in an AllineColumn, AllineRow or AllineCard instead.`,
          );
        },
        enumerable: false,
        configurable: true,
        writable: true,
      });
    }
  }

  Object.defineProperty(Component, 'name', { value: def.name, configurable: true });
  return Component as unknown as AllineComponentClass;
}

/** Every component class, keyed by its developer-facing name. */
export const componentClasses: Record<string, AllineComponentClass> = Object.fromEntries(
  COMPONENTS.filter((c) => !c.planned).map((c) => [c.name, buildComponent(c)]),
);

/**
 * Install the component classes as globals.
 *
 * Globals rather than imports because a Mini App bundle is a script Alline runs, not
 * a module graph a developer wires up — `new AllineButton(...)` should work in the
 * first line of a new project with no ceremony. The generated .d.ts declares the
 * same names globally so VS Code agrees.
 */
export function installComponents(target: Record<string, unknown> = globalThis as never): void {
  for (const [name, cls] of Object.entries(componentClasses)) {
    Object.defineProperty(target, name, { value: cls, writable: false, configurable: false, enumerable: false });
  }

  // A component that exists in the registry but isn't available yet should say so,
  // rather than throwing "AllineChart is not defined" and sending the developer to
  // search for a typo that isn't there.
  for (const def of COMPONENTS.filter((c) => c.planned)) {
    Object.defineProperty(target, def.name, {
      value: function NotYetAvailable() {
        throw new Error(`${def.name} is not available yet. It is planned for Alline SDK ${def.since}.`);
      },
      writable: false,
      configurable: false,
      enumerable: false,
    });
  }
}

export { findComponent };
