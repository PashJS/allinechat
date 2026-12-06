# Alline Chat

An end-to-end encrypted messenger, with Android, web, iOS and Windows clients
and a Node.js server. Its live version runs at [allinechat.com](https://allinechat.com).

| Folder | What it is |
|---|---|
| `app/` | Android app (Kotlin, Jetpack Compose) |
| `server/` | Server (TypeScript, Express, Socket.IO) and the web client in `server/public/web` |
| `ios/` | iOS app (SwiftUI), partial |
| `windows/` | Windows app (C++/Win32), partial |
| `liquidglass/` | The Liquid Glass UI library used by the Android app |
| `miniapps/`, `sdk/` | Mini Apps runtime and the developer SDK |

## Not included

This is a snapshot of the source without its history. Some files are left out
on purpose:

- Apple's fonts (SF Pro, SF Rounded, San Francisco, Apple Color Emoji), the
  SF Symbols icons drawn from them (the Android `ic_sf_*` drawables,
  `SFIcons.kt`, the developer portal's `sficons.js`) and the tools that cut
  them, which Apple does not allow to be redistributed. The Android and Windows
  builds expect the fonts under `app/src/main/res/font/` and
  `windows/AllineChat.Win32/assets/`.
- Signing keys, server credentials and deployment scripts.
- Rendered marketing videos and logs.

Addresses of the production server are replaced with `ORIGIN_SERVER_IP`.

## License

Source-available, not open source. You may read, run and modify the code and
share your changes, as long as you credit Alline Chat and keep the license. You
may not republish it, or a renamed or lightly changed copy, as your own project,
or use the Alline name and logo as your own. See [LICENSE](LICENSE).
