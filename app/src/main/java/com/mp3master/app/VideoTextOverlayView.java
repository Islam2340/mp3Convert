package com.mp3master.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

public class VideoTextOverlayView extends View {

    public static final int STYLE_OUTLINE = 0;
    public static final int STYLE_PILL = 1;
    public static final int STYLE_PLAIN = 2;

    public interface OnPositionChangeListener {
        void onPositionChanged(float normX, float normY);
    }

    private String text = "";
    private int textColor = Color.WHITE;
    private int styleMode = STYLE_OUTLINE;
    private float sizeFraction = 0.08f; // relative to canvas height
    private float normX = 0.5f;
    private float normY = 0.80f;

    private boolean isDragging = false;
    private float lastTouchX, lastTouchY;
    private final RectF lastDrawnBounds = new RectF();

    private OnPositionChangeListener listener;

    public VideoTextOverlayView(Context context) {
        super(context);
    }

    public VideoTextOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public VideoTextOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setOnPositionChangeListener(OnPositionChangeListener listener) {
        this.listener = listener;
    }

    public void setOverlayState(String text, int color, int styleMode, float sizeFraction, float normX, float normY) {
        this.text = text != null ? text : "";
        this.textColor = color;
        this.styleMode = styleMode;
        this.sizeFraction = Math.max(0.035f, Math.min(0.18f, sizeFraction));
        this.normX = Math.max(0.05f, Math.min(0.95f, normX));
        this.normY = Math.max(0.08f, Math.min(0.92f, normY));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (text == null || text.trim().isEmpty()) {
            lastDrawnBounds.setEmpty();
            return;
        }
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        drawOverlay(canvas, w, h, text, textColor, styleMode, sizeFraction, normX, normY, lastDrawnBounds);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (text == null || text.trim().isEmpty()) return false;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return false;

        float x = event.getX();
        float y = event.getY();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float pad = 28f * getResources().getDisplayMetrics().density;
                if (!lastDrawnBounds.isEmpty()
                        && x >= lastDrawnBounds.left - pad && x <= lastDrawnBounds.right + pad
                        && y >= lastDrawnBounds.top - pad && y <= lastDrawnBounds.bottom + pad) {
                    isDragging = true;
                    lastTouchX = x;
                    lastTouchY = y;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;

            case MotionEvent.ACTION_MOVE:
                if (isDragging) {
                    float dx = (x - lastTouchX) / (float) w;
                    float dy = (y - lastTouchY) / (float) h;
                    lastTouchX = x;
                    lastTouchY = y;
                    normX = Math.max(0.06f, Math.min(0.94f, normX + dx));
                    normY = Math.max(0.08f, Math.min(0.92f, normY + dy));
                    invalidate();
                    if (listener != null) listener.onPositionChanged(normX, normY);
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isDragging) {
                    isDragging = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                }
                return false;
        }
        return false;
    }

    public static Bitmap renderToBitmap(
            int width, int height,
            String text, int textColor, int styleMode,
            float sizeFraction, float normX, float normY
    ) {
        Bitmap bmp = Bitmap.createBitmap(Math.max(2, width), Math.max(2, height), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        drawOverlay(canvas, width, height, text, textColor, styleMode, sizeFraction, normX, normY, null);
        return bmp;
    }

    private static void drawOverlay(
            Canvas canvas, int w, int h,
            String text, int textColor, int styleMode,
            float sizeFraction, float normX, float normY,
            @Nullable RectF outBounds
    ) {
        if (text == null || text.trim().isEmpty()) return;

        float textSizePx = Math.max(12f, h * sizeFraction);
        int maxTextWidth = Math.max(40, Math.round(w * 0.88f));

        TextPaint fillPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setColor(textColor);
        fillPaint.setTextSize(textSizePx);
        fillPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        StaticLayout layout = StaticLayout.Builder
                .obtain(text, 0, text.length(), fillPaint, maxTextWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .build();

        float contentW = 0f;
        for (int i = 0; i < layout.getLineCount(); i++) {
            float lw = layout.getLineWidth(i);
            if (lw > contentW) contentW = lw;
        }
        float contentH = layout.getHeight();

        float cx = normX * w;
        float cy = normY * h;

        float padH = textSizePx * 0.42f;
        float padV = textSizePx * 0.24f;

        float boxLeft = cx - contentW / 2f - padH;
        float boxRight = cx + contentW / 2f + padH;
        float boxTop = cy - contentH / 2f - padV;
        float boxBottom = cy + contentH / 2f + padV;

        if (outBounds != null) {
            outBounds.set(boxLeft, boxTop, boxRight, boxBottom);
        }

        if (styleMode == STYLE_PILL) {
            Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            bgPaint.setColor(Color.parseColor("#B3000000"));
            float radius = textSizePx * 0.35f;
            canvas.drawRoundRect(new RectF(boxLeft, boxTop, boxRight, boxBottom), radius, radius, bgPaint);
        } else if (styleMode == STYLE_PLAIN) {
            fillPaint.setShadowLayer(textSizePx * 0.14f, 0f, textSizePx * 0.06f, Color.parseColor("#CC000000"));
        }

        float drawX = cx - maxTextWidth / 2f;
        float drawY = cy - contentH / 2f;

        canvas.save();
        canvas.translate(drawX, drawY);

        if (styleMode == STYLE_OUTLINE) {
            TextPaint strokePaint = new TextPaint(fillPaint);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(Math.max(2f, textSizePx * 0.12f));
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(textColor == Color.BLACK ? Color.WHITE : Color.BLACK);

            StaticLayout strokeLayout = StaticLayout.Builder
                    .obtain(text, 0, text.length(), strokePaint, maxTextWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(false)
                    .build();
            strokeLayout.draw(canvas);
        }

        layout.draw(canvas);
        canvas.restore();
    }
}
