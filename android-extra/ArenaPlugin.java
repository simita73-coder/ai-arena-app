package __PACKAGE__;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI-Aréna natív része:
 *  - szöveg mentése a telefon Letöltések/AI-Arena mappájába (a böngészős blob-letöltés az Android WebView-ban nem működik),
 *  - webcím megnyitása az alapértelmezett böngészőben,
 *  - videó kiválasztása és feltöltése (v1.15.0): Gemini Files API, Meta Files API, GPT hang-átirat.
 *    A videó a telefonon marad, a JavaScript csak egy azonosítót kap: így a nagy fájl nem megy át
 *    a WebView-n (ott elfogyna a memória), hanem innen, darabonként áramlik a szolgáltatóhoz.
 */
@CapacitorPlugin(name = "ArenaNative")
public class ArenaPlugin extends Plugin {

    private static String msg(Exception e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    /** saveText({ name, text }) -> { path } */
    @PluginMethod
    public void saveText(PluginCall call) {
        try {
            String name = call.getString("name", "AI-Arena.txt");
            String text = call.getString("text", "");
            name = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (name.isEmpty()) name = "AI-Arena.txt";
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            String where;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Android 10+: a MediaStore a Letöltések mappába írja a fájlt, engedély nélkül
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AI-Arena");
                ContentResolver resolver = getContext().getContentResolver();
                Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IOException("A fájlt nem sikerült létrehozni a Letöltések mappában.");
                OutputStream os = resolver.openOutputStream(uri);
                if (os == null) throw new IOException("A fájl nem nyitható meg írásra.");
                try {
                    os.write(data);
                    os.flush();
                } finally {
                    os.close();
                }
                where = "Letöltések/AI-Arena/" + name;
            } else {
                // régebbi Android: az app saját külső mappájába (engedély nélkül)
                File dir = getContext().getExternalFilesDir(null);
                if (dir == null) throw new IOException("Nincs elérhető tárhely.");
                File out = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    fos.write(data);
                    fos.flush();
                } finally {
                    fos.close();
                }
                where = out.getAbsolutePath();
            }

            JSObject ret = new JSObject();
            ret.put("path", where);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** appendText({ name, text }) -> { path }  — a szöveget a meglévő fájl végéhez fűzi; ha még nincs ilyen fájl, létrehozza.
     *  Így az AI-Aréna havi gyűjtőfájlja nem íródik újra minden körben, és nem lesz belőle "fájl (1).txt" sem. */
    @PluginMethod
    public void appendText(PluginCall call) {
        try {
            String name = call.getString("name", "AI-Arena.txt");
            String text = call.getString("text", "");
            name = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (name.isEmpty()) name = "AI-Arena.txt";
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            String where;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContext().getContentResolver();
                Uri uri = null;

                // a Letöltések/AI-Arena mappában lévő, ilyen nevű fájl megkeresése
                Cursor c = null;
                try {
                    String[] cols = { MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH };
                    c = resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols,
                            MediaStore.MediaColumns.DISPLAY_NAME + "=?", new String[] { name }, null);
                    while (c != null && c.moveToNext()) {
                        String rel = c.getString(1);
                        if (rel != null && rel.contains("AI-Arena")) {
                            uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0));
                            break;
                        }
                    }
                } catch (Exception e) {
                    uri = null;   // nem baj: ilyenkor új fájl készül
                } finally {
                    if (c != null) {
                        try { c.close(); } catch (Exception e2) {}
                    }
                }

