# Assistant Menu Clone (Kotlin)

A look-alike of Samsung One UI's **Assistant Menu**, implemented as a normal third-party Android app.

## What it does

- Floating, draggable, semi-transparent button that stays above other apps (via an `AccessibilityService` overlay).
- Tiled pop-up menu with One UI–style icons: Back, Home, Recents, Alerts, Quick settings, Volume ±, Brightness, Rotation, Screenshot, Power, Lock, Pointer, Settings.
- Actions use `performGlobalAction()`, `AudioManager`, `Settings.System` and `dispatchGesture()`.
- Settings screen: menu item selection, opacity, button size, position reset, accessibility/write-settings entry points.
- Dark mode aware (uses `DayNight` theme and configuration-based overlay colors).

## Build & check

```bash
source /home/falcon/android-dev/env.sh   # JDK 21 + ANDROID_HOME
cd "/home/falcon/android app/AssistantMenuClone"
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest  # needs a running device/emulator
```

## Manual device steps

1. Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
2. Enable the service: Settings → Accessibility → Assistant menu → toggle on
   (or `adb shell settings put secure enabled_accessibility_services com.example.assistantmenu/com.example.assistantmenu.AssistantService`
   followed by `adb shell settings put secure accessibility_enabled 1`).
3. Tap the floating button to open the menu; drag it to reposition; tap outside to close.
4. Screenshot action requires Android 14+ (API 34). Power dialog/lock require Android 9+.
5. Brightness and rotation need the "Modify system settings" special permission, granted from the in-app settings screen.

## Known limits

Samsung's real Assistant Menu is a privileged system feature. A third-party app cannot reproduce Samsung's
internal power-off UI, its system screenshot UI on older Android versions, or every Samsung-only shortcut.
Everything else is recreated with public Android APIs.
