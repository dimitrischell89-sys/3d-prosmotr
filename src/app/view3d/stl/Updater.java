package app.view3d.stl;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks GitHub releases for a newer APK and installs it through PackageInstaller. */
class Updater {
    static final String ACTION_STATUS = "app.view3d.stl.INSTALL_STATUS";
    private static final String API = "https://api.github.com/repos/dimitrischell89-sys/3d-prosmotr/releases/latest";
    private static final long INTERVAL = 6 * 3600 * 1000L;

    private final Activity act;

    Updater(Activity a) { act = a; }

    /** Quiet check: shows a dialog only when a newer version exists. */
    void check(final boolean manual) {
        final SharedPreferences prefs = act.getSharedPreferences("upd", 0);
        long last = prefs.getLong("last", 0);
        if (!manual && System.currentTimeMillis() - last < INTERVAL) return;
        new Thread(new Runnable() {
            public void run() {
                try {
                    JSONObject rel = new JSONObject(new String(get(API, null), "UTF-8"));
                    prefs.edit().putLong("last", System.currentTimeMillis()).apply();
                    final String ver = rel.getString("tag_name").replaceFirst("^[vV]", "");
                    String apk = null;
                    JSONArray assets = rel.getJSONArray("assets");
                    for (int i = 0; i < assets.length(); i++) {
                        String u = assets.getJSONObject(i).getString("browser_download_url");
                        if (u.endsWith(".apk")) { apk = u; break; }
                    }
                    final String url = apk;
                    final String notes = rel.optString("body", "");
                    final boolean newer = url != null && compare(ver, current()) > 0;
                    act.runOnUiThread(new Runnable() {
                        public void run() {
                            if (newer) offer(ver, notes, url);
                            else if (manual) toast(act.getString(R.string.up_to_date, current()));
                        }
                    });
                } catch (final Exception e) {
                    if (manual) act.runOnUiThread(new Runnable() {
                        public void run() { toast(act.getString(R.string.check_failed)); }
                    });
                }
            }
        }).start();
    }

    private void offer(String ver, String notes, final String url) {
        if (act.isFinishing()) return;
        new AlertDialog.Builder(act)
            .setTitle(act.getString(R.string.update_available, ver))
            .setMessage(notes.isEmpty() ? act.getString(R.string.install_q) : notes)
            .setPositiveButton(act.getString(R.string.update_btn), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { download(url); }
            })
            .setNegativeButton(act.getString(R.string.later_btn), null)
            .show();
    }

    private void download(final String url) {
        final ProgressDialog pd = new ProgressDialog(act);
        pd.setMessage(act.getString(R.string.downloading));
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] data = get(url, pd);
                    install(data);
                    act.runOnUiThread(new Runnable() { public void run() { pd.dismiss(); } });
                } catch (final Exception e) {
                    act.runOnUiThread(new Runnable() {
                        public void run() { pd.dismiss(); toast(act.getString(R.string.download_error, String.valueOf(e.getMessage()))); }
                    });
                }
            }
        }).start();
    }

    private void install(byte[] apk) throws Exception {
        PackageInstaller pi = act.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(act.getPackageName());
        int id = pi.createSession(p);
        PackageInstaller.Session s = pi.openSession(id);
        OutputStream out = s.openWrite("update.apk", 0, apk.length);
        out.write(apk);
        s.fsync(out);
        out.close();
        Intent i = new Intent(act, MainActivity.class).setAction(ACTION_STATUS);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | 0x02000000; // FLAG_MUTABLE: the system adds the status extras
        PendingIntent pend = PendingIntent.getActivity(act, id, i, flags);
        s.commit(pend.getIntentSender());
        s.close();
    }

    /** Called from MainActivity.onNewIntent with the installer's status. */
    void onStatus(Intent i) {
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = (Intent) i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(confirm);
            }
        } else if (st != PackageInstaller.STATUS_SUCCESS && st != -999) {
            String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (st != PackageInstaller.STATUS_FAILURE_ABORTED) toast(act.getString(R.string.not_installed) + (msg != null ? ": " + msg : ""));
        }
    }

    String current() {
        try {
            return act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9].*$", "")); } catch (Exception e) { return 0; }
    }

    private static byte[] get(String url, final ProgressDialog pd) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Accept", url.contains("api.github.com") ? "application/vnd.github+json" : "application/octet-stream");
        c.setRequestProperty("User-Agent", "3d-prosmotr-app");
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        final int total = c.getContentLength();
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream(total > 0 ? total : 1 << 16);
        byte[] buf = new byte[1 << 16];
        int n, got = 0;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            got += n;
            if (pd != null && total > 0) pd.setProgress((int) (got * 100L / total));
        }
        in.close();
        c.disconnect();
        return bo.toByteArray();
    }

    private void toast(String m) { Toast.makeText(act, m, Toast.LENGTH_LONG).show(); }
}
