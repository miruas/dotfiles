package dev.miruas.code;

/** A notification can only display fixed copy. The status channel never transports chat text. */
enum TaskPhase {
    SENDING("Sending to PC", "Waiting for confirmation", false),
    WAITING("Starting task", "Waiting for OpenCode", false),
    QUEUED("Task queued", "Waiting for the PC to start", false),
    WORKING("Task in progress", "OpenCode is working on your PC", false),
    REVIEW("Input needed", "Open this chat to review the request", false),
    RETRY("Reconnecting", "Checking task status on your PC", false),
    DONE("Task complete", "Tap to read the reply", true),
    FAILED("Task failed", "Open this chat for details", true),
    STOPPED("Task stopped", "Open this chat to continue", true),
    UNKNOWN("Check this chat", "Task status could not be confirmed", true);

    final String title, detail;
    final boolean terminal;

    TaskPhase(String title, String detail, boolean terminal) {
        this.title = title;
        this.detail = detail;
        this.terminal = terminal;
    }

    static TaskPhase decode(String value) {
        return switch (value) {
            case "waiting" -> WAITING;
            case "queued" -> QUEUED;
            case "working" -> WORKING;
            case "review" -> REVIEW;
            case "done" -> DONE;
            case "failed" -> FAILED;
            case "stopped" -> STOPPED;
            default -> throw new IllegalArgumentException();
        };
    }
}
