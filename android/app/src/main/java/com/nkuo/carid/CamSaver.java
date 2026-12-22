package com.nkuo.carid;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;

import androidx.core.content.FileProvider;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 行車錄影：網頁一邊錄、一邊把影片一小段一小段（base64）丟過來。
 *
 * 錄的時候先寫在 App 自己的資料夾（rec/xxx.part），錄完再整理好放進手機相簿：
 * 網頁錄出來的是「分段 mp4」，開頭寫的長度是 0，相簿會以為只有第一小段（幾秒），
 * 所以要用 {@link Mp4Fix} 整理成一般的 mp4（只搬位元組、不重新編碼）。
 * Android 10 以上存在「相簿 › Movies › 大便龍行車」；更舊的手機存在 App 自己的影片資料夾。
 *
 * 錄到一半 App 被關掉：下次開錄影時，留下來的 .part 會自動整理好存進相簿。
 */
final class CamSaver {
  static final String FOLDER = "大便龍行車";

  /** 整理影片在背景一支一支做（不卡網頁）。 */
  private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
  /** 這個 App 開著的期間正在用的 .part（不要當成上次留下來的）。 */
  private static final Set<String> IN_USE = Collections.synchronizedSet(new HashSet<>());
  private static boolean salvaged;

  interface Done { void done(String uri); }

  private final Context ctx;
  private File raw;
  private OutputStream out;
  private String type;
  private long startedAt;
  private long bytes;

  CamSaver(Context ctx) {
    this.ctx = ctx.getApplicationContext();
    salvageLeftovers();
  }

  private File recDir() {
    File d = new File(ctx.getFilesDir(), "rec");
    //noinspection ResultOfMethodCallIgnored
    d.mkdirs();
    return d;
  }

  /** 開一個新的影片檔；mime 是 video/mp4 或 video/webm。回傳 false＝開不了。 */
  synchronized boolean begin(String mime) {
    abort();
    type = mime != null && mime.startsWith("video/mp4") ? "video/mp4" : "video/webm";
    startedAt = System.currentTimeMillis();
    try {
      raw = new File(recDir(), startedAt + (type.equals("video/mp4") ? ".mp4" : ".webm") + ".part");
      IN_USE.add(raw.getAbsolutePath());
      out = new BufferedOutputStream(new FileOutputStream(raw), 256 * 1024);
      bytes = 0;
      return true;
    } catch (Exception e) {
      abort();
      return false;
    }
  }

