package dev.androidpilot;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class PilotService extends AccessibilityService {
    static PilotService current;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newCachedThreadPool();
    private WindowManager windows;
    private LinearLayout panel;
    private String key, model, task, targetPackage, lastAction;
    private Screen review;
    private Future<?> request;
    private long generation;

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
        lastAction = "";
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
        params.y = dp(50);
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
        key = model = task = targetPackage = lastAction = null;
    }

    private void cancelStep() {
        generation++;
        if (request != null) {
            request.cancel(true);
            request = null;
        }
        if (review != null) {
            review.close();
            review = null;
        }
    }

    private void collapse() {
        cancelStep();
        panel.removeAllViews();
        panel.setPadding(0, 0, 0, 0);
        button("Pilot", this::preview);
    }

    private Screen capture() throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("No readable app is active.");
        try {
            CharSequence app = root.getPackageName();
            if (app == null || getPackageName().contentEquals(app)
                    || "com.android.systemui".contentEquals(app)) {
                throw new IllegalStateException("Switch to the app you want to control.");
            }
            if (targetPackage != null && !targetPackage.contentEquals(app)) {
                throw new IllegalStateException("Return to " + targetPackage + " or end this session.");
            }
            return new Screen(root);
        } finally {
            root.recycle();
        }
    }

    private void preview() {
        cancelStep();
        try {
            review = capture();
            if (review.elements.length() == 0) {
                message("This screen exposes no readable controls.");
                return;
            }
            JSONObject context = new JSONObject().put("task", task).put("app", review.packageName)
                    .put("previous_action", lastAction).put("screen", review.elements);
            show("Review before sending", context.toString(2));
            button("Send to OpenAI", () -> plan(context));
        } catch (Exception error) {
            message(error instanceof IllegalStateException ? error.getMessage() : "Could not read the screen.");
        }
    }

    private void plan(JSONObject context) {
        targetPackage = review.packageName;
        show("Waiting for OpenAI", null);
        long token = ++generation;
        String apiKey = key;
        String modelName = model;
        request = network.submit(() -> {
            try {
                JSONObject proposal = OpenAi.next(apiKey, modelName, context);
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
            String action = proposal.getString("action");
            if ("done".equals(action) || "blocked".equals(action)) {
                String result = proposal.getString("message");
                show("done".equals(action) ? "Model reports task complete" : "Model needs help", result);
                button("Review current screen", this::preview);
                return;
            }
            int id = proposal.getInt("id");
            String text = "set_text".equals(action) ? proposal.getString("text") : "";
            if (text.length() > 2000 || text.codePoints().anyMatch(value ->
                    Character.getType(value) == Character.FORMAT
                            || (Character.isISOControl(value) && value != '\n' && value != '\t'))) {
                throw new IllegalArgumentException("Invalid replacement text.");
            }
            String description = review.describe(id, action, text);
            show("Approve one action", description);
            button("Approve action", () -> execute(id, action, text, description));
        } catch (Exception error) {
            message("OpenAI proposed an action unavailable on the reviewed screen.");
        }
    }

    private void execute(int id, String action, String text, String description) {
        String outcome;
        try (Screen currentScreen = capture()) {
            if (!review.matches(currentScreen, id)) {
                outcome = "The screen changed. Review it again before acting.";
            } else if (currentScreen.perform(id, action, text)) {
                lastAction = description;
                outcome = "Android accepted the action. Review the result in the target app.";
            } else {
                outcome = "The target app rejected the action.";
            }
        } catch (Exception error) {
            outcome = "The target screen is unavailable. Review it again before acting.";
        }
        message(outcome);
    }

    private void message(String text) {
        cancelStep();
        show(text, null);
        button("Review current screen", this::preview);
    }

    private void show(String title, String detail) {
        panel.removeAllViews();
        panel.setPadding(dp(12), dp(12), dp(12), dp(12));
        int width = Math.min(dp(350), getResources().getDisplayMetrics().widthPixels - dp(32));
        TextView header = text(title);
        header.setTextSize(18);
        panel.addView(header, width, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (detail != null) {
            ScrollView scroll = new ScrollView(this);
            scroll.addView(text(detail));
            int height = Math.min(dp(228), getResources().getDisplayMetrics().heightPixels / 3);
            panel.addView(scroll, width, height);
        }
        LinearLayout controls = new LinearLayout(this);
        panel.addView(controls);
        addButton(controls, "Minimize", this::collapse);
        addButton(controls, "End session", this::end);
    }

    private TextView text(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.rgb(23, 33, 47));
        view.setTextSize(14);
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
