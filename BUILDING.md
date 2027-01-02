# Local build environment

The terminal may not have `java` on `PATH` or `JAVA_HOME` set. Gradle then exits before compiling with `ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.`

This checkout currently has a local JetBrains Runtime at `.jbr/` (untracked). From the repository root, run Gradle with:

```sh
JAVA_HOME="$PWD/.jbr" ./gradlew :app:testDebugUnitTest
```

If `.jbr/` is absent on another machine, point `JAVA_HOME` at an installed compatible JDK, such as Android Studio's bundled `jbr` directory. Keep the JDK path machine-local; do not commit the runtime.

## Focused battle HUD checks (optional)

For quick local feedback on the two HUD geometry calculations, use Python 3.10+
on Linux with this checkout's `.jbr` and an already populated offline Gradle cache.
Run from the repository root with no other build or source edits in progress.

1. **Before editing**, run `python3 tools/focused-hud/verify.py prepare` on a known
   Gradle baseline. This asks Gradle for the debug unit-test classpath and builds
   any stale prerequisites. It stores fingerprints under `app/build/focused-hud/`.
   Preparation runs no tests and produces no APK.
2. **After editing**, list every changed path relative to that baseline. The
   example shows all four supported paths. Omit unchanged paths as appropriate.

```sh
main=app/src/main/java/com/example/overdex/ui/components
tests=app/src/test/java/com/example/overdex/ui/components
python3 tools/focused-hud/verify.py check \
  "$main/BattleHudSevenLayout.kt" \
  "$main/BattleHudUpperRosterGeometry.kt" \
  "$tests/BattleHudSevenLayoutTest.kt" \
  "$tests/BattleHudUpperRosterGeometryTest.kt"
```

Each check recompiles those four files together into a temporary jar and runs
44 JVM tests across seven HUD test classes. Use this for changes inside existing
calculations or test bodies. Use Gradle for changed declarations, dependencies,
annotations, generated code, other app sources, or a stale or missing baseline.
After wider changes, verify with Gradle before preparing a new baseline.

A passing check covers only these JVM tests. It cannot verify Android rendering,
integration, or an APK. Keep the full fixture-backed Gradle suite and packaging
checks before installation or publication.

## Debug-only diagnostics

The accessibility probe service and its Android configuration live under
`app/src/debug`. Release builds omit the service, its permission-bound component,
its menu entries and its navigation route. Signal Observatory's Timeline Viewer
and Match Calibration remain available. The probe is not a live battle input.

To check this boundary, build both variants in addition to running the unit suite:

```sh
JAVA_HOME="$PWD/.jbr" ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```

Inspect the resulting merged manifests or packaged APKs: debug must include
`AccessibilityProbeService`; release must not include it or its configuration.
An unsigned release APK is a packaging check, not a publishable signed release.
See the [first-release checklist](docs/plans/first-release.md) for remaining gates.

## Testing on a phone with existing data

Back up the entire private app directory before running instrumentation tests on
a user's phone, including databases, shared preferences, calibration profiles,
and match files. A calibration-only backup does not protect teams or owned cards.
Verify that the backup is readable before beginning, and preserve it until the
post-test data checks pass.

`gradle.properties` sets
`android.injected.androidTest.leaveApksInstalledAfterRun=true`. Keep this enabled:
the Android Gradle Plugin otherwise uninstalls the app after connected tests,
which deletes its private data. Do not override it to false on a user's device.
After any test-tool upgrade, verify the runner still honors this setting on a
disposable emulator before using a real phone.

For targeted phone checks, prefer installing updates with `adb install -r` and
running the selected tests with `adb shell am instrument`, using an explicit
device serial. Do not uninstall the app or clear its data as a test cleanup step.
Check the calibration, teams, owned cards, and match list afterward; a passing
test result alone does not establish that user data survived.
