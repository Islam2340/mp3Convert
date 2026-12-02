package com.mp3master.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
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

    public interface OnTransformChangeListener {
        void onTransformChanged(float normX, float normY, float sizeFraction, float rotationDeg);
    }

    private String text = "";
    private int textColor = Color.WHITE;
    private int styleMode = STYLE_OUTLINE;
    private float sizeFraction = 0.08f; // relative to canvas height
    private float normX = 0.5f;
    private float normY = 0.80f;
    private float rotationDeg = 0f;

    private static final int MODE_NONE = 0;
    private static final int MODE_DRAG = 1;
    private static final int MODE_TRANSFORM = 2;

    private int touchMode = MODE_NONE;
    private int primaryPointerId = MotionEvent.INVALID_POINTER_ID;
    private float lastTouchX, lastTouchY;

    // Two-finger transform state
    private float lastSpan = 0f;
    private float lastAngleRad = 0f;
    private float lastMidX = 0f;
    private float lastMidY = 0f;

    private final RectF lastDrawnBounds = new RectF();
    private final Matrix inverseMatrix = new Matrix();
    private final float[] touchPoint = new float[2];

    private OnTransformChangeListener listener;

    public VideoTextOverlayView(Context context) {
        super(context);
    }

    public VideoTextOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public VideoTextOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setOnTransformChangeListener(OnTransformChangeListener listener) {
        this.listener = listener;
    }

    public void setOverlayState(
            String text, int color, int styleMode,
            float sizeFraction, float normX, float normY, float rotationDeg
    ) {
        this.text = text != null ? text : "";
        this.textColor = color;
        this.styleMode = styleMode;
        this.sizeFraction = Math.max(0.03f, Math.min(0.22f, sizeFraction));
        this.normX = Math.max(0.05f, Math.min(0.95f, normX));
        this.normY = Math.max(0.08f, Math.min(0.92f, normY));
        this.rotationDeg = normalizeAngle(rotationDeg);
        invalidate();
    }

    private static float normalizeAngle(float deg) {
        float a = deg % 360f;
        if (a < 0f) a += 360f;
        return a;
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

        drawOverlay(canvas, w, h, text, textColor, styleMode, sizeFraction, normX, normY, rotationDeg, lastDrawnBounds);
    }

    private boolean isPointInsideRotatedText(float x, float y, int w, int h) {
        if (lastDrawnBounds.isEmpty()) return false;
        float cx = normX * w;
        float cy = normY * h;
        inverseMatrix.reset();
        inverseMatrix.setRotate(-rotationDeg, cx, cy);
        touchPoint[0] = x;
        touchPoint[1] = y;
        inverseMatrix.mapPoints(touchPoint);
        float pad = 28f * getResources().getDisplayMetrics().density;
        return touchPoint[0] >= lastDrawnBounds.left - pad
                && touchPoint[0] <= lastDrawnBounds.right + pad
                && touchPoint[1] >= lastDrawnBounds.top - pad
                && touchPoint[1] <= lastDrawnBounds.bottom + pad;
    }

    private static float calcSpan(MotionEvent ev) {
        float dx = ev.getX(1) - ev.getX(0);
        float dy = ev.getY(1) - ev.getY(0);
        return (float) Math.hypot(dx, dy);
    }

    private static float calcAngleRad(MotionEvent ev) {
        return (float) Math.atan2(ev.getY(1) - ev.getY(0), ev.getX(1) - ev.getX(0));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (text == null || text.trim().isEmpty()) return false;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return false;

        int action = event.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                float x = event.getX();
                float y = event.getY();
                if (isPointInsideRotatedText(x, y, w, h)) {
                    touchMode = MODE_DRAG;
                    primaryPointerId = event.getPointerId(0);
                    lastTouchX = x;
                    lastTouchY = y;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                if (event.getPointerCount() >= 2) {
                    touchMode = MODE_TRANSFORM;
                    lastSpan = Math.max(10f, calcSpan(event));
                    lastAngleRad = calcAngleRad(event);
                    lastMidX = (event.getX(0) + event.getX(1)) / 2f;
                    lastMidY = (event.getY(0) + event.getY(1)) / 2f;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            }

            case MotionEvent.ACTION_MOVE: {
                if (touchMode == MODE_TRANSFORM && event.getPointerCount() >= 2) {
                    float span = Math.max(10f, calcSpan(event));
                    float angleRad = calcAngleRad(event);
                    float midX = (event.getX(0) + event.getX(1)) / 2f;
                    float midY = (event.getY(0) + event.getY(1)) / 2f;

                    // Pinch scale
                    float scaleFactor = span / Math.max(10f, lastSpan);
                    sizeFraction = Math.max(0.03f, Math.min(0.22f, sizeFraction * scaleFactor));

                    // 360-degree rotation
                    float dAngleDeg = (float) Math.toDegrees(angleRad - lastAngleRad);
                    if (dAngleDeg > 180f) dAngleDeg -= 360f;
                    else if (dAngleDeg < -180f) dAngleDeg += 360f;
                    rotationDeg = normalizeAngle(rotationDeg + dAngleDeg);

                    // Simultaneous pan with midpoint
                    float dx = (midX - lastMidX) / (float) w;
                    float dy = (midY - lastMidY) / (float) h;
                    normX = Math.max(0.06f, Math.min(0.94f, normX + dx));
                    normY = Math.max(0.08f, Math.min(0.92f, normY + dy));

                    lastSpan = span;
                    lastAngleRad = angleRad;
                    lastMidX = midX;
                    lastMidY = midY;

                    invalidate();
                    if (listener != null) {
                        listener.onTransformChanged(normX, normY, sizeFraction, rotationDeg);
                    }
                    return true;
                } else if (touchMode == MODE_DRAG) {
                    int idx = event.findPointerIndex(primaryPointerId);
                    if (idx < 0) idx = 0;
                    float x = event.getX(idx);
                    float y = event.getY(idx);
                    float dx = (x - lastTouchX) / (float) w;
                    float dy = (y - lastTouchY) / (float) h;
                    lastTouchX = x;
                    lastTouchY = y;
                    normX = Math.max(0.06f, Math.min(0.94f, normX + dx));
                    normY = Math.max(0.08f, Math.min(0.92f, normY + dy));
                    invalidate();
                    if (listener != null) {
                        listener.onTransformChanged(normX, normY, sizeFraction, rotationDeg);
                    }
                    return true;
                }
                return false;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                if (touchMode == MODE_TRANSFORM && event.getPointerCount() == 2) {
                    int liftedIdx = event.getActionIndex();
                    int remainIdx = (liftedIdx == 0) ? 1 : 0;
                    touchMode = MODE_DRAG;
                    primaryPointerId = event.getPointerId(remainIdx);
                    lastTouchX = event.getX(remainIdx);
                    lastTouchY = event.getY(remainIdx);
                    return true;
                }
                return false;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (touchMode != MODE_NONE) {
                    touchMode = MODE_NONE;
                    primaryPointerId = MotionEvent.INVALID_POINTER_ID;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                }
                return false;
            }
        }
        return false;
    }

    public static Bitmap renderToBitmap(
            int width, int height,
            String text, int textColor, int styleMode,
            float sizeFraction, float normX, float normY, float rotationDeg
    ) {
        Bitmap bmp = Bitmap.createBitmap(Math.max(2, width), Math.max(2, height), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        drawOverlay(canvas, width, height, text, textColor, styleMode, sizeFraction, normX, normY, rotationDeg, null);
        return bmp;
    }

    private static void drawOverlay(
            Canvas canvas, int w, int h,
            String text, int textColor, int styleMode,
            float sizeFraction, float normX, float normY, float rotationDeg,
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

        canvas.save();
        if (rotationDeg != 0f) {
            canvas.rotate(rotationDeg, cx, cy);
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
