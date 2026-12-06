# Changelog

## 0.5.0

- **LIVE preview compiles.** The entry point goes through the same bundler the
  publishing toolchain uses, so imports, multiple files and TypeScript work.
  Compile errors name the file, line and column instead of leaving a blank panel.
- **The runtime stays current.** The SDK and runtime are fetched from the server
  and cached, so a newly shipped API works in preview without reinstalling the
  extension. The bundled copies remain the offline fallback.
- **Losing your connection no longer revokes LIVE preview.** A failed entitlement
  check used to be recorded as "not subscribed"; only a real answer counts now,
  and the offline screen keeps the tools that work without a network.

## 0.4.0

- **Add my mini-app to my chatlists.** Push the Mini App in your workspace to
  your own Alline account, where it appears with a **Debug** badge. Every save
  updates it live on every device you are signed in on.

## 0.3.0

- Alline Chat embedded in the panel, with a layout that works at sidebar width.
- Sign-in straight from your user ID, with the session visible and revocable in
  Alline's Active Sessions.

## 0.2.0

- LIVE preview: the Mini App runs on Alline's real runtime beside your code,
  relaunching on every save, with a bridge log of API calls and permissions.

## 0.1.0

- First release: connect your account, add `ALLINE_SKILL.md`, browse the docs.