  /** 接一段（base64）。回傳 false＝寫不進去（例如手機滿了）。 */
  synchronized boolean chunk(String b64) {
    if (out == null || b64 == null) return false;
    try {
      byte[] data = Base64.decode(b64, Base64.DEFAULT);
      out.write(data);
      bytes += data.length;
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  /** 錄完（舊網頁用，會等整理完）：keep＝true 收進相簿、回傳影片網址；false 就刪掉，回傳空字串。 */
  String end(boolean keep) {
    Job j = detach(keep);
    return j == null ? "" : j.run();
  }

  /** 錄完（新網頁用）：馬上回來，背景整理好再叫 done（給影片網址，沒存到就是 ""）。 */
  void endAsync(boolean keep, Done done) {
    Job j = detach(keep);
    if (j == null) { done.done(""); return; }
    WORK.execute(() -> done.done(j.run()));
  }

  long bytes() { return bytes; }

  /** 把這一支交給 Job，自己空出來可以馬上錄下一支。 */
  private synchronized Job detach(boolean keep) {
    if (out == null || raw == null) return null;
    try {
      out.close();
    } catch (Exception ignored) {
      // 關不掉也沒辦法
    }
    Job j = new Job(ctx, raw, type, startedAt, keep && bytes > 0);
    out = null;
    raw = null;
    return j;
  }

  private synchronized void abort() {
    try {
      if (out != null) out.close();
    } catch (Exception ignored) {
      // 不管
    }
    out = null;
    if (raw != null) {
      IN_USE.remove(raw.getAbsolutePath());
      //noinspection ResultOfMethodCallIgnored
      raw.delete();
    }
    raw = null;
  }

  /** 上次錄到一半 App 被關掉留下的 .part：整理好存進相簿（太小的就丟掉）。 */
  private void salvageLeftovers() {
    synchronized (CamSaver.class) {
      if (salvaged) return;
      salvaged = true;
    }
    File[] list = recDir().listFiles();
    if (list == null) return;
    for (File f : list) {
      if (IN_USE.contains(f.getAbsolutePath()) || !f.getName().endsWith(".part")) continue;
      String n = f.getName();
      String t = n.contains(".mp4") ? "video/mp4" : "video/webm";
      long at = f.lastModified();
      try { at = Long.parseLong(n.substring(0, n.indexOf('.'))); } catch (Exception ignored) { /* 用檔案時間 */ }
      Job j = new Job(ctx, f, t, at, f.length() > 64 * 1024);
      WORK.execute(j::run);
    }
  }

  /** 一支錄好的影片：整理好放進相簿。 */
  private static final class Job {
    final Context ctx;
    final File raw;
    final String type;
    final long startedAt;
    final boolean keep;

    Job(Context ctx, File raw, String type, long startedAt, boolean keep) {
      this.ctx = ctx; this.raw = raw; this.type = type; this.startedAt = startedAt; this.keep = keep;
    }

    String run() {
      try {
        return keep ? save() : "";
      } finally {
        IN_USE.remove(raw.getAbsolutePath());
        //noinspection ResultOfMethodCallIgnored
        raw.delete();
      }
    }

    private String save() {
      boolean mp4 = type.equals("video/mp4");
      String name = FOLDER + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(startedAt)) + (mp4 ? ".mp4" : ".webm");
      boolean frag = mp4 && Mp4Fix.isFragmented(raw);
      Uri uri = null;
      File file = null;
      ContentResolver cr = ctx.getContentResolver();
      try {
        if (Build.VERSION.SDK_INT >= 29) {
          ContentValues v = new ContentValues();
          v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
          v.put(MediaStore.Video.Media.MIME_TYPE, type);
          v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER);
          v.put(MediaStore.Video.Media.DATE_TAKEN, startedAt);
          v.put(MediaStore.Video.Media.IS_PENDING, 1);
          uri = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
          if (uri == null) return "";
        } else {
          File dir = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES), FOLDER);
          if (!dir.exists() && !dir.mkdirs()) return "";
          file = new File(dir, name);
          uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", file);
        }
        boolean ok = false;
        if (frag) {
          // 整理成一般 mp4；失敗就改存原本的檔（至少影片還在）
          try (OutputStream o = open(cr, uri, file)) {
            Mp4Fix.fix(raw, o);
            ok = true;
          } catch (Exception e) {
            ok = false;
          }
        }
        if (!ok) {
          try (OutputStream o = open(cr, uri, file); InputStream in = new FileInputStream(raw)) {
            byte[] buf = new byte[256 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
          }
        }
        if (Build.VERSION.SDK_INT >= 29) {
          ContentValues v = new ContentValues();
          v.put(MediaStore.Video.Media.IS_PENDING, 0);
          cr.update(uri, v, null, null);
        }
        return uri.toString();
      } catch (Exception e) {
        try {
          if (Build.VERSION.SDK_INT >= 29 && uri != null) cr.delete(uri, null, null);
          if (file != null) //noinspection ResultOfMethodCallIgnored
            file.delete();
        } catch (Exception ignored) {
          // 不管
        }
        return "";
      }
    }

    /** 打開寫入（從頭寫，裡面原本有的蓋掉）。 */
    private static OutputStream open(ContentResolver cr, Uri uri, File file) throws Exception {
      if (file != null) return new BufferedOutputStream(new FileOutputStream(file, false), 256 * 1024);
      OutputStream o = cr.openOutputStream(uri, "wt");
      if (o == null) throw new java.io.IOException("no stream");
      return new BufferedOutputStream(o, 256 * 1024);
    }
  }
}
