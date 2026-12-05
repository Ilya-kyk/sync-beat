# SYNC BEAT — Android / Kotlin

SYNC BEAT is an Android metronome with a native Kotlin WebSocket LAN server.

## Local server (no Node.js required)

1. Install and open the app on the phone that will host the session.
2. Connect all phones to the same Wi-Fi network (or connect clients to the host phone's hotspot).
3. In **ВСТРОЕННЫЙ ЛОКАЛЬНЫЙ СЕРВЕР**, tap **Запустить локальный сервер**.
4. The app displays the host IPv4 address and port `8080`.
5. Tap **Использовать этот сервер**, then **Подключиться**.
6. Create a room on the host phone. Other phones enter the same server address, connect, and join the room.

The native `LocalSyncServer.kt` implements the same JSON/WebSocket protocol used by `SyncClient.kt`. It uses `System.nanoTime()` for clock exchange and schedules the shared start 2.5 seconds ahead.

The server runs in an Android foreground service and displays an ongoing notification. Tap **Остановить сервер** to stop it. It does not require internet access, Node.js, Termux, or a cloud host.

## Build

Open this folder in Android Studio (JDK 17, Android SDK 35), allow Gradle to sync, then choose **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

The GitHub Actions workflow in `.github/workflows/android.yml` can also build a debug APK after the project is pushed to GitHub. Download the `sync-beat-debug-apk` artifact from the workflow run.

## Notes / limitations

- This is a LAN server. All phones must be on the same reachable Wi-Fi network. Guest Wi-Fi isolation may block connections.
- For use without a router, start a Wi-Fi hotspot on the host phone and connect the other phones to it. Android hotspot support and the IP address depend on the device.
- Android may restrict background execution on some manufacturers. Keep the foreground-service notification active and exempt SYNC BEAT from aggressive battery optimization if the phone stops the service.
- The debug APK is not signed for Play Store release.
- Cloud hosting is not included in this local-server build.
