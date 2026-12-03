package com.music.bitchord.island;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/** View kecil yang digambar sendiri (ikon kontrol, progress, equalizer, lapisan liquid glass). */
public class IslandViews {
  public static final int PREV = 0;
  public static final int PLAY = 1;
  public static final int PAUSE = 2;
  public static final int NEXT = 3;
  /** Gelembung bicara berisi tanda kutip: tombol lirik (seperti di notch referensi). */
  public static final int LYRICS = 4;

  /** Ikon prev / play / pause / next. */
  public static class IconView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private int type;
    private boolean active = false;
    private int color;

    public IconView(Context c, int type, int color) {
      super(c);
      this.type = type;
      this.color = color;
      paint.setColor(color);
      paint.setStyle(Paint.Style.FILL_AND_STROKE);
      paint.setStrokeJoin(Paint.Join.ROUND);
      paint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setType(int t) {
      if (t != type) {
        type = t;
        invalidate();
      }
    }

    public void setColor(int color) {
      this.color = color;
      paint.setColor(color);
      invalidate();
    }

    /** Untuk tombol lirik: menyala (gelembung terisi) saat mode lirik aktif. */
    public void setActive(boolean a) {
      if (a != active) {
        active = a;
        invalidate();
      }
    }

    private void drawLyrics(Canvas canvas, float s, float cx, float cy) {
      float stroke = Math.max(1.4f, s * 0.26f);
      paint.setStrokeWidth(stroke);
      paint.setColor(color);
      rect.set(cx - s * 1.25f, cy - s * 1.0f, cx + s * 1.25f, cy + s * 0.85f);
      path.reset();
      path.moveTo(cx - s * 0.55f, cy + s * 0.8f);
      path.lineTo(cx - s * 0.75f, cy + s * 1.35f);
      path.lineTo(cx + s * 0.05f, cy + s * 0.8f);
      path.close();
      if (active) {
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        canvas.drawRoundRect(rect, s * 0.55f, s * 0.55f, paint);
        canvas.drawPath(path, paint);
        paint.setColor(0xFF000000);
      } else {
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRoundRect(rect, s * 0.55f, s * 0.55f, paint);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
      }
      // dua tanda kutip kecil di dalam gelembung
      paint.setStyle(Paint.Style.FILL_AND_STROKE);
      paint.setStrokeWidth(s * 0.14f);
      float qy = cy - s * 0.28f;
      for (int i = 0; i < 2; i++) {
        float qx = cx + (i == 0 ? -s * 0.45f : s * 0.45f);
        canvas.drawCircle(qx, qy, s * 0.2f, paint);
        canvas.drawLine(qx + s * 0.1f, qy, qx - s * 0.1f, qy + s * 0.5f, paint);
      }
      paint.setColor(color);
      paint.setStyle(Paint.Style.FILL_AND_STROKE);
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float s = Math.min(getWidth(), getHeight()) * 0.28f;
      float cx = getWidth() / 2f;
      float cy = getHeight() / 2f;
      paint.setStrokeWidth(s * 0.3f);
      path.reset();
      if (type == LYRICS) {
        drawLyrics(canvas, s, cx, cy);
      } else if (type == PLAY) {
        path.moveTo(cx - s * 0.6f, cy - s);
        path.lineTo(cx + s * 0.95f, cy);
        path.lineTo(cx - s * 0.6f, cy + s);
        path.close();
        canvas.drawPath(path, paint);
      } else if (type == PAUSE) {
        rect.set(cx - s * 0.8f, cy - s, cx - s * 0.2f, cy + s);
        canvas.drawRoundRect(rect, s * 0.2f, s * 0.2f, paint);
        rect.set(cx + s * 0.2f, cy - s, cx + s * 0.8f, cy + s);
        canvas.drawRoundRect(rect, s * 0.2f, s * 0.2f, paint);
      } else if (type == NEXT) {
        path.moveTo(cx - s, cy - s * 0.8f);
        path.lineTo(cx + s * 0.5f, cy);
        path.lineTo(cx - s, cy + s * 0.8f);
        path.close();
        canvas.drawPath(path, paint);
        rect.set(cx + s * 0.6f, cy - s * 0.8f, cx + s * 0.95f, cy + s * 0.8f);
        canvas.drawRoundRect(rect, s * 0.15f, s * 0.15f, paint);
      } else {
        path.moveTo(cx + s, cy - s * 0.8f);
        path.lineTo(cx - s * 0.5f, cy);
        path.lineTo(cx + s, cy + s * 0.8f);
        path.close();
        canvas.drawPath(path, paint);
        rect.set(cx - s * 0.95f, cy - s * 0.8f, cx - s * 0.6f, cy + s * 0.8f);
        canvas.drawRoundRect(rect, s * 0.15f, s * 0.15f, paint);
      }
    }
  }

  /** Bar progress yang bisa diketuk / digeser untuk seek. */
  public static class ProgressView extends View {
    public interface OnSeek {
      void onSeek(float fraction);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float fraction = 0f;
    private boolean dragging = false;
    private OnSeek onSeek;

    public ProgressView(Context c, int trackColor, int fillColor) {
      super(c);
      trackPaint.setColor(trackColor);
      fillPaint.setColor(fillColor);
    }

