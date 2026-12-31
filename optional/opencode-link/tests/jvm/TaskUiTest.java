package dev.miruas.code;

public final class TaskUiTest {
    public static void main(String[] args) {
        assert Gestures.bounded(-1) == 0;
        assert Gestures.bounded(1.3f) == 1;
        assert !Gestures.horizontal(14, 48, 8);
        assert !Gestures.horizontal(5, 1, 8);
        assert Gestures.horizontal(-51, 8, 8);
        assert !Gestures.reveal(.18f, 0, 550, false);
        assert Gestures.reveal(.4f, 100, 550, false);
        assert !Gestures.reveal(.4f, 0, 550, true);
        assert Gestures.reveal(.2f, 680, 550, false);
        assert !Gestures.reveal(.8f, -860, 550, true);
        assert !Gestures.dismissSheet(50, 450, 110, 840);
        assert Gestures.dismissSheet(125, 450, 110, 840);
        assert Gestures.dismissSheet(20, 450, 1000, 840);
        assert !Gestures.dismissSheet(145, 450, -1000, 840);
        for (String item : new String[]{"waiting", "working", "queued", "review"})
            assert !TaskPhase.decode(item).terminal;
        for (String item : new String[]{"done", "stopped", "failed"})
            assert TaskPhase.decode(item).terminal;
        assert TaskPhase.decode("done").title.equals("Task complete");
        assert !TaskPhase.RETRY.terminal && TaskPhase.UNKNOWN.terminal;
        try { TaskPhase.decode("not a task status"); throw new AssertionError(); }
        catch (IllegalArgumentException expected) {}
        System.out.println("OpenCode gestures and task states passed");
    }
}
