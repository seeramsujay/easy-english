# ⚡ Low-Spec Hardware Optimization & Development Guide

> **Target Machine Profile:** Intel Core i5 (2 cores / 4 threads @ ~1.80GHz), 8GB RAM, integrated graphics, Linux.  
> **Mission:** Keep development lightning-fast, prevent system freezes/OOM crashes, and ensure smooth Gradle / Jetpack Compose builds throughout the Shipaton 2026 sprint.

---

## 1. Golden Rules for Modest Hardware

1. **Never Run an Android Emulator:** An Android Virtual Device (AVD) consumes 2.5–3.5 GB of RAM and 100% of 2 CPU cores during startup. Instead, **use a physical Android phone via USB or Wi-Fi `adb`**.
2. **Develop Headless First:** Write logic (coach client, call state machine, settings) against the fakes in the unit tests. `make test` runs the JVM unit tests in seconds once Gradle is warm — no device needed.
3. **Cap Gradle Daemon Memory:** Default Gradle settings will greedily allocate 4+ GB of RAM, triggering system-wide Linux Out-Of-Memory (OOM) killer freezes.
4. **Enable a Linux Swapfile:** If your machine currently has 0B Swap, a single heavy Gradle compilation can freeze the desktop. Adding a 4GB swapfile provides an emergency safety cushion.

---

## 2. Emergency Swap Setup (Recommended)

To prevent your system from locking up during initial Gradle builds:

```bash
# 1. Create a 4GB swap file
sudo fallocate -l 4G /swapfile
sudo chmod 600 /swapfile

# 2. Set up Linux swap area
sudo mkswap /swapfile
sudo swapon /swapfile

# 3. Verify swap is active
free -h

# 4. Make persistent across reboots (append to /etc/fstab)
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

---

## 3. Gradle & JVM Tuning

`android/gradle.properties` already ships with these limits; adjust them there (or override in `~/.gradle/gradle.properties`):

```properties
# Limit Gradle daemon memory allocation
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -XX:+UseParallelGC

# Restrict parallel worker threads to match 2-core CPU
org.gradle.workers.max=2

# Do not keep idle daemons alive indefinitely
org.gradle.daemon.idletimeout=60000

# Enable build cache for fast incremental re-compilations
org.gradle.caching=true
```

---

## 4. Test-Driven Development Without a Device

All core logic (crypto, moderation, signaling, the AI Coach client and ViewModel, streak rules) is
plain Kotlin with small seams for tests — e.g. `CoachApi` takes an `HttpPost` lambda, so tests feed
canned proxy responses instead of hitting the network:

```kotlin
val api = CoachApi("https://example.test", appUserId = { "user" }, http = { _, _, _ ->
    HttpResult(200, """{"correctedText":"I go to school.","feedback":"","reply":"Nice!"}""")
})
```

### Fast Test Command:
```bash
make test        # = cd android && ./gradlew testDebugUnitTest
```

---

## 5. Physical Device Debugging Workflow

### Connect via ADB:
```bash
adb devices      # check the phone is listed
make run         # build, install and launch the debug app
make logs        # follow its logs
```

Gradle builds incrementally, so a code change and `make run` typically takes well under a minute
after the first build. For UI tweaks, Compose `@Preview`s in Android Studio render without a device.

### Optional Screen Mirroring (Lightweight):
Use `scrcpy` instead of an emulator to view your phone's screen on Linux with minimal CPU overhead:
```bash
scrcpy --max-size 1024 --video-bit-rate 2M --max-fps 30
```

---

## 6. Lightweight Editor Setup

- **Recommended for UI work:** Android Studio (Compose previews, Layout Inspector). Give it 2 GB in *Help → Change Memory Settings*.
- **Lightweight alternative:** VS Code / NeoVim with the Kotlin language server, plus `make` from the terminal.
- Close unused browser tabs (especially heavy media / YouTube tabs) when compiling release APKs.
