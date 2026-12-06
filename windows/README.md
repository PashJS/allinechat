# Alline Chat — Windows (native C++ / WinUI 3)

A fully native Windows client — **not** a web wrapper. C++ throughout: a
dependency-light **core library** (networking, crypto, realtime) with a
**WinUI 3** (Windows App SDK) UI on top. It speaks the exact same backend
protocol as the Android / iOS / web clients, including end-to-end encryption,
so it interoperates with them message-for-message.

## Layout

```
windows/
  core/                     native core (no WinUI dependency — builds today)
    include/alline/         public headers (http, api, models, crypto*, socket*)
    src/                    implementations (WinHTTP, api, …)
    tests/                  smoke.cpp — end-to-end toolchain proof
    third_party/nlohmann/   vendored json.hpp (MIT)
  build/                    build output (gitignored)
  build-core.ps1            compile + run the core smoke test with MSVC
  AllineChat/               WinUI 3 app project (added in Phase 4)
```

## Roadmap

| Phase | Deliverable | Status |
|------:|-------------|--------|
| 1 | Native core: WinHTTP REST client, JSON, login/register/me, models | ✅ **done & proven** (smoke test green) |
| 2 | E2E crypto core (OpenSSL): RSA-2048 keygen, SPKI, PKCS#1v1.5 sign, `[E2E2]` AES-256-GCM + RSA-OAEP(SHA-256/MGF1-SHA-1); interop-tested vs web | ⏳ next |
| 3 | Socket.IO C++ client — realtime send/receive | ⏳ |
| 4 | WinUI 3 UI shell — login, chat list, chat view, settings | ⛔ needs workloads installed |
| 5 | Media (images/files), notifications, tray, single-instance | ⏳ |
| 6 | Calls (WebRTC — heaviest) | ⏳ |
| 7 | Packaging → signed `.exe` / MSIX + auto-update | ⏳ |

### Why the E2E detail matters
The wire format (see `server/public/web/e2e.js`) uses **RSA-OAEP with OAEP-hash
= SHA-256 but MGF1 = SHA-1**. Windows' built-in CNG can't set those two hashes
independently (the same limitation that forced the web app off WebCrypto onto
node-forge), so the crypto core uses **OpenSSL**, which can. That's Phase 2's
one external dependency (pulled via vcpkg).

## Prerequisites

Already present on the dev machine: MSVC C++ toolset (Build Tools 2022),
Windows SDK 10.0.26100 — enough to build the **core**.

For the **WinUI 3 UI** (Phase 4+), add to **Visual Studio 2026 Community** via
the Visual Studio Installer → *Modify*:

1. **Workloads** tab → check **Desktop development with C++**.
2. Still in that workload's **Installation details** (right pane) →
   **Optional** → check **Windows App SDK C++ Templates**
   (this also brings in the Windows App SDK itself).
3. Install / Modify.

CLI equivalent (run elevated):

```powershell
& "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vs_installer.exe" `
  modify --installPath "C:\Program Files\Microsoft Visual Studio\18\Community" `
  --add Microsoft.VisualStudio.Workload.NativeDesktop `
  --add Microsoft.VisualStudio.ComponentGroup.WindowsAppSDK.Cpp `
  --includeRecommended --norestart
```

## Open in Visual Studio

Open **`windows/AllineChat.sln`** in Visual Studio 2026. It contains:
- **AllineCore** — the native core static library
- **AllineCore.Smoke** — the console smoke test (set as startup → F5 to run)

The WinUI 3 app project (`AllineChat.App`) is added to this same solution in
Phase 4.

## Build & run the core (command line)

```powershell
windows\build-core.ps1
```

Compiles `core/` + `tests/smoke.cpp` with MSVC and runs the smoke test, which
hits the live server (`GET /version`, a bogus `POST /login`) to prove the whole
stack — compiler, WinHTTP/TLS, JSON — works. Expected: `SMOKE OK`, exit 0.
