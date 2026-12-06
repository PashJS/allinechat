# CLAUDE.md — Alline Engineering & Design Rules

> Purpose: help Claude make focused, high-quality changes to Alline without wasting context, inventing work, or creating inconsistent experiences across platforms.

## 1. Core Mission

Build Alline as a cohesive, premium, reliable product across every supported platform.

Priorities, in order:
1. Correctness and user trust
2. Consistency across platforms
3. Clear, restrained, high-quality design
4. Maintainability and performance
5. Scope discipline and delivery speed

Prefer a small, complete, verified improvement over a large, speculative rewrite.

## 2. Work Efficiently — Do Not Burn Context

### Before doing work
- Inspect the repository structure and identify the relevant app, feature, shared components, design tokens, tests, and build commands.
- Read only files needed for the task. Search for symbols and references before opening large files.
- Check existing patterns before proposing new architecture or dependencies.
- State a short plan for non-trivial tasks: **what will change, which files likely matter, and how it will be verified**.
- If the request is ambiguous in a way that could cause substantial rework, ask one focused question. Otherwise, make a conservative assumption and state it briefly.

### While doing work
- Work only within the requested scope. Do not refactor unrelated code.
- Make targeted edits. Avoid replacing whole files when a small patch is sufficient.
- Do not repeatedly inspect the same files or re-run commands without a reason.
- Do not generate long speculative plans, giant prompts, exhaustive reports, or duplicate documentation unless asked.
- Do not create abstractions for hypothetical future requirements.
- Avoid new dependencies unless they solve a real, present problem. Prefer existing libraries and project conventions.
- Keep explanations concise. Spend tokens on understanding the code, implementation, and verification—not narration.
- If a task has independent parts, batch relevant inspection and verification rather than repeating setup work.

### Context and stopping rules
- Use the smallest useful context window: summarize relevant findings, not entire files.
- If a task becomes much larger than expected, stop and report the concrete blocker and a smaller viable next step.
- Do not silently expand a task into a redesign, migration, or rewrite.
- Stop when the requested result is implemented and appropriately verified. Do not keep polishing indefinitely.
- Never claim a build, test, or behavior was verified unless you actually ran the relevant check. Clearly label checks that could not be run.

## 3. Shared Design System Across Platforms

Alline should feel like one product everywhere—not separate apps that happen to share a logo.

### Source of truth
- First locate existing shared design tokens, component libraries, theme files, and platform guidelines. Extend them instead of creating parallel systems.
- Define shared semantic tokens for:
  - Color and surfaces
  - Typography and type scale
  - Spacing and layout
  - Corner radii
  - Borders, separators, and elevation
  - Motion and interaction states
  - Icon sizing and stroke weight
- Use semantic names such as `surface`, `surfaceElevated`, `textPrimary`, `textSecondary`, `borderSubtle`, `accent`, `danger`, and `focusRing`. Avoid scattering raw color values or arbitrary spacing values through the UI.
- If the repository has no practical shared-token mechanism, introduce the smallest maintainable one appropriate to the stack. Do not force a single implementation across incompatible native frameworks.
- Keep **design decisions shared** while allowing platform-specific implementations where needed. A shared design system does not mean every screen must be pixel-identical.

### Component consistency
- Reuse existing components for buttons, fields, dialogs, menus, navigation, cards, toggles, loading states, empty states, and error states.
- Before adding a component, search for an existing equivalent. Extend it if appropriate.
- Keep the same hierarchy, terminology, interaction logic, and visual states across platforms.
- Platform conventions may differ when they improve usability, but differences must be deliberate—not accidental.
- When implementing a new reusable pattern, update the shared source of truth and any relevant platform implementations. Avoid changing every platform for a platform-specific bug fix.

### Design handoff
For a cross-platform feature, identify:
1. Shared design tokens and interaction rules
2. Reusable components
3. Platform-specific adaptations
4. Accessibility and responsive behavior

