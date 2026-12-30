# Android Pilot

Android Pilot uses screenshots to operate your phone. It captures the screen and performs actions through Android Accessibility, then uses OpenAI Chat Completions to decide what to do next. It requires Android 11 or later. The app interface and AI feedback are in Simplified Chinese.

## Build

Use JDK 17 and Android SDK Platform 36. Open the project in Android Studio, or set `ANDROID_HOME` and run `./gradlew assembleDebug`. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## Run a task

1. Open Accessibility settings from the app and enable the Android Pilot service.
2. Enter a task and your OpenAI API key. The default model is GPT-6.1 Terra. You can select another Chat Completions model that supports image input and JSON output.
3. Prepare the task, switch to your starting screen, and start execution from the floating panel.
4. Check progress, AI feedback, and pause reasons in the floating panel. You can adjust the screen manually and resume, or end the task. There is no fixed step limit. When the model detects a loading screen or pending search results, Pilot waits five seconds before taking another screenshot. After five consecutive wait retries, it pauses so you can continue or end the task.

Each request includes a screenshot, the task, and up to six recent actions with their observed screen changes. Pilot taps and swipes using screen coordinates. Text entry requires a focused, editable field. Pilot checks the screen before acting and pauses before repeating a similar tap or text entry when the screen has barely changed.

Screenshots can contain private information, including notifications. Start tasks on screens you are comfortable sharing. Your API key stays in memory for the session and is used to authenticate requests to OpenAI.

[OpenAI documentation for image inputs](https://developers.openai.com/api/docs/guides/images-vision?api-mode=chat)

## License

Android Pilot is distributed under the [MIT + No Claude License (MITNC-1.0)](LICENSE).
