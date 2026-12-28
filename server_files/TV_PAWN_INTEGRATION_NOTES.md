# World TV (Object 19786) — Pawn Gamemode Integration Notes

Your gamemode script already spawns object `19786` via `/tv`. As requested, **no gamemode files were modified**. Share these notes with the AI that maintains your Pawn gamemode.

## 1. Server Plugin & UDP Port
- Load `cef-samp.so` (Linux) or `cef.dll` (Windows) from the `samp-cef-server-plugin-and-inc` build artifact in `server.cfg`.
- Include `#include <cef>` from `server_files/cef.inc`.
- Android clients automatically connect CEF to **UDP `server_port + 2`** (e.g. if SA-MP is `7777`, open UDP `7779` in your server firewall).

## 2. World TV Object Texture Name (Object 19786)
`samp-cef-android-port` renders a browser onto a 3D object by matching a substring of the RenderWare material texture name (`texture_name` in `cef_create_ext_browser`), then calling `cef_append_to_object(player_id, browser_id, object_id)`.

- Because this workspace does not contain your server's `gta3.img` / `samp.img` DFF binary for object `19786`, do **NOT** guess the internal TXD texture name.
- **Recommended guarantee**: after creating TV object `19786`, call `SetObjectMaterial(tvObj, <screen_mat_index>, 19341, "cj_tv", "tv_screen", 0);` (or apply a known TXD/texture from your server), then pass that exact `texture_name` to `cef_create_ext_browser(playerid, browserId, "tv_screen", "sampcef://assets/tv-test/index.html", 1)` and `cef_append_to_object(playerid, browserId, tvObj)`.
- `cef_create_ext_browser` accepts `sampcef://assets/tv-test/index.html` (bundled inside the APK!) OR any `https://` / `http://` video/website URL directly!
- Optional 3D TV distance audio: call `cef_set_audio_settings(playerid, browserId, 30.0, 4.0)`.

## 3. Admin Preview -> Send to TV Flow
1. When an admin types your preview command, call:
   - `cef_create_browser(adminid, 100, "sampcef://assets/tv-test/index.html?mode=preview", false, true);`
   - `cef_focus_browser(adminid, 100, true);`
2. When the admin taps **Send to TV (19786)** on screen, `tv-test/index.html` emits `cef.emit("tv:send", url)`.
3. Subscribe on the Pawn side via `cef_subscribe("tv:send", "OnAdminSendUrlToTv")` (and `tv:preview_close` to unfocus/destroy browser `100`), then call `cef_load_url(playerid, tvBrowserId, url)` for nearby/connected players!