                boolean done = false;
                if (uri != null) {
                    try {
                        OutputStream os = resolver.openOutputStream(uri, "wa");   // hozzáfűzés a fájl végéhez
                        if (os != null) {
                            try {
                                os.write(data);
                                os.flush();
                            } finally {
                                os.close();
                            }
                            done = true;
                        }
                    } catch (Exception e) {
                        done = false;   // a fájlt időközben törölték: újat hozunk létre
                    }
                }
                if (!done) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AI-Arena");
                    Uri nu = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (nu == null) throw new IOException("A fájlt nem sikerült létrehozni a Letöltések mappában.");
                    OutputStream os = resolver.openOutputStream(nu);
                    if (os == null) throw new IOException("A fájl nem nyitható meg írásra.");
                    try {
                        os.write(data);
                        os.flush();
                    } finally {
                        os.close();
                    }
                }
                where = "Letöltések/AI-Arena/" + name;
            } else {
                File dir = getContext().getExternalFilesDir(null);
                if (dir == null) throw new IOException("Nincs elérhető tárhely.");
                File out = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(out, true);   // hozzáfűzés
                try {
                    fos.write(data);
                    fos.flush();
                } finally {
                    fos.close();
                }
                where = out.getAbsolutePath();
            }

            JSObject ret = new JSObject();
            ret.put("path", where);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Webcím megnyitása az Android alapértelmezett böngészőjében. */
    @PluginMethod
    public void openUrl(PluginCall call) {
        try {
            String url = call.getString("url", "").trim();
            String low = url.toLowerCase(Locale.ROOT);
            if (!(low.startsWith("http://") || low.startsWith("https://"))) {
                call.reject("Csak http/https cím nyitható meg: " + url);
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (ActivityNotFoundException e) {
            call.reject("Nincs böngésző, amely megnyitná a címet");
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /* ===================================================================================
       Videó (v1.15.0)
       =================================================================================== */

    private static final long SEG_BYTES = 20L * 1024 * 1024;        // a hang-darabok mérete (az OpenAI határa 25 MB)
    private static final long DIRECT_MAX = 24L * 1024 * 1024;       // ekkora videó hangkivágás nélkül, egyben is mehet az átiratra
    private static final int READ_TIMEOUT = 15 * 60 * 1000;

    private static final class VInfo {
        final Uri uri; final String name; final String mime; final long size;
        VInfo(Uri uri, String name, String mime, long size) { this.uri = uri; this.name = name; this.mime = mime; this.size = size; }
    }
    private static final Map<String, VInfo> VIDEOS = new ConcurrentHashMap<>();

    private static String msgT(Throwable t) {
        if (t instanceof OutOfMemoryError) return "Elfogyott a memória a videó feldolgozása közben.";
        String m = t.getMessage();
        return m == null ? t.toString() : m;
    }

    /** pickVideo() -> { id, name, size, mime, durationMs, thumb } vagy { cancelled: true } */
    @PluginMethod
    public void pickVideo(PluginCall call) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("video/*");
        startActivityForResult(call, i, "videoPicked");
    }

    @ActivityCallback
    private void videoPicked(PluginCall call, ActivityResult result) {
        if (call == null) return;
        Intent data = result.getData();
        if (result.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
            JSObject r = new JSObject();
            r.put("cancelled", true);
            call.resolve(r);
            return;
        }
        final Uri uri = data.getData();
        try {
            getContext().getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception e) { /* nem baj: az app futása alatt így is olvasható */ }
        new Thread(() -> {
            try {
                ContentResolver cr = getContext().getContentResolver();
                String name = "video.mp4";
                long size = -1;
                Cursor c = null;
                try {
                    c = cr.query(uri, new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }, null, null, null);
                    if (c != null && c.moveToFirst()) {
                        if (!c.isNull(0)) name = c.getString(0);
                        if (!c.isNull(1)) size = c.getLong(1);
                    }
                } catch (Exception e) {
                    // marad az alapérték
                } finally {
                    if (c != null) { try { c.close(); } catch (Exception e2) {} }
                }
                if (size < 0) size = sizeByDescriptor(uri);
                String mime = cr.getType(uri);
                if (mime == null || !mime.contains("/")) mime = guessMime(name);

                long durMs = 0;
                String thumb = "";
                MediaMetadataRetriever mr = new MediaMetadataRetriever();
                try {
                    mr.setDataSource(getContext(), uri);
                    String d = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (d != null) durMs = Long.parseLong(d.trim());
                    Bitmap b = mr.getFrameAtTime(Math.min(1000000L, durMs * 500L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (b != null) thumb = thumbB64(b);
                } catch (Exception e) {
                    // előnézet és hossz nélkül is csatolható
                } finally {
                    try { mr.release(); } catch (Exception e) {}
                }

                String id = "v" + System.currentTimeMillis();
                VIDEOS.put(id, new VInfo(uri, name, mime, size));
                JSObject r = new JSObject();
                r.put("id", id);
                r.put("name", name);
                r.put("size", size);
                r.put("mime", mime);
                r.put("durationMs", durMs);
                r.put("thumb", thumb);
                call.resolve(r);
            } catch (Throwable t) {
                call.reject(msgT(t));
            }
        }).start();
    }

    private long sizeByDescriptor(Uri uri) {
        AssetFileDescriptor fd = null;
        try {
            fd = getContext().getContentResolver().openAssetFileDescriptor(uri, "r");
            return fd == null ? -1 : fd.getLength();
        } catch (Exception e) {
            return -1;
        } finally {
            if (fd != null) { try { fd.close(); } catch (Exception e) {} }
        }
    }

    private static String guessMime(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".3gp")) return "video/3gpp";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".avi")) return "video/x-msvideo";
        return "video/mp4";
    }

    private static String thumbB64(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), max = 160;
        float sc = Math.min(1f, (float) max / Math.max(w, h));
        Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        s.compress(Bitmap.CompressFormat.JPEG, 70, bo);
        return "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
    }

    /** A feltöltendő videó: ha a méret nem ismert, előbb az app ideiglenes mappájába másoljuk. */
    private final class Src {
        Uri uri; File tmp; long size; String name; String mime;
        InputStream open() throws IOException {
            if (tmp != null) return new FileInputStream(tmp);
            InputStream in = getContext().getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("A videó nem nyitható meg.");
            return in;
        }
        void cleanup() { if (tmp != null) { try { tmp.delete(); } catch (Exception e) {} } }
    }

    private Src openSrc(String id) throws IOException {
        VInfo v = VIDEOS.get(id);
        if (v == null) throw new IOException("A videó már nem érhető el (az app közben újraindult?). Csatold újra.");
        Src s = new Src();
        s.uri = v.uri; s.name = v.name; s.mime = v.mime; s.size = v.size;
        if (s.size < 0) {
            File f = new File(getContext().getCacheDir(), "arena_vid_" + System.nanoTime());
            InputStream in = s.open();
            try {
                FileOutputStream fo = new FileOutputStream(f);
                try { pump(in, fo, -1, null, 0, 0); } finally { fo.close(); }
            } finally { in.close(); }
            s.tmp = f;
            s.size = f.length();
        }
        return s;
    }

    private void progress(String job, int pct) {
        if (job == null || job.isEmpty()) return;
        JSObject d = new JSObject();
        d.put("job", job);
        d.put("pct", Math.max(0, Math.min(100, pct)));
        notifyListeners("videoProgress", d);
    }

    /** Másolás darabonként, közben százalékos jelzés a felületnek (from..to tartományban). */
    private void pump(InputStream in, OutputStream out, long total, String job, int from, int to) throws IOException {
        byte[] buf = new byte[256 * 1024];
        long done = 0, lastT = 0;
        int n, lastPct = -1;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            done += n;
            if (job != null && total > 0) {
                int pct = from + (int) ((to - from) * done / total);
                long now = System.currentTimeMillis();
                if (pct != lastPct && now - lastT > 400) { progress(job, pct); lastPct = pct; lastT = now; }
            }
        }
        out.flush();
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(READ_TIMEOUT);
        c.setUseCaches(false);
        return c;
    }

    private static String bodyOf(HttpURLConnection c, int code) throws IOException {
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (is == null) return "";
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            is.close();
        }
    }

    private static IOException httpFail(String what, int code, String txt) {
        String m = txt == null ? "" : txt;
        try {
            JSONObject j = new JSONObject(m);
            Object e = j.opt("error");
            if (e instanceof JSONObject) m = ((JSONObject) e).optString("message", m);
            else if (e != null) m = String.valueOf(e);
        } catch (Exception ignore) { /* nem JSON */ }
        if (m.length() > 400) m = m.substring(0, 400) + "…";
        return new IOException(what + ": HTTP " + code + ": " + m);
    }

    private static String asciiName(String name, String ext) {
        String n = name == null ? "" : name;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceAll("[^A-Za-z0-9_-]", "_");
        if (n.isEmpty()) n = "video";
        if (n.length() > 60) n = n.substring(0, 60);
        return n + "." + ext;
    }

    private interface Opener { InputStream open() throws IOException; }

    /** multipart/form-data POST, a fájl áramlik (nem kerül egészben a memóriába). Visszaad: { kód, válasz szövege }. */
    private Object[] postMultipart(String url, String auth, String[][] fields, String fileName, String fileMime,
                                   Opener src, long size, String job, int from, int to) throws IOException {
        String b = "----ArenaBoundary" + System.nanoTime();
        StringBuilder h = new StringBuilder();
        for (String[] f : fields) {
            h.append("--").append(b).append("\r\nContent-Disposition: form-data; name=\"").append(f[0]).append("\"\r\n\r\n")
             .append(f[1]).append("\r\n");
        }
        h.append("--").append(b).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"").append(fileName)
         .append("\"\r\nContent-Type: ").append(fileMime).append("\r\n\r\n");
        byte[] head = h.toString().getBytes(StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = open(url);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + auth);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
            c.setFixedLengthStreamingMode(head.length + size + tail.length);
            OutputStream os = c.getOutputStream();
            try {
                os.write(head);
                InputStream in = src.open();
                try { pump(in, os, size, job, from, to); } finally { in.close(); }
                os.write(tail);
                os.flush();
            } finally {
                os.close();
            }
            int code = c.getResponseCode();
            return new Object[] { code, bodyOf(c, code) };
        } finally {
            c.disconnect();
        }
    }

    /** geminiUpload({ id, key, mime, job }) -> { name, uri, mimeType, state }  (Gemini Files API, folytatható feltöltés) */
    @PluginMethod
    public void geminiUpload(PluginCall call) {
        final String id = call.getString("id", ""), key = call.getString("key", ""), job = call.getString("job", "");
        final String mimeIn = call.getString("mime", "");
        new Thread(() -> {
            Src s = null;
            try {
                s = openSrc(id);
                final Src fs = s;
                String mime = (mimeIn == null || mimeIn.isEmpty()) ? s.mime : mimeIn;
                HttpURLConnection c = open("https://generativelanguage.googleapis.com/upload/v1beta/files");
                String up;
                try {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("x-goog-api-key", key);
                    c.setRequestProperty("X-Goog-Upload-Protocol", "resumable");
                    c.setRequestProperty("X-Goog-Upload-Command", "start");
                    c.setRequestProperty("X-Goog-Upload-Header-Content-Length", String.valueOf(s.size));
                    c.setRequestProperty("X-Goog-Upload-Header-Content-Type", mime);
                    c.setRequestProperty("Content-Type", "application/json");
                    byte[] meta = new JSONObject().put("file", new JSONObject().put("display_name", s.name)).toString().getBytes(StandardCharsets.UTF_8);
                    c.setFixedLengthStreamingMode(meta.length);
                    OutputStream os = c.getOutputStream();
                    try { os.write(meta); } finally { os.close(); }
                    int code = c.getResponseCode();
                    String txt = bodyOf(c, code);
                    if (code >= 300) throw httpFail("Gemini feltöltés indítása", code, txt);
                    up = c.getHeaderField("X-Goog-Upload-URL");
                } finally {
                    c.disconnect();
                }
                if (up == null || up.isEmpty()) throw new IOException("A Gemini nem adott feltöltési címet.");

                HttpURLConnection u = open(up);
                String txt;
                int code;
                try {
                    u.setRequestMethod("POST");
                    u.setDoOutput(true);
                    u.setRequestProperty("X-Goog-Upload-Offset", "0");
                    u.setRequestProperty("X-Goog-Upload-Command", "upload, finalize");
                    u.setFixedLengthStreamingMode(s.size);
                    OutputStream os = u.getOutputStream();
                    try {
                        InputStream in = fs.open();
                        try { pump(in, os, fs.size, job, 0, 100); } finally { in.close(); }
                    } finally {
                        os.close();
                    }
                    code = u.getResponseCode();
                    txt = bodyOf(u, code);
                } finally {
                    u.disconnect();
                }
                if (code >= 300) throw httpFail("Gemini feltöltés", code, txt);
                JSONObject f = new JSONObject(txt);
                if (f.has("file")) f = f.getJSONObject("file");
                JSObject r = new JSObject();
                r.put("name", f.optString("name", ""));
                r.put("uri", f.optString("uri", ""));
                r.put("mimeType", f.optString("mimeType", mime));
                r.put("state", f.optString("state", ""));
                call.resolve(r);
            } catch (Throwable t) {
                call.reject(msgT(t));
            } finally {
                if (s != null) s.cleanup();
            }
        }).start();
    }

    /** metaUpload({ id, key, job }) -> { id }  (Meta Files API, purpose=user_data, 1 nap múlva magától törlődik) */
    @PluginMethod
    public void metaUpload(PluginCall call) {
        final String id = call.getString("id", ""), key = call.getString("key", ""), job = call.getString("job", "");
        new Thread(() -> {
            Src s = null;
            try {
                s = openSrc(id);
                final Src fs = s;
                String[][] fields = {
                    { "purpose", "user_data" },
                    { "expires_after[anchor]", "created_at" },
                    { "expires_after[seconds]", "86400" }
                };
                Object[] res = postMultipart("https://api.meta.ai/v1/files", key, fields, asciiName(s.name, "mp4"), "video/mp4",
                        fs::open, fs.size, job, 0, 100);
                int code = (Integer) res[0];
                String txt = (String) res[1];
                if (code >= 300) throw httpFail("Meta feltöltés", code, txt);
                JSONObject j = new JSONObject(txt);
                String fid = j.optString("id", "");
                if (fid.isEmpty()) throw new IOException("A Meta nem adott fájlazonosítót.");
                JSObject r = new JSObject();
                r.put("id", fid);
                call.resolve(r);
            } catch (Throwable t) {
                call.reject(msgT(t));
            } finally {
                if (s != null) s.cleanup();
            }
        }).start();
    }

    /** openaiTranscribe({ id, key, model, job }) -> { text, parts } vagy { text: "", noAudio: true }
     *  A kis mp4/webm egyben megy. A nagyobbakból a hangsávot kivágjuk (újrakódolás nélkül, m4a vagy ogg),
     *  és ~20 MB-os darabokban küldjük, mert az OpenAI egy fájlt csak 25 MB-ig fogad. */
    @PluginMethod
    public void openaiTranscribe(PluginCall call) {
        final String id = call.getString("id", ""), key = call.getString("key", ""), job = call.getString("job", "");
        final String model = call.getString("model", "gpt-transcribe");
        new Thread(() -> {
            Src s = null;
            List<File> pieces = new ArrayList<>();
            try {
                s = openSrc(id);
                final Src fs = s;
                String low = (s.mime == null ? "" : s.mime).toLowerCase(Locale.ROOT);
                String direct = null;
                if (low.contains("mp4")) direct = "mp4";
                else if (low.contains("webm")) direct = "webm";
                else if (low.contains("mpeg")) direct = "mpeg";
                String ctype;
                String ext;
                if (direct != null && s.size <= DIRECT_MAX) {
                    ext = direct;
                    ctype = s.mime;
                } else {
                    String[] em = extractAudio(s, pieces, job);
                    if (em == null) {
                        JSObject r = new JSObject();
                        r.put("text", "");
                        r.put("noAudio", true);
                        call.resolve(r);
                        return;
                    }
                    ext = em[0];
                    ctype = em[1];
                }

                StringBuilder all = new StringBuilder();
                int n = pieces.isEmpty() ? 1 : pieces.size();
                int base = pieces.isEmpty() ? 0 : 20;
                for (int i = 0; i < n; i++) {
                    final File pf = pieces.isEmpty() ? null : pieces.get(i);
                    long size = pf == null ? fs.size : pf.length();
                    Opener op = pf == null ? fs::open : () -> new FileInputStream(pf);
                    List<String[]> f = new ArrayList<>();
                    f.add(new String[] { "model", model });
                    if (all.length() > 0) {
                        String tailTxt = all.length() > 300 ? all.substring(all.length() - 300) : all.toString();
                        f.add(new String[] { "prompt", tailTxt });   // az előző darab vége: így a mondat jobban folytatódik
                    }
                    int from = base + (100 - base) * i / n, to = base + (100 - base) * (i + 1) / n;
                    Object[] res = postMultipart("https://api.openai.com/v1/audio/transcriptions", key, f.toArray(new String[0][]),
                            asciiName(s.name, ext), ctype, op, size, job, from, to);
                    int code = (Integer) res[0];
                    String txt = (String) res[1];
                    if (code >= 300) throw httpFail("Átirat" + (n > 1 ? " (" + (i + 1) + ". rész)" : ""), code, txt);
                    String part = new JSONObject(txt).optString("text", "").trim();
                    if (!part.isEmpty()) {
                        if (all.length() > 0) all.append("\n");
                        all.append(part);
                    }
                }
                JSObject r = new JSObject();
                r.put("text", all.toString());
                r.put("parts", n);
                call.resolve(r);
            } catch (Throwable t) {
                call.reject(msgT(t));
            } finally {
                for (File f : pieces) { try { f.delete(); } catch (Exception e) {} }
                if (s != null) s.cleanup();
            }
        }).start();
    }

    /** A hangsáv kivágása újrakódolás nélkül, ~20 MB-os darabokra. null, ha a videónak nincs hangja.
     *  Visszaad: { kiterjesztés, MIME }. */
    private String[] extractAudio(Src s, List<File> pieces, String job) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try {
            if (s.tmp != null) ex.setDataSource(s.tmp.getAbsolutePath());
            else ex.setDataSource(getContext(), s.uri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) return null;
            String am = fmt.getString(MediaFormat.KEY_MIME);
            int outFmt;
            String ext, ctype;
            if ("audio/mp4a-latm".equals(am)) {
                outFmt = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4; ext = "m4a"; ctype = "audio/mp4";
            } else if ("audio/opus".equals(am) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                outFmt = MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG; ext = "ogg"; ctype = "audio/ogg";
            } else {
                throw new IOException("A videó hangsávja (" + am + ") nem alakítható át az átirathoz.");
            }
            ex.selectTrack(track);
            int maxIn = fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
            ByteBuffer buf = ByteBuffer.allocate(Math.max(maxIn, 1 << 20));
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            MediaMuxer mux = null;
            int mt = -1;
            long segStart = 0, segBytes = 0, lastT = 0;
            try {
                while (true) {
                    int n = ex.readSampleData(buf, 0);
                    if (n < 0) break;
                    long t = ex.getSampleTime();
                    boolean sync = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                    if (mux == null || (segBytes >= SEG_BYTES && sync)) {
                        if (mux != null) { mux.stop(); mux.release(); mux = null; }
                        File cur = new File(getContext().getCacheDir(), "arena_audio_" + System.nanoTime() + "." + ext);
                        pieces.add(cur);
                        mux = new MediaMuxer(cur.getAbsolutePath(), outFmt);
                        mt = mux.addTrack(fmt);
                        mux.start();
                        segStart = t;
                        segBytes = 0;
                    }
                    info.offset = 0;
                    info.size = n;
                    info.presentationTimeUs = Math.max(0, t - segStart);
                    info.flags = sync ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    mux.writeSampleData(mt, buf, info);
                    segBytes += n;
                    long now = System.currentTimeMillis();
                    if (durUs > 0 && now - lastT > 500) { progress(job, (int) (20 * t / durUs)); lastT = now; }
                    if (!ex.advance()) break;
                }
            } finally {
                if (mux != null) { try { mux.stop(); } catch (Exception e) {} try { mux.release(); } catch (Exception e) {} }
            }
            if (pieces.isEmpty()) return null;
            return new String[] { ext, ctype };
        } finally {
            ex.release();
        }
    }
}
