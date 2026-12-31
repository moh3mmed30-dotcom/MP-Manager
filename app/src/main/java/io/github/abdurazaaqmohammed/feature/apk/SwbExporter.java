package io.github.abdurazaaqmohammed.feature.apk;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.json.*;
import org.w3c.dom.*;

/** Writes a Sketchware Pro backup from jadx output. */
public class SwbExporter {
    private static final Pattern LIB_RES = Pattern.compile("^(_|\\$|abc_|mtrl_|m3_|design_|material_|notification_|common_|google|firebase|gcm_|avd_|btn_|ic_m3|ic_mtrl|ic_launcher|test_|tooltip|project_id|select_dialog)");
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList("R", "BuildConfig", "DebugActivity", "SketchApplication", "SketchLogger", "SketchwareUtil", "FileUtil"));
    private static final Map<String, Integer> TYPES = new HashMap<>();
    static {
        String[] names = {"LinearLayout:0", "RelativeLayout:0", "FrameLayout:0", "HorizontalScrollView:2", "Button:3", "TextView:4", "EditText:5", "ImageView:6", "WebView:7", "ProgressBar:8", "ListView:9", "Spinner:10", "CheckBox:11", "ScrollView:12", "Switch:13", "TextInputEditText:5", "AppCompatEditText:5", "AppCompatImageView:6", "MaterialButton:3", "MaterialTextView:4", "SwitchMaterial:13", "SwitchCompat:13"};
        for (String n : names) TYPES.put(n.split(":")[0], Integer.parseInt(n.split(":")[1]));
    }

    private final Map<String, Element> values = new HashMap<>();
    private final Map<String, String> valueFile = new HashMap<>();
    private File res;
    private ZipOutputStream zip;

    public static void export(String name, String pkg, String verCode, String verName,
                              File javaDir, File resDir, File out) throws Exception {
        new SwbExporter().run(name, pkg, verCode, verName, javaDir, resDir, out);
    }

    private void run(String name, String pkg, String verCode, String verName,
                     File javaDir, File resDir, File out) throws Exception {
        res = new File(resDir, "res");
        loadValues();
        Element manifest = xml(new File(resDir, "AndroidManifest.xml")).getDocumentElement();
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out), 1 << 20))) {
            zip = z;
            zip.setLevel(Deflater.BEST_SPEED);

            // app code: flat in data/files/java, like Sketchware does
            Map<String, String> java = new LinkedHashMap<>();
            StringBuilder report = new StringBuilder();
            addJava(new File(javaDir, pkg.replace('.', '/')), "", java, report);
            addJava(new File(javaDir, "defpackage"), "defpackage/", java, report);
            StringBuilder code = new StringBuilder();
            for (Map.Entry<String, String> e : java.entrySet()) {
                put("data/files/java/" + e.getKey(), e.getValue().getBytes("UTF-8"));
                code.append(e.getValue());
            }

            // pages
            Map<String, JSONArray> pages = new LinkedHashMap<>();
            pages.put("main", beans(layoutOf(java.get("MainActivity.java"), "main")));
            String launcher = "main";
            NodeList acts = manifest.getElementsByTagName("activity");
            for (int i = 0; i < acts.getLength(); i++) {
                Element a = (Element) acts.item(i);
                String cls = a.getAttribute("android:name");
                cls = cls.substring(cls.lastIndexOf('.') + 1);
                if (!cls.endsWith("Activity") || cls.equals("DebugActivity") || !java.containsKey(cls + ".java")) continue;
                String page = cls.substring(0, cls.length() - 8).replaceAll("(?<!^)(?=[A-Z])", "_").toLowerCase(Locale.ROOT);
                pages.put(page, beans(layoutOf(java.get(cls + ".java"), page)));
                NodeList cats = a.getElementsByTagName("category");
                for (int j = 0; j < cats.getLength(); j++)
                    if (((Element) cats.item(j)).getAttribute("android:name").equals("android.intent.category.LAUNCHER")) launcher = cls;
            }
            StringBuilder file = new StringBuilder("@activity\n");
            StringBuilder view = new StringBuilder();
            for (Map.Entry<String, JSONArray> p : pages.entrySet()) {
                file.append(new JSONObject().put("fileName", p.getKey()).put("fileType", 0).put("keyboardSetting", 0)
                        .put("options", 0).put("orientation", 0).put("theme", -1)).append('\n');
                view.append('@').append(p.getKey()).append(".xml\n");
                for (int i = 0; i < p.getValue().length(); i++) view.append(p.getValue().get(i)).append('\n');
                view.append('\n');
            }
            putEnc("data/file", file.append("@customview\n").toString());
            putEnc("data/view", view.toString());
            putEnc("data/logic", "");
            if (!launcher.equals("main"))
                put("data/Injection/androidmanifest/activity_launcher.txt", launcher.getBytes("UTF-8"));

            resources(resDir, code);

            // libraries
            String all = code.toString();
            boolean firebase = all.contains("com.google.firebase");
            boolean compat = firebase || all.contains("import androidx.") || all.contains("import com.google.android.material.");
            String db = string("firebase_database_url").replaceAll("^https?://|/$", "");
            putEnc("data/library", "@firebaseDB\n" + lib(0, firebase).put("data", db)
                    .put("reserved1", string("google_app_id")).put("reserved2", string("google_api_key"))
                    .put("reserved3", string("google_storage_bucket"))
                    + "\n@compat\n" + lib(1, compat).put("configurations", new JSONObject().put("material3", false).put("dynamic_colors", false).put("theme", "DayNight"))
                    + "\n@admob\n" + lib(2, false) + "\n@googleMap\n" + lib(3, false) + "\n");
            JSONArray perms = new JSONArray();
            NodeList ps = manifest.getElementsByTagName("uses-permission");
            for (int i = 0; i < ps.getLength(); i++) {
                String p = ((Element) ps.item(i)).getAttribute("android:name");
                if (p.startsWith("android.permission.")) perms.put(p);
            }
            putEnc("data/permission", perms.toString());

            putEnc("project", new JSONObject().put("sc_id", "601").put("my_ws_name", pkg.substring(pkg.lastIndexOf('.') + 1))
                    .put("my_app_name", name).put("my_sc_pkg_name", pkg).put("sc_ver_code", verCode)
                    .put("sc_ver_name", verName).put("sketchware_ver", 150).put("custom_icon", false)
                    .put("isIconAdaptive", false).put("my_sc_reg_dt", "20261231000000")
                    .put("color_accent", -9930373).put("color_primary", -9930373).put("color_primary_dark", -9930373)
                    .put("color_control_highlight", -2824472).put("color_control_normal", -9930373).toString());
            put("data/files/assets/_report.txt", report.toString().getBytes("UTF-8"));
        }
    }

    private void addJava(File dir, String prefix, Map<String, String> java, StringBuilder report) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) { addJava(f, prefix, java, report); continue; }
            String n = f.getName();
            if (n.endsWith(".smali")) report.append(n).append(": not decompiled\n");
            if (!n.endsWith(".java") || SKIP.contains(n.substring(0, n.length() - 5))) continue;
            String s = new String(read(f), "UTF-8");
            if (s.contains("??") || s.contains("JADX ERROR") || s.contains("Method not decompiled"))
                report.append(n).append(": not fully decompiled\n");
            String key = java.containsKey(n) ? "defpackage/" + n : prefix + n;
            java.put(key, s);
        }
    }

    private void resources(File resDir, StringBuilder code) throws Exception {
        StringBuilder images = new StringBuilder("@images\n");
        Set<String> used = new HashSet<>();
        File[] dirs = res.listFiles();
        if (dirs != null) {
            // xxhdpi first so it wins
            Arrays.sort(dirs, (a, b) -> Boolean.compare(!a.getName().contains("xxhdpi"), !b.getName().contains("xxhdpi")));
            for (File d : dirs) {
                if (!d.getName().startsWith("drawable") && !d.getName().startsWith("mipmap")) continue;
                File[] files = d.listFiles();
                if (files == null) continue;
                for (File f : files) {
                    String fn = f.getName();
                    int dot = fn.indexOf('.');
                    if (dot < 0) continue;
                    String n = fn.substring(0, dot), ext = fn.substring(dot + 1);
                    if (LIB_RES.matcher(n).find() || used.contains(n)) continue;
                    if (ext.equals("png") || ext.equals("jpg") || ext.equals("webp")) {
                        put("resources/images/" + fn, read(f));
                        images.append(new JSONObject().put("curNum", 0).put("flipHorizontal", 1).put("flipVertical", 1)
                                .put("isDuplicateCollection", false).put("isNew", false).put("resFullName", fn)
                                .put("resName", n).put("resType", 1).put("rotate", 0).put("savedPos", 0)
                                .put("totalFrames", 0)).append('\n');
                        used.add(n);
                    } else if (ext.equals("xml") && !new String(read(f), "UTF-8").contains("$")) {
                        put("data/files/resource/drawable/" + fn, read(f));
                        used.add(n);
                    }
                }
            }
        }
        putEnc("data/resource", images.append("@sounds\n@fonts\n").toString());

        StringBuilder text = new StringBuilder(code);
        File[] layouts = new File(res, "layout").listFiles();
        if (layouts != null) for (File f : layouts) {
            if (LIB_RES.matcher(f.getName()).find()) continue;
            byte[] data = read(f);
            put("data/files/resource/layout/" + f.getName(), data);
            text.append(new String(data, "UTF-8"));
        }
        Map<String, List<Element>> keep = new HashMap<>();
        Set<String> seen = new HashSet<>();
        Matcher m = Pattern.compile("(?:R\\.|@)(string|color|dimen|array|integer|bool)[./](\\w+)").matcher(text);
        while (m.find()) {
            String k = m.group(1) + "/" + m.group(2);
            Element e = values.get(k);
            if (e == null || !seen.add(k) || m.group(2).equals("app_name") || LIB_RES.matcher(m.group(2)).find()) continue;
            keep.computeIfAbsent(valueFile.get(k), x -> new ArrayList<>()).add(e);
        }
        Transformer t = TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        for (Map.Entry<String, List<Element>> f : keep.entrySet()) {
            StringWriter w = new StringWriter();
            w.write("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n");
            for (Element e : f.getValue()) { t.transform(new DOMSource(e), new StreamResult(w)); w.write('\n'); }
            w.write("</resources>\n");
            put("data/files/resource/values/" + f.getKey(), w.toString().getBytes("UTF-8"));
        }
        addAssets(new File(resDir, "assets"), "data/files/assets/");
    }

    private void addAssets(File dir, String prefix) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) addAssets(f, prefix + f.getName() + "/");
            else put(prefix + f.getName(), read(f));
        }
    }

    private void loadValues() {
        File[] files = new File(res, "values").listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().equals("public.xml")) continue;
            try {
                NodeList list = xml(f).getDocumentElement().getChildNodes();
                for (int i = 0; i < list.getLength(); i++) {
                    if (!(list.item(i) instanceof Element)) continue;
                    Element e = (Element) list.item(i);
                    String type = e.getTagName().equals("item") ? e.getAttribute("type")
                            : e.getTagName().replace("string-array", "array").replace("integer-array", "array");
                    String k = type + "/" + e.getAttribute("name").replace('.', '_');
                    values.put(k, e);
                    valueFile.put(k, f.getName());
                }
            } catch (Exception ignored) {
                // a broken values file is skipped
            }
        }
    }

    private String string(String name) {
        Element e = values.get("string/" + name);
        return e == null ? "" : e.getTextContent();
    }

    private String val(String x) {
        for (int i = 0; i < 5 && x.startsWith("@"); i++) {
            Element e = values.get(x.substring(1).replace('.', '_'));
            if (e == null) break;
            x = e.getTextContent();
        }
        return x;
    }

    private int num(String x, int def) {
        x = val(x);
        if (x.equals("match_parent") || x.equals("fill_parent")) return -1;
        if (x.equals("wrap_content")) return -2;
        Matcher m = Pattern.compile("^-?\\d+").matcher(x);
        try { return m.find() ? Integer.parseInt(m.group()) : def; } catch (NumberFormatException e) { return def; }
    }

    private int color(String x, int def) {
        x = val(x);
        if (!x.startsWith("#")) return def;
        String h = x.substring(1);
        if (h.length() == 3 || h.length() == 4) {
            StringBuilder b = new StringBuilder();
            for (char c : h.toCharArray()) b.append(c).append(c);
            h = b.toString();
        }
        if (h.length() == 6) h = "ff" + h;
        try { return (int) Long.parseLong(h, 16); } catch (NumberFormatException e) { return def; }
    }

    private static int gravity(String x) {
        int r = 0;
        for (String p : x.split("\\|")) {
            switch (p) {
                case "top": r |= 48; break;
                case "bottom": r |= 80; break;
                case "left": case "start": r |= 3; break;
                case "right": case "end": r |= 5; break;
                case "center": r |= 17; break;
                case "center_vertical": r |= 16; break;
                case "center_horizontal": r |= 1; break;
                default: break;
            }
        }
        return r;
    }

    private static String layoutOf(String source, String fallback) {
        if (source != null) {
            Matcher m = Pattern.compile("R\\.layout\\.(\\w+)").matcher(source);
            if (m.find()) return m.group(1);
        }
        return fallback;
    }

    private JSONArray beans(String layout) throws Exception {
        JSONArray out = new JSONArray();
        File f = new File(res, "layout/" + layout + ".xml");
        if (!f.exists()) return out;
        Element root = xml(f).getDocumentElement();
        Set<String> ids = new HashSet<>();
        if (root.getTagName().equals("LinearLayout") && root.getAttribute("android:orientation").equals("vertical")) {
            int i = 0;
            for (Node c = root.getFirstChild(); c != null; c = c.getNextSibling())
                if (c instanceof Element) walk((Element) c, "root", 0, i++, out, ids);
        } else {
            walk(root, "root", 0, 0, out, ids);
        }
        return out;
    }

    private void walk(Element e, String parent, int parentType, int index, JSONArray out, Set<String> ids) throws Exception {
        String tag = e.getTagName().substring(e.getTagName().lastIndexOf('.') + 1);
        int type = TYPES.containsKey(tag) ? TYPES.get(tag) : 0;
        String id = e.getAttribute("android:id");
        id = id.substring(id.indexOf('/') + 1);
        if (id.isEmpty()) id = "auto_" + out.length();
        while (id.equals("root") || ids.contains(id)) id = id + "_" + out.length();
        ids.add(id);
        JSONObject lay = new JSONObject()
                .put("width", num(e.getAttribute("android:layout_width"), -2))
                .put("height", num(e.getAttribute("android:layout_height"), -2))
                .put("orientation", e.getAttribute("android:orientation").equals("vertical") ? 1 : 0)
                .put("gravity", gravity(e.getAttribute("android:gravity")))
                .put("layoutGravity", gravity(e.getAttribute("android:layout_gravity")))
                .put("weight", num(e.getAttribute("android:layout_weight"), 0))
                .put("weightSum", num(e.getAttribute("android:weightSum"), 0))
                .put("backgroundColor", color(e.getAttribute("android:background"), 16777215));
        for (String[] k : new String[][]{{"margin", "android:layout_margin"}, {"padding", "android:padding"}}) {
            for (String side : new String[]{"Left", "Top", "Right", "Bottom"}) {
                String v = e.getAttribute(k[1] + side);
                lay.put(k[0] + side, num(v.isEmpty() ? e.getAttribute(k[1]) : v, 0));
            }
        }
        String src = e.getAttribute("android:src");
        JSONObject text = new JSONObject()
                .put("text", val(e.getAttribute("android:text")))
                .put("hint", val(e.getAttribute("android:hint")))
                .put("textSize", num(e.getAttribute("android:textSize"), 14))
                .put("textColor", color(e.getAttribute("android:textColor"), -16777216))
                .put("hintColor", color(e.getAttribute("android:textColorHint"), -10453621))
                .put("textType", e.getAttribute("android:textStyle").contains("bold") ? 1 : 0)
                .put("inputType", e.getAttribute("android:inputType").contains("Password") ? 129 : 1)
                .put("singleLine", e.getAttribute("android:singleLine").equals("true") ? 1 : 0);
        JSONObject image = new JSONObject()
                .put("resName", src.isEmpty() ? "default_image" : src.substring(src.indexOf('/') + 1))
                .put("scaleType", "CENTER").put("rotate", 0);
        out.put(new JSONObject().put("id", id).put("preId", id).put("type", type).put("parent", parent)
                .put("parentType", parentType).put("index", index).put("layout", lay).put("text", text)
                .put("image", image).put("enabled", 1).put("clickable", 1).put("alpha", 1)
                .put("scaleX", 1).put("scaleY", 1).put("customView", ""));
        int i = 0;
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling())
            if (c instanceof Element) walk((Element) c, id, type, i++, out, ids);
    }

    private static JSONObject lib(int type, boolean use) throws Exception {
        return new JSONObject().put("adUnits", new JSONArray()).put("appId", "").put("configurations", new JSONObject())
                .put("data", "").put("libType", type).put("reserved1", "").put("reserved2", "").put("reserved3", "")
                .put("testDevices", new JSONArray()).put("useYn", use ? "Y" : "N");
    }

    private static Document xml(File f) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
    }

    private static byte[] read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private void putEnc(String path, String data) throws Exception {
        byte[] key = "sketchwaresecure".getBytes("UTF-8");
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        put(path, c.doFinal(data.getBytes("UTF-8")));
    }

    private void put(String path, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(data);
        zip.closeEntry();
    }
}
