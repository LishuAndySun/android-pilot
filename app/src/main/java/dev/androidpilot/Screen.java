package dev.androidpilot;

import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class Screen implements AutoCloseable {
    private record Control(AccessibilityNodeInfo node, String label, List<String> actions) {}

    final String packageName;
    final int windowId;
    final JSONArray elements = new JSONArray();
    private final List<Control> controls = new ArrayList<>();
    private int visited;

    Screen(AccessibilityNodeInfo root) throws JSONException {
        packageName = clean(root.getPackageName());
        windowId = root.getWindowId();
        try {
            visit(root, 0);
        } catch (Exception error) {
            close();
            throw error;
        }
    }

    private void visit(AccessibilityNodeInfo node, int depth) throws JSONException {
        if (++visited > 500 || depth > 36 || elements.length() >= 100) return;
        if (node.isPassword() || (android.os.Build.VERSION.SDK_INT >= 34
                && node.isAccessibilityDataSensitive())) return;
        if (node.isVisibleToUser() && packageName.equals(clean(node.getPackageName()))) {
            String label = clean(node.getText());
            String description = clean(node.getContentDescription());
            if (label.isEmpty()) label = description;
            List<String> actions = new ArrayList<>();
            if (node.isEnabled()) {
                for (AccessibilityNodeInfo.AccessibilityAction action : node.getActionList()) {
                    switch (action.getId()) {
                        case AccessibilityNodeInfo.ACTION_CLICK -> actions.add("click");
                        case AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> actions.add("scroll_forward");
                        case AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> actions.add("scroll_backward");
                        case AccessibilityNodeInfo.ACTION_SET_TEXT -> {
                            if (node.isEditable()) actions.add("set_text");
                        }
                    }
                }
            }
            if (!label.isEmpty() || !actions.isEmpty()) {
                JSONObject element = new JSONObject().put("label", label)
                        .put("class", clean(node.getClassName()));
                if (!actions.isEmpty()) {
                    controls.add(new Control(AccessibilityNodeInfo.obtain(node), label, actions));
                    element.put("id", controls.size()).put("actions", new JSONArray(actions));
                }
                elements.put(element);
            }
        }
        for (int index = 0; index < node.getChildCount() && visited < 500 && elements.length() < 100; index++) {
            AccessibilityNodeInfo child = node.getChild(index);
            if (child == null) continue;
            try {
                visit(child, depth + 1);
            } finally {
                child.recycle();
            }
        }
    }

    private static String clean(CharSequence value) {
        if (value == null) return "";
        return value.subSequence(0, Math.min(value.length(), 240)).toString();
    }

    private Control control(int id, String action) {
        if (id < 1 || id > controls.size()) throw new IllegalArgumentException("Unknown control.");
        Control target = controls.get(id - 1);
        if (!target.actions.contains(action)) throw new IllegalArgumentException("Unsupported action.");
        return target;
    }

    String describe(int id, String action, String text) {
        Control target = control(id, action);
        String label = target.label.isBlank() ? "control #" + id : target.label;
        return switch (action) {
            case "click" -> "Tap " + label;
            case "scroll_forward" -> "Scroll forward on " + label;
            case "scroll_backward" -> "Scroll backward on " + label;
            case "set_text" -> "Replace text in " + label + " with:\n" + text;
            default -> throw new IllegalArgumentException("Unknown action.");
        };
    }

    boolean matches(Screen current, int id) {
        return windowId == current.windowId && packageName.equals(current.packageName)
                && elements.toString().equals(current.elements.toString())
                && controls.get(id - 1).node.equals(current.controls.get(id - 1).node);
    }

    boolean perform(int id, String action, String text) {
        AccessibilityNodeInfo node = control(id, action).node;
        return switch (action) {
            case "click" -> node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            case "scroll_forward" -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            case "scroll_backward" -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            case "set_text" -> {
                Bundle arguments = new Bundle();
                arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                yield node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
            }
            default -> false;
        };
    }

    @Override public void close() {
        for (Control control : controls) control.node.recycle();
        controls.clear();
    }
}
