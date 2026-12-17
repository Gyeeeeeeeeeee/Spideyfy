package com.music.bitchord.island;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.music.bitchord.R;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * Dynamic Island: pil melayang di atas layar (muncul saat app ditinggal), bisa dibuka jadi kartu musik.
 * Pil kecil saat diam, melebar tipis saat ada lirik (tidak mengganggu), dan ketukan membuka kartu penuh.
 * Animasi memakai pegas (spring) supaya halus. Juga memicu layar lirik di layar kunci.
 */
public class IslandOverlay {
  public interface Listener {
    void onAction(String action);
  }

  public interface StateObserver {
    void onState();
  }

  /** Gerakan pegas halus dengan sedikit membal, seperti animasi macOS / iOS. */
  private static class Spring implements Interpolator {
    @Override
    public float getInterpolation(float t) {
      if (t >= 1f) return 1f;
      double zeta = 0.74;
      double wn = 13.0;
      double wd = wn * Math.sqrt(1.0 - zeta * zeta);
      double e = Math.exp(-zeta * wn * t);
      return (float) (1.0 - e * (Math.cos(wd * t) + (zeta * wn / wd) * Math.sin(wd * t)));
    }
  }

  /**
   * Teks satu baris; kalau terlalu panjang, berjalan otomatis (marquee bawaan Android).
   * Memakai TextView standar tanpa gambar kustom supaya pasti tampil di jendela overlay.
   */
  private static class Marquee extends TextView {
    Marquee(Context c) {
      super(c);
      setSingleLine(true);
      setEllipsize(TextUtils.TruncateAt.MARQUEE);
      setMarqueeRepeatLimit(-1);
      setHorizontallyScrolling(true);
      setSelected(true);
      setHorizontalFadingEdgeEnabled(true);
      setFadingEdgeLength(Math.round(12f * c.getResources().getDisplayMetrics().density));
    }

    /** Dipertahankan agar kode lain tidak berubah; marquee bawaan punya kecepatan sendiri. */
    void setSpanMs(long v) {
    }

    // jendela overlay tidak punya fokus; marquee bawaan hanya jalan kalau view "fokus"
    @Override
    public boolean isFocused() {
      return true;
    }
  }

  private static final Interpolator SPRING = new Spring();
  private static IslandOverlay instance;

  public static synchronized IslandOverlay get(Context c) {
    if (instance == null) instance = new IslandOverlay(c.getApplicationContext());
    return instance;
  }

  private final Context ctx;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ArrayList<StateObserver> observers = new ArrayList<StateObserver>();
  private WindowManager wm;
  private Listener listener;

  // ---- state yang juga dibaca LockLyricsActivity ----
  public String title = "";
  public String artist = "";
  public String line = "";
  public String[] lines = new String[] { "", "", "", "", "" };
  public boolean playing = false;
  public boolean active = false;
  public double posSec = 0;
  public double durSec = 0;
  public long posStamp = 0;
  public String theme = "dark";
  public Bitmap cover = null;

  private boolean enabled = false;
  private boolean foreground = true;
  private boolean lockEnabled = false;
  private boolean expanded = false;
  private String coverUrl = "";
  private String loadedUrl = "";
  private String appliedTheme = "";
  private BroadcastReceiver screenReceiver;

