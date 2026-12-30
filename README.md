# 安卓领航

安卓领航根据屏幕截图操作手机。它通过安卓无障碍服务截图和执行操作，并使用 OpenAI Chat Completions 判断下一步。需要安卓 11 或更新版本。

## 构建

使用 JDK 17 和安卓 SDK 36。在 Android Studio 中打开项目，或设置 `ANDROID_HOME` 后运行 `./gradlew assembleDebug`。安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 执行任务

1. 点按「打开无障碍设置」，开启「安卓领航」服务。
2. 输入任务和 OpenAI 密钥。默认模型为 GPT-6.1 Terra，也可以指定其他支持图像输入及 JSON 输出的 Chat Completions 模型。
3. 点按「准备任务」，切换到起始界面，再点按悬浮窗的「开始执行」。
4. 在悬浮窗查看进度、AI 回复或暂停原因。可以手动调整界面后继续，也可以点按「结束任务」。每轮最多执行 20 步。

每次请求会发送一张截图、任务指令，以及最近六步的操作和界面变化。领航通过坐标执行点击和滑动，文字输入需要目标应用提供已聚焦的可编辑字段。执行前会核对当前界面。若界面基本没变，领航会暂停重复点击或输入。

截图可能包含通知等私人内容。请在适合分享的界面启动任务。OpenAI 密钥仅在当前会话期间保存在内存中，用于请求身份验证。

[OpenAI 图像输入文档](https://developers.openai.com/api/docs/guides/images-vision?api-mode=chat)
