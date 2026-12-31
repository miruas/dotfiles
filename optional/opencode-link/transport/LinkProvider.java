package dev.miruas.infra;

import android.app.KeyguardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import org.json.JSONObject;

/**
 * Adapter for the separate, same-signer Android host. Subclass in the host app.
 * The host owns the authenticated connection and a one-use launch token.
 * Neither callback needs access to the chat keys.
 */
public abstract class LinkProvider extends ContentProvider {
    private static final String CLIENT = "dev.miruas.code";
    private static final String PERMISSION = "dev.miruas.infra.permission.CODE";

    /** Accept a recent, unused token minted in response to an unlocked user tap. */
    protected abstract boolean consumeLaunch(long page);

    /** Send once over a paired connection. Return the encrypted reply or throw on failure. */
    protected abstract String forward(String request, String box, boolean task) throws Exception;

    public static Intent open(long page) {
        return new Intent("dev.miruas.code.JOIN")
            .setClassName(CLIENT, CLIENT + ".FromInfra")
            .setIdentifier("link-" + page)
            .putExtra("page", page)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP |
                      Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    @Override public boolean onCreate() { return true; }

    @Override public final Bundle call(String method, String arg, Bundle extras) {
        Context app = requireContext();
        app.enforceCallingPermission(PERMISSION, "OpenCode Link only");
        if (!CLIENT.equals(getCallingPackage()) ||
                app.getPackageManager().checkSignatures(app.getPackageName(), CLIENT)
                    != PackageManager.SIGNATURE_MATCH) throw new SecurityException();
        long caller = Binder.clearCallingIdentity();
        try {
            boolean task = "task".equals(method);
            var lock = app.getSystemService(KeyguardManager.class);
            if (!task && lock.isDeviceLocked()) return error("locked");
            if ("join".equals(method)) {
                if (!consumeLaunch(Long.parseLong(arg))) return error("expired");
                var result = new Bundle();
                result.putBoolean("joined", true);
                return result;
            }
            if (!(task || "exchange".equals(method)) || arg == null || arg.length() > (task ? 260 : 28000))
                return error("invalid");
            var frame = new JSONObject(arg);
            if (frame.length() != 2 || !(frame.opt("request") instanceof String request) ||
                    !(frame.opt("box") instanceof String box) || !request.matches("[0-9a-f]{32}") ||
                    task != request.startsWith("00000000") ||
                    !box.matches("[A-Za-z0-9+/]{38,27000}={0,2}")) return error("invalid");
            String reply = forward(request, box, task);
            if (!task && lock.isDeviceLocked()) return error("locked");
            if (reply == null || reply.isEmpty() || reply.length() > (task ? 224 : 60000))
                return error("unconfirmed");
            var result = new Bundle();
            result.putString("box", reply);
            return result;
        } catch (Exception unavailable) {
            return error("unconfirmed");
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
    }

    private static Bundle error(String code) {
        var result = new Bundle();
        result.putString("error", code);
        return result;
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
}
