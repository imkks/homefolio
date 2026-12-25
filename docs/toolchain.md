# Homefolio Android — Toolchain

Installed 2026-12-25 under `~/workspace/tools/` (Linux x86_64, ~148G disk free,
RAM tight: ~330–560Mi available observed — always use the low-memory settings
below). No Gradle build was run in this stream; integration does that.

## Environment (use exactly this; note separate export lines)

```bash
export JAVA_HOME=$HOME/workspace/tools/jdk-17.0.21.1+2
export ANDROID_SDK_ROOT=$HOME/workspace/tools/android-sdk
export ANDROID_HOME=$HOME/workspace/tools/android-sdk
export JAVA_TOOL_OPTIONS=-Xmx512m
export PATH=$JAVA_HOME/bin:$HOME/workspace/tools/bin:$PATH
```

Low-memory build flags for integration (suggested):
`gradle --no-daemon -Dorg.gradle.jvmargs=-Xmx512m -Dorg.gradle.workers.max=1`
and in `gradle.properties`: `org.gradle.parallel=false`,
`org.gradle.caching=false` if RAM stays this tight. Do not raise heap above
512m without checking `free -h` first.

## Pinned components

| Component | Version | Path |
|---|---|---|
| JDK (pre-existing) | Temurin 17.0.21.1+2 | `~/workspace/tools/jdk-17.0.21.1+2` |
| Android SDK Command-line Tools | 12.0 (build 11076708) | `~/workspace/tools/android-sdk/cmdline-tools/latest` |
| SDK Platform | platforms;android-35 rev 2 | `~/workspace/tools/android-sdk/platforms/android-35` |
| SDK Build-Tools | 35.0.0 | `~/workspace/tools/android-sdk/build-tools/35.0.0` |
| SDK Platform-Tools | 37.0.4 | `~/workspace/tools/android-sdk/platform-tools` |
| Gradle | 8.14.3 | `~/workspace/tools/gradle-8.14.3` |

Symlinks added in `~/workspace/tools/bin/`: `gradle`, `sdkmanager`, `adb`
(pre-existing: `java`, `javac`, `jadx`).

Version choices:
- Cmdline-tools 12.0/11076708 is the last line known to run on JDK 17;
  newer builds may require JDK 21, which is not installed.
- Gradle 8.14.3 (not current 9.9.4, per
  `https://services.gradle.org/versions/current` on 2026-12-25) because
  AGP 8.x + JDK 17 is the safe pairing; Gradle 9 can break AGP 8 projects.
  If the project pins AGP 9, re-pin Gradle then.

## Downloads & checksum verification (all official hosts only)

Archives kept in `~/workspace/tools/downloads/`.

| File | Source | Expected | Result |
|---|---|---|---|
| `commandlinetools-linux-11076708_latest.zip` (147M) | dl.google.com | SHA-256 `2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258` (published on developer.android.com/studio) | `sha256sum -c` OK |
| `gradle-8.14.3-bin.zip` (132M) | services.gradle.org | SHA-256 `bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531` (from `https://services.gradle.org/distributions/gradle-8.14.3-bin.zip.sha256`) | `sha256sum -c` OK |
| `platform-35_r02.zip` (62M) | dl.google.com | SHA-1 `0bb560a90a7a2cbd0dd8348224d518b638fe7949` (repository2-1.xml) | `sha1sum -c` OK; SHA-256 `0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0` |
| `build-tools_r35_linux.zip` (60M) | dl.google.com | SHA-1 `2cfaa0bbb2336e9ec18ed3ecea84fa2e2af607bc` (repository2-1.xml) | `sha1sum -c` OK; SHA-256 `bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88` |
| `platform-tools_r37.0.4-linux.zip` (9.2M) | dl.google.com | SHA-1 `ea47cb02c83c6194957d618fe62c3d68bccd7f38` (repository2-1.xml) | `sha1sum -c` OK; SHA-256 `dc3b78d8707b2163a510bc6a4715315e7735df71282d5112544fceeb96ad9ec8` |
| `repository2-1.xml` | dl.google.com | Google SDK repository metadata used for package URLs/checksums above | — |

## Why SDK packages were unzipped directly (not sdkmanager install)

