package dev.androidpilot;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private TextView status;
    private EditText key, model, task;
    private Button start, stop;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        form.setPadding(padding, padding, padding, padding);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroll.addView(form);
        setContentView(scroll);
        TextView title = label(form, "Android Pilot");
        title.setTextSize(32);
        label(form, "Enable Android Pilot in Accessibility settings, then enter a task. You can start from the home screen or an open app.");
        label(form, "Run Pilot sends screenshots to OpenAI and acts automatically until the task finishes or you stop it.");
        status = label(form, "");
        button(form, "Open Accessibility settings",
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        key = field(form, "OpenAI API key", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        model = field(form, "Chat Completions model", InputType.TYPE_CLASS_TEXT);
        model.setText("gpt-6.1-terra");
        task = field(form, "Task", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        task.setMinLines(3);
        start = button(form, "Start session", v -> startSession());
        stop = button(form, "End session", v -> {
            if (PilotService.current != null) PilotService.current.end();
            refresh();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        PilotService service = PilotService.current;
        boolean active = service != null && service.active();
        status.setText(active ? "Session active. Open the starting screen and tap Run Pilot."
                : service != null ? "Accessibility connected." : "Accessibility is off.");
        start.setEnabled(service != null && !active);
        stop.setEnabled(active);
    }

    private void startSession() {
        PilotService service = PilotService.current;
        if (service == null) {
            refresh();
            return;
        }
        if (!required(key) || !required(model) || !required(task)) return;
        if (service.begin(value(key), value(model), value(task))) {
            key.setText("");
            refresh();
            moveTaskToBack(true);
        } else {
            status.setText("Could not open the Pilot panel. Check Accessibility settings.");
        }
    }

    private static boolean required(EditText field) {
        if (!value(field).isEmpty()) return true;
        field.setError("Required");
        return false;
    }

    private static String value(EditText field) {
        return field.getText().toString().trim();
    }

    private TextView label(LinearLayout layout, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(16);
        layout.addView(label);
        return label;
    }

    private EditText field(LinearLayout layout, String name, int type) {
        EditText field = new EditText(this);
        field.setHint(name);
        field.setInputType(type);
        layout.addView(field);
        return field;
    }

    private Button button(LinearLayout layout, String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(listener);
        layout.addView(button);
        return button;
    }
}
