package io.github.abdurazaaqmohammed.feature.apk;

import java.io.*;
import java.util.zip.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.json.JSONObject;

public class SwbExporter {
    public static void export(String name, String pkg, String verCode, String verName,
                              File javaDir, File resDir, File out) throws Exception {
        String project = new JSONObject()
            .put("sc_id", "601").put("my_ws_name", "Imported")
            .put("my_app_name", name).put("my_sc_pkg_name", pkg)
            .put("sc_ver_code", verCode).put("sc_ver_name", verName)
            .put("sketchware_ver", 150).put("custom_icon", false).toString();
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out), 1 << 20))) {
            zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
            put(zip, "project", encrypt(project.getBytes("UTF-8")));
            for (String f : new String[]{"file", "view", "logic", "library", "resource"})
                put(zip, "data/" + f, encrypt(new byte[0]));
            addDir(zip, javaDir, "data/files/assets/_decompiled/java/");
            addDir(zip, resDir, "data/files/assets/_decompiled/res/");
        }
    }

    private static void addDir(ZipOutputStream zip, File dir, String prefix) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) { addDir(zip, f, prefix + f.getName() + "/"); continue; }
            byte[] key = "sketchwaresecure".getBytes("UTF-8");
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
            zip.putNextEntry(new ZipEntry(prefix + f.getName()));
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) {
                    byte[] part = c.update(buf, 0, n);
                    if (part != null) zip.write(part);
                }
            }
            zip.write(c.doFinal());
            zip.closeEntry();
        }
    }

    private static byte[] encrypt(byte[] data) throws Exception {
        byte[] key = "sketchwaresecure".getBytes("UTF-8");
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        return c.doFinal(data);
    }

    private static void put(ZipOutputStream zip, String path, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(data);
        zip.closeEntry();
    }
}