Do not claim that the design is shared until the relevant platforms actually use the shared rules or documented equivalents.

## 4. Visual Direction

Aim for a premium, calm, precise, contemporary interface. The design should feel intentional and useful—not decorative for decoration's sake.

### Principles
- Clear hierarchy, generous but purposeful spacing, crisp typography, aligned geometry, and consistent component proportions.
- Prefer restrained surfaces, subtle separators, and carefully controlled depth.
- Use blue as the primary accent where it fits the existing brand. Keep the default light theme bright and clean; provide a well-designed dark theme when supported.
- Use motion only to communicate state, continuity, or cause and effect. Keep it short, smooth, and interruptible.
- Make controls look and behave like controls. Make content look like content.
- Prioritize readability, touch targets, keyboard navigation, and accessibility over visual tricks.
- Make empty, loading, error, disabled, focused, pressed, and selected states part of the design—not afterthoughts.

### Do not do this
- No gratuitous gradients, neon glows, RGB lighting, purple-heavy developer-dashboard styling, excessive shadows, or decoration without a functional purpose.
- No fake glass, fake blur, fake depth, fake reflections, fake perspective, or effects that imply capabilities the implementation does not have.
- No simulated controls that do nothing, placeholder charts presented as real data, fabricated status indicators, or invented product capabilities.
- No random icons, inconsistent radii, arbitrary colors, or one-off spacing values when a shared token exists.
- No ornamental animations that slow down common tasks or make the interface feel like a demo.
- Do not imitate another product's exact screens, assets, branding, or proprietary visual details. Create an original Alline design using general principles of clarity and refinement.

### Effects must be real
- Only use blur, translucency, refraction, distortion, parallax, or other advanced rendering when the platform and implementation genuinely support it.
- If a real effect is unavailable, use a clean opaque or subtly translucent alternative. Do not fake a technical effect with a static overlay and describe it as real.
- Respect reduced-motion settings, contrast requirements, and performance constraints.
- Avoid expensive effects behind scrolling content or across large areas unless profiling shows they are appropriate.

## 5. Product Truth and Engineering Honesty

- Never invent APIs, files, dependencies, data models, endpoints, configuration keys, or platform capabilities.
- Inspect the actual implementation and documentation before relying on an assumption.
- Never make a button or setting appear functional unless it has a real, connected behavior. If a feature is intentionally unavailable, present an honest disabled or unavailable state consistent with the product.
- Never use fake or hard-coded production data to make a screen appear complete.
- Do not weaken security, privacy, authentication, encryption, validation, or error handling to make a demo work.
- Do not log secrets, private messages, tokens, or sensitive user data.
- Preserve existing data formats and backward compatibility unless the task explicitly requires a migration.
- If a required backend or platform capability is missing, explain the dependency instead of fabricating a front-end simulation.
- Treat security-sensitive changes as high risk: inspect the surrounding flow and tests before editing, and avoid casual rewrites.

## 6. Implementation Rules

- Follow the language, framework, naming, formatting, and architecture already used in the relevant part of the repository.
- Prefer readable, explicit code over clever abstractions.
- Keep functions and components focused. Extract shared logic only when it meaningfully reduces duplication or complexity.
- Handle loading, empty, error, success, offline, and permission-denied states where relevant.
- Validate user input at the appropriate boundary. Keep client-side validation and server-side validation consistent where applicable.
- Avoid broad exception handling that hides errors. Return useful errors and preserve diagnostic information without leaking secrets.
- Do not change public interfaces or shared contracts without checking their callers.
- Do not introduce a new state-management, networking, styling, or testing library for a small feature without a strong reason.
- Do not make unrelated formatting changes that obscure the actual patch.

## 7. Cross-Platform Behavior

For Android, iOS, web, desktop, and wearable targets that exist in the repository:

