package io.github.abdurazaaqmohammed.feature.apk;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.File;
import jadx.api.JadxArgs;
import jadx.api.JadxDecompiler;

public final class SwbExportAction {
    public static void start(Context context, File apk) {
        Context app = context.getApplicationContext();
        Handler ui = new Handler(Looper.getMainLooper());
        Toast.makeText(app, "جاري التحويل... ماتقفلش التطبيق", Toast.LENGTH_LONG).show();
        new Thread(() -> {
            File tmp = new File(app.getCacheDir(), "swb_" + System.currentTimeMillis());
            String msg;
            try {
                PackageManager pm = app.getPackageManager();
                PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(), 0);
                if (info == null) throw new Exception("مقدرتش أقرا الـ APK");
                info.applicationInfo.sourceDir = apk.getPath();
                info.applicationInfo.publicSourceDir = apk.getPath();
                String name = pm.getApplicationLabel(info.applicationInfo).toString();

                JadxArgs args = new JadxArgs();
                args.setInputFile(apk);
                args.setOutDir(tmp);
                args.setThreadsCount(1);
                int errors;
                try (JadxDecompiler jadx = new JadxDecompiler(args)) {
                    jadx.load();
                    jadx.save();
                    errors = jadx.getErrorsCount();
                }

                File out = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), info.packageName + ".swb");
                SwbExporter.export(name, info.packageName, String.valueOf(info.versionCode),
                        String.valueOf(info.versionName),
                        new File(tmp, "sources"), new File(tmp, "resources"), out);
                msg = "تم: " + out.getPath() + " (أخطاء الفك: " + errors + ")";
            } catch (Throwable e) {
                msg = "فشل التحويل: " + e;
            } finally {
                delete(tmp);
            }
            String result = msg;
            ui.post(() -> Toast.makeText(app, result, Toast.LENGTH_LONG).show());
        }).start();
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }
}
