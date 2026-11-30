# Build the Android app with the vendored aRDP / FreeRDP client

The app uses the `RemoteCanvasActivity`/`RemoteCanvas` implementation from
[`iiordanov/remote-desktop-clients`](https://github.com/iiordanov/remote-desktop-clients) and its
FreeRDP 2.11.7 Android core. The vendored sources are under
`third_party/remote-desktop-clients/`. The native `.so` libraries are intentionally not checked in;
prepare them locally before assembling the APK.

## Build wiring and verified paths

This repository uses **Groovy Gradle files** (`app/build.gradle`, root `build.gradle`, and
`settings.gradle`), not `build.gradle.kts`. There is deliberately no Gradle
`externalNativeBuild { cmake { ... } }` entry: FreeRDP's upstream preparation script performs the
CMake native build, then the Android library packages the generated JNI libraries. Do not add an
`externalNativeBuild` path to the app module—the FreeRDP CMake project is configured by its own
script with required NDK, ABI, and dependency arguments, not as a standalone app CMake project.

The configured project paths are:

- `app/build.gradle` declares `ndkVersion '28.2.13676358'`, filters app packaging to `armeabi-v7a`
  and `arm64-v8a`, and depends on Gradle project `:bVNC`.
- `settings.gradle` maps `:bVNC` to `third_party/remote-desktop-clients/bVNC`. That module depends
  on `:remoteClientLib`, `:freerdpcore`, `:common`, and `:pubkeyGenerator`.
- `settings.gradle` maps `:freerdpcore` to
  `third_party/remote-desktop-clients/remoteClientLib/jni/libs/deps/FreeRDP/client/Android/Studio/freeRDPCore`.
- The native CMake source root is
  `third_party/remote-desktop-clients/remoteClientLib/jni/libs/deps/FreeRDP/CMakeLists.txt`;
  FreeRDP's Android-specific native target is in
  `third_party/remote-desktop-clients/remoteClientLib/jni/libs/deps/FreeRDP/client/Android/CMakeLists.txt`.
  The upstream `scripts/android-build-freerdp.sh` configures the FreeRDP source root and uses the
  Android target as part of that project.
- The upstream Android build configuration stages the generated ABI libraries under
  `third_party/remote-desktop-clients/remoteClientLib/jni/libs/deps/FreeRDP/client/Android/Studio/freeRDPCore/src/main/jniLibs/<ABI>/`.
  That is the standard JNI library directory for the `:freerdpcore` Android library module, so
  Gradle packages those files without a custom `jniLibs` override in the app.
- `app/src/main/java/com/opendroid/ai/core/remote/FreeRdpConnection.kt` launches
  `com.iiordanov.bVNC.RemoteCanvasActivity`. The vendored `bVNC` manifest declares that same
  activity. The app's `implementation project(':bVNC')` dependency exposes the activity and
  transitively brings in the FreeRDP Java core.

The app's Gradle NDK version is **28.2.13676358** (NDK r28c). The upstream native preparation
script also downloads and selects its pinned NDK toolchains under the vendored `jni/libs` area:
r28c for its dependency setup and r25c for the FreeRDP build, plus CMake 3.23.0. This split is
intentional; the script controls the native toolchains, while Android Gradle uses the SDK-managed
r28c version declared by `app/build.gradle`.

## Requirements

- Linux x86_64 or WSL2. The upstream native preparation scripts are Bash/Linux scripts; do not run
them from Windows PowerShell or Command Prompt.
- JDK 21.
- Android SDK command-line tools and SDK platform 36.
- Android build-tools 36.0.0.
- Side-by-side Android NDK `28.2.13676358` (NDK r28c) installed in the SDK.
- CMake 3.23.0. The upstream preparation script also downloads its pinned CMake and places it in
  the SDK for the FreeRDP build.
- Network access to download the pinned native dependencies and build tools.
- At least 20 GB free disk space and several hours for the first native dependency build.

## SDK Manager / Android Studio setup

In Android Studio, open **Tools → SDK Manager** (on macOS, **Android Studio → Settings → Languages
& Frameworks → Android SDK**). Select an Android SDK location and install Android SDK Platform 36,
Android SDK Build-Tools 36.0.0, Android NDK (Side by side) version 28.2.13676358, and CMake 3.23.0.
If the NDK version does not appear, enable **Show Package Details** under the SDK Tools tab and select
that exact version. The Gradle `ndkVersion` requires it under `<Android-SDK>/ndk/28.2.13676358`.

For a Linux/WSL terminal, point both environment variables at the same SDK directory. Replace the
example path if your SDK is elsewhere:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$ANDROID_SDK_ROOT/platform-tools:$PATH"
```

If Gradle or Android Studio does not detect the SDK location, set it explicitly in the repository's
local-only `local.properties` file (do not commit this file):

```bash
printf 'sdk.dir=%s\n' "$ANDROID_SDK_ROOT" > local.properties
```

Install the required SDK packages and accept licenses if you have not already done so:

```bash
sdkmanager --install \
  "platforms;android-36" \
  "build-tools;36.0.0" \
  "ndk;28.2.13676358" \
  "cmake;3.23.0"

yes | sdkmanager --licenses
```

Do not set `ndk.dir` or manually override `ANDROID_NDK` for the native preparation command. The
vendored script selects and installs the NDK versions it needs; Gradle resolves r28c from the SDK
using the `ndkVersion` value in `app/build.gradle`.

## First build

From the root of this repository, in the Linux/WSL shell where the SDK variables above are set,
prepare the RDP native dependencies and then build the debug APK:

```bash
./third_party/remote-desktop-clients/bVNC/prepare_project.sh aRDP "$ANDROID_SDK_ROOT"
./gradlew :app:assembleDebug
```

The first command builds FreeRDP for the ABIs configured by the upstream builder and stages native
libraries into the `:freerdpcore` module's `src/main/jniLibs` directory. The app packages only
`armeabi-v7a` and `arm64-v8a`, as configured in `app/build.gradle`. The unrelated SPICE ndk-build
makefile is not part of the RDP preparation command.

The APK is produced at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Verify the packaged ARM native libraries with:

```bash
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -E 'lib/(armeabi-v7a|arm64-v8a)/.*\.so$'
```

## Subsequent builds

After native dependency preparation succeeds once, open/sync the project in Android Studio or run
from the repository root in the configured Linux/WSL environment:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
./gradlew :app:assembleDebug
```

Run unit tests independently with:

```bash
./gradlew :app:testDebugUnitTest
```

If the SDK is in a different location, change `ANDROID_SDK_ROOT`/`ANDROID_HOME` (and `sdk.dir` in
`local.properties` if needed). Keep the side-by-side NDK at the exact version required by
`app/build.gradle`. Do not commit generated `.so` files, Gradle output, downloaded toolchains,
`local.properties`, or signing credentials.

## Source and licensing notes

- `third_party/remote-desktop-clients/` is vendored from `iiordanov/remote-desktop-clients`
  commit `66b81d98a40e701dd4ba00f0a279545396d27c0a` (GPL-3.0; see the vendored `LICENSE` and
  `COPYRIGHT-bVNC`).
- The nested FreeRDP source is tag `2.11.7`, commit `7f6cc93c21d7f0faad6daacca06f494f29ce882c`,
  under Apache-2.0; see its `LICENSE` file.
- The application includes GPL-3.0-licensed aRDP/bVNC code. Review and comply with applicable
  source-distribution and notice obligations before distributing builds.
