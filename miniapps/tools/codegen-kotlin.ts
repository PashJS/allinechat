/**
 * Alline Mini Apps — Kotlin codegen.
 *
 * Emits `MiniAppRegistry.kt` from `registry.ts`. Going native multiplies the cost of
 * drift: "which props does a button have" now has to be true in TypeScript, Kotlin,
 * Swift and C++ at once, and the copy that silently disagrees is the one that drops a
 * prop on the floor and leaves a developer staring at a button that ignores `loading`.
 *
 * So no hand-editing. Run `npm run codegen` after touching the registry.
 *
 *   registry.ts ──▶ MiniAppRegistry.kt   (Android)
 *               ──▶ …Swift / C++ later, same shape
 */

import { APIS, COMPONENTS, ICONS, PERMISSIONS, SDK_VERSION } from '../sdk/src/registry';

// Declared locally rather than pulling @types/node into a browser-targeted project.
declare const process: { argv: string[]; exit(code: number): never; cwd(): string };
declare const require: ((id: string) => any) & { main?: unknown };

const q = (s: string) => JSON.stringify(s);

function kotlinSet(values: string[]): string {
  return values.length ? `setOf(${values.map(q).join(', ')})` : 'emptySet()';
}

export function generateKotlin(): string {
  const live = APIS.filter((a) => !a.planned);
  const components = COMPONENTS.filter((c) => !c.planned);

  const apiPerms = live
    .map((a) => `        ${q(a.name)} to ${a.permission ? q(a.permission) : 'null'},`)
    .join('\n');

  const permInfo = Object.entries(PERMISSIONS)
    .map(
      ([id, p]) =>
        `        ${q(id)} to PermissionInfo(\n` +
        `            title = ${q(p.title)},\n` +
        `            prompt = ${q(p.prompt)},\n` +
        `            detail = ${q(p.detail)}\n` +
        `        ),`,
    )
    .join('\n');

  const props = components
    .map((c) => `        ${q(c.tag)} to ${kotlinSet(c.props.map((p) => p.name))},`)
    .join('\n');

  const events = components
    .map((c) => `        ${q(c.tag)} to ${kotlinSet(c.events.map((e) => e.name))},`)
    .join('\n');

  const pascal = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);
  const icons = Object.entries(ICONS)
    .map(([name, symbol]) => `        ${q(name)} to SFIcons.${pascal(symbol)},`)
    .join('\n');

  return `package com.alline.chat.miniapp

import androidx.compose.ui.graphics.vector.ImageVector
import com.alline.chat.SFIcons

/**
 * GENERATED FILE — DO NOT EDIT.
 *
 * Produced from miniapps/sdk/src/registry.ts by miniapps/tools/codegen-kotlin.ts.
 * Run \`npm run codegen\` in miniapps/ after changing the registry.
 *
 * This is the Android half of the Mini App contract: which APIs exist, what each one
 * requires, which components can be drawn and what they accept. The renderer and the
 * permission checks read from here, so Kotlin and TypeScript cannot disagree about
 * the surface a Mini App is allowed to use.
 */
object MiniAppRegistry {

    /** SDK version this build renders. A bundle with a different MAJOR is refused. */
    const val SDK_VERSION = ${q(SDK_VERSION)}

    /** User-facing copy for a permission prompt. Alline draws it; the app never can. */
    data class PermissionInfo(val title: String, val prompt: String, val detail: String)

    val PERMISSIONS: Map<String, PermissionInfo> = mapOf(
${permInfo}
    )

    /**
     * Every callable API → the permission it needs, or null for none.
     *
     * An API absent from this map DOES NOT EXIST and must be rejected outright —
     * never treat a missing entry as "no permission required".
     */
    val API_PERMISSIONS: Map<String, String?> = mapOf(
${apiPerms}
    )

    /** Component tags the renderer may instantiate. Anything else is a tampered or
     *  version-mismatched bundle, and the whole patch batch is rejected. */
    val TAGS: Set<String> = ${kotlinSet(components.map((c) => c.tag))}

    /** Tags that accept children. */
    val CONTAINERS: Set<String> = ${kotlinSet(components.filter((c) => c.container).map((c) => c.tag))}

    /** Props each tag accepts. Anything else is dropped rather than drawn. */
    val PROPS: Map<String, Set<String>> = mapOf(
${props}
    )

    /** Events each tag can raise. */
    val EVENTS: Map<String, Set<String>> = mapOf(
${events}
    )

    /** Icon names a Mini App may use → the SF Symbol drawn for each. Lazy: the
     *  vectors are only built once a Mini App actually shows an icon. */
    val ICONS: Map<String, ImageVector> by lazy {
        mapOf(
${icons}
        )
    }

    fun isContainer(tag: String): Boolean = tag in CONTAINERS
    fun allowsProp(tag: String, name: String): Boolean = PROPS[tag]?.contains(name) == true
    fun hasEvent(tag: String, event: String): Boolean = EVENTS[tag]?.contains(event) == true

    /** True when the API exists in this SDK version. */
    fun exists(api: String): Boolean = API_PERMISSIONS.containsKey(api)

    /** The permission [api] needs, or null when it needs none. Call [exists] first —
     *  a null here means "no permission", not "unknown API". */
    fun permissionFor(api: String): String? = API_PERMISSIONS[api]
}
`;
}

// ─── CLI ─────────────────────────────────────────────────────────────────────

if (typeof require !== 'undefined' && require.main === (module as unknown as { main?: unknown })) {
  const fs = require('fs');
  const path = require('path');
  const out = path.resolve(
    __dirname,
    '../../app/src/main/java/com/alline/chat/miniapp/MiniAppRegistry.kt',
  );
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, generateKotlin(), 'utf8');
  console.log(`wrote ${path.relative(process.cwd(), out)}`);
}

declare const module: unknown;
declare const __dirname: string;
