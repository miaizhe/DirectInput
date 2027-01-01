package com.anland.directinput;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/**
 * On-screen virtual gamepad shown when no physical keyboard is connected.
 *
 * <p>Each control is its own small TYPE_APPLICATION_OVERLAY window, so touches
 * outside the controls pass through to the game underneath. Buttons send the
 * same action IDs used by the mapping file; the two joysticks send analog
 * values over the root helper's stdin protocol.
 */
final class VirtualGamepadOverlay {
    interface Sink {
        void sendAction(int action, boolean pressed);
        void sendSticks(int lx, int ly, int rx, int ry);
    }

    private final Context context;
    private final WindowManager wm;
    private final Sink sink;
    private final LayoutStore.Layout layout;
    private final List<View> views = new ArrayList<>();
    private final boolean[] pressedActions = new boolean[MappingStore.ACTION_LS_RIGHT + 1];
    private final float density;
    private int lx, ly, rx, ry;
    private boolean shown;

    VirtualGamepadOverlay(Context context, Sink sink, LayoutStore.Layout layout) {
        this.context = context.getApplicationContext();
        this.wm = context.getSystemService(WindowManager.class);
        this.sink = sink;
        this.layout = layout;
        this.density = context.getResources().getDisplayMetrics().density;
    }

    private int dp(float value) {
        return Math.round(value * density);
    }

    boolean isShown() {
        return shown;
    }

    void show() {
        if (shown || wm == null)
            return;
        try {
            Rect bounds = wm.getMaximumWindowMetrics().getBounds();
            int width = bounds.width();
            int height = bounds.height();

            // Fixed joysticks: left = movement, right = camera look.
            int leftSize = dp(150);
            int leftX = dp(20);
            int leftY = height - leftSize - dp(24);
            addView(new StickView(false), leftX, leftY, leftSize, leftSize);

            int rightSize = dp(130);
            int rightX = width - rightSize - dp(22);
            int rightY = Math.max(dp(72), height / 2 - rightSize / 2 - dp(30));
            addView(new StickView(true), rightX, rightY, rightSize, rightSize);

            // Custom buttons from the selected layout profile (normalized
            // positions relative to the full screen).
            LayoutStore.Layout activeLayout = layout != null
                    ? layout : LayoutStore.defaultLayout(context);
            for (LayoutStore.ButtonSpec spec : activeLayout.buttons) {
                boolean dpad = spec.action >= MappingStore.ACTION_DPAD_UP
                        && spec.action <= MappingStore.ACTION_DPAD_RIGHT;
                int size = dp(dpad ? 44 : 52);
                int cx = Math.round(spec.x * width);
                int cy = Math.round(spec.y * height);
                int margin = dp(4);
                cx = Math.max(size / 2 + margin, Math.min(width - size / 2 - margin, cx));
                cy = Math.max(size / 2 + margin, Math.min(height - size / 2 - margin, cy));
                addButton(spec.label, spec.action, cx - size / 2, cy - size / 2,
                        size, dpad ? 15 : 12);
            }

            shown = true;
        } catch (Throwable t) {
            hide();
        }
    }

    private void addButton(String label, int action, int x, int y, int size, float textSize) {
        ButtonView view = new ButtonView(action, label, textSize);
        addView(view, x, y, size, size);
    }

