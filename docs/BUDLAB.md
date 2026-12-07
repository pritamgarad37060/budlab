# BudLab — Android earbud companion (development edition)

BudLab is an independently branded fork of QuickBuds, pinned to commit
`3f8e25c1fc953fd3683fa88a00d6a5ba7d28bf08` (upstream version 6.5.1).
It is GPL-3.0-or-later. The full original source, license, and copyright notices
remain included. Original project: https://github.com/spizganed/QuickBuds .
BudLab is not affiliated with Apple or earbud manufacturers.

## Android experience
- Native Kotlin interface with an original blue/neutral palette, a large title,
  grouped surfaces, adaptive light/dark appearance, large controls and existing
  reduced-motion-aware animation infrastructure.
- First launch: short welcome, appearance choice, permission explanation, Android pairing and
  completion. Optional advanced setup remains accessible in Settings.
- Devices sheet lists paired models via the upstream device matcher. New
  devices are discovered and paired through Android Bluetooth Settings; Android
  owns the media link. Pairing discovery is not simulated by BudLab.
- Home shows the real device name and protocol connection state. A dash indicates
  an unreported battery; controls remain disabled until connected.
- The optional foreground connection sheet appears on a new control connection
  and displays reported L/R/case levels. Dismiss it or disable in Settings.
  No background overlay, case-open trigger, or Apple pairing protocol is added.
- The media-output check routes a short silent AudioTrack and verifies its
  Bluetooth address when available. It does not inspect another app's playback.
- ANC, transparency, EQ, low-latency switch, gesture mapping, find, widgets,
  advanced tools, and model-dependent capabilities retain the upstream engine;
  only supported capabilities are shown. Real hardware testing is still needed.
- App ID: `app.budlab.earbuds`. Kotlin/JNI namespace is deliberately unchanged.
  The original desktop source is retained but not rebranded or tested.
- Automatic upstream updater, usage ping, donation and model-test prompts are
  disabled in the Android fork. Manual upstream report/diagnostic links remain.
  Do not submit diagnostics containing private data without review.

## Design references applied natively
These are development guidance, not Android runtime libraries. No SwiftUI,
Expo, React Native or web code is embedded in the Android app.

| GitHub reference | Reviewed revision | Application |
|---|---|---|
| https://github.com/Appllama/appllama-skills | 7682d2c38224e35366029dfac57e22d64d17f9f8 | UI hierarchy, design consistency, native affordances |
| https://github.com/emilkowalski/skills | f2a50de0df80919bea4a498af1c7d2b38bce5ebf | Purposeful motion, press feedback, minimal styling |
| https://github.com/expo/skills | 1223b9b2e3e2081f6728369472601990515d9c58 | Mobile navigation, coherent surfaces and spacing |
| https://github.com/vercel-labs/agent-skills | 5a37a6329fbad3666c3207392a6a7c0110e92efb | Avoid unnecessary UI work, responsive interactions |
| https://github.com/twostraws/SwiftUI-Agent-Skill | f2920b63995263f57b3e198674e89a602efba6d2 | Adaptive native UI and accessibility principles |

## Build
Open the source root in Android Studio, JDK 21, Android SDK 37.0,
Gradle 9.6.0, AGP 9.4.0, NDK and Rust. See original docs/CONTRIBUTING.md.
The manually triggered **BudLab Android debug** GitHub Actions workflow
builds the Rust JNI libraries and runs unit tests, lint and APK assembly.
No release signing key is included. Test debug builds before distribution.

## Hardware acceptance checklist (not yet executed)
1. Samsung M35: deny and grant Nearby Devices; verify recovery in Settings.
2. Turn Bluetooth off/on; pair OnePlus Nord Buds 2 in Android settings.
3. Return to BudLab; connect; confirm a single dismissible sheet with real
   reported levels and dashes for unknown levels. Turn pop-up off and reconnect.
4. Run media-route check, switch to phone speaker, repeat; avoid false matches.
5. Disconnect, reconnect, go out of range, return; verify no stale battery levels.
6. Exercise reported ANC/transparency, EQ, low latency, gestures and find.
7. Test light/dark, font scaling, TalkBack, reduced motion, rotations, and
   permission changes. Check widgets and background audio on real hardware.
8. Ensure no unexpected prompts, outbound data, or attempts to install upstream APKs.

New text defaults to English where a localized translation has not yet been
provided. See BUILD_STATUS.md for actual validation; this is not a release build.
