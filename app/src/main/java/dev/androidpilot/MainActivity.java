package dev.androidpilot;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import static dev.androidpilot.PilotUi.*;

public final class MainActivity extends Activity {
    private TextView status;
    private EditText key, model, task;
    private Button start, stop;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        LinearLayout form = column();
        form.setFocusableInTouchMode(true);
        form.setPadding(dp(this, 20), dp(this, 20), dp(this, 20), dp(this, 24));
        scroll.addView(form);
        setContentView(scroll);
        getWindow().getInsetsController().setSystemBarsAppearance(
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        add(form, text(this, "安卓领航", 34, INK, true), 0);
        add(form, text(this, "说出你想完成的任务，领航会根据屏幕截图操作手机。", 15, MUTED, false), 6);

        LinearLayout connection = card();
        status = text(this, "", 16, GREEN, true);
        add(connection, status, 0);
        add(connection, button(this, "打开无障碍设置", false,
                () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))), 10);
        add(form, connection, 20);

        LinearLayout setup = card();
        add(setup, text(this, "任务设置", 22, INK, true), 0);
        task = field(setup, "任务指令", "例如：打开哔哩哔哩，搜索猫咪视频",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0x1101);
        task.setMinLines(2);
        task.setGravity(Gravity.TOP | Gravity.START);
        key = field(setup, "OpenAI 密钥", "输入你的接口密钥",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0x1102);
        key.setSaveEnabled(false);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        key.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        model = field(setup, "视觉模型", "", InputType.TYPE_CLASS_TEXT, 0x1103);
        model.setText("gpt-6.1-terra");
        add(form, setup, 14);

        start = button(this, "准备任务", true, this::startSession);
        stop = button(this, "结束当前任务", false, () -> {
            if (PilotService.current != null) PilotService.current.end();
            refresh();
        });
        add(form, start, 16);
        add(form, stop, 8);
        add(form, text(this, "点按悬浮窗的「开始执行」后，截图会发送至 OpenAI，操作将自动执行。", 13,
                MUTED, false), 10);
    }

    @Override protected void onStart() {
        super.onStart();
        PilotService.stateListener = this::refresh;
        refresh();
    }

    @Override protected void onStop() {
        PilotService.stateListener = null;
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        PilotService service = PilotService.current;
        boolean active = service != null && service.active();
        status.setText(active ? "任务已就绪，请使用悬浮窗"
                : service != null ? "无障碍服务已连接" : "请先开启无障碍服务");
        status.setTextColor(service == null ? ERROR : GREEN);
        start.setEnabled(service != null && !active);
        start.setAlpha(start.isEnabled() ? 1f : 0.65f);
        stop.setVisibility(active ? View.VISIBLE : View.GONE);
    }

    private void startSession() {
        PilotService service = PilotService.current;
        if (service == null) {
            refresh();
            return;
        }
        if (!required(task) || !required(key) || !required(model)) return;
        if (service.begin(value(key), value(model), value(task))) {
            key.setText("");
            android.view.inputmethod.InputMethodManager keyboard =
                    getSystemService(android.view.inputmethod.InputMethodManager.class);
            keyboard.hideSoftInputFromWindow(start.getWindowToken(), 0);
            refresh();
            moveTaskToBack(true);
        } else {
            status.setText("无法打开悬浮窗，请重新开启无障碍服务后再试。");
            status.setTextColor(ERROR);
        }
    }

    private static boolean required(EditText field) {
        if (!value(field).isEmpty()) return true;
        field.setError("请填写此项");
        field.requestFocus();
        return false;
    }

    private static String value(EditText field) {
        return field.getText().toString().trim();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card() {
        LinearLayout layout = column();
        int padding = dp(this, 16);
        layout.setPadding(padding, padding, padding, padding);
        layout.setBackground(shape(this, SURFACE, 20, BORDER));
        return layout;
    }

    private void add(LinearLayout layout, View view, int gap) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(this, gap);
        layout.addView(view, params);
    }

    private EditText field(LinearLayout layout, String name, String hint, int type, int id) {
        TextView label = text(this, name, 14, INK, true);
        label.setLabelFor(id);
        add(layout, label, 12);
        EditText field = new EditText(this);
        field.setId(id);
        field.setHint(hint);
        field.setInputType(type);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setMinHeight(dp(this, 48));
        field.setPadding(dp(this, 12), dp(this, 9), dp(this, 12), dp(this, 9));
        field.setBackground(shape(this, BACKGROUND, 12, BORDER));
        add(layout, field, 4);
        return field;
    }
}
