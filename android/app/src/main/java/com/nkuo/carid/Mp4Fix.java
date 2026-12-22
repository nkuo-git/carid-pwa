package com.nkuo.carid;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 把網頁 MediaRecorder 錄出來的「分段 mp4」（fragmented MP4：moov 裡沒有樣本表、沒有總長度，
 * 後面接一堆 moof+mdat）整理成一般的 mp4（ftyp + moov(完整樣本表、總長度) + mdat）。
 *
 * 為什麼要整理：分段 mp4 的開頭寫的長度是 0，手機相簿／Google 相簿只看開頭，
 * 會以為影片只有第一小段（幾秒），存下來的影片就只看得到那幾秒。
 *
 * 只搬位元組、不重新編碼，所以很快、畫質不變；影像／聲音是什麼格式都可以（H.264、Opus、AAC…）。
 * 只用 java.io，不碰 Android 的 API，可以在電腦上測。
 */
final class Mp4Fix {
  private Mp4Fix() {}

  /** 一個軌（影像或聲音）收集到的樣本。 */
  private static final class Track {
    int id;
    byte[] tkhd, mdhdRaw, hdlr, mediaHeader, dinf, stsd;
    List<byte[]> trakOther = new ArrayList<>(); // trak 裡其他盒子（edts 不要，其他照抄）
    List<byte[]> minfOther = new ArrayList<>();
    List<byte[]> mdiaOther = new ArrayList<>();
    long timescale;
    // trex 預設值
    int defDescIdx = 1, defDur, defSize, defFlags;
    // 樣本
    long[] off = new long[1024];
    int[] size = new int[1024], dur = new int[1024], cto = new int[1024];
    boolean[] sync = new boolean[1024];
    long[] dts = new long[1024];
    int n;
    boolean anyCto, negCto, allSync = true;
    long endDts;

    void add(long o, int s, int d, int c, boolean k, long t) {
      if (n == off.length) {
        int m = n * 2;
        off = Arrays.copyOf(off, m); size = Arrays.copyOf(size, m); dur = Arrays.copyOf(dur, m);
        cto = Arrays.copyOf(cto, m); sync = Arrays.copyOf(sync, m); dts = Arrays.copyOf(dts, m);
      }
      off[n] = o; size[n] = s; dur[n] = d; cto[n] = c; sync[n] = k; dts[n] = t;
      if (c != 0) anyCto = true;
      if (c < 0) negCto = true;
      if (!k) allSync = false;
      n++;
    }

    long mediaDuration() { return n == 0 ? 0 : Math.max(endDts - dts[0], 0); }
  }

