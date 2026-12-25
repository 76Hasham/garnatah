# Garnatah for Windows

A small native Windows app for the Garnatah cloud drive. It's a window around https://garnatah.site using Microsoft Edge **WebView2**, so it always shows the current site. Built on **.NET Framework 4.8**, which is part of Windows 10 and 11, so users don't need to install any runtime.

**What it adds over a browser tab**

- Its own window, Start menu entry, taskbar icon and optional desktop shortcut
- Stays signed in (its own profile in `%LOCALAPPDATA%\Garnatah`) and remembers the window size and position
- Only one copy runs; starting it again brings the open window to the front
- Links to other sites open in the normal browser; nothing else can load inside the app
- A friendly "Can't reach Garnatah" page with a Try again button when offline
- **Over-the-air updates:** checks `https://garnatah.site/app/windows.json` at start, downloads the new installer, verifies its SHA-256, installs silently and restarts
- Window menu (right-click the title bar): Reload, Check for updates, About

**Installer:** Inno Setup. Per-user install into `%LOCALAPPDATA%\Programs\Garnatah`, no administrator prompt, with an uninstaller in Settings → Apps.

## Building (Windows)

One-time installs:
- .NET 8 SDK, x64: https://dotnet.microsoft.com/download/dotnet/8.0
- Inno Setup 6: https://jrsoftware.org/isdl.php

Then:

```powershell
powershell -ExecutionPolicy Bypass -File build-windows.ps1                              # build only
powershell -ExecutionPolicy Bypass -File build-windows.ps1 -Bump -Publish -Notes "..."   # new version, upload to the server
```

Output: `dist\Garnatah-Setup-<version>.exe`. Publishing needs `GARNATAH_SSH` set (same as the Android build).

The installer isn't code-signed, so Windows SmartScreen shows "Windows protected your PC" the first time. Users click **More info → Run anyway**.
