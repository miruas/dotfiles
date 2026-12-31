package dev.miruas.code;

import java.util.List;
import java.util.Locale;

/** Shared by the inline shortcuts, the command list and the explicit send path. */
final class ChatFormat {
    static final List<String> SHORTCUTS = List.of("skills", "context", "models", "agent", "reasoning",
        "photo", "new", "sessions", "terminal", "compact", "review", "init");
    private ChatFormat() {}

    static String shortcut(String text) {
        if (!text.startsWith("/")) return "";
        String key = text.stripTrailing().split("\\s+", 2)[0].substring(1).toLowerCase(Locale.ROOT);
        return SHORTCUTS.contains(key) ? key : "";
    }

    static String args(String text) {
        String[] pieces = text.stripTrailing().split("\\s+", 2);
        return pieces.length == 2 ? pieces[1] : "";
    }

    static boolean suggest(String text) { return text.matches("/[A-Za-z]{0,12}"); }

    static String number(long n) { return String.format(Locale.US, "%,d", Math.max(0, n)); }

    static String tokens(long count) { return number(count) + (count == 1 ? " token" : " tokens"); }

    static String percent(long used, long limit) {
        if (limit <= 0) return "–";
        if (used <= 0) return "0%";
        double n = 100.0 * used / limit;
        if (n < 1) return "<1%";
        if (n > 99 && used < limit) return ">99%";
        return Math.min(100L, Math.round(n)) + "%";
    }

    static String name(String id) {
        if ("computer-use".equals(id)) return "Computer Use";
        return id;
    }

    static String time(long ms) {
        if (ms < 1000) return Math.max(0, ms) + " ms";
        if (ms < 10000) return String.format(Locale.US, "%.1f s", ms / 1000.0);
        if (ms < 60000) return ms / 1000 + " s";
        return ms / 60000 + " min " + ms / 1000 % 60 + " s";
    }

    static String bucket(String id) {
        return switch (id) {
            case "agents_local" -> "Project instructions";
            case "agents_global" -> "Global instructions";
            case "cm_catalog" -> "Tool catalog";
            case "mcp" -> "MCP servers";
            case "codemode" -> "Code mode";
            case "chat" -> "Messages";
            case "baseline" -> "System instructions";
            default -> id.isBlank() ? "Other" : id.substring(0,1).toUpperCase(Locale.ROOT) + id.substring(1);
        };
    }
}