    public void setColors(int trackColor, int fillColor) {
      trackPaint.setColor(trackColor);
      fillPaint.setColor(fillColor);
      invalidate();
    }

    public void setOnSeek(OnSeek s) {
      onSeek = s;
    }

    public void setFraction(float f) {
      if (dragging) return;
      fraction = Math.max(0f, Math.min(1f, f));
      invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float w = getWidth();
      float h = Math.max(4f, getHeight() * 0.22f);
      float top = (getHeight() - h) / 2f;
      rect.set(0, top, w, top + h);
      canvas.drawRoundRect(rect, h / 2f, h / 2f, trackPaint);
      rect.set(0, top, Math.max(h, w * fraction), top + h);
      canvas.drawRoundRect(rect, h / 2f, h / 2f, fillPaint);
      if (dragging) {
        canvas.drawCircle(w * fraction, getHeight() / 2f, h * 1.4f, fillPaint);
      }
    }

    private float fracOf(MotionEvent e) {
      float w = Math.max(1f, getWidth());
      return Math.max(0f, Math.min(1f, e.getX() / w));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      switch (e.getAction()) {
        case MotionEvent.ACTION_DOWN:
          dragging = true;
          if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
          fraction = fracOf(e);
          invalidate();
          return true;
        case MotionEvent.ACTION_MOVE:
          fraction = fracOf(e);
          invalidate();
          return true;
        case MotionEvent.ACTION_UP:
          fraction = fracOf(e);
          dragging = false;
          invalidate();
          if (onSeek != null) onSeek.onSeek(fraction);
          return true;
        case MotionEvent.ACTION_CANCEL:
          dragging = false;
          invalidate();
          return true;
        default:
          return true;
      }
    }
  }

  /** Equalizer mini (3 batang) yang bergoyang saat musik diputar. */
  public static class EqView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private boolean running = false;

    public EqView(Context c, int color) {
      super(c);
      paint.setColor(color);
    }

    public void setColor(int color) {
      paint.setColor(color);
      invalidate();
    }

    public void setRunning(boolean r) {
      running = r;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      float w = getWidth();
      float h = getHeight();
      float bar = w * 0.16f;
      float gap = w * 0.12f;
      float total = bar * 3f + gap * 2f;
      float x = (w - total) / 2f;
      float t = SystemClock.uptimeMillis() / 1000f;
      for (int i = 0; i < 3; i++) {
        float f = running ? 0.3f + 0.7f * (float) Math.abs(Math.sin(t * 3.2f + i * 1.7f)) : 0.3f;
        float bh = h * 0.7f * f;
        rect.set(x, (h + h * 0.7f) / 2f - bh, x + bar, (h + h * 0.7f) / 2f);
        canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint);
        x += bar + gap;
      }
      if (running) postInvalidateOnAnimation();
    }
  }

  /**
   * Lapisan "liquid glass" di atas latar pil: kilau cahaya di sisi atas dan tepi (rim) yang
   * terang di pojok kiri-atas / kanan-bawah, seperti kaca tebal yang menangkap cahaya.
   * Digambar mengikuti sudut bulat pil; dipasang di belakang isi supaya teks tetap tajam.
   */
  public static class GlassView extends View {
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clip = new Path();
    private float radius = 0f;
    private int lastW = -1;
    private int lastH = -1;

    public GlassView(Context c) {
      super(c);
      rim.setStyle(Paint.Style.STROKE);
      rim.setStrokeWidth(c.getResources().getDisplayMetrics().density * 1.2f);
    }

    public void setRadius(float r) {
      if (Math.abs(r - radius) < 0.5f) return;
      radius = r;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      int w = getWidth();
      int h = getHeight();
      if (w <= 0 || h <= 0) return;
      float r = Math.min(radius, Math.min(w, h) / 2f);
      if (w != lastW || h != lastH) {
        lastW = w;
        lastH = h;
        // kilau: terang di atas, hilang sebelum tengah
        sheen.setShader(new LinearGradient(0f, 0f, 0f, h * 0.62f,
            new int[] { 0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF }, new float[] { 0f, 0.45f, 1f },
            Shader.TileMode.CLAMP));
        // tepi: terang kiri-atas, redup di tengah, terang lagi kanan-bawah
        rim.setShader(new LinearGradient(0f, 0f, w, h,
            new int[] { 0xCCFFFFFF, 0x22FFFFFF, 0x10FFFFFF, 0x66FFFFFF },
            new float[] { 0f, 0.38f, 0.62f, 1f }, Shader.TileMode.CLAMP));
        // cahaya lembut dari bawah, memberi kesan tebal / cair
        glow.setShader(new LinearGradient(0f, h, 0f, h * 0.55f,
            new int[] { 0x26FFFFFF, 0x00FFFFFF }, null, Shader.TileMode.CLAMP));
      }
      rect.set(0f, 0f, w, h);
      clip.reset();
      clip.addRoundRect(rect, r, r, Path.Direction.CW);
      canvas.save();
      canvas.clipPath(clip);
      canvas.drawRect(rect, sheen);
      canvas.drawRect(rect, glow);
      canvas.restore();
      float inset = rim.getStrokeWidth() / 2f;
      rect.set(inset, inset, w - inset, h - inset);
      canvas.drawRoundRect(rect, Math.max(0f, r - inset), Math.max(0f, r - inset), rim);
    }
  }
}
