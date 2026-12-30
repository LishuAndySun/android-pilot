package dev.androidpilot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class PilotService extends AccessibilityService {
    private record Frame(Bitmap image, int width, int height, int rotation, int windowId) {}
    private static final int NO_TARGET = -1;
    private static final int HISTORY_LIMIT = 6;
    private static final int MAX_WAIT_RETRIES = 5;
    private static final long WAIT_RETRY_DELAY_MS = 5000;
    static PilotService current;
    static Runnable stateListener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newCachedThreadPool();
    private WindowManager windows;
    private LinearLayout panel;
    private String key, model, task;
    private final ArrayDeque<JSONObject> recentSteps = new ArrayDeque<>();
    private Frame beforeLastAction;
    private Frame review;
    private Future<?> request;
    private long generation;
    private long lastCapture;
    private long actions;
    private int waitRetries;

    @Override protected void onServiceConnected() {
        windows = getSystemService(WindowManager.class);
        current = this;
        notifyState();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() { end(); }

    @Override public void onDestroy() {
        if (current == this) current = null;
        end();
        network.shutdownNow();
        super.onDestroy();
    }

    boolean active() { return panel != null; }

    private static void notifyState() {
        if (stateListener != null) stateListener.run();
    }

    boolean begin(String apiKey, String modelName, String goal) {
        if (active()) return false;
        key = apiKey;
        model = modelName;
        task = goal;
        actions = 0;
        waitRetries = 0;
        recentSteps.clear();
        beforeLastAction = null;
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(PilotUi.shape(this, PilotUi.SURFACE, 18, PilotUi.BORDER));
        panel.setElevation(dp(8));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.y = dp(24);
        params.x = dp(10);
        try {
            windows.addView(panel, params);
        } catch (RuntimeException error) {
            panel = null;
            end();
            return false;
        }
        collapse();
        notifyState();
        return true;
    }

    void end() {
        cancelStep();
        if (panel != null) {
            windows.removeViewImmediate(panel);
            panel = null;
        }
        key = model = task = null;
        recentSteps.clear();
        beforeLastAction = null;
        notifyState();
    }

    private void cancelStep() {
        generation++;
        if (request != null) {
            request.cancel(true);
            request = null;
        }
        review = null;
    }

    private void collapse() {
        cancelStep();
        panel.setVisibility(View.VISIBLE);
        panel.removeAllViews();
        panel.setPadding(dp(6), dp(6), dp(6), dp(6));
        button("开始执行", true, this::step);
        button("取消任务", false, this::end);
    }

    private int targetWindow() {
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) return NO_TARGET;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return NO_TARGET;
        try {
            CharSequence name = root.getPackageName();
            return name == null || getPackageName().contentEquals(name) ? NO_TARGET : root.getWindowId();
        } finally {
            root.recycle();
        }
    }

    private void capture(Consumer<Frame> result) {
        int windowId = targetWindow();
        if (windowId == NO_TARGET) {
            message("请切换到任务的起始界面，再继续执行。");
            return;
        }
        Display display = panel.getDisplay();
        if (display == null || display.getDisplayId() != Display.DEFAULT_DISPLAY) {
            message("请在手机主屏幕上执行任务。");
            return;
        }
        int rotation = display.getRotation();
        long token = ++generation;
        panel.setVisibility(View.INVISIBLE);
        long delay = Math.max(120, lastCapture + 400 - SystemClock.elapsedRealtime());
        main.postDelayed(() -> {
            if (token != generation) return;
            lastCapture = SystemClock.elapsedRealtime();
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult screenshot) {
                    try (HardwareBuffer buffer = screenshot.getHardwareBuffer()) {
                        if (token != generation) return;
                        if (targetWindow() != windowId || display.getRotation() != rotation) {
                            message("截图时界面发生变化，请等界面稳定后继续。");
                            return;
                        }
                        Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.getColorSpace());
                        if (hardware == null) {
                            message("系统返回的截图无法读取，请重试。");
                            return;
                        }
                        try {
                            Bitmap pixels = hardware.copy(Bitmap.Config.ARGB_8888, false);
                            if (pixels == null) {
                                message("系统返回的截图无法读取，请重试。");
                                return;
                            }
                            int width = pixels.getWidth();
                            int height = pixels.getHeight();
                            float scale = Math.min(1f, 1536f / Math.max(width, height));
                            Bitmap image = Bitmap.createScaledBitmap(pixels,
                                    Math.max(1, Math.round(width * scale)),
                                    Math.max(1, Math.round(height * scale)), true);
                            if (image != pixels) pixels.recycle();
                            result.accept(new Frame(image, width, height, rotation, windowId));
                        } finally {
                            hardware.recycle();
                        }
                    }
                }

                @Override public void onFailure(int error) {
                    if (token == generation) message("系统无法截取当前界面（错误码 " + error + "）。");
                }
            });
        }, delay);
    }

    private void step() {
        cancelStep();
        show("正在截取屏幕", null);
        capture(frame -> {
            review = frame;
            recordScreenOutcome(frame);
            plan();
        });
    }

    private void plan() {
        show("正在等待 AI 判断下一步", progress());
        long token = ++generation;
        String apiKey = key;
        String modelName = model;
        String goal = task;
        JSONArray history = new JSONArray(recentSteps);
        int retries = waitRetries;
        Bitmap image = review.image();
        request = network.submit(() -> {
            try {
                JSONObject proposal = OpenAi.next(apiKey, modelName, goal, history, retries, image);
                main.post(() -> {
                    if (token == generation) present(proposal);
                });
            } catch (Exception error) {
                String detail = error instanceof OpenAi.RequestFailure ? error.getMessage()
                        : error instanceof SocketTimeoutException ? "等待 AI 回复超时，请检查网络后重试。"
                        : "暂时无法获取 AI 回复，请检查网络和模型设置后继续。";
                main.post(() -> {
                    if (token == generation) message(detail);
                });
            }
        });
    }

    private void present(JSONObject proposal) {
        try {
            String kind = proposal.getString("action");
            if ("wait".equals(kind)) {
                waitForScreen(chineseDetail(proposal, "正在等待页面更新。"));
                return;
            }
            if ("done".equals(kind) || "blocked".equals(kind)) {
                boolean done = "done".equals(kind);
                String detail = chineseDetail(proposal, done ? "请在当前界面确认任务结果。"
                        : "请检查当前界面，调整后再继续。");
                if (done) {
                    cancelStep();
                    show("任务完成", detail);
                } else {
                    pause("AI 需要协助", detail);
                }
                return;
            }
            VisualAction action = VisualAction.parse(proposal);
            if (repeatsUnchangedStep(action)) {
                message("界面没有明显变化，已暂停重复操作。你可以手动调整界面后继续。");
                return;
            }
            String target = proposal.optString("target");
            execute(action, target.substring(0, Math.min(160, target.length())));
        } catch (Exception error) {
            message("AI 未返回有效操作，请继续任务以重试。");
        }
    }

    private static String chineseDetail(JSONObject proposal, String fallback) {
        String detail = proposal.optString("message").strip();
        return detail.codePoints().anyMatch(ch -> Character.UnicodeScript.of(ch)
                == Character.UnicodeScript.HAN) ? detail : fallback;
    }

    private void waitForScreen(String detail) {
        if (waitRetries >= MAX_WAIT_RETRIES) {
            pause("请决定下一步", "等待并重试 " + MAX_WAIT_RETRIES
                    + " 次后，界面仍未就绪。请检查当前界面，再选择继续或结束任务。\n" + detail);
            return;
        }
        waitRetries++;
        cancelStep();
        show("等待界面加载", detail + "\n将在 5 秒后重新检查（"
                + waitRetries + " / " + MAX_WAIT_RETRIES + "）");
        long token = generation;
        main.postDelayed(() -> {
            if (token == generation) step();
        }, WAIT_RETRY_DELAY_MS);
    }

    private void execute(VisualAction action, String target) {
        Frame original = review;
        show("正在核对界面并执行", progress());
        capture(fresh -> {
            if (original.windowId() != fresh.windowId() || original.rotation() != fresh.rotation()
                    || original.width() != fresh.width() || original.height() != fresh.height()
                    || !visuallyMatches(original.image(), fresh.image(), action)) {
                message("执行前界面发生变化。请等界面稳定后继续。");
                return;
            }
            if ("type".equals(action.kind())) {
                finishAction(action, target, typeIntoFocusedField(action.text(), fresh.windowId()));
                return;
            }
            Path path = new Path();
            path.moveTo(VisualAction.pixel(action.x(), fresh.width()),
                    VisualAction.pixel(action.y(), fresh.height()));
            boolean swipe = "swipe".equals(action.kind());
            if (swipe) path.lineTo(VisualAction.pixel(action.endX(), fresh.width()),
                    VisualAction.pixel(action.endY(), fresh.height()));
            GestureDescription gesture = new GestureDescription.Builder().addStroke(
                    new GestureDescription.StrokeDescription(path, 0, swipe ? 360 : 65)).build();
            long token = generation;
            boolean queued = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription completed) {
                    if (token == generation) finishAction(action, target, true);
                }

                @Override public void onCancelled(GestureDescription cancelled) {
                    if (token == generation) finishAction(action, target, false);
                }
            }, main);
            if (!queued) finishAction(action, target, false);
        });
    }

    private boolean typeIntoFocusedField(String text, int windowId) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (root.getWindowId() != windowId) return false;
            AccessibilityNodeInfo field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (field == null) return false;
            try {
                if (!field.isVisibleToUser() || !field.isEditable() || field.isPassword()
                        || (android.os.Build.VERSION.SDK_INT >= 34 && field.isAccessibilityDataSensitive())) {
                    return false;
                }
                Bundle arguments = new Bundle();
                arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
            } finally {
                field.recycle();
            }
        } finally {
            root.recycle();
        }
    }

    private static boolean visuallyMatches(Bitmap a, Bitmap b, VisualAction action) {
        if (!similarScreen(a, b, 22)) return false;
        if ("type".equals(action.kind())) return true;
        if (!sameArea(a, b, action.x(), action.y())) return false;
        return !"swipe".equals(action.kind()) || sameArea(a, b, action.endX(), action.endY());
    }

    private static boolean similarScreen(Bitmap a, Bitmap b, int maximumChanges) {
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) return false;
        int changes = 0;
        for (int y = 1; y < 28; y++) {
            for (int x = 1; x < 18; x++) {
                if (different(a, b, x * a.getWidth() / 18, y * a.getHeight() / 28)) changes++;
            }
        }
        return changes <= maximumChanges;
    }

    private static boolean sameArea(Bitmap a, Bitmap b, int x, int y) {
        int centerX = Math.round(VisualAction.pixel(x, a.getWidth()));
        int centerY = Math.round(VisualAction.pixel(y, a.getHeight()));
        int changes = 0;
        for (int dy = -18; dy <= 18; dy += 6) {
            for (int dx = -18; dx <= 18; dx += 6) {
                int px = Math.max(0, Math.min(a.getWidth() - 1, centerX + dx));
                int py = Math.max(0, Math.min(a.getHeight() - 1, centerY + dy));
                if (different(a, b, px, py)) changes++;
            }
        }
        return changes <= 5;
    }

    private static boolean different(Bitmap a, Bitmap b, int x, int y) {
        int first = a.getPixel(x, y);
        int second = b.getPixel(x, y);
        return Math.abs(Color.red(first) - Color.red(second))
                + Math.abs(Color.green(first) - Color.green(second))
                + Math.abs(Color.blue(first) - Color.blue(second)) > 75;
    }

    private void recordScreenOutcome(Frame next) {
        if (beforeLastAction == null) return;
        Frame before = beforeLastAction;
        beforeLastAction = null;
        JSONObject last = recentSteps.peekLast();
        boolean similar = before.windowId() == next.windowId() && before.rotation() == next.rotation()
                && similarScreen(before.image(), next.image(), 5);
        try {
            last.put("screen_after", similar ? "visually_similar" : "changed");
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    private boolean repeatsUnchangedStep(VisualAction action) {
        JSONObject last = recentSteps.peekLast();
        if (last == null || !"visually_similar".equals(last.optString("screen_after"))
                || !action.kind().equals(last.optString("action"))) return false;
        if ("type".equals(action.kind())) return action.text().equals(last.optString("text"));
        return "tap".equals(action.kind()) && Math.abs(action.x() - last.optInt("x")) <= 24
                && Math.abs(action.y() - last.optInt("y")) <= 24;
    }

    private void finishAction(VisualAction action, String target, boolean succeeded) {
        if (!succeeded) {
            message("系统未能执行该操作，请检查当前界面后继续。");
            return;
        }
        actions++;
        waitRetries = 0;
        beforeLastAction = review;
        try {
            JSONObject step = new JSONObject().put("action", action.kind()).put("target", target);
            switch (action.kind()) {
                case "type" -> step.put("text", action.text());
                case "tap" -> step.put("x", action.x()).put("y", action.y());
                case "swipe" -> step.put("x", action.x()).put("y", action.y())
                        .put("end_x", action.endX()).put("end_y", action.endY());
            }
            recentSteps.addLast(step);
            if (recentSteps.size() > HISTORY_LIMIT) recentSteps.removeFirst();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
        cancelStep();
        show("正在等待界面更新", progress());
        long token = generation;
        main.postDelayed(() -> {
            if (token == generation) step();
        }, 850);
    }

    private String progress() {
        return "已执行 " + actions + " 步";
    }

    private void message(String value) {
        pause("任务已暂停", value);
    }

    private void pause(String title, String detail) {
        cancelStep();
        show(title, detail);
        button("继续任务", true, () -> {
            waitRetries = 0;
            recentSteps.clear();
            beforeLastAction = null;
            step();
        });
    }

    private void show(String title, String detail) {
        panel.removeAllViews();
        panel.setPadding(dp(10), dp(10), dp(10), dp(10));
        int width = Math.min(dp(246), getResources().getDisplayMetrics().widthPixels - dp(44));
        TextView header = PilotUi.text(this, title, 16, PilotUi.INK, true);
        header.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(header, width, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (detail != null) {
            TextView description = PilotUi.text(this, detail, 14, PilotUi.MUTED, false);
            description.setPadding(0, dp(4), 0, 0);
            android.widget.ScrollView scroll = new android.widget.ScrollView(this) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(dp(120), MeasureSpec.AT_MOST));
                }
            };
            scroll.addView(description);
            panel.addView(scroll, width, LinearLayout.LayoutParams.WRAP_CONTENT);
        }
        button("结束任务", false, this::end);
        panel.setVisibility(View.VISIBLE);
    }

    private void button(String label, boolean primary, Runnable action) {
        Button button = PilotUi.button(this, label, primary, action);
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(4);
        panel.addView(button, params);
    }

    private int dp(int value) {
        return PilotUi.dp(this, value);
    }
}
