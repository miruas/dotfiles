package dev.miruas.code;

public final class ChatFormatTest {
    public static void main(String[] args) {
        assert ChatFormat.percent(9461, 200000).equals("5%");
        assert ChatFormat.percent(11736, 200000).equals("6%");
        assert ChatFormat.percent(0, 0).equals("–");
        assert ChatFormat.percent(0, 100).equals("0%");
        assert ChatFormat.percent(1, 50000).equals("<1%");
        assert ChatFormat.percent(199999, 200000).equals(">99%");
        assert ChatFormat.percent(300000, 200000).equals("100%");
        assert ChatFormat.tokens(1).equals("1 token");
        assert ChatFormat.tokens(10401).equals("10,401 tokens");
        assert ChatFormat.time(308).equals("308 ms");
        assert ChatFormat.time(1900).equals("1.9 s");
        assert ChatFormat.time(56000).equals("56 s");
        assert ChatFormat.time(65555).equals("1 min 5 s");
        assert ChatFormat.bucket("cm_catalog").equals("Tool catalog");
        assert ChatFormat.name("computer-use").equals("Computer Use");
        assert ChatFormat.name("custom").equals("custom");
        assert ChatFormat.suggest("/") && ChatFormat.suggest("/Co");
        assert !ChatFormat.suggest("/review HEAD") && !ChatFormat.suggest("please /review");
        assert !ChatFormat.suggest("/example/project");
        for (var key : ChatFormat.SHORTCUTS) {
            assert ChatFormat.shortcut("/" + key).equals(key);
            assert ChatFormat.args("/" + key).isEmpty();
        }
        assert ChatFormat.shortcut("/REVIEW    my changes").equals("review");
        assert ChatFormat.args("/review    my changes").equals("my changes");
        assert ChatFormat.shortcut("/review\nnotes").equals("review");
        for (var normal : new String[]{"/", "A /command", " /new", "/init.py", "/review/changes", "/bash", "/example/project"})
            assert ChatFormat.shortcut(normal).isEmpty();
        System.out.println("OpenCode chat shortcuts, context and activity formatting passed");
    }
}
