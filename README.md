# NUDGE

NUDGE is a lightweight Android floating Assistant Menu (One UI-style quick access) built with Kotlin and classic Android Views.

It shows a floating button or edge handle that opens a quick-action popup. The popup stays open after actions (so you can tap multiple tiles) and closes only when you tap outside or toggle the handle.

## Features

- Floating button or edge handle (user selectable)
- Edge handle stays in edge mode in landscape too
- Draggable floating/edge handle position (saved)
- 3x3 quick-action popup (9 tiles per page) with swipe pagination
- Popup opens at page 1 and keeps a fixed size
- Tile order is customizable (drag and drop in app)
- Tile visibility customizable (tap tile in app to show/hide)
- Modern single-page app UI (dark/light theme controlled from app)
- Popup/button/edge appearance controls:
  - background opacity
  - background theme (dark/light)
  - icon color (multiple colors)
  - popup size

### Available tiles

- Back
- Home
- Recents
- Notifications
- Quick settings
- Volume (slider popup)
- Sound mode (tap to cycle: General -> Vibrate -> Mute)
- Brightness (slider popup)
- Rotation lock / Auto-rotate
- Screenshot
- Power menu
- Lock screen
- Magnifier
- Assistant menu settings

## Permissions

NUDGE uses only the permissions needed for the features above:

- **Accessibility Service** (required): shows the overlay and performs global actions (Back/Home/Recents/Power/Lock/Notifications/Quick settings/Screenshot/Magnifier).
- **Modify system settings** (`WRITE_SETTINGS`, optional): needed for Brightness slider and Auto-rotate toggle.
- **Notification policy access** (`ACCESS_NOTIFICATION_POLICY`, optional but recommended): required by Android for the Sound tile's Mute mode. Without it, General ↔ Vibrate works, but tapping Mute opens Do Not Disturb access settings instead of faking a mute that would get stuck in Vibrate.

The app shows a permission prompt on launch when required accessibility permission is missing, and lists Do Not Disturb access in its permission card until granted.

## Build

### Requirements

- Android SDK (API 35 / Android 15 platform)
- JDK 17
- Gradle wrapper (included)

### Commands

```bash
# Build debug APK
./gradlew :app:assembleDebug

# Run unit tests
./gradlew :app:testDebugUnitTest
```

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Install (ADB)

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If you are reinstalling on a device with another accessibility menu service (example: Motorola), preserve it when re-enabling NUDGE:

```bash
adb shell settings put secure enabled_accessibility_services "com.android.systemui.accessibility.accessibilitymenu/.AccessibilityMenuService:com.example.assistantmenu/.AssistantService"
adb shell settings put secure accessibility_enabled 0
adb shell settings put secure accessibility_enabled 1
```

## Device Verification Script

A device smoke-test script is included:

```bash
./verify-on-device.sh
```

Optional environment variables:

- `ADB_SERIAL` (default `ZN5224DS33`)
- `LAUNCH_COMPONENT` (default `com.duckduckgo.mobile.android/com.duckduckgo.app.launch.LaunchBridgeActivity`)

The script checks overlay visibility, popup behavior, tile actions, swipe pagination, sound mode cycling, and landscape behavior.

## Project Structure

- `app/src/main/java/com/example/assistantmenu/` - Kotlin source (service, overlay controller, settings UI, prefs)
- `app/src/main/res/layout/` - app UI layout
- `app/src/main/res/drawable/` - icons and UI drawables
- `app/src/main/res/xml/accessibility_service_config.xml` - accessibility service config
- `verify-on-device.sh` - adb-based smoke test

## Notes

- Sound mode behavior can vary by OEM/Android build (especially silent/DND restrictions).
- Screenshot/global actions depend on accessibility service being enabled and granted by the system.