    private void addView(View view, int x, int y, int width, int height) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                width,
                height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = x;
        params.y = y;
        wm.addView(view, params);
        views.add(view);
    }

    void hide() {
        releaseAll();
        for (View view : views) {
            try {
                wm.removeView(view);
            } catch (Throwable ignored) {
            }
        }
        views.clear();
        shown = false;
    }

    void refreshLayout() {
        if (!shown)
            return;
        hide();
        show();
    }

    private void releaseAll() {
        for (int action = 1; action < pressedActions.length; action++) {
            if (pressedActions[action]) {
                pressedActions[action] = false;
                sink.sendAction(action, false);
            }
        }
        if (lx != 0 || ly != 0 || rx != 0 || ry != 0) {
            lx = ly = rx = ry = 0;
            sink.sendSticks(0, 0, 0, 0);
        }
    }

    private void setAction(int action, boolean pressed) {
        if (action < 1 || action >= pressedActions.length)
            return;
        if (pressedActions[action] == pressed)
            return;
        pressedActions[action] = pressed;
        sink.sendAction(action, pressed);
    }

    private void setStick(boolean right, float nx, float ny) {
        int vx = Math.round(nx * 32767f);
        int vy = Math.round(ny * 32767f);
        if (right) {
            rx = vx;
            ry = vy;
        } else {
            lx = vx;
            ly = vy;
        }
        sink.sendSticks(lx, ly, rx, ry);
    }

    private final class ButtonView extends View {
        private final int action;
        private final String label;
        private final float textSize;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean pressed;

        ButtonView(int action, String label, float textSize) {
            super(context);
            this.action = action;
            this.label = label;
            this.textSize = textSize;
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1.5f));
            stroke.setColor(0xCCFFFFFF);
            text.setColor(Color.WHITE);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(textSize * getResources().getDisplayMetrics().scaledDensity);
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = Math.min(getWidth(), getHeight()) / 2f - dp(2);
            fill.setColor(pressed ? 0xCC4FC3F7 : 0x88101820);
            canvas.drawCircle(cx, cy, radius, fill);
            canvas.drawCircle(cx, cy, radius, stroke);

            String[] lines = label.split("\n");
            Paint.FontMetrics fm = text.getFontMetrics();
            float lineHeight = fm.descent - fm.ascent + dp(1);
            float startY = cy - (lines.length - 1) * lineHeight / 2f
                    - (fm.ascent + fm.descent) / 2f;
            for (int i = 0; i < lines.length; i++)
                canvas.drawText(lines[i], cx, startY + i * lineHeight, text);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressed = true;
                    invalidate();
                    setAction(action, true);
                    return true;
                case MotionEvent.ACTION_UP:
                    pressed = false;
                    invalidate();
                    setAction(action, false);
                    performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (pressed) {
                        pressed = false;
                        invalidate();
                        setAction(action, false);
                    }
                    return true;
                default:
                    return true;
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }

    private final class StickView extends View {
        private final boolean right;
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float knobX;
        private float knobY;
        private int activePointer = -1;

        StickView(boolean right) {
            super(context);
            this.right = right;
            base.setStyle(Paint.Style.FILL);
            base.setColor(0x55101820);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(0xBBFFFFFF);
            knob.setStyle(Paint.Style.FILL);
            knob.setColor(0xCC4FC3F7);
            text.setColor(0xDDFFFFFF);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(11f * getResources().getDisplayMetrics().scaledDensity);
            setClickable(true);
        }

        private float maxKnobRadius() {
            return Math.max(dp(12), Math.min(getWidth(), getHeight()) / 2f - dp(26));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float outer = Math.min(getWidth(), getHeight()) / 2f - dp(2);
            float inner = maxKnobRadius();
            canvas.drawCircle(cx, cy, outer, base);
            canvas.drawCircle(cx, cy, outer, ring);
            canvas.drawCircle(cx + knobX, cy + knobY, dp(22), knob);
            canvas.drawText(right ? "视角" : "移动",
                    cx, getHeight() - dp(8), text);
        }

        private void updateFromTouch(MotionEvent event) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = maxKnobRadius();
            float dx = event.getX() - cx;
            float dy = event.getY() - cy;
            float length = (float) Math.hypot(dx, dy);
            if (length > radius && length > 0f) {
                dx = dx / length * radius;
                dy = dy / length * radius;
            }
            knobX = dx;
            knobY = dy;
            setStick(right, dx / radius, dy / radius);
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    activePointer = event.getPointerId(0);
                    updateFromTouch(event);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (activePointer >= 0 && event.findPointerIndex(activePointer) >= 0) {
                        int index = event.findPointerIndex(activePointer);
                        // Use the active pointer's coordinates to keep tracking stable.
                        float x = event.getX(index);
                        float y = event.getY(index);
                        float cx = getWidth() / 2f;
                        float cy = getHeight() / 2f;
                        float radius = maxKnobRadius();
                        float dx = x - cx;
                        float dy = y - cy;
                        float length = (float) Math.hypot(dx, dy);
                        if (length > radius && length > 0f) {
                            dx = dx / length * radius;
                            dy = dy / length * radius;
                        }
                        knobX = dx;
                        knobY = dy;
                        setStick(right, dx / radius, dy / radius);
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (activePointer >= 0) {
                        activePointer = -1;
                        knobX = 0f;
                        knobY = 0f;
                        setStick(right, 0f, 0f);
                        invalidate();
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_UP)
                        performClick();
                    return true;
                default:
                    return true;
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }
}
