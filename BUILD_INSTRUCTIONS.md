# Build the Android app with the vendored aRDP / FreeRDP client

The Android app integrates the `RemoteCanvasActivity`/`RemoteCanvas` implementation from
[`iiordanov/remote-desktop-clients`](https://github.com/iiordanov/remote-desktop-clients) and
its FreeRDP 2.11.7 Android core. The client source is under
`third_party/remote-desktop-clients/`; the native shared libraries are intentionally not checked
in. Build them locally with the Android NDK before assembling the APK.

## Requirements

- Linux x86_64 or WSL2 (the upstream dependency builder uses Linux shell scripts)
- JDK 21
- Android SDK command-line tools, platform 36, build-tools 36.0.0
- Android NDK r28c (`28.2.13676358`) and CMake 3.23.0 installed from SDK Manager
- Network access for upstream's pinned native dependency sources and build tools
- At least 20 GB free disk space and several hours for the first native dependency build

The upstream helper installs NDK r28c for dependency preparation, while FreeRDP's Android
builder uses the pinned NDK r25c and CMake 3.23.0. Those toolchains are managed by
`prepare_project.sh`; do not remove them until native generation has finished. Gradle declares
NDK r28c and the ARM ABI filters; the preparation script builds and stages the FreeRDP native
libraries into the vendored Android library before Gradle packages them.

## First build

From the root of this repository, set your SDK and NDK paths (adjust the SDK directory if needed):

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export ANDROID_NDK="$ANDROID_SDK_ROOT/ndk/28.2.13676358"
export PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$ANDROID_SDK_ROOT/platform-tools:$PATH"

sdkmanager --install \
  "platforms;android-36" \
  "build-tools;36.0.0" \
  "ndk;28.2.13676358" \
  "cmake;3.23.0"

yes | sdkmanager --licenses

# Build the aRDP/FreeRDP and supporting native dependencies for aRDP.
./third_party/remote-desktop-clients/bVNC/prepare_project.sh aRDP "$ANDROID_SDK_ROOT"

# Compile and package the app for armeabi-v7a and arm64-v8a.
./gradlew :app:assembleDebug
```

The upstream preparation script pins FreeRDP to 2.11.7 and builds its Android native libraries.
The `freeRDPCore` module packages generated `.so` files from its `src/main/jniLibs` source set.
The unrelated SPICE ndk-build makefile is not invoked for this RDP-only integration. The app's ABI
filters intentionally include only `armeabi-v7a` and `arm64-v8a`.

The APK is produced at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Verify the packaged ARM native libraries with:

```bash
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -E 'lib/(armeabi-v7a|arm64-v8a)/.*\.so$'
```

## Subsequent builds

After the native dependency preparation succeeds once, the regular build is:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export ANDROID_NDK="$ANDROID_SDK_ROOT/ndk/28.2.13676358"
./gradlew :app:assembleDebug
```

Run unit tests independently with:

```bash
./gradlew :app:testDebugUnitTest
```

If the NDK/CMake paths differ, update `ANDROID_SDK_ROOT` and `ANDROID_NDK` in the shell. Do not
commit generated `.so` files, Gradle output, downloaded toolchains, or signing credentials.

## Source and licensing notes

- `third_party/remote-desktop-clients/` is vendored from `iiordanov/remote-desktop-clients`
  commit `66b81d98a40e701dd4ba00f0a279545396d27c0a` (GPL-3.0; see the vendored `LICENSE` and
  `COPYRIGHT-bVNC`).
- The nested FreeRDP source is tag `2.11.7`, commit `7f6cc93c21d7f0faad6daacca06f494f29ce882c`,
  under Apache-2.0; see its `LICENSE` file.
- The application now includes GPL-3.0-licensed aRDP/bVNC code. Review and comply with the
  applicable source-distribution and notice obligations before distributing builds.
