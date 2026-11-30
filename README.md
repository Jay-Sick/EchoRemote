# Echo Remote

A full-screen, always-on "now playing" remote for an Echo Show 5 running LineageOS 18.1 as a Bluetooth speaker (A2DP sink).

When your phone streams audio to the Echo, this shows the song title, artist, album, album art (if the phone sends it), song progress, and a clock. You can use play/pause, next and previous, which control the phone over Bluetooth (AVRCP), plus volume buttons and a slider for the Echo's speaker. The screen stays on and the status bars are hidden while the app is open.

## Install on the Echo
1. On the Echo: Settings → About tablet → tap **Build number** 7 times, then Settings → System → Developer options → turn on **USB debugging**.
2. Connect it to your PC by USB (or use wireless ADB). Accept the "Allow USB debugging" prompt on the Echo.
3. In Android Studio, pick the Echo from the device dropdown and press **Run ▶**.

## If song info doesn't show
Tap **"Not detecting music?"** at the top and turn on notification access for Echo Remote. You can also do it from a PC:

```
adb shell cmd notification allow_listener com.example.echoremote/com.example.echoremote.MediaListenerService
```