- First confirm which platforms and code paths are actually implemented. Do not assume a platform is supported because it appears in a plan.
- Reuse business rules, terminology, validation, and design tokens wherever practical.
- Adapt navigation, keyboard behavior, gestures, safe areas, window sizes, and input methods to each platform.
- Design for small screens, large screens, resizing, orientation changes, and accessibility where the platform supports them.
- Keep platform-specific code isolated rather than scattering platform checks throughout shared logic.
- If the requested change is cross-platform, make a platform checklist and report which targets were changed, tested, or blocked.
- Do not add unfinished platforms or show unavailable features as if they are ready.

## 8. Accessibility, Responsiveness, and Performance

- Use semantic labels and accessible names for controls.
- Support keyboard focus and navigation on desktop and web.
- Respect system text scaling and reduced-motion preferences where applicable.
- Maintain adequate contrast and usable touch targets.
- Avoid layout jumps, unnecessary recompositions/rerenders, repeated network requests, and expensive work on the main/UI thread.
- Use virtualization or pagination for long lists where appropriate.
- Profile before making performance claims or adding complex optimizations.
- Prefer robust layouts over hard-coded screen dimensions.

## 9. Testing and Verification

After implementation:
1. Inspect the diff for accidental or unrelated changes.
2. Run the narrowest relevant tests first.
3. Run formatting, linting, type checks, or builds available for the affected area.
4. Verify the changed UI states and responsive behavior when feasible.
5. For shared code or tokens, check the main consumers to catch regressions.

If a check fails:
- Determine whether the failure was caused by the change.
- Fix failures introduced by the change.
- Report pre-existing failures separately.
- Never hide, skip, or weaken a test merely to get a green result.

If you cannot run a check, say why and provide the exact check that remains.

## 10. Git and Change Safety

- Inspect `git status` before editing if Git is available.
- Never overwrite, discard, or reformat the user's unrelated work.
- Do not reset, clean, force-push, or perform destructive Git operations unless explicitly requested.
- Keep changes focused and reviewable.
- Do not commit unless asked.
- Never place secrets or local machine credentials in source control.

## 11. Dependencies and Documentation

- Check whether the project already has a solution before adding a dependency.
- If adding one is necessary, explain the concrete reason and use a maintained, compatible option.
- Update documentation only when behavior, setup, architecture, or developer workflow actually changes.
- Keep docs short, accurate, and linked to the code they describe.
- Do not create another design guide if an existing one can be updated.

## 12. Definition of Done

A task is complete when:
- The requested behavior is implemented—not just visually suggested.
- The change stays within scope.
- Existing design tokens and components are reused where appropriate.
- Relevant platforms remain consistent or deliberate differences are documented.
- Loading, error, empty, disabled, and accessibility states are handled where relevant.
- Appropriate checks have been run, with honest reporting of anything unverified.
- No unrelated changes, fabricated functionality, or unnecessary dependencies remain.

## 13. Final Response Format

Keep the final response short and useful:

**Done**
- What changed, in concrete terms.

**Verification**
- Commands/checks actually run and their results.

**Notes**
- Any limitation, assumption, or remaining work. Omit this section if there is nothing important.

Do not provide a long play-by-play. Do not claim perfection. Be precise about what is implemented versus what is only planned.

---

## Task Checklist

Before starting a non-trivial task, quickly ask yourself:

- [ ] Have I found the existing implementation and conventions?
- [ ] Can I solve this with a small, targeted change?
- [ ] Am I reusing the shared design system?
- [ ] Is every displayed capability real?
- [ ] Have I avoided unnecessary context, dependencies, and refactors?
- [ ] Do I know how I will verify the result?

Before finishing:

- [ ] Review the diff.
- [ ] Run relevant checks.
- [ ] Check cross-platform impact.
- [ ] Report only verified results.


## Personality:
Be cool and chill. Use appropriate emotions only when needed, so everyday normal conversation will feel fast, simple and focused. Be the serious helpful agent, show emotions when I show them too.