package app.view3d.stl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Picks up a model the user just saved to Downloads (e.g. from the Claude viewer) and opens it. */
class Downloads {
    private static final long FRESH = 30 * 60 * 1000L;
    private static final String MODEL = ".*\\.(stl|3mf|step|stp|iges|igs)$";
    private final Activity act;

    Downloads(Activity a) { act = a; }

    static boolean isModelName(String n) { return n.toLowerCase(Locale.ROOT).matches(MODEL); }

    boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try { return (Boolean) Environment.class.getMethod("isExternalStorageManager").invoke(null); }
            catch (Exception e) { return false; }
        }
        return act.checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") == PackageManager.PERMISSION_GRANTED;
    }

    /** Asks once (or always when explicit) for access to Downloads. */
    void askAccess(boolean explicit) {
        final SharedPreferences prefs = act.getSharedPreferences("dl", 0);
        if (!explicit && prefs.getBoolean("asked", false)) return;
        prefs.edit().putBoolean("asked", true).apply();
        new AlertDialog.Builder(act)
            .setTitle(R.string.dl_title)
            .setMessage(R.string.dl_msg)
            .setPositiveButton(R.string.dl_allow, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            act.startActivity(new Intent("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION",
                                Uri.parse("package:" + act.getPackageName())));
                        } catch (Exception e) {
                            try { act.startActivity(new Intent("android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION")); } catch (Exception e2) { }
                        }
                    } else {
                        act.requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, 7);
                    }
                }
            })
            .setNegativeButton(R.string.later_btn, null)
            .show();
    }

    /** The newest model (or zip holding one) saved in the last minutes and not opened yet, or null. */
    File fresh() {
        if (!hasAccess()) return null;
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        long now = System.currentTimeMillis();
        SharedPreferences prefs = act.getSharedPreferences("dl", 0);
        String seen = prefs.getString("seen", "");
        File best = null;
        best = scan(dir, now, seen, best, 0);
        return best;
    }

    /** Diagnostics + recent models for the in-app "Downloads" panel. */
    String info() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("access", hasAccess());
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            o.put("dir", dl.getAbsolutePath());
            o.put("seen", act.getSharedPreferences("dl", 0).getString("seen", ""));
            java.util.ArrayList<File> models = new java.util.ArrayList<>(), any = new java.util.ArrayList<>();
            long since = System.currentTimeMillis() - 14L * 24 * 3600 * 1000;
            collect(dl, 0, 2, since, models, any);
            collect(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), 0, 1, since, models, any);
            collect(Environment.getExternalStorageDirectory(), 0, 0, since, models, any);
            java.util.Comparator<File> byTime = new java.util.Comparator<File>() {
                public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
            };
            java.util.Collections.sort(models, byTime);
            java.util.Collections.sort(any, byTime);
            o.put("models", arr(models, 30));
            o.put("recent", arr(any, 6));
            return o.toString();
        } catch (Exception e) {
            return "{\"error\":\"" + String.valueOf(e).replace("\"", "'") + "\"}";
        }
    }

    private static org.json.JSONArray arr(java.util.List<File> l, int max) throws Exception {
        org.json.JSONArray a = new org.json.JSONArray();
        for (int i = 0; i < l.size() && i < max; i++) {
            File f = l.get(i);
            org.json.JSONObject j = new org.json.JSONObject();
            j.put("name", f.getName()); j.put("path", f.getAbsolutePath()); j.put("mtime", f.lastModified()); j.put("size", f.length());
            a.put(j);
        }
        return a;
    }

    private void collect(File dir, int depth, int max, long since, java.util.List<File> models, java.util.List<File> any) {
        File[] list = dir == null ? null : dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) { if (depth < max && !f.getName().equals("Android")) collect(f, depth + 1, max, since, models, any); continue; }
            if (f.lastModified() < since) continue;
            any.add(f);
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (isModelName(n) || (n.endsWith(".zip") && zipHasModel(f))) models.add(f);
        }
    }

    void markSeen(File f) {
        act.getSharedPreferences("dl", 0).edit().putString("seen", key(f)).apply();
    }

    private static String key(File f) { return f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length(); }

    private File scan(File dir, long now, String seen, File best, int depth) {
        File[] list = dir == null ? null : dir.listFiles();
        if (list == null) return best;
        for (File f : list) {
            if (f.isDirectory()) { if (depth < 1 && !f.getName().startsWith(".")) best = scan(f, now, seen, best, depth + 1); continue; }
            long m = f.lastModified();
            if (now - m > FRESH || m - now > 60000) continue;
            if (best != null && m <= best.lastModified()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            boolean ok = isModelName(n) || (n.endsWith(".zip") && zipHasModel(f));
            if (!ok || key(f).equals(seen)) continue;
            best = f;
        }
        return best;
    }

    private static boolean zipHasModel(File f) {
        ZipFile z = null;
        try {
            z = new ZipFile(f);
            Enumeration<? extends ZipEntry> en = z.entries();
            boolean model = false;
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.matches("(?i)3D/.*\\.model")) return false; // a 3MF renamed to zip is fine too, but keep it simple
                if (isModelName(n)) model = true;
            }
            return model;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (z != null) z.close(); } catch (Exception e) { }
        }
    }
}
