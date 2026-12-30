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

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class PilotService extends AccessibilityService {
    private record Frame(Bitmap image, int width, int height, int rotation, int windowId) {}
    private static final int NO_TARGET = -1;
    private static final int MAX_ACTIONS = 20;
    private static final int HISTORY_LIMIT = 6;
    static PilotService current;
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
    private int actions;

    @Override protected void onServiceConnected() {
        windows = getSystemService(WindowManager.class);
        current = this;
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

    boolean begin(String apiKey, String modelName, String goal) {
        if (active()) return false;
        key = apiKey;
        model = modelName;
        task = goal;
        recentSteps.clear();
        beforeLastAction = null;
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.rgb(245, 247, 250));
        panel.setElevation(dp(8));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.y = dp(36);
        try {
            windows.addView(panel, params);
        } catch (RuntimeException error) {
            panel = null;
            end();
            return false;
        }
        collapse();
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
        panel.setPadding(0, 0, 0, 0);
        button("Run Pilot", () -> {
            actions = 0;
            step();
        });
        button("End", this::end);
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
            message("Open the screen you want to share.");
            return;
        }
        Display display = panel.getDisplay();
        if (display == null || display.getDisplayId() != Display.DEFAULT_DISPLAY) {
            message("Pilot works on the phone’s main display.");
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
                            message("The screen changed. Capture it again.");
                            return;
                        }
                        Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.getColorSpace());
                        if (hardware == null) {
                            message("Android did not return a readable screenshot.");
                            return;
                        }
                        try {
                            Bitmap pixels = hardware.copy(Bitmap.Config.ARGB_8888, false);
                            if (pixels == null) {
                                message("Android did not return a readable screenshot.");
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
                    if (token == generation) message("Android could not capture this screen (" + error + ").");
                }
            });
        }, delay);
    }

    private void step() {
        cancelStep();
        capture(frame -> {
            review = frame;
            recordScreenOutcome(frame);
            plan();
        });
    }

    private void plan() {
        show("Pilot is running (" + actions + "/" + MAX_ACTIONS + " actions)");
        long token = ++generation;
        String apiKey = key;
        String modelName = model;
        String goal = task;
        JSONArray history = new JSONArray(recentSteps);
        Bitmap image = review.image();
        request = network.submit(() -> {
            try {
                JSONObject proposal = OpenAi.next(apiKey, modelName, goal, history, image);
                main.post(() -> {
                    if (token == generation) present(proposal);
                });
            } catch (Exception error) {
                String detail = error instanceof IOException && error.getMessage() != null
                        && error.getMessage().startsWith("OpenAI")
                        ? error.getMessage() : "Could not get a valid response. Check your connection and model.";
                main.post(() -> {
                    if (token == generation) message(detail);
                });
            }
        });
    }

    private void present(JSONObject proposal) {
        try {
            String kind = proposal.getString("action");
            if ("done".equals(kind) || "blocked".equals(kind)) {
                message(("done".equals(kind) ? "Model reports completion." : "Model needs help.")
                        + "\n" + proposal.getString("message"));
                return;
            }
            VisualAction action = VisualAction.parse(proposal);
            if (repeatsUnchangedStep(action)) {
                message("Pilot paused because the proposed action repeats an attempt on the same screen.");
                return;
            }
            String target = proposal.optString("target");
            execute(action, target.substring(0, Math.min(160, target.length())));
        } catch (Exception error) {
            message("OpenAI did not return a valid screen action.");
        }
    }

    private void execute(VisualAction action, String target) {
        Frame original = review;
        capture(fresh -> {
            if (original.windowId() != fresh.windowId() || original.rotation() != fresh.rotation()
                    || original.width() != fresh.width() || original.height() != fresh.height()
                    || !visuallyMatches(original.image(), fresh.image(), action)) {
                message("The screen changed. Capture it again before acting.");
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
            message("Android could not perform the action.");
            return;
        }
        actions++;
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
        if (actions >= MAX_ACTIONS) {
            message("Pilot paused after " + MAX_ACTIONS + " actions.");
            return;
        }
        cancelStep();
        show("Pilot is running (" + actions + "/" + MAX_ACTIONS + " actions)");
        long token = generation;
        main.postDelayed(() -> {
            if (token == generation) step();
        }, 850);
    }

    private void message(String value) {
        cancelStep();
        show(value);
        button("Continue task", () -> {
            actions = 0;
            step();
        });
    }

    private void show(String title) {
        panel.removeAllViews();
        panel.setPadding(dp(8), dp(8), dp(8), dp(8));
        int width = Math.min(dp(255), getResources().getDisplayMetrics().widthPixels - dp(30));
        TextView header = text(title, 15);
        header.setMaxHeight(dp(105));
        header.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        panel.addView(header, width, LinearLayout.LayoutParams.WRAP_CONTENT);
        button("Stop Pilot", this::end);
        panel.setVisibility(View.VISIBLE);
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.rgb(23, 33, 47));
        view.setTextSize(size);
        return view;
    }

    private void button(String label, Runnable action) { addButton(panel, label, action); }

    private void addButton(LinearLayout parent, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

}
