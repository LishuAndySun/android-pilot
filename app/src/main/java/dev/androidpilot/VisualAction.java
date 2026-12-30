package dev.androidpilot;

import org.json.JSONException;
import org.json.JSONObject;

record VisualAction(String kind, int x, int y, int endX, int endY, String text) {
    static VisualAction parse(JSONObject proposal) throws JSONException {
        String kind = proposal.getString("action");
        return switch (kind) {
            case "tap" -> new VisualAction(kind, coordinate(proposal, "x"),
                    coordinate(proposal, "y"), -1, -1, "");
            case "swipe" -> new VisualAction(kind, coordinate(proposal, "x"),
                    coordinate(proposal, "y"), coordinate(proposal, "end_x"),
                    coordinate(proposal, "end_y"), "");
            case "type" -> {
                String text = proposal.getString("text");
                if (text.isEmpty() || text.length() > 2000 || text.codePoints().anyMatch(value ->
                        Character.isISOControl(value) || Character.getType(value) == Character.FORMAT)) {
                    throw new JSONException("Invalid text.");
                }
                yield new VisualAction(kind, -1, -1, -1, -1, text);
            }
            default -> throw new JSONException("Unknown action.");
        };
    }

    private static int coordinate(JSONObject proposal, String name) throws JSONException {
        Object value = proposal.get(name);
        if (!(value instanceof Number number)) throw new JSONException("Invalid coordinate.");
        double coordinate = number.doubleValue();
        if (coordinate < 0 || coordinate > 999 || coordinate != number.intValue()) {
            throw new JSONException("Invalid coordinate.");
        }
        return number.intValue();
    }

    static float pixel(int coordinate, float size) {
        return coordinate * (size - 1) / 999f;
    }

}
