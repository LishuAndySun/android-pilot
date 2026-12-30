# Android Pilot

Android Pilot uses Android Accessibility and the OpenAI Chat Completions API to help you operate an app one step at a time. It requires Android 9 or later.

## Build

Open this directory in Android Studio with JDK 17 and Android SDK Platform 36, or run `./gradlew assembleDebug` with `ANDROID_HOME` pointing to the SDK. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## Run a task

1. Open Android Pilot and enable its service via **Open Accessibility settings**.
2. Enter your OpenAI API key, a Chat Completions model that supports JSON mode, and a task. Try “Open Display settings” with Android Settings as the target app.
3. Tap **Start session**, open the target app, and tap the floating **Pilot** button.
4. Review the request preview and tap **Send to OpenAI**. The first send locks the session to the current app.
5. Review the proposed tap, scroll, or text replacement. Tap **Approve action** to apply it, then review the new screen for the next step. If the screen changes before approval, review it again.
6. Tap **End session** when finished.

The preview shows the task, target app package, previous accepted action, and accessibility text and controls. This is the context sent to OpenAI when you press **Send to OpenAI**. Password nodes and nodes Android marks as sensitive are omitted. Check the preview for other private information before sending. The API key is held in memory during the session and is sent only as the authorization header to OpenAI. Use your own key for local testing. A distributed app should use a backend to hold the developer's API credentials.

Some apps do not expose actionable controls through Android Accessibility. Android Pilot works within one app per session.

[OpenAI Chat Completions API reference](https://developers.openai.com/api/reference/resources/chat)