  // ---- view ----
  private FrameLayout root;
  private GradientDrawable bg;
  private LinearLayout compact;
  private FrameLayout expandedBox;
  private ImageView expandedCover;
  private TextView compactTitle;
  private TextView expTitle;
  private TextView expArtist;
  private TextView lyricTv;
  private TextView lyricPrev;
  private TextView lyricNext;
  private TextView closeBtn;
  private boolean dismissed = false;
  private TextView elapsedTv;
  private TextView remainTv;
  private ImageView spiderCompact;
  private ImageView spiderExpanded;
  private LinearLayout expHeader;
  private TextView dateTv;
  private String lastDate = "";
  private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault());
  private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
  private IslandViews.GlassView glassView;
  private int compactWinH;
  private IslandViews.EqView eqCompact;
  private IslandViews.EqView eqExpanded;
  private IslandViews.ProgressView progressView;
  private IslandViews.IconView prevIv;
  private IslandViews.IconView playIv;
  private IslandViews.IconView nextIv;
  private IslandViews.IconView lyricBtn;
  private TextView timeTv;
  private LinearLayout leftCol;
  private LinearLayout rightCol;
  private View lyricDivider;
  private View tintView;
  private GradientDrawable tintBg;
  private int tintColor = 0;
  private WindowManager.LayoutParams params;
  private FrameLayout host;
  private boolean windowBig = false;
  private int expandedWinW;
  private int expandedWinH;
  private ValueAnimator anim;
  private boolean hiding = false;
  private volatile double lineMs = 0;
  // Lirik bertimestamp dari app. Baris aktif dihitung NATIVE dari posisi lagu, supaya tetap jalan
  // saat app di-Home (JavaScript WebView sering ditahan sistem di latar belakang).
  private volatile double[] lyricTimes = null;
  private volatile String[] lyricTexts = null;
  // Data lirik khusus layar kunci (terpisah dari pil Island) + gaya tampilannya
  private volatile double[] lockTimes = null;
  private volatile String[] lockTexts = null;
  public String lockStyle = "classic"; // "classic" | "webtype"
  private String lastLineSeen = "";
  private long lastLineAt = 0L;
  private long estSpanMs = 4000L;
  private float prog = 0f;
  private float radiusPx = 0f;
  // Lebar pil kompak: kecil saat diam, lebar saat menampilkan lirik. 'cw' ikut teranimasi;
  // 'compactW' = lebar JENDELA saat kompak (target + sedikit ruang untuk pegas).
  private float cw = 0f;
  private int smallW;
  private int wideW;
  private int compactW;
  private int compactH;
  private boolean wide = false;
  private long emptySince = 0L;
  private ValueAnimator widthAnim;
  // Kartu terbuka punya dua mode: MUSIK (sempit, tanpa lirik) dan LIRIK (melebar, lirik di kanan).
  // Lirik HANYA muncul setelah tombol lirik ditekan; 'lyr' (0..1) = seberapa lebar mode lirik.
  private int musicW;
  private int lyricsW;
  private int leftMusicW;
  private int leftLyricsW;
  private int rightW;
  private int expandedH;
  private boolean lyricsOn = false;
  private boolean lyricsAllowed = true;
  private float lyr = 0f;
  private ValueAnimator lyrAnim;

  private final Runnable tick = new Runnable() {
    @Override
    public void run() {
      if (root == null) return;
      updateProgress();
      updateClock();
      applyLyric();
      ui.postDelayed(this, 400);
    }
  };

  private IslandOverlay(Context c) {
    this.ctx = c;
  }

  public void setListener(Listener l) {
    this.listener = l;
  }

  public void dispatch(String action) {
    if (listener != null) listener.onAction(action);
  }

  public void addObserver(StateObserver o) {
    if (!observers.contains(o)) observers.add(o);
  }

  public void removeObserver(StateObserver o) {
    observers.remove(o);
  }

  private void notifyObservers() {
    ArrayList<StateObserver> copy = new ArrayList<StateObserver>(observers);
    for (StateObserver o : copy) {
      try {
        o.onState();
      } catch (Exception e) {
        // abaikan
      }
    }
  }

  /** Posisi untuk mencari baris lirik: dimajukan sedikit supaya terasa pas dengan suara. */
  public double lyricPos() {
    return currentPos() + 0.35;
  }

  public double currentPos() {
    double p = posSec;
    if (playing) p += (SystemClock.elapsedRealtime() - posStamp) / 1000.0;
    if (durSec > 0 && p > durSec) p = durSec;
    return Math.max(0, p);
  }

  public static String fmt(double sec) {
    int s = (int) Math.max(0, Math.round(sec));
    int m = s / 60;
    int r = s % 60;
    return m + ":" + (r < 10 ? "0" : "") + r;
  }

  public void setEnabled(boolean v) {
    enabled = v;
    refresh();
  }

  public void setForeground(boolean v) {
    foreground = v;
    if (v) {
      expanded = false;
      dismissed = false; // buka app lagi -> island boleh muncul lagi nanti
    }
    refresh();
  }

  public void setTheme(final String t) {
    ui.post(new Runnable() {
      @Override
      public void run() {
        theme = "dark".equals(t) ? "dark" : ("spidey".equals(t) ? "spidey" : "glass");
        doRefresh();
        notifyObservers();
      }
    });
  }

  /** Pengaturan \"Lirik di island\": mati = tombol lirik disembunyikan dan mode lirik ditutup. */
  public void setLyricsAllowed(final boolean v) {
    ui.post(new Runnable() {
      @Override
      public void run() {
        if (lyricsAllowed == v) return;
        lyricsAllowed = v;
        if (!v && lyricsOn) {
          lyricsOn = false;
          if (lyricBtn != null) lyricBtn.setActive(false);
          animateLyrics(false);
        }
        doRefresh();
      }
    });
  }

  public void setLockLyrics(boolean v) {
    lockEnabled = v;
    ui.post(new Runnable() {
      @Override
      public void run() {
        ensureReceiver();
      }
    });
  }

  public void setLockStyle(final String s) {
    ui.post(new Runnable() {
      @Override
      public void run() {
        lockStyle = "webtype".equals(s) ? "webtype" : "classic";
        notifyObservers();
      }
    });
  }

  public void setLockLyricData(final double[] times, final String[] texts) {
    ui.post(new Runnable() {
      @Override
      public void run() {
        if (times == null || texts == null || times.length == 0 || times.length != texts.length) {
          lockTimes = null;
          lockTexts = null;
        } else {
          lockTimes = times;
          lockTexts = texts;
        }
        notifyObservers();
      }
    });
  }

  public double[] lockTimes() {
    return lockTimes;
  }

  public String[] lockTexts() {
    return lockTexts;
  }

  public void setLyrics(final double[] times, final String[] texts) {
    ui.post(new Runnable() {
      @Override
      public void run() {
        if (times == null || texts == null || times.length == 0 || times.length != texts.length) {
          lyricTimes = null;
          lyricTexts = null;
        } else {
          lyricTimes = times;
          lyricTexts = texts;
        }
        doRefresh();
        notifyObservers();
      }
    });
  }

  /** Baris lirik aktif menurut posisi lagu saat ini. null = tidak ada lirik bertimestamp. */
  private String nativeLyric() {
    double[] ts = lyricTimes;
    String[] tx = lyricTexts;
    if (ts == null || tx == null || ts.length == 0 || ts.length != tx.length) return null;
    double pos = lyricPos();
    int idx = -1;
    for (int i = 0; i < ts.length; i++) {
      if (pos >= ts[i]) idx = i;
      else break;
    }
    if (idx < 0) return "";
    if (idx + 1 < ts.length && ts[idx + 1] > ts[idx]) {
      lineMs = (ts[idx + 1] - ts[idx]) * 1000.0;
    } else {
      lineMs = 0;
    }
    String t = tx[idx];
    return t == null ? "" : t.trim();
  }

  /** Baris lirik sebelum (-1) / sesudah (+1) baris aktif. null = tidak ada lirik bertimestamp. */
  private String lyricNeighbor(int off) {
    double[] ts = lyricTimes;
    String[] tx = lyricTexts;
    if (ts == null || tx == null || ts.length == 0 || ts.length != tx.length) return null;
    double pos = lyricPos();
    int idx = -1;
    for (int i = 0; i < ts.length; i++) {
      if (pos >= ts[i]) idx = i;
      else break;
    }
    int j = idx + off;
    if (j < 0 || j >= tx.length) return "";
    String t = tx[j];
    return t == null ? "" : t.trim();
  }

  /** Lama baris lirik yang sedang aktif (ms), dikirim dari app. 0 = tidak diketahui. */
  public void setLineMs(double v) {
    lineMs = v;
  }

  public void update(final String t, final String a, final String cUrl, final String l, final String[] ls,
      final boolean p, final boolean act, final double pos, final double dur) {
    ui.post(new Runnable() {
      @Override
      public void run() {
        title = t == null ? "" : t;
        artist = a == null ? "" : a;
        line = l == null ? "" : l;
        for (int i = 0; i < 5; i++) {
          lines[i] = (ls != null && i < ls.length && ls[i] != null) ? ls[i] : "";
        }
        playing = p;
        active = act;
        posSec = pos;
        durSec = dur;
        posStamp = SystemClock.elapsedRealtime();
        coverUrl = cUrl == null ? "" : cUrl;
        loadCover(coverUrl);
        doRefresh();
        notifyObservers();
      }
    });
  }

  public void shutdown() {
    enabled = false;
    lockEnabled = false;
    ui.post(new Runnable() {
      @Override
      public void run() {
        ensureReceiver();
        removeViewNow();
      }
    });
  }

  /** Tinggi status bar, supaya pil muncul tepat di bawahnya dan tidak menutupi ikon notifikasi. */
  private int statusBarH() {
    int id = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
    int h = id > 0 ? ctx.getResources().getDimensionPixelSize(id) : 0;
    return h > 0 ? h : dp(24);
  }

  /** Ganti teks lalu fade-in + naik tipis. Apa pun yang terjadi, teks dipaksa terlihat penuh di akhir. */
  private void swapText(final TextView tv, String next) {
    if (tv == null) return;
    final String n = next == null ? "" : next;
    if (n.contentEquals(tv.getText())) return;
    tv.animate().setListener(null);
    tv.animate().cancel();
    tv.setText(n);
    if (root == null || tv.getWidth() == 0) {
      tv.setAlpha(1f);
      tv.setTranslationY(0f);
      return;
    }
    tv.setAlpha(0f);
    tv.setTranslationY(dp(6));
    tv.animate()
        .setListener(new AnimatorListenerAdapter() {
          @Override
          public void onAnimationCancel(Animator a) {
            tv.setAlpha(1f);
            tv.setTranslationY(0f);
          }

          @Override
          public void onAnimationEnd(Animator a) {
            tv.setAlpha(1f);
            tv.setTranslationY(0f);
          }
        })
        .alpha(1f)
        .translationY(0f)
        .setDuration(260)
        .setInterpolator(new DecelerateInterpolator())
        .start();
  }

  private int dp(int v) {
    return Math.round(v * ctx.getResources().getDisplayMetrics().density);
  }

  private boolean canDraw() {
    return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
  }

  private static float clamp01(float v) {
    return Math.max(0f, Math.min(1f, v));
  }

  // ---------------- cover ----------------

  private void loadCover(final String url) {
    if (url.length() == 0) {
      loadedUrl = "";
      cover = null;
      applyCover();
      return;
    }
    if (url.equals(loadedUrl)) return;
    loadedUrl = url;
    new Thread(new Runnable() {
      @Override
      public void run() {
        Bitmap b = null;
        try {
          java.net.URLConnection c = new URL(url).openConnection();
          c.setConnectTimeout(8000);
          c.setReadTimeout(8000);
          InputStream in = c.getInputStream();
          b = BitmapFactory.decodeStream(in);
          in.close();
        } catch (Exception e) {
          b = null;
        }
        final Bitmap fb = b;
        ui.post(new Runnable() {
          @Override
          public void run() {
            if (!url.equals(loadedUrl)) return;
            cover = fb;
            applyCover();
            notifyObservers();
          }
        });
      }
    }).start();
  }

  private void applyCover() {
    if (expandedCover != null) expandedCover.setImageBitmap(cover);
    applyTint();
  }

  /** Cahaya warna sampul di dasar kartu saat mode lirik (seperti notch referensi). */
  private void applyTint() {
    if (tintView == null || tintBg == null) return;
    int c = 0;
    if (cover != null) {
      try {
        Bitmap small = Bitmap.createScaledBitmap(cover, 16, 16, true);
        long r = 0;
        long g = 0;
        long b = 0;
        int n = 0;
        for (int y = 0; y < 16; y++) {
          for (int x = 0; x < 16; x++) {
            int px = small.getPixel(x, y);
            r += Color.red(px);
            g += Color.green(px);
            b += Color.blue(px);
            n++;
          }
        }
        if (n > 0) {
          float[] hsv = new float[3];
          Color.RGBToHSV((int) (r / n), (int) (g / n), (int) (b / n), hsv);
          hsv[1] = Math.max(hsv[1], 0.55f);
          hsv[2] = Math.max(0.6f, Math.min(hsv[2] + 0.15f, 0.95f));
          c = Color.HSVToColor(hsv);
        }
      } catch (Exception e) {
        c = 0;
      }
    }
    tintColor = c;
    if (c == 0 || "spidey".equals(theme)) {
      tintView.setVisibility(View.GONE);
      return;
    }
    tintBg.setColors(new int[] { c & 0x00FFFFFF, (0xB4 << 24) | (c & 0x00FFFFFF) });
    tintView.setVisibility(View.VISIBLE);
  }

  // ---------------- lock screen ----------------

  private void ensureReceiver() {
    if (lockEnabled && screenReceiver == null) {
      screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
          if (i != null && Intent.ACTION_SCREEN_ON.equals(i.getAction())) maybeShowLock();
        }
      };
      IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
      try {
        if (Build.VERSION.SDK_INT >= 33) {
          ctx.registerReceiver(screenReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
          ctx.registerReceiver(screenReceiver, f);
        }
      } catch (Exception e) {
        screenReceiver = null;
      }
    } else if (!lockEnabled && screenReceiver != null) {
      try {
        ctx.unregisterReceiver(screenReceiver);
      } catch (Exception e) {
        // abaikan
      }
      screenReceiver = null;
    }
  }

  private void maybeShowLock() {
    if (!lockEnabled || !active || !playing || foreground || !canDraw()) return;
    try {
      KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
      if (km == null || !km.isKeyguardLocked()) return;
      Intent i = new Intent(ctx, LockLyricsActivity.class);
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
          | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
      ctx.startActivity(i);
    } catch (Exception e) {
      // abaikan
    }
  }

  // ---------------- tampil / sembunyi ----------------

  private void refresh() {
    ui.post(new Runnable() {
      @Override
      public void run() {
        doRefresh();
      }
    });
  }

  private void doRefresh() {
    try {
      boolean show = enabled && !foreground && active && canDraw() && !dismissed;
      if (!show) {
        hideView();
        return;
      }
      if (root == null) {
        createView();
      } else if (hiding) {
        cancelHide();
      }
      applyTheme();
      applyState();
    } catch (Exception e) {
      // abaikan supaya app tidak crash
    }
  }

  /** Sembunyikan island sampai app dibuka lagi (kalau mengganggu). */
  private void dismiss() {
    dismissed = true;
    expanded = false;
    doRefresh();
  }

  private void cancelHide() {
    hiding = false;
    root.animate().cancel();
    root.setAlpha(1f);
    root.setScaleX(1f);
    root.setScaleY(1f);
    ui.removeCallbacks(tick);
    ui.post(tick);
  }

  private void hideView() {
    if (root == null || hiding) return;
    hiding = true;
    ui.removeCallbacks(tick);
    root.setPivotX(root.getWidth() / 2f);
    root.setPivotY(0f);
    root.animate().alpha(0f).scaleX(0.82f).scaleY(0.82f).setDuration(200).withEndAction(new Runnable() {
      @Override
      public void run() {
        if (hiding) removeViewNow();
      }
    });
  }

  private void removeViewNow() {
    ui.removeCallbacks(tick);
    if (anim != null) anim.cancel();
    anim = null;
    if (lyrAnim != null) lyrAnim.cancel();
    lyrAnim = null;
    if (host != null && wm != null) {
      try {
        wm.removeView(host);
      } catch (Exception e) {
        // abaikan
      }
    }
    host = null;
    if (widthAnim != null) widthAnim.cancel();
    widthAnim = null;
    wide = false;
    emptySince = 0L;
    windowBig = false;
    root = null;
    hiding = false;
    appliedTheme = "";
  }

  // ---------------- membangun view ----------------

  private ImageView makeCover(final int radius) {
    ImageView iv = new ImageView(ctx);
    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
    iv.setBackgroundColor(Color.parseColor("#33FFFFFF"));
    iv.setOutlineProvider(new ViewOutlineProvider() {
      @Override
      public void getOutline(View v, Outline o) {
        o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
      }
    });
    iv.setClipToOutline(true);
    return iv;
  }

  private TextView makeText(int sp, boolean bold, int color) {
    TextView t = new TextView(ctx);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
    t.setIncludeFontPadding(false);
    return t;
  }

  private TextView makeMarquee(int sp, boolean bold, int color) {
    Marquee t = new Marquee(ctx);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    t.setIncludeFontPadding(false);
    return t;
  }

  /** Ikon laba-laba putih (logo SpideyFy, sama dengan yang di pojok kiri Home). */
  private ImageView makeSpider(int w, int h) {
    ImageView iv = new ImageView(ctx);
    iv.setImageResource(R.drawable.ic_logo);
    iv.setColorFilter(Color.WHITE);
    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
    return iv;
  }

  private TextView makeLyricLine(int sp, boolean bold, int color, int maxLines) {
    TextView t = new TextView(ctx);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    t.setMaxLines(maxLines);
    t.setEllipsize(TextUtils.TruncateAt.END);
    t.setIncludeFontPadding(false);
    return t;
  }

  private View spacer() {
    return new View(ctx);
  }

  private void createView() {
    wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
    smallW = dp(104);
    wideW = Math.min(screenW - dp(96), dp(240));
    compactH = dp(32);
    wide = false;
    emptySince = 0L;
    cw = smallW;
    compactW = smallW + dp(16); // lebar jendela kompak: pil + sedikit ruang untuk pegas
    compactWinH = compactH + dp(4);
    lyricsW = Math.min(screenW - dp(12), dp(392));
    musicW = Math.min(screenW - dp(64), dp(300));
    leftMusicW = musicW - dp(28);
    leftLyricsW = dp(180);
    rightW = Math.max(dp(90), lyricsW - dp(28) - leftLyricsW - dp(22));
    expandedH = dp(150);
    boolean lyrMode = lyricsOn && lyricsAllowed;
    lyr = lyrMode ? 1f : 0f;
    prog = expanded ? 1f : 0f;

    root = new FrameLayout(ctx);
    bg = new GradientDrawable();
    root.setBackground(bg);
    root.setOutlineProvider(new ViewOutlineProvider() {
      @Override
      public void getOutline(View v, Outline o) {
        o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
      }
    });
    root.setClipToOutline(true);
    root.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        expanded = !expanded;
        animateTo(expanded);
      }
    });

    // lapisan kaca (hanya terlihat di tema Liquid Glass), di belakang semua isi
    glassView = new IslandViews.GlassView(ctx);
    root.addView(glassView, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

    // cahaya warna sampul di dasar kartu; baru terlihat di mode lirik
    tintBg = new GradientDrawable();
    tintBg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
    tintBg.setColors(new int[] { 0x00000000, 0x00000000 });
    tintView = new View(ctx);
    tintView.setBackground(tintBg);
    tintView.setAlpha(0f);
    root.addView(tintView, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

    // ---- pil kecil: laba-laba Spidey | jam (atau lirik, kalau tombol lirik ditekan) | equalizer ----
    compact = new LinearLayout(ctx);
    compact.setOrientation(LinearLayout.HORIZONTAL);
    compact.setGravity(Gravity.CENTER_VERTICAL);
    compact.setPadding(dp(11), 0, dp(11), 0);
    spiderCompact = makeSpider(dp(14), dp(17));
    compact.addView(spiderCompact, new LinearLayout.LayoutParams(dp(14), dp(17)));
    compactTitle = makeMarquee(11, true, Color.WHITE);
    compactTitle.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    tlp.leftMargin = dp(6);
    tlp.rightMargin = dp(6);
    compact.addView(compactTitle, tlp);
    eqCompact = new IslandViews.EqView(ctx, Color.WHITE);
    compact.addView(eqCompact, new LinearLayout.LayoutParams(dp(18), dp(18)));
    root.addView(compact, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, compactH));

    // ---- kartu terbuka ----
    // kiri: sampul + judul, progress, [tombol lirik] prev / play / next
    // kanan (hanya mode lirik): baris sebelumnya (redup) / sekarang (tebal) / berikutnya (redup)
    expandedBox = new FrameLayout(ctx);
    expandedBox.setPadding(dp(14), dp(2), dp(14), dp(8));

    leftCol = new LinearLayout(ctx);
    leftCol.setOrientation(LinearLayout.VERTICAL);

    LinearLayout head = new LinearLayout(ctx);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    expandedCover = makeCover(dp(9));
    expandedCover.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        openApp();
      }
    });
    head.addView(expandedCover, new LinearLayout.LayoutParams(dp(40), dp(40)));
    LinearLayout names = new LinearLayout(ctx);
    names.setOrientation(LinearLayout.VERTICAL);
    names.setGravity(Gravity.CENTER_VERTICAL);
    expTitle = makeText(13, true, Color.WHITE);
    expArtist = makeText(10, false, Color.parseColor("#B0FFFFFF"));
    names.addView(expTitle);
    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    alp.topMargin = dp(2);
    names.addView(expArtist, alp);
    LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    nlp.leftMargin = dp(10);
    head.addView(names, nlp);
    eqExpanded = new IslandViews.EqView(ctx, Color.WHITE);
    leftCol.addView(head, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

    LinearLayout prow = new LinearLayout(ctx);
    prow.setOrientation(LinearLayout.HORIZONTAL);
    prow.setGravity(Gravity.CENTER_VERTICAL);
    elapsedTv = makeText(9, true, Color.parseColor("#B0FFFFFF"));
    remainTv = makeText(9, true, Color.parseColor("#B0FFFFFF"));
    progressView = new IslandViews.ProgressView(ctx, Color.parseColor("#44FFFFFF"), Color.WHITE);
    progressView.setOnSeek(new IslandViews.ProgressView.OnSeek() {
      @Override
      public void onSeek(float f) {
        posSec = f * durSec;
        posStamp = SystemClock.elapsedRealtime();
        dispatch("seek:" + f);
      }
    });
    prow.addView(elapsedTv);
    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(16), 1f);
    plp.leftMargin = dp(6);
    plp.rightMargin = dp(6);
    prow.addView(progressView, plp);
    prow.addView(remainTv);
    LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    prlp.topMargin = dp(4);
    leftCol.addView(prow, prlp);

    // baris kontrol: tombol lirik di kiri, prev / play-pause / next di tengah (ikon polos, seperti di notch)
    FrameLayout ctrlRow = new FrameLayout(ctx);
    LinearLayout controls = new LinearLayout(ctx);
    controls.setOrientation(LinearLayout.HORIZONTAL);
    controls.setGravity(Gravity.CENTER);
    prevIv = new IslandViews.IconView(ctx, IslandViews.PREV, Color.WHITE);
    nextIv = new IslandViews.IconView(ctx, IslandViews.NEXT, Color.WHITE);
    playIv = new IslandViews.IconView(ctx, IslandViews.PAUSE, Color.WHITE);
    prevIv.setOnClickListener(actionClick("prev"));
    nextIv.setOnClickListener(actionClick("next"));
    playIv.setOnClickListener(actionClick("toggle"));
    controls.addView(prevIv, new LinearLayout.LayoutParams(dp(40), dp(30)));
    controls.addView(playIv, new LinearLayout.LayoutParams(dp(40), dp(30)));
    controls.addView(nextIv, new LinearLayout.LayoutParams(dp(40), dp(30)));
    ctrlRow.addView(controls, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, dp(30), Gravity.CENTER));
    lyricBtn = new IslandViews.IconView(ctx, IslandViews.LYRICS, Color.WHITE);
    lyricBtn.setActive(lyricsOn);
    lyricBtn.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        toggleLyrics();
      }
    });
    ctrlRow.addView(lyricBtn, new FrameLayout.LayoutParams(dp(36), dp(30), Gravity.START | Gravity.CENTER_VERTICAL));
    LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(30));
    clp2.topMargin = dp(2);
    leftCol.addView(ctrlRow, clp2);
    expandedBox.addView(leftCol, new FrameLayout.LayoutParams(
        lyrMode ? leftLyricsW : leftMusicW, FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.START | Gravity.CENTER_VERTICAL));

    // garis pemisah (mode lirik)
    lyricDivider = new View(ctx);
    lyricDivider.setBackgroundColor(Color.parseColor("#26FFFFFF"));
    FrameLayout.LayoutParams dvlp = new FrameLayout.LayoutParams(dp(1), dp(76),
        Gravity.END | Gravity.CENTER_VERTICAL);
    dvlp.rightMargin = rightW + dp(11);
    expandedBox.addView(lyricDivider, dvlp);

    // kolom kanan: lirik (mode lirik)
    rightCol = new LinearLayout(ctx);
    rightCol.setOrientation(LinearLayout.VERTICAL);
    rightCol.setGravity(Gravity.CENTER_VERTICAL);
    lyricPrev = makeLyricLine(10, true, Color.parseColor("#66FFFFFF"), 1);
    lyricTv = makeLyricLine(13, true, Color.WHITE, 2);
    lyricNext = makeLyricLine(10, true, Color.parseColor("#66FFFFFF"), 1);
    rightCol.addView(lyricPrev, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    LinearLayout.LayoutParams curlp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    curlp.topMargin = dp(6);
    curlp.bottomMargin = dp(6);
    rightCol.addView(lyricTv, curlp);
    rightCol.addView(lyricNext, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    expandedBox.addView(rightCol, new FrameLayout.LayoutParams(
        rightW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

    // baris atas kartu: laba-laba | tanggal + jam | equalizer (seperti notch di video)
    expHeader = new LinearLayout(ctx);
    expHeader.setOrientation(LinearLayout.HORIZONTAL);
    expHeader.setGravity(Gravity.CENTER_VERTICAL);
    spiderExpanded = makeSpider(dp(13), dp(16));
    expHeader.addView(spiderExpanded, new LinearLayout.LayoutParams(dp(13), dp(16)));
    expHeader.addView(spacer(), new LinearLayout.LayoutParams(0, 1, 1f));
    dateTv = makeText(10, false, Color.parseColor("#E6FFFFFF"));
    expHeader.addView(dateTv);
    timeTv = makeText(10, true, Color.WHITE);
    LinearLayout.LayoutParams ttlp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    ttlp.leftMargin = dp(6);
    expHeader.addView(timeTv, ttlp);
    expHeader.addView(spacer(), new LinearLayout.LayoutParams(0, 1, 1f));
    expHeader.addView(eqExpanded, new LinearLayout.LayoutParams(dp(16), dp(14)));
    FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, dp(22));
    hlp.topMargin = dp(8);
    hlp.leftMargin = dp(16);
    hlp.rightMargin = dp(38); // sisakan tempat tombol tutup
    root.addView(expHeader, hlp);

    FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, expandedH - dp(26));
    elp.topMargin = dp(26);
    root.addView(expandedBox, elp);

    // tombol sembunyikan island (muncul di kartu yang dibuka, pojok kanan atas)
    closeBtn = new TextView(ctx);
    closeBtn.setText("\u00D7");
    closeBtn.setTextColor(Color.WHITE);
    closeBtn.setTextSize(13);
    closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
    closeBtn.setGravity(Gravity.CENTER);
    closeBtn.setIncludeFontPadding(false);
    GradientDrawable closeBg = new GradientDrawable();
    closeBg.setShape(GradientDrawable.OVAL);
    closeBg.setColor(Color.parseColor("#33FFFFFF"));
    closeBtn.setBackground(closeBg);
    closeBtn.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        dismiss();
      }
    });
    FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END);
    clp.rightMargin = dp(8);
    clp.topMargin = dp(7);
    root.addView(closeBtn, clp);

    int type = Build.VERSION.SDK_INT >= 26
        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        : WindowManager.LayoutParams.TYPE_PHONE;
    params = new WindowManager.LayoutParams(
        compactW,
        compactWinH,
        type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT);
    params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
    params.y = statusBarH() + dp(4); // di bawah status bar, tidak menutupi jam / ikon notifikasi

    // Jendela dibungkus 'host'. Animasi buka/tutup hanya mengubah ukuran view di dalamnya
    // (bukan jendela tiap frame), jadi jauh lebih halus.
    host = new FrameLayout(ctx);
    host.setClipChildren(false);
    host.addView(root, new FrameLayout.LayoutParams(Math.round(cw), compactH, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    expandedWinW = (lyrMode ? lyricsW : musicW) + dp(24);
    expandedWinH = expandedH + dp(24);
    windowBig = expanded;
    if (windowBig) {
      params.width = expandedWinW;
      params.height = expandedWinH;
    }

    applyProgress();
    wm.addView(host, params);

    // muncul dengan gerakan pegas
    root.setAlpha(0f);
    root.setScaleX(0.6f);
    root.setScaleY(0.6f);
    root.setPivotX(cw / 2f);
    root.setPivotY(0f);
    root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(SPRING);

    applyCover();
    ui.removeCallbacks(tick);
    ui.post(tick);
  }

  private View.OnClickListener actionClick(final String action) {
    return new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        dispatch(action);
      }
    };
  }

  // ---------------- animasi buka / tutup ----------------

  private void animateTo(boolean expand) {
    if (root == null) return;
    if (anim != null) anim.cancel();
    if (expand) setWindowBig(true);
    final float from = prog;
    final float to = expand ? 1f : 0f;
    anim = ValueAnimator.ofFloat(0f, 1f);
    anim.setDuration(expand ? 560 : 420);
    anim.setInterpolator(SPRING);
    anim.addListener(new AnimatorListenerAdapter() {
      @Override
      public void onAnimationEnd(Animator a) {
        if (!expanded && prog <= 0.02f) setWindowBig(false);
      }
    });
    anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
      @Override
      public void onAnimationUpdate(ValueAnimator a) {
        float v = ((Float) a.getAnimatedValue()).floatValue();
        prog = from + (to - from) * v;
        applyProgress();
      }
    });
    anim.start();
  }

  private void applyProgress() {
    if (root == null || params == null) return;
    float p = prog;
    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) root.getLayoutParams();
    int ew = Math.round(musicW + (lyricsW - musicW) * lyr); // lebar kartu terbuka (mode musik -> lirik)
    int nw = Math.round(cw + (ew - cw) * p);
    int nh = Math.round(compactH + (expandedH - compactH) * p);
    if (lp != null && (lp.width != nw || lp.height != nh)) {
      lp.width = nw;
      lp.height = nh;
      root.setLayoutParams(lp);
    }
    float big = dp(26);
    radiusPx = compactH / 2f + (big - compactH / 2f) * clamp01(p);
    float ca = clamp01(1f - p * 2.4f);
    float ea = clamp01((p - 0.35f) / 0.5f);
    compact.setAlpha(ca);
    compact.setVisibility(ca > 0.01f ? View.VISIBLE : View.INVISIBLE);
    expandedBox.setAlpha(ea);
    expandedBox.setVisibility(ea > 0.01f ? View.VISIBLE : View.INVISIBLE);
    if (leftCol != null) {
      int lw = Math.round(leftMusicW + (leftLyricsW - leftMusicW) * lyr);
      FrameLayout.LayoutParams llp = (FrameLayout.LayoutParams) leftCol.getLayoutParams();
      if (llp != null && llp.width != lw) {
        llp.width = lw;
        leftCol.setLayoutParams(llp);
      }
    }
    float la = clamp01((lyr - 0.25f) / 0.6f);
    if (rightCol != null) {
      rightCol.setAlpha(la);
      rightCol.setVisibility(la > 0.01f ? View.VISIBLE : View.INVISIBLE);
    }
    if (lyricDivider != null) {
      lyricDivider.setAlpha(la);
      lyricDivider.setVisibility(la > 0.01f ? View.VISIBLE : View.INVISIBLE);
    }
    if (tintView != null) tintView.setAlpha(clamp01(lyr) * clamp01(p));
    if (expHeader != null) {
      expHeader.setAlpha(ea);
      expHeader.setVisibility(ea > 0.01f ? View.VISIBLE : View.INVISIBLE);
    }
    if (closeBtn != null) {
      closeBtn.setAlpha(ea);
      closeBtn.setVisibility(ea > 0.01f ? View.VISIBLE : View.INVISIBLE);
    }
    if (glassView != null) glassView.setRadius(radiusPx);
    root.invalidateOutline();
  }

  /** Tombol lirik ditekan: buka / tutup mode lirik (kartu melebar, pil kecil ikut menampilkan lirik). */
  private void toggleLyrics() {
    if (!lyricsAllowed) return;
    lyricsOn = !lyricsOn;
    if (lyricBtn != null) lyricBtn.setActive(lyricsOn);
    animateLyrics(lyricsOn);
    applyLyric();
  }

  private void animateLyrics(final boolean on) {
    if (root == null) {
      lyr = on ? 1f : 0f;
      return;
    }
    if (lyrAnim != null) lyrAnim.cancel();
    if (on) setBigWindowW(lyricsW + dp(24)); // jendela dilebarkan dulu, baru kartunya
    final float from = lyr;
    final float to = on ? 1f : 0f;
    final boolean[] cancelled = new boolean[] { false };
    ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
    va.setDuration(on ? 520 : 400);
    va.setInterpolator(SPRING);
    va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
      @Override
      public void onAnimationUpdate(ValueAnimator a) {
        float v = ((Float) a.getAnimatedValue()).floatValue();
        lyr = from + (to - from) * v;
        applyProgress();
      }
    });
    va.addListener(new AnimatorListenerAdapter() {
      @Override
      public void onAnimationCancel(Animator a) {
        cancelled[0] = true;
      }

      @Override
      public void onAnimationEnd(Animator a) {
        if (cancelled[0]) return;
        lyr = to;
        applyProgress();
        if (!lyricsOn) setBigWindowW(musicW + dp(24)); // sempitkan jendela setelah animasi selesai
      }
    });
    lyrAnim = va;
    va.start();
  }

  /** Lebar jendela saat kartu terbuka. Hanya menyentuh jendela kalau sedang dalam keadaan terbuka. */
  private void setBigWindowW(int w) {
    expandedWinW = w;
    if (host == null || params == null || !windowBig || params.width == w) return;
    params.width = w;
    try {
      wm.updateViewLayout(host, params);
    } catch (Exception e) {
      // abaikan
    }
  }

  /**
   * Pil kompak melebar (ada lirik) atau mengecil (tidak ada). Jendela dilebarkan dulu supaya pil
   * punya ruang, dan baru disempitkan setelah animasi selesai, agar tidak menutupi sentuhan
   * di area status bar tanpa alasan.
   */
  private void setWide(boolean w) {
    if (root == null || host == null || wide == w) return;
    wide = w;
    final float to = w ? wideW : smallW;
    final float from = cw;
    if (w) setCompactWindowW(wideW + dp(16), true); // lebarkan jendela dulu; menyempit nanti, setelah animasi
    if (widthAnim != null) widthAnim.cancel();
    final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
    final boolean[] cancelled = new boolean[] { false };
    va.setDuration(w ? 520 : 380);
    va.setInterpolator(SPRING);
    va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
      @Override
      public void onAnimationUpdate(ValueAnimator a) {
        float v = ((Float) a.getAnimatedValue()).floatValue();
        cw = from + (to - from) * v;
        applyProgress();
      }
    });
    va.addListener(new AnimatorListenerAdapter() {
      @Override
      public void onAnimationCancel(Animator a) {
        cancelled[0] = true;
      }

      @Override
      public void onAnimationEnd(Animator a) {
        if (cancelled[0]) return;
        cw = to;
        applyProgress();
        if (!wide) setCompactWindowW(smallW + dp(16), false);
      }
    });
    widthAnim = va;
    va.start();
  }

  /** Atur lebar jendela untuk keadaan kompak. 'onlyGrow' = jangan menyempit (animasi sedang jalan). */
  private void setCompactWindowW(int w, boolean onlyGrow) {
    if (onlyGrow && w < compactW) return;
    compactW = w;
    if (host == null || params == null || windowBig || params.width == w) return;
    params.width = w;
    try {
      wm.updateViewLayout(host, params);
    } catch (Exception e) {
      // abaikan
    }
  }

  /** Ubah ukuran jendela hanya sekali saat buka / setelah selesai tutup. */
  private void setWindowBig(boolean big) {
    if (host == null || params == null || windowBig == big) return;
    windowBig = big;
    params.width = big ? expandedWinW : compactW;
    params.height = big ? expandedWinH : compactWinH;
    try {
      wm.updateViewLayout(host, params);
    } catch (Exception e) {
      // abaikan
    }
  }

  // ---------------- tema & isi ----------------

  private void applyTheme() {
    if (root == null || theme.equals(appliedTheme)) return;
    appliedTheme = theme;
    boolean spidey = "spidey".equals(theme);
    boolean glass = "glass".equals(theme);
    if (spidey) {
      bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
      bg.setColors(new int[] { 0xFFE62429, 0xFF9B1B4A, 0xFF1F2A8F });
    } else if (glass) {
      // kaca asap: tembus pandang tapi cukup gelap supaya teks tetap terbaca di atas app apa pun
      bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
      bg.setColors(new int[] { 0xA32B2B38, 0x9412121B });
    } else {
      bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
      bg.setColors(new int[] { 0xFF0B0B0E, 0xFF000000 });
    }
    if (glassView != null) glassView.setVisibility(glass ? View.VISIBLE : View.GONE);
    int soft = Color.parseColor(spidey ? "#E6FFFFFF" : (glass ? "#CCFFFFFF" : "#9A9AA5"));
    expArtist.setTextColor(soft);
    elapsedTv.setTextColor(soft);
    remainTv.setTextColor(soft);
    dateTv.setTextColor(soft);
    progressView.setColors(Color.parseColor(spidey ? "#55FFFFFF" : (glass ? "#44FFFFFF" : "#33FFFFFF")), Color.WHITE);
    timeTv.setTextColor(Color.WHITE);
    applyTint();
    root.invalidate();
  }

  /** Jam & tanggal di baris atas kartu terbuka. */
  private void updateClock() {
    if (dateTv == null || timeTv == null || prog < 0.3f) return;
    Date now = new Date();
    String d = dateFmt.format(now);
    String t = timeFmt.format(now);
    String key = d + "|" + t;
    if (!key.equals(lastDate)) {
      lastDate = key;
      dateTv.setText(d);
      timeTv.setText(t);
    }
  }

  private void applyLyric() {
    if (root == null) return;
    // Kartu terbuka: utamakan lirik hitungan native; kalau tidak ada, pakai 'line' dari app,
    // lalu baris tengah layar kunci. (Pil kompak diatur terpisah di bawah.)
    String lyric = nativeLyric();
    if (lyric == null) {
      lyric = line.length() > 0 ? line : (lines[2] != null ? lines[2].trim() : "");
    }
    long nowMs = SystemClock.uptimeMillis();
    if (!lyric.equals(lastLineSeen)) {
      if (lastLineAt > 0) {
        long dt = nowMs - lastLineAt;
        if (dt >= 1500 && dt <= 12000) estSpanMs = dt;
      }
      lastLineSeen = lyric;
      lastLineAt = nowMs;
    }
    long span = lineMs > 0 ? (long) lineMs : estSpanMs;
    if (compactTitle instanceof Marquee) ((Marquee) compactTitle).setSpanMs(span);
    if (lyricTv instanceof Marquee) ((Marquee) lyricTv).setSpanMs(span);
    // Pil kompak: kecil (laba-laba + jam + equalizer) saat diam. Lirik TIDAK tampil sendiri:
    // baru setelah tombol lirik ditekan, pil melebar dan menampilkan baris yang sedang dinyanyikan.
    boolean pillOn = lyricsOn && lyricsAllowed;
    boolean pillLyrics = pillOn && lyricTimes != null;
    String pillText = pillLyrics ? nativeLyric() : null;
    if (pillText == null) pillText = "";
    if (pillLyrics && pillText.length() > 0) {
      emptySince = 0L;
      setWide(true);
      swapText(compactTitle, pillText);
    } else {
      // jeda instrumental singkat jangan bikin pil mengecil-melebar terus
      if (emptySince == 0L) emptySince = nowMs;
      if (wide && pillLyrics && nowMs - emptySince < 2500) {
        // tahan dulu tampilan lebar
      } else {
        setWide(false);
        swapText(compactTitle, timeFmt.format(new Date()));
      }
    }
    // Kolom lirik di kartu (mode lirik)
    String cur;
    if (lyric.length() > 0) {
      cur = lyric;
    } else if (lyricTimes == null) {
      cur = ctx.getString(R.string.island_no_lyrics);
    } else {
      cur = "\u266A";
    }
    swapText(lyricTv, cur);
    String prevL = lyricNeighbor(-1);
    String nextL = lyricNeighbor(1);
    if (prevL == null) {
      prevL = lines[1] != null ? lines[1].trim() : "";
      nextL = lines[3] != null ? lines[3].trim() : "";
    }
    swapText(lyricPrev, prevL);
    swapText(lyricNext, nextL);
  }

  private void applyState() {
    if (root == null) return;
    expTitle.setText(title);
    expArtist.setText(artist);
    applyLyric();
    playIv.setType(playing ? IslandViews.PAUSE : IslandViews.PLAY);
    if (lyricBtn != null) {
      lyricBtn.setVisibility(lyricsAllowed ? View.VISIBLE : View.INVISIBLE);
      lyricBtn.setActive(lyricsOn && lyricsAllowed);
    }
    eqCompact.setRunning(playing);
    eqExpanded.setRunning(playing);
    updateProgress();
  }

  private void updateProgress() {
    if (root == null || prog < 0.5f) return;
    double pos = currentPos();
    progressView.setFraction(durSec > 0 ? (float) (pos / durSec) : 0f);
    elapsedTv.setText(fmt(pos));
    remainTv.setText(durSec > 0 ? "-" + fmt(Math.max(0, durSec - pos)) : "--:--");
  }

  private void openApp() {
    try {
      Intent i = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
      if (i != null) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        ctx.startActivity(i);
      }
    } catch (Exception e) {
      // abaikan
    }
  }
}
