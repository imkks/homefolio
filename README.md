# Homefolio

Private family portfolio ledger for India. Native Kotlin + Jetpack Compose, offline-first,
no account, no server, no analytics. Public price feeds only (AMFI/NSE/mfapi), with consent
and a "what left this phone" request log. Data lives only on the phone (`allowBackup=false`);
the way out is the app's own encrypted backup export/restore (replace or merge).

Design: Midnight Champagne (ink-navy #0B1020, champagne gold #C9A86A, ivory #F4EFE6, no green).

## Build
Requires JDK 17 + Android SDK 35. See docs/toolchain.md for the pinned local toolchain.
```
export JAVA_HOME=~/workspace/tools/jdk-17.0.21.1+2
export ANDROID_HOME=~/workspace/tools/android-sdk
~/workspace/tools/gradle-8.14.3/bin/gradle :core:model:test :core:ledger:test :core:tax:test :core:ingest:test :core:feeds:test :core:privacy:test --no-daemon
~/workspace/tools/gradle-8.14.3/bin/gradle assembleDebug --no-daemon
```
Modules: app (Compose UI + data layer), core:model/ledger/tax/ingest/feeds/privacy (pure Kotlin,
JVM-tested), core:database (Room + SQLCipher, Keystore-wrapped key).