`sdkmanager` cannot fetch the remote repository in this VM: egress goes
through an authenticated HTTP proxy; curl works (env credentials), but Java's
HTTPS CONNECT tunneling fails with
`java.util.NoSuchElementException` in `HttpURLConnection.doTunneling`
(sdkmanager has `--proxy/--proxy_host/--proxy_port` but no proxy-auth option;
proxy system properties and a local CONNECT relay were also tried and
sdkmanager never reached the relay). So the three packages were downloaded
with curl from dl.google.com, checksum-verified against Google's
`repository2-1.xml`, and unzipped into the standard SDK layout
(build-tools zip's `android-15/` → `build-tools/35.0.0/`).

`sdkmanager --list_installed` confirms the layout is recognised:

```
build-tools;35.0.0   | 35.0.0 | Android SDK Build-Tools 35        | build-tools/35.0.0
platform-tools       | 37.0.4 | Android SDK Platform-Tools 37.0.4 | platform-tools
platforms;android-35 | 2      | Android SDK Platform 35, rev 2    | platforms/android-35
```

(cmdline-tools itself is not listed — its `source.properties` says
`Pkg.Path=cmdline-tools;12.0` while it lives in `cmdline-tools/latest`;
harmless for AGP, `sdkmanager --version` works.)

## ⚠️ Blocker: SDK licenses NOT yet accepted

`yes | sdkmanager --licenses` fails with the same proxy-tunneling exception
(it forces a remote fetch), so `~/workspace/tools/android-sdk/licenses/`
does not exist. AGP may refuse to build until licenses are accepted.
Retry in an environment where Java can reach dl.google.com (or if the proxy
setup changes):

```bash
export JAVA_HOME=$HOME/workspace/tools/jdk-17.0.21.1+2
export ANDROID_SDK_ROOT=$HOME/workspace/tools/android-sdk
export JAVA_TOOL_OPTIONS=-Xmx512m
export PATH=$JAVA_HOME/bin:$PATH
yes | $ANDROID_SDK_ROOT/cmdline-tools/latest/bin/sdkmanager \
  --sdk_root=$ANDROID_SDK_ROOT --licenses
ls $ANDROID_SDK_ROOT/licenses/   # expect android-sdk-license etc.
```

Equivalent package install (once sdkmanager networking works):
`sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"`.

Do not hand-forge license hash files; accept through sdkmanager.

## Verification evidence (2026-12-25, JAVA_TOOL_OPTIONS=-Xmx512m)

- `java -version` → `openjdk version "17.0.21.1"`, Temurin-17.0.21.1+2
- `sdkmanager --version` → `12.0`
- `gradle --version --no-daemon` → Gradle 8.14.3, Kotlin 2.0.21,
  Launcher JVM 17.0.21.1 (Eclipse Adoptium), OS Linux amd64
- `adb --version` → Android Debug Bridge 1.0.41, Version 37.0.4-17106620
- `aapt2 version` → Android Asset Packaging Tool (aapt) 2.19-11948202
- Sizes: android-sdk 446M, gradle-8.14.3 146M, downloads 664M

## Reinstall from scratch (commands)

```bash
mkdir -p ~/workspace/tools/downloads ~/workspace/tools/android-sdk/cmdline-tools
cd ~/workspace/tools/downloads
curl -fSL -o commandlinetools-linux-11076708_latest.zip \
  https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
echo "2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258  commandlinetools-linux-11076708_latest.zip" | sha256sum -c -
unzip -q commandlinetools-linux-11076708_latest.zip -d ~/workspace/tools/android-sdk/cmdline-tools/
mv ~/workspace/tools/android-sdk/cmdline-tools/cmdline-tools \
   ~/workspace/tools/android-sdk/cmdline-tools/latest
curl -fSL -o gradle-8.14.3-bin.zip \
  https://services.gradle.org/distributions/gradle-8.14.3-bin.zip
echo "bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531  gradle-8.14.3-bin.zip" | sha256sum -c -
unzip -q gradle-8.14.3-bin.zip -d ~/workspace/tools/
# SDK packages: see checksum table; unzip platform-35_r02.zip into
# android-sdk/platforms/, build-tools_r35_linux.zip's android-15/ to
# android-sdk/build-tools/35.0.0/, platform-tools zip into android-sdk/.
```
