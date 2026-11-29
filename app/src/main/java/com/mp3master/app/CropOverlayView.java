package com.mp3master.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

public class CropOverlayView extends View {

    public interface OnCropChangeListener {
        void onCropChanged(float left, float top, float right, float bottom);
    }

    private static final int MODE_NONE = 0;
    private static final int MODE_MOVE = 1;
    private static final int MODE_TL = 2;
    private static final int MODE_TR = 3;
    private static final int MODE_BL = 4;
    private static final int MODE_BR = 5;
    private static final int MODE_LEFT = 6;
    private static final int MODE_RIGHT = 7;
    private static final int MODE_TOP = 8;
    private static final int MODE_BOTTOM = 9;

    private static final float MIN_SIZE = 0.12f;

    private float cropLeft = 0.08f;
    private float cropTop = 0.08f;
    private float cropRight = 0.92f;
    private float cropBottom = 0.92f;
    private float lockedAspect = 0f; // 0 = free-form, >0 = width/height in pixels

    private int dragMode = MODE_NONE;
    private float lastX, lastY;
    private float density;
    private float hitRadius;

    private OnCropChangeListener listener;

    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public CropOverlayView(Context context) {
        super(context);
        init(context);
    }

    public CropOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public CropOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        density = getResources().getDisplayMetrics().density;
        hitRadius = 24f * density;

        int primary = ContextCompat.getColor(context, R.color.primary);

        maskPaint.setColor(Color.parseColor("#99000000"));

        borderPaint.setColor(Color.WHITE);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(1.5f * density);

        cornerPaint.setColor(primary);
        cornerPaint.setStyle(Paint.Style.STROKE);
        cornerPaint.setStrokeWidth(4f * density);
        cornerPaint.setStrokeCap(Paint.Cap.ROUND);