  /** 檢查是不是分段 mp4（開頭 ftyp、moov 裡有 mvex）。 */
  static boolean isFragmented(File f) {
    try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
      long len = r.length(), p = 0;
      while (p + 8 <= len) {
        r.seek(p);
        long sz = r.readInt() & 0xffffffffL;
        int type = r.readInt();
        if (sz == 1) sz = r.readLong();
        else if (sz == 0) sz = len - p;
        if (sz < 8) return false;
        if (type == fourcc("moov")) {
          if (sz > 64 * 1024 * 1024) return false;
          byte[] b = new byte[(int) sz];
          r.seek(p);
          r.readFully(b);
          return findChild(b, 8, b.length, "mvex") >= 0;
        }
        if (type == fourcc("moof")) return false;
        p += sz;
      }
    } catch (IOException e) {
      return false;
    }
    return false;
  }

  /**
   * 把 src（分段 mp4）整理好寫到 out。回傳整理後影片的長度（毫秒）。
   * 出錯就丟例外（呼叫的人改存原本的檔）。
   */
  static long fix(File src, OutputStream out) throws IOException {
    byte[] ftyp = null, moov = null;
    List<long[]> moofs = new ArrayList<>(); // {offset, size}
    List<byte[]> moofData = new ArrayList<>();
    long len;
    try (RandomAccessFile r = new RandomAccessFile(src, "r")) {
      len = r.length();
      long p = 0;
      while (p + 8 <= len) {
        r.seek(p);
        long sz = r.readInt() & 0xffffffffL;
        int type = r.readInt();
        int hdr = 8;
        if (sz == 1) { sz = r.readLong(); hdr = 16; }
        else if (sz == 0) sz = len - p;
        if (sz < hdr) break;
        if (p + sz > len) break; // 最後一段沒寫完：不要了
        if (type == fourcc("ftyp") || type == fourcc("moov") || type == fourcc("moof")) {
          if (sz > 64 * 1024 * 1024) throw new IOException("box too big");
          byte[] b = new byte[(int) sz];
          r.seek(p);
          r.readFully(b);
          if (type == fourcc("ftyp")) ftyp = b;
          else if (type == fourcc("moov")) moov = b;
          else { moofs.add(new long[] {p, sz}); moofData.add(b); }
        }
        p += sz;
      }
    }
    if (moov == null) throw new IOException("no moov");

    // ---- 讀 moov ----
    long movieTs = 1000;
    byte[] mvhd = null;
    List<byte[]> moovOther = new ArrayList<>();
    List<Track> tracks = new ArrayList<>();
    for (int[] c : children(moov, 8, moov.length)) {
      String t = type(moov, c[0]);
      if (t.equals("mvhd")) {
        mvhd = slice(moov, c);
        movieTs = (moov[c[0] + 8] == 1) ? u32(moov, c[0] + 28) : u32(moov, c[0] + 20);
      } else if (t.equals("trak")) {
        tracks.add(readTrak(moov, c));
      } else if (t.equals("mvex")) {
        for (int[] e : children(moov, c[0] + 8, c[0] + c[1])) {
          if (!type(moov, e[0]).equals("trex")) continue;
          int b = e[0] + 12;
          Track tr = byId(tracks, (int) u32(moov, b));
          if (tr == null) continue;
          tr.defDescIdx = (int) u32(moov, b + 4);
          tr.defDur = (int) u32(moov, b + 8);
          tr.defSize = (int) u32(moov, b + 12);
          tr.defFlags = (int) u32(moov, b + 16);
        }
      } else if (!t.equals("udta") && !t.equals("iods")) {
        moovOther.add(slice(moov, c));
      }
    }
    if (mvhd == null || tracks.isEmpty()) throw new IOException("bad moov");

    // ---- 讀每個 moof ----
    for (int i = 0; i < moofs.size(); i++) {
      byte[] m = moofData.get(i);
      long moofStart = moofs.get(i)[0];
      long prevEnd = moofStart; // 沒有 base-data-offset、也沒有 default-base-is-moof：第一個 traf 從 moof 開頭算
      boolean firstTraf = true;
      for (int[] c : children(m, 8, m.length)) {
        if (!type(m, c[0]).equals("traf")) continue;
        Track tr = null;
        long base = 0;
        int dDur = 0, dSize = 0, dFlags = 0;
        long tfdt = -1;
        List<int[]> truns = new ArrayList<>();
        for (int[] e : children(m, c[0] + 8, c[0] + c[1])) {
          String t = type(m, e[0]);
          int b = e[0] + 8;
          if (t.equals("tfhd")) {
            int flags = (int) (u32(m, b) & 0xffffff);
            tr = byId(tracks, (int) u32(m, b + 4));
            if (tr == null) break;
            dDur = tr.defDur; dSize = tr.defSize; dFlags = tr.defFlags;
            int q = b + 8;
            if ((flags & 0x1) != 0) { base = u64(m, q); q += 8; }
            else if ((flags & 0x20000) != 0) base = moofStart;
            else base = firstTraf ? moofStart : prevEnd;
            if ((flags & 0x2) != 0) q += 4;
            if ((flags & 0x8) != 0) { dDur = (int) u32(m, q); q += 4; }
            if ((flags & 0x10) != 0) { dSize = (int) u32(m, q); q += 4; }
            if ((flags & 0x20) != 0) { dFlags = (int) u32(m, q); }
          } else if (t.equals("tfdt")) {
            tfdt = m[b] == 1 ? u64(m, b + 4) : u32(m, b + 4);
          } else if (t.equals("trun")) {
            truns.add(e);
          }
        }
        firstTraf = false;
        if (tr == null) continue;
        long t0 = tfdt >= 0 ? tfdt : tr.endDts;
        long pos = base;
        boolean firstTrun = true;
        for (int[] e : truns) {
          int b = e[0] + 8;
          int ver = m[b] & 0xff;
          int flags = (int) (u32(m, b) & 0xffffff);
          int count = (int) u32(m, b + 4);
          int q = b + 8;
          if ((flags & 0x1) != 0) { pos = base + (int) u32(m, q); q += 4; }
          else if (firstTrun) pos = base;
          firstTrun = false;
          int firstFlags = -1;
          if ((flags & 0x4) != 0) { firstFlags = (int) u32(m, q); q += 4; }
          for (int k = 0; k < count; k++) {
            int d = dDur, s = dSize, f = dFlags, ct = 0;
            if ((flags & 0x100) != 0) { d = (int) u32(m, q); q += 4; }
            if ((flags & 0x200) != 0) { s = (int) u32(m, q); q += 4; }
            if ((flags & 0x400) != 0) { f = (int) u32(m, q); q += 4; }
            else if (k == 0 && firstFlags != -1) f = firstFlags;
            if ((flags & 0x800) != 0) { ct = ver == 0 ? (int) u32(m, q) : (int) u32(m, q); q += 4; }
            boolean key = (f & 0x10000) == 0;
            if (pos + s > len) break; // 資料沒寫完
            tr.add(pos, s, d, ct, key, t0);
            t0 += d & 0xffffffffL;
            pos += s;
          }
        }
        tr.endDts = t0;
        prevEnd = pos;
      }
    }

    // 每個樣本的長度用前後解碼時間算（中間有空隙也對得上）
    // 各軌開始的時間（換成 movie 時間）：最早的那個當 0
    long start0 = Long.MAX_VALUE;
    for (Track tr : tracks) {
      for (int k = 0; k + 1 < tr.n; k++) tr.dur[k] = (int) Math.max(0, tr.dts[k + 1] - tr.dts[k]);
      if (tr.n > 0) start0 = Math.min(start0, tr.dts[0] * movieTs / tr.timescale);
    }
    if (start0 == Long.MAX_VALUE) start0 = 0;
    long movieDur = 0;
    for (Track tr : tracks) {
      if (tr.n > 0) movieDur = Math.max(movieDur, tr.endDts * movieTs / tr.timescale - start0);
    }
    boolean any = false;
    for (Track tr : tracks) if (tr.n > 0) any = true;
    if (!any) throw new IOException("no samples");

    // ---- 新的 mdat：照原本檔案裡的順序把樣本接起來 ----
    // 先算每個樣本在新 mdat 裡的位置（相對 mdat 內容開頭）
    int total = 0;
    for (Track tr : tracks) total += tr.n;
    long[] allOff = new long[total];
    int[] allSize = new int[total];
    int w = 0;
    for (Track tr : tracks) for (int k = 0; k < tr.n; k++) { allOff[w] = tr.off[k]; allSize[w] = tr.size[k]; w++; }
    Integer[] order = new Integer[total];
    for (int i = 0; i < total; i++) order[i] = i;
    Arrays.sort(order, (a, b) -> Long.compare(allOff[a], allOff[b]));
    long[] newRel = new long[total];
    long mdatPayload = 0;
    for (int i = 0; i < total; i++) { newRel[order[i]] = mdatPayload; mdatPayload += allSize[order[i]]; }

    // ---- 組 moov（先算大小，才知道 mdat 從哪裡開始）----
    if (ftyp == null) ftyp = box("ftyp", cat(ascii("isom"), be32(0x200), ascii("isomiso2avc1mp41")));
    byte[] newMoov = buildMoov(mvhd, movieDur, moovOther, tracks, movieTs, start0, new long[0], 0);
    long mdatStart = ftyp.length + newMoov.length + 16; // mdat 用 64 位元長度（16 位元組的頭）
    // 每個軌樣本的新絕對位置
    long[] abs = new long[total];
    for (int i = 0; i < total; i++) abs[i] = mdatStart + newRel[i];
    newMoov = buildMoov(mvhd, movieDur, moovOther, tracks, movieTs, start0, abs, 1);

    // ---- 寫出去 ----
    DataOutputStream o = new DataOutputStream(out);
    o.write(ftyp);
    o.write(newMoov);
    o.writeInt(1);
    o.write(ascii("mdat"));
    o.writeLong(16 + mdatPayload);
    byte[] buf = new byte[256 * 1024];
    try (InputStream in = new BufferedInputStream(new FileInputStream(src), 256 * 1024)) {
      long at = 0;
      for (int i = 0; i < total; i++) {
        int j = order[i];
        long skip = allOff[j] - at;
        while (skip > 0) {
          long s = in.skip(skip);
          if (s <= 0) throw new EOFException();
          skip -= s; at += s;
        }
        int left = allSize[j];
        while (left > 0) {
          int r = in.read(buf, 0, Math.min(buf.length, left));
          if (r < 0) throw new EOFException();
          o.write(buf, 0, r);
          left -= r; at += r;
        }
      }
    }
    o.flush();
    return movieTs > 0 ? movieDur * 1000 / movieTs : 0;
  }

  private static Track readTrak(byte[] m, int[] trak) throws IOException {
    Track tr = new Track();
    for (int[] c : children(m, trak[0] + 8, trak[0] + trak[1])) {
      String t = type(m, c[0]);
      if (t.equals("tkhd")) {
        tr.tkhd = slice(m, c);
        int b = c[0] + 8;
        tr.id = (int) (m[b] == 1 ? u32(m, b + 20) : u32(m, b + 12));
      } else if (t.equals("mdia")) {
        for (int[] d : children(m, c[0] + 8, c[0] + c[1])) {
          String u = type(m, d[0]);
          if (u.equals("mdhd")) {
            tr.mdhdRaw = slice(m, d);
            int b = d[0] + 8;
            tr.timescale = m[b] == 1 ? u32(m, b + 20) : u32(m, b + 12);
          } else if (u.equals("hdlr")) {
            tr.hdlr = slice(m, d);
          } else if (u.equals("minf")) {
            for (int[] e : children(m, d[0] + 8, d[0] + d[1])) {
              String v = type(m, e[0]);
              if (v.equals("vmhd") || v.equals("smhd") || v.equals("nmhd") || v.equals("sthd")) tr.mediaHeader = slice(m, e);
              else if (v.equals("dinf")) tr.dinf = slice(m, e);
              else if (v.equals("stbl")) {
                for (int[] s : children(m, e[0] + 8, e[0] + e[1])) {
                  if (type(m, s[0]).equals("stsd")) tr.stsd = slice(m, s);
                }
              } else tr.minfOther.add(slice(m, e));
            }
          } else tr.mdiaOther.add(slice(m, d));
        }
      } else if (!t.equals("edts")) {
        tr.trakOther.add(slice(m, c));
      }
    }
    if (tr.tkhd == null || tr.mdhdRaw == null || tr.hdlr == null || tr.stsd == null || tr.timescale <= 0) throw new IOException("bad trak");
    return tr;
  }

  /** pass 0：只算大小（位置先填 0）；pass 1：填真的位置。abs 依軌、依樣本排好。 */
  private static byte[] buildMoov(byte[] mvhd, long movieDur, List<byte[]> moovOther, List<Track> tracks, long movieTs, long start0, long[] abs, int pass) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    b.write(setDuration(mvhd, movieDur, 24, 32));
    for (byte[] x : moovOther) b.write(x);
    int base = 0;
    for (Track tr : tracks) {
      long[] offs = new long[tr.n];
      if (pass == 1) System.arraycopy(abs, base, offs, 0, tr.n);
      base += tr.n;
      long md = tr.mediaDuration();
      long tkDur = tr.timescale > 0 ? md * movieTs / tr.timescale : 0;
      ByteArrayOutputStream stbl = new ByteArrayOutputStream();
      stbl.write(tr.stsd);
      stbl.write(stts(tr));
      if (tr.anyCto) stbl.write(ctts(tr));
      if (!tr.allSync && tr.n > 0) stbl.write(stss(tr));
      stbl.write(fullBox("stsc", 0, tr.n > 0 ? cat(be32(1), be32(1), be32(1), be32(1)) : be32(0)));
      ByteBuffer sz = ByteBuffer.allocate(8 + 4 * tr.n);
      sz.putInt(0).putInt(tr.n);
      for (int k = 0; k < tr.n; k++) sz.putInt(tr.size[k]);
      stbl.write(fullBox("stsz", 0, sz.array()));
      ByteBuffer co = ByteBuffer.allocate(4 + 8 * tr.n);
      co.putInt(tr.n);
      for (int k = 0; k < tr.n; k++) co.putLong(offs[k]);
      stbl.write(fullBox("co64", 0, co.array()));

      ByteArrayOutputStream minf = new ByteArrayOutputStream();
      if (tr.mediaHeader != null) minf.write(tr.mediaHeader);
      if (tr.dinf != null) minf.write(tr.dinf);
      minf.write(box("stbl", stbl.toByteArray()));
      for (byte[] x : tr.minfOther) minf.write(x);

      ByteArrayOutputStream mdia = new ByteArrayOutputStream();
      mdia.write(setDuration(tr.mdhdRaw, md, 24, 32));
      mdia.write(tr.hdlr);
      mdia.write(box("minf", minf.toByteArray()));
      for (byte[] x : tr.mdiaOther) mdia.write(x);

      // 第一個樣本的時間不是 0（或畫面有延後顯示）：加 edit list，影像、聲音才對得齊
      byte[] edts = null;
      long dts0 = tr.n > 0 ? tr.dts[0] : 0;
      int minCto = 0;
      if (tr.anyCto && tr.n > 0) { minCto = Integer.MAX_VALUE; for (int k = 0; k < tr.n; k++) minCto = Math.min(minCto, tr.cto[k]); }
      if (tr.n > 0 && (dts0 * movieTs / tr.timescale > start0 || minCto > 0)) {
        long empty = Math.max(0, dts0 * movieTs / tr.timescale - start0);
        ByteBuffer el = ByteBuffer.allocate(4 + 2 * 20);
        el.putInt(empty > 0 ? 2 : 1);
        if (empty > 0) el.putLong(empty).putLong(-1).putInt(0x10000);
        el.putLong(tkDur).putLong(Math.max(minCto, 0)).putInt(0x10000);
        edts = box("edts", fullBox("elst", 1, Arrays.copyOf(el.array(), el.position())));
        tkDur += empty;
      }
      ByteArrayOutputStream trak = new ByteArrayOutputStream();
      trak.write(setDuration(tr.tkhd, tkDur, 28, 36));
      if (edts != null) trak.write(edts);
      for (byte[] x : tr.trakOther) trak.write(x);
      trak.write(box("mdia", mdia.toByteArray()));
      b.write(box("trak", trak.toByteArray()));
    }
    return box("moov", b.toByteArray());
  }

  /** mvhd／mdhd（v0 長度在 +24，v1 在 +32）、tkhd（v0 在 +28，v1 在 +36）寫進長度。 */
  private static byte[] setDuration(byte[] box, long dur, int off0, int off1) {
    byte[] b = box.clone();
    if (b[8] == 1) {
      ByteBuffer.wrap(b, off1, 8).putLong(dur);
    } else if (dur > 0xffffffffL) {
      // v0 放不下：改成 v1
      return toV1(b, dur, off0);
    } else {
      ByteBuffer.wrap(b, off0, 4).putInt((int) dur);
    }
    return b;
  }

  /** v0 → v1：時間欄位（建立、修改 4→8）、長度 4→8。 */
  private static byte[] toV1(byte[] b, long dur, int durOff0) {
    // v0: [hdr8][ver/flags4][ctime4][mtime4]...(tkhd: id4 reserved4) dur4 ...
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    ByteBuffer h = ByteBuffer.allocate(12 + 16);
    h.putInt(0).put(b, 4, 4);
    h.putInt(0x01000000 | (int) (u32(b, 8) & 0xffffff));
    h.putLong(u32(b, 12)).putLong(u32(b, 16));
    o.write(h.array(), 0, h.position());
    o.write(b, 20, durOff0 - 20); // timescale（mvhd/mdhd）或 track id + reserved（tkhd）
    o.write(be64(dur), 0, 8);
    o.write(b, durOff0 + 4, b.length - durOff0 - 4);
    byte[] r = o.toByteArray();
    ByteBuffer.wrap(r, 0, 4).putInt(r.length);
    return r;
  }

  private static byte[] stts(Track tr) {
    ByteArrayOutputStream e = new ByteArrayOutputStream();
    int entries = 0, k = 0;
    while (k < tr.n) {
      int d = tr.dur[k], c = 1;
      while (k + c < tr.n && tr.dur[k + c] == d) c++;
      e.write(be32(c), 0, 4); e.write(be32(d), 0, 4);
      entries++; k += c;
    }
    return fullBox("stts", 0, cat(be32(entries), e.toByteArray()));
  }

  private static byte[] ctts(Track tr) {
    ByteArrayOutputStream e = new ByteArrayOutputStream();
    int entries = 0, k = 0;
    while (k < tr.n) {
      int d = tr.cto[k], c = 1;
      while (k + c < tr.n && tr.cto[k + c] == d) c++;
      e.write(be32(c), 0, 4); e.write(be32(d), 0, 4);
      entries++; k += c;
    }
    return fullBox("ctts", tr.negCto ? 1 : 0, cat(be32(entries), e.toByteArray()));
  }

  private static byte[] stss(Track tr) {
    ByteArrayOutputStream e = new ByteArrayOutputStream();
    int entries = 0;
    for (int k = 0; k < tr.n; k++) if (tr.sync[k]) { e.write(be32(k + 1), 0, 4); entries++; }
    return fullBox("stss", 0, cat(be32(entries), e.toByteArray()));
  }

  // ---------- 小工具 ----------

  private static Track byId(List<Track> l, int id) {
    for (Track t : l) if (t.id == id) return t;
    return null;
  }

  /** [start, size] 的清單。 */
  private static List<int[]> children(byte[] b, int from, int to) throws IOException {
    List<int[]> l = new ArrayList<>();
    int p = from;
    while (p + 8 <= to) {
      long sz = u32(b, p);
      if (sz == 1) sz = u64(b, p + 8);
      else if (sz == 0) sz = to - p;
      if (sz < 8 || p + sz > to) throw new IOException("bad box");
      l.add(new int[] {p, (int) sz});
      p += (int) sz;
    }
    return l;
  }

  private static int findChild(byte[] b, int from, int to, String t) {
    try {
      for (int[] c : children(b, from, to)) if (type(b, c[0]).equals(t)) return c[0];
    } catch (IOException ignored) {
      // 壞掉就當作沒有
    }
    return -1;
  }

  private static String type(byte[] b, int p) {
    return new String(b, p + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
  }

  private static byte[] slice(byte[] b, int[] c) { return Arrays.copyOfRange(b, c[0], c[0] + c[1]); }

  private static long u32(byte[] b, int p) {
    return ((b[p] & 0xffL) << 24) | ((b[p + 1] & 0xffL) << 16) | ((b[p + 2] & 0xffL) << 8) | (b[p + 3] & 0xffL);
  }

  private static long u64(byte[] b, int p) { return (u32(b, p) << 32) | u32(b, p + 4); }

  private static int fourcc(String s) {
    return (s.charAt(0) << 24) | (s.charAt(1) << 16) | (s.charAt(2) << 8) | s.charAt(3);
  }

  private static byte[] ascii(String s) { return s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1); }

  private static byte[] be32(int v) { return ByteBuffer.allocate(4).putInt(v).array(); }

  private static byte[] be64(long v) { return ByteBuffer.allocate(8).putLong(v).array(); }

  private static byte[] cat(byte[]... parts) {
    int n = 0;
    for (byte[] p : parts) n += p.length;
    byte[] r = new byte[n];
    int o = 0;
    for (byte[] p : parts) { System.arraycopy(p, 0, r, o, p.length); o += p.length; }
    return r;
  }

  private static byte[] box(String t, byte[] body) {
    return cat(be32(8 + body.length), ascii(t), body);
  }

  private static byte[] fullBox(String t, int ver, byte[] body) {
    return box(t, cat(be32(ver << 24), body));
  }
}
