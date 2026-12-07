# Build and validation status — 7 December 2026

## Passed
- Full Android main and test Kotlin source compiled with standalone Kotlin
  2.3.21 compiler from Gradle 9.6.0, Android SDK 37.0 android.jar,
  generated R.java symbols and AndroidX Core 1.13.1.
- Android AAPT2 resource compilation and standalone manifest/resource linking
  succeeded using build-tools 37.0.0.
- 170 JUnit 4.13.2 tests passed, including six new media-route policy tests,
  with fixtures resolved from the app module directory.
- Locale key checks, desktop icon-reference checks and git diff whitespace checks passed.
- All original Bluetooth, protocol, Rust core and JNI source files remain unchanged.

## Not completed
- Gradle's normal Android application build, AGP lint, merged manifest,
  native Rust library assembly, signed APK and AAB were not completed.
  The direct Gradle download initially failed; the Gradle distribution and
  Android SDK were subsequently installed, but the Java Gradle process could
  not connect to the configured network proxy to retrieve AGP 9.4.0.
  Therefore no installable APK is included.
- No emulator/physical device or Samsung M35/OnePlus Nord Buds 2 connection,
  visual performance, accessibility, or on-device feature tests were run.
- The new GitHub Actions workflow is provided but has not been executed.
  The standalone compiler and resource checks are not substitutes for
  end-to-end Android packaging or device QA.

The project is a development candidate, not a production release.
See BUDLAB.md for the hardware acceptance checklist and design references.
