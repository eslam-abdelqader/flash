# Flash

مشاركة ملفات بين جهازين على شبكة واي فاي داخلية، من غير إنترنت ومن غير راوتر ومن غير حساب.

## How it works

- **Wi-Fi Direct** — the receiving phone opens a group and becomes its access point (`192.168.49.1`); the sending phone discovers it and joins. No password to type.
- **Shared network fallback** — the app also announces itself over UDP broadcast, so a normal router or a phone hotspot works the same way and devices are found without typing an IP.
- **Transfer protocol** — one control connection plus four parallel data connections, 1 MB chunks, 4 MB socket buffers, CRC32 per part. Measured 567 MB/s on loopback; the Wi-Fi link is the limit, not the protocol.
- **iPhone, no iOS app** — the Android phone runs a local-only hotspot and a small HTTP server on port 8080. Safari opens a page that lists the files the Android offered and accepts uploads. Nothing leaves the local network. Captive-portal probe paths answer `200 Success` so iOS does not hold the page behind the "no internet" sheet.

## Build

No Gradle. `aapt2` → `javac` → `d8` → `apksigner`.

```
./build.sh          # writes out/Flash-1.0.apk
```

Toolchain expected under `/workspace/toolchain` (JDK 17, Android build-tools 34, platform android-33 jar). Override with `JAVA_HOME`, `BT`, `ANDROID_JAR`, `VER`, `VCODE`.

The signing key lives in `keystore/flash.jks`; keep it, every future version has to be signed with the same key to install over this one. The encrypted backup and restore steps are in `signing/`.

## Reproducible builds

`build.sh` rewrites every zip entry with a fixed 1980-01-01 timestamp (`tools/normalize_zip.py`) before aligning and signing, so the same source with the same key produces the same APK bytes — verified by building twice and comparing sha256. That makes it possible to prove a published APK came from a given commit.

`toolchain.lock` pins the android.jar by sha256 plus the build-tools and JDK versions; the build refuses to run when the jar it finds is not the pinned one, so compileSdk cannot change silently on another machine.

## Layout

- `core/` — plain Java, no Android imports: wire protocol, sender, receiver, HTTP server. `core/Harness.java` and `core/HttpTest.java` exercise them on a desktop JVM.
- `app/` — the Android activity, Wi-Fi Direct, hotspot, UDP discovery, UI.

Package `com.eslam.flash`, minSdk 26, target and compile SDK 35.
