package dev.miruas.code;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.UUID;
import java.util.function.IntConsumer;
import org.json.JSONObject;

/** Decodes the system picker's grant. Only a resized, re-encoded JPEG can cross the relay. */
final class Photo {
    static final int LIMIT = 3;
    static final int BYTES = 320 * 1024;
    private static final int CHUNK = 13200;
    final Bitmap thumb;
    final byte[] image;

    private Photo(Bitmap thumb, byte[] image) {
        this.thumb = thumb;
        this.image = image;
    }

    static Photo decode(Context context, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException();
        var source = ImageDecoder.createSource(context.getContentResolver(), uri);
        Bitmap raw = ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            int width = info.getSize().getWidth(), height = info.getSize().getHeight();
            if (width < 1 || height < 1 || (long)width * height > 180_000_000L)
                throw new IllegalArgumentException();
            double scale = Math.min(1.0, 1600.0 / Math.max(width, height));
            decoder.setTargetSize(Math.max(1, (int)(width * scale)), Math.max(1, (int)(height * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        Bitmap frame = Bitmap.createBitmap(raw.getWidth(), raw.getHeight(), Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(frame);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(raw, 0, 0, null);
        raw.recycle();
        try {
            var output = new ByteArrayOutputStream();
            for (int attempt = 0; attempt < 6; attempt++) {
                output.reset();
                if (!frame.compress(Bitmap.CompressFormat.JPEG, attempt == 0 ? 87 : 77, output))
                    throw new IOException();
                if (output.size() <= BYTES) {
                    float factor = Math.min(1f, 240f / Math.max(frame.getWidth(), frame.getHeight()));
                    var preview = Bitmap.createScaledBitmap(frame, Math.max(1, Math.round(frame.getWidth()*factor)),
                        Math.max(1, Math.round(frame.getHeight()*factor)), true);
                    if (preview == frame) frame = null;
                    return new Photo(preview, output.toByteArray());
                }
                if (attempt == 0) continue;
                Bitmap next = Bitmap.createScaledBitmap(frame, Math.max(1, frame.getWidth()*3/4),
                    Math.max(1, frame.getHeight()*3/4), true);
                if (next == frame) break;
                frame.recycle();
                frame = next;
            }
            throw new IOException();
        } finally {
            if (frame != null) frame.recycle();
        }
    }

    String upload(Channel channel, String sid, IntConsumer progress) throws Exception {
        String id = UUID.randomUUID().toString().replace("-", "");
        for (int i = 0; i < image.length; i += CHUNK) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            int end = Math.min(image.length, i + CHUNK);
            String chunk = Base64.getUrlEncoder().encodeToString(java.util.Arrays.copyOfRange(image, i, end));
            JSONObject request = ChatActivity.json("op","photo", "sid",sid, "upload",id, "data",chunk,
                "offset",Integer.toString(i), "size",Integer.toString(image.length));
            JSONObject result = channel.request(request);
            if (result.optInt("received", -1) != end) throw new Channel.Failure("photo");
            progress.accept(end - i);
        }
        return id;
    }
}