        gridPaint.setColor(Color.parseColor("#55FFFFFF"));
        gridPaint.setStrokeWidth(1f * density);
    }

    public void setListener(OnCropChangeListener listener) {
        this.listener = listener;
    }

    public void setCropRect(float l, float t, float r, float b) {
        cropLeft = clamp(l, 0f, 1f - MIN_SIZE);
        cropTop = clamp(t, 0f, 1f - MIN_SIZE);
        cropRight = clamp(r, cropLeft + MIN_SIZE, 1f);
        cropBottom = clamp(b, cropTop + MIN_SIZE, 1f);
        invalidate();
    }

    public void setLockedAspect(float aspectRatio) {
        this.lockedAspect = aspectRatio;
        if (aspectRatio > 0f && getWidth() > 0 && getHeight() > 0) {
            fitRectToAspect(aspectRatio);
        }
        invalidate();
    }

    public void resetCrop() {
        if (lockedAspect > 0f && getWidth() > 0 && getHeight() > 0) {
            fitRectToAspect(lockedAspect);
        } else {
            cropLeft = 0f;
            cropTop = 0f;
            cropRight = 1f;
            cropBottom = 1f;
        }
        invalidate();
        notifyListener();
    }

    private void fitRectToAspect(float targetAspect) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float viewAspect = w / h;
        float rw, rh;
        if (viewAspect > targetAspect) {
            rh = 0.88f;
            rw = (rh * h * targetAspect) / w;
        } else {
            rw = 0.88f;
            rh = (rw * w / targetAspect) / h;
        }
        rw = Math.min(1f, Math.max(MIN_SIZE, rw));
        rh = Math.min(1f, Math.max(MIN_SIZE, rh));
        cropLeft = (1f - rw) / 2f;
        cropTop = (1f - rh) / 2f;
        cropRight = cropLeft + rw;
        cropBottom = cropTop + rh;
        notifyListener();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (lockedAspect > 0f && w > 0 && h > 0) {
            fitRectToAspect(lockedAspect);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float l = cropLeft * w;
        float t = cropTop * h;
        float r = cropRight * w;
        float b = cropBottom * h;

        // Dimmed outside regions
        canvas.drawRect(0, 0, w, t, maskPaint);
        canvas.drawRect(0, b, w, h, maskPaint);
        canvas.drawRect(0, t, l, b, maskPaint);
        canvas.drawRect(r, t, w, b, maskPaint);

        // Rule of thirds grid
        float thirdW = (r - l) / 3f;
        float thirdH = (b - t) / 3f;
        canvas.drawLine(l + thirdW, t, l + thirdW, b, gridPaint);
        canvas.drawLine(l + 2f * thirdW, t, l + 2f * thirdW, b, gridPaint);
        canvas.drawLine(l, t + thirdH, r, t + thirdH, gridPaint);
        canvas.drawLine(l, t + 2f * thirdH, r, t + 2f * thirdH, gridPaint);

        // White thin border
        canvas.drawRect(l, t, r, b, borderPaint);

        // Corner L-handles
        float cLen = Math.min(20f * density, Math.min((r - l) * 0.35f, (b - t) * 0.35f));
        // Top-Left
        canvas.drawLine(l, t, l + cLen, t, cornerPaint);
        canvas.drawLine(l, t, l, t + cLen, cornerPaint);
        // Top-Right
        canvas.drawLine(r, t, r - cLen, t, cornerPaint);
        canvas.drawLine(r, t, r, t + cLen, cornerPaint);
        // Bottom-Left
        canvas.drawLine(l, b, l + cLen, b, cornerPaint);
        canvas.drawLine(l, b, l, b - cLen, cornerPaint);
        // Bottom-Right
        canvas.drawLine(r, b, r - cLen, b, cornerPaint);
        canvas.drawLine(r, b, r, b - cLen, cornerPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return false;

        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }

        float x = event.getX();
        float y = event.getY();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = x;
                lastY = y;
                dragMode = detectMode(x, y, w, h);
                return dragMode != MODE_NONE;

            case MotionEvent.ACTION_MOVE:
                float dx = (x - lastX) / w;
                float dy = (y - lastY) / h;
                lastX = x;
                lastY = y;
                applyDrag(dx, dy, w, h);
                invalidate();
                notifyListener();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragMode = MODE_NONE;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    private int detectMode(float x, float y, float w, float h) {
        float l = cropLeft * w;
        float t = cropTop * h;
        float r = cropRight * w;
        float b = cropBottom * h;

        if (near(x, l) && near(y, t)) return MODE_TL;
        if (near(x, r) && near(y, t)) return MODE_TR;
        if (near(x, l) && near(y, b)) return MODE_BL;
        if (near(x, r) && near(y, b)) return MODE_BR;

        if (lockedAspect <= 0f) {
            if (near(x, l) && y > t && y < b) return MODE_LEFT;
            if (near(x, r) && y > t && y < b) return MODE_RIGHT;
            if (near(y, t) && x > l && x < r) return MODE_TOP;
            if (near(y, b) && x > l && x < r) return MODE_BOTTOM;
        }

        if (x >= l && x <= r && y >= t && y <= b) return MODE_MOVE;
        return MODE_NONE;
    }

    private boolean near(float a, float b) {
        return Math.abs(a - b) <= hitRadius;
    }

    private void applyDrag(float dx, float dy, float w, float h) {
        if (dragMode == MODE_MOVE) {
            float rw = cropRight - cropLeft;
            float rh = cropBottom - cropTop;
            float nl = clamp(cropLeft + dx, 0f, 1f - rw);
            float nt = clamp(cropTop + dy, 0f, 1f - rh);
            cropLeft = nl;
            cropTop = nt;
            cropRight = nl + rw;
            cropBottom = nt + rh;
            return;
        }

        if (lockedAspect <= 0f) {
            switch (dragMode) {
                case MODE_TL:
                    cropLeft = clamp(cropLeft + dx, 0f, cropRight - MIN_SIZE);
                    cropTop = clamp(cropTop + dy, 0f, cropBottom - MIN_SIZE);
                    break;
                case MODE_TR:
                    cropRight = clamp(cropRight + dx, cropLeft + MIN_SIZE, 1f);
                    cropTop = clamp(cropTop + dy, 0f, cropBottom - MIN_SIZE);
                    break;
                case MODE_BL:
                    cropLeft = clamp(cropLeft + dx, 0f, cropRight - MIN_SIZE);
                    cropBottom = clamp(cropBottom + dy, cropTop + MIN_SIZE, 1f);
                    break;
                case MODE_BR:
                    cropRight = clamp(cropRight + dx, cropLeft + MIN_SIZE, 1f);
                    cropBottom = clamp(cropBottom + dy, cropTop + MIN_SIZE, 1f);
                    break;
                case MODE_LEFT:
                    cropLeft = clamp(cropLeft + dx, 0f, cropRight - MIN_SIZE);
                    break;
                case MODE_RIGHT:
                    cropRight = clamp(cropRight + dx, cropLeft + MIN_SIZE, 1f);
                    break;
                case MODE_TOP:
                    cropTop = clamp(cropTop + dy, 0f, cropBottom - MIN_SIZE);
                    break;
                case MODE_BOTTOM:
                    cropBottom = clamp(cropBottom + dy, cropTop + MIN_SIZE, 1f);
                    break;
            }
        } else {
            // Aspect-locked corner resize
            float delta = (Math.abs(dx) > Math.abs(dy)) ? dx : dy;
            float nwPx, nhPx;
            if (dragMode == MODE_BR) {
                float nr = clamp(cropRight + dx, cropLeft + MIN_SIZE, 1f);
                nwPx = (nr - cropLeft) * w;
                nhPx = nwPx / lockedAspect;
                float nb = cropTop + nhPx / h;
                if (nb <= 1f && nb - cropTop >= MIN_SIZE) {
                    cropRight = nr;
                    cropBottom = nb;
                }
            } else if (dragMode == MODE_BL) {
                float nl = clamp(cropLeft + dx, 0f, cropRight - MIN_SIZE);
                nwPx = (cropRight - nl) * w;
                nhPx = nwPx / lockedAspect;
                float nb = cropTop + nhPx / h;
                if (nb <= 1f && nb - cropTop >= MIN_SIZE) {
                    cropLeft = nl;
                    cropBottom = nb;
                }
            } else if (dragMode == MODE_TR) {
                float nr = clamp(cropRight + dx, cropLeft + MIN_SIZE, 1f);
                nwPx = (nr - cropLeft) * w;
                nhPx = nwPx / lockedAspect;
                float nt = cropBottom - nhPx / h;
                if (nt >= 0f && cropBottom - nt >= MIN_SIZE) {
                    cropRight = nr;
                    cropTop = nt;
                }
            } else if (dragMode == MODE_TL) {
                float nl = clamp(cropLeft + dx, 0f, cropRight - MIN_SIZE);
                nwPx = (cropRight - nl) * w;
                nhPx = nwPx / lockedAspect;
                float nt = cropBottom - nhPx / h;
                if (nt >= 0f && cropBottom - nt >= MIN_SIZE) {
                    cropLeft = nl;
                    cropTop = nt;
                }
            }
        }
    }

    private void notifyListener() {
        if (listener != null) {
            listener.onCropChanged(cropLeft, cropTop, cropRight, cropBottom);
        }
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
