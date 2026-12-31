package io.github.abdurazaaqmohammed.feature.apk;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.*;
import androidx.core.content.ContextCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import io.github.abdurazaaqmohammed.MPManager.R;
import jadx.api.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public final class SwbExportAction {
    private static final String PAUSE = "swb.PAUSE", CANCEL = "swb.CANCEL", CHANNEL = "swb";
    private static final int ID = 7601;
    private static boolean running;

    public static void start(Context context, File apk) {
        if (running) { Toast.makeText(context, "فيه تحويل شغال بالفعل", Toast.LENGTH_SHORT).show(); return; }
        running = true;
        if (Build.VERSION.SDK_INT >= 33 && context instanceof Activity
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions((Activity) context, new String[]{Manifest.permission.POST_NOTIFICATIONS}, ID);
        }
        new Job(context, apk).begin();
    }

    private static final class Job {
        final Context ctx, app;
        final File apk;
        final Handler ui = new Handler(Looper.getMainLooper());
        final ArrayDeque<String> log = new ArrayDeque<>();
        volatile boolean paused, cancelled, hidden;
        String status = "جاري تحميل الـ APK...";
        int done, total;
        AlertDialog dialog;
        TextView text;
        LinearProgressIndicator bar;
        BroadcastReceiver receiver;

        Job(Context c, File f) { ctx = c; app = c.getApplicationContext(); apk = f; }

        void begin() {
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            int p = (int) (20 * ctx.getResources().getDisplayMetrics().density);
            box.setPadding(p, p / 2, p, 0);
            bar = new LinearProgressIndicator(ctx);
            text = new TextView(ctx);
            ScrollView scroll = new ScrollView(ctx);
            scroll.addView(text);
            box.addView(bar);
            box.addView(scroll, new LinearLayout.LayoutParams(-1, p * 12));
            dialog = new MaterialAlertDialogBuilder(ctx).setTitle("تحويل لمشروع سكتشوير")
                    .setView(box).setCancelable(false)
                    .setNeutralButton("إيقاف مؤقت", null)
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("إخفاء", null).create();
            dialog.show();
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> togglePause());
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener(v -> cancel());
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                hidden = true;
                dialog.dismiss();
            });

            NotificationManagerCompat.from(app).createNotificationChannel(
                    new NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                            .setName("Sketchware export").build());
            receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    if (PAUSE.equals(i.getAction())) togglePause(); else cancel();
                }
            };
            IntentFilter filter = new IntentFilter(PAUSE);
            filter.addAction(CANCEL);
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
            refresh();
            new Thread(this::work).start();
        }

        void togglePause() {
            paused = !paused;
            refresh();
        }

        void cancel() {
            cancelled = true;
            status = "جاري الإلغاء...";
            refresh();
        }

        void check() throws InterruptedException {
            while (paused && !cancelled) Thread.sleep(200);
            if (cancelled) throw new InterruptedException();
        }

        void refresh() {
            String line = status + (total > 0 ? "  " + done + "/" + total : "") + (paused ? " (متوقف)" : "");
            if (!hidden) {
                StringBuilder s = new StringBuilder(line).append("\n\n");
                synchronized (log) { for (String n : log) s.append(n).append('\n'); }
                text.setText(s);
                if (total > 0) { bar.setMax(total); bar.setProgressCompat(done, false); }
                dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setText(paused ? "استئناف" : "إيقاف مؤقت");
            }
            notify(new NotificationCompat.Builder(app, CHANNEL)
                    .setContentText(line).setOngoing(true)
                    .setProgress(total, done, total == 0)
                    .addAction(0, paused ? "استئناف" : "إيقاف مؤقت", action(PAUSE))
                    .addAction(0, "إلغاء", action(CANCEL)));
        }

        PendingIntent action(String name) {
            return PendingIntent.getBroadcast(app, 0, new Intent(name).setPackage(app.getPackageName()),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }

        void notify(NotificationCompat.Builder b) {
            b.setSmallIcon(R.drawable.code_24px).setContentTitle("تحويل لمشروع سكتشوير").setOnlyAlertOnce(true);
            try { NotificationManagerCompat.from(app).notify(ID, b.build()); }
            catch (SecurityException ignored) {}
        }

        void work() {
            File tmp = new File(app.getCacheDir(), "swb_" + System.currentTimeMillis());
            File out = null;
            String msg;
            try {
                PackageManager pm = app.getPackageManager();
                PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(), 0);
                if (info == null) throw new IOException("مقدرتش أقرا الـ APK");
                info.applicationInfo.sourceDir = info.applicationInfo.publicSourceDir = apk.getPath();
                String name = pm.getApplicationLabel(info.applicationInfo).toString();

                JadxArgs args = new JadxArgs();
                args.setInputFile(apk);
                args.setOutDir(tmp);
                args.setThreadsCount(Math.max(1, Runtime.getRuntime().availableProcessors() - 1));
                args.setShowInconsistentCode(true);
                args.setCodeCache(jadx.api.impl.NoOpCodeCache.INSTANCE);
                int errors = 0;
                try (JadxDecompiler jadx = new JadxDecompiler(args)) {
                    jadx.load();
                    List<JavaClass> classes = new ArrayList<>(jadx.getClasses());
                    classes.removeIf(c -> c.getFullName().matches("(android|androidx|kotlin|kotlinx|java|javax|okhttp3|okio|com\\.google|com\\.android|com\\.squareup|com\\.bumptech|org\\.(intellij|jetbrains|apache)|io\\.agora)\\..*"));
                    ui.post(() -> { total = classes.size(); status = "فك الكلاسات"; refresh(); });
                    int threads = (int) Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 1,
                            Runtime.getRuntime().maxMemory() / (128L << 20)));
                    java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
                    java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
                    java.util.concurrent.atomic.AtomicInteger bad = new java.util.concurrent.atomic.AtomicInteger();
                    try {
                        List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
                        for (List<JavaClass> batch : jadx.getDecompileScheduler().buildBatches(classes)) {
                            jobs.add(pool.submit(() -> {
                                for (JavaClass cls : batch) {
                                    try { check(); } catch (InterruptedException e) { return null; }
                                    String cn = cls.getFullName();
                                    String path = "sources/" + cn.replace('.', '/');
                                    File f = new File(tmp, path + ".java");
                                    f.getParentFile().mkdirs();
                                    try {
                                        Files.write(f.toPath(), cls.getCode().getBytes(StandardCharsets.UTF_8));
                                    } catch (Exception | StackOverflowError e) {
                                        bad.incrementAndGet();
                                        Files.write(new File(tmp, path + ".smali").toPath(),
                                                cls.getSmali().getBytes(StandardCharsets.UTF_8));
                                    }
                                    synchronized (log) { log.addFirst(cn); if (log.size() > 100) log.removeLast(); }
                                    int n = count.incrementAndGet();
                                    if (n % 25 == 0 || n == classes.size()) ui.post(() -> { done = Math.max(done, n); refresh(); });
                                }
                                return null;
                            }));
                        }
                        for (java.util.concurrent.Future<?> j : jobs) j.get();
                    } finally {
                        pool.shutdownNow();
                        pool.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES);
                    }
                    errors = bad.get();
                    check();
                    ui.post(() -> { status = "فك الموارد"; refresh(); });
                    jadx.saveResources();
                }
                check();
                ui.post(() -> { status = "تجميع ملف swb"; refresh(); });
                out = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        info.packageName + "_" + System.currentTimeMillis() + ".swb");
                new File(tmp, "resources").mkdirs();
                Files.copy(apk.toPath(), new File(tmp, "resources/original.apk").toPath());
                SwbExporter.export(name, info.packageName, String.valueOf(info.versionCode),
                        String.valueOf(info.versionName), new File(tmp, "sources"), new File(tmp, "resources"), out);
                check();
                msg = "تم: " + out.getName() + " (أخطاء: " + errors + ")";
            } catch (InterruptedException e) {
                if (out != null) out.delete();
                msg = "اتلغى التحويل";
            } catch (Throwable e) {
                if (out != null) out.delete();
                msg = "فشل التحويل: " + e;
            } finally {
                delete(tmp);
            }
            String result = msg;
            ui.post(() -> finish(result));
        }

        void finish(String msg) {
            running = false;
            app.unregisterReceiver(receiver);
            if (dialog.isShowing() && !((Activity) ctx).isDestroyed()) dialog.dismiss();
            notify(new NotificationCompat.Builder(app, CHANNEL).setContentText(msg).setAutoCancel(true));
            Toast.makeText(app, msg, Toast.LENGTH_LONG).show();
        }
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }
}
