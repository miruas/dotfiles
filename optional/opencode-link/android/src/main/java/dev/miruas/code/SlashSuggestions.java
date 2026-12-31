package dev.miruas.code;

import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import java.util.Locale;
import java.util.function.Consumer;

/** Command completions leave the actual draft intact until a choice is made. */
final class SlashSuggestions extends HorizontalScrollView {
    private final Ui ui;
    private final LinearLayout row;
    private final Consumer<String> choose;
    private String previous = "";

    SlashSuggestions(Ui ui, Consumer<String> choose) {
        super(ui);
        this.ui = ui;
        this.choose = choose;
        row = ui.row();
        setHorizontalScrollBarEnabled(false);
        addView(row);
        setVisibility(GONE);
    }

    void update(String draft, boolean enabled) {
        String prefix = enabled && ChatFormat.suggest(draft) ? draft.toLowerCase(Locale.ROOT) : "";
        if (prefix.equals(previous)) return;
        previous = prefix;
        row.removeAllViews();
        if (!prefix.isEmpty()) {
            for (var key : ChatFormat.SHORTCUTS) {
                String text = "/" + key;
                if (text.startsWith(prefix)) row.addView(ui.action(text, () -> choose.accept(key)));
            }
            if (row.getChildCount() > 0)
                row.addView(ui.action("All commands", () -> choose.accept("commands")),ui.size(Ui.WRAP,48));
            scrollTo(0,0);
        }
        boolean show = row.getChildCount() > 0;
        if (show && getVisibility() == GONE) Motion.enter(row, ui.dp(4), 1, 165);
        setVisibility(show ? VISIBLE : GONE);
    }
}
