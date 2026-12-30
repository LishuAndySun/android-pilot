# Android Pilot

Android Pilot runs a task from screenshots of your Android device. It uses Android Accessibility for screen capture and actions, and OpenAI Chat Completions to choose the next action. It requires Android 11 or later.

## Build

Open this directory in Android Studio with JDK 17 and Android SDK Platform 36, or run `./gradlew assembleDebug` with `ANDROID_HOME` pointing to the SDK. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## Run a task

1. Enable Android Pilot via **Open Accessibility settings**.
2. Enter an OpenAI API key and a task such as “Open YouTube and search for xQc.” Use the default GPT-6.1 Terra model or enter another Chat Completions model with vision and JSON mode.
3. Tap **Start session**. From the home screen or your chosen starting app, tap **Run Pilot**. This starts automatic screenshot sharing and actions.
4. Use **Stop Pilot** to cancel the run. The app also stops on an error or when the model reports completion, and pauses after 20 actions.

For each request, Pilot sends one screenshot, the task text, and up to six recent actions and whether the screen visibly changed after each. It hides its overlay while taking screenshots and dispatching gestures. The model chooses normalized coordinates for taps and swipes. Text replacement uses Android's focused editable field locally and requires the target app to support that operation. Pilot checks the current screen against the screenshot before acting and pauses before repeating a nearly identical tap or text entry on a visually similar screen.

Screenshots may contain private on-screen information, including notifications. The API key is held in memory for the session and sent to OpenAI as the authorization header. Avoid running tasks on screens containing data you do not want to share.

[OpenAI image inputs for Chat Completions](https://developers.openai.com/api/docs/guides/images-vision?api-mode=chat)
