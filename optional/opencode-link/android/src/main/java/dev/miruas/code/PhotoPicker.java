package dev.miruas.code;

import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;

/** Grants cover only the photos selected by the owner. No device-wide media permission. */
final class PhotoPicker {
    private static final int REQUEST = 302;
    private final Ui ui;
    private final ComposerFiles files;
    private final ExecutorService io;
    private final Supplier<String> current;
    private final Runnable changed;
    private String target;
    private boolean decoding;

    PhotoPicker(Ui ui, ComposerFiles files, ExecutorService io, Supplier<String> current, Runnable changed) {
        this.ui = ui;
        this.files = files;
        this.io = io;
        this.current = current;
        this.changed = changed;
    }

    String pending() { return target; }
    void resume(String pending) { target = pending; }
    boolean busy() { return decoding; }

    void launch() {
        if (decoding || target != null) return;
        int slots = files.room();
        if (slots == 0) {
            Toast.makeText(ui, "Up to three photos per message",Toast.LENGTH_SHORT).show();
            return;
        }
        Intent pick = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
        if (slots > 1) pick.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX,slots);
        target = current.get();
        try { ui.startActivityForResult(pick, REQUEST); }
        catch (android.content.ActivityNotFoundException unavailable) {
            target = null;
            Toast.makeText(ui,"Photo picker unavailable",Toast.LENGTH_SHORT).show();
        }
    }

    void result(int request, int resultCode, Intent data) {
        if (request != REQUEST) return;
        String id = target;
        target = null;
        if (resultCode != Ui.RESULT_OK || data == null) return;
        if (!current.get().equals(id)) {
            Toast.makeText(ui,"The chat changed. Select the photos again.",Toast.LENGTH_LONG).show();
            return;
        }
        var uris = new LinkedHashSet<Uri>();
        if (data.getData() != null) uris.add(data.getData());
        var list = data.getClipData();
        if (list != null) for (int i = 0; i < list.getItemCount() && uris.size() < files.room(); i++)
            if (list.getItemAt(i).getUri() != null) uris.add(list.getItemAt(i).getUri());
        if (uris.isEmpty()) return;
        decoding = true;
        changed.run();
        io.execute(() -> {
            var photos = new ArrayList<Photo>();
            for (var uri : uris) {
                if (Thread.currentThread().isInterrupted()) return;
                try { photos.add(Photo.decode(ui.getApplicationContext(),uri)); }
                catch (Exception unavailable) { /* Other selected images may still be valid. */ }
            }
            ui.runOnUiThread(() -> {
                if (ui.isDestroyed()) return;
                decoding = false;
                if (id.equals(current.get())) {
                    files.add(photos);
                    if (photos.size() != uris.size())
                        Toast.makeText(ui,"Couldn’t read one or more images",Toast.LENGTH_LONG).show();
                } else changed.run();
            });
        });
    }
}
