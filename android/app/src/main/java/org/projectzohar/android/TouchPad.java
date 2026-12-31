package org.projectzohar.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.libsdl.app.SDLActivity;
import org.libsdl.app.ZoharPad;

import java.util.ArrayList;
import java.util.List;

/** The gamepad on the screen. A touch beside its controls goes to the program below, as a click of the mouse. */
public class TouchPad extends View {
    private static final int IDLE = 0x50FFFFFF, HELD = 0xB0FFFFFF, FILL = 0x28000000, FILL_HELD = 0x50FFFFFF;
    private static final int NONE = -1;

    private enum Kind { STICK, DPAD, BUTTON, TRIGGER, KEY }

    private static final class Control {
        final Kind kind;
        final int code; /* key code, or the first axis */
        final String label;
        float x, y, radius;
        int pointer = NONE;
        float dx, dy; /* a stick's or the directions' deflection, -1 to 1 */

        Control(Kind kind, int code, String label) {
            this.kind = kind;
            this.code = code;
            this.label = label;
        }
    }

    private final List<Control> controls = new ArrayList<>();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final float dp;

    private final Control left = add(Kind.STICK, 0, ""), right = add(Kind.STICK, 2, "");
    private final Control directions = add(Kind.DPAD, 0, "");
    private final Control cross = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_A, "✕");
    private final Control circle = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_B, "○");
    private final Control square = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_X, "□");
    private final Control triangle = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_Y, "△");
    private final Control l1 = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_L1, "L1");
    private final Control r1 = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_R1, "R1");
    private final Control l2 = add(Kind.TRIGGER, 4, "L2"), r2 = add(Kind.TRIGGER, 5, "R2");
    private final Control l3 = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_THUMBL, "L3");
    private final Control r3 = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_THUMBR, "R3");
    private final Control select = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_SELECT, "SEL");
    private final Control start = add(Kind.BUTTON, KeyEvent.KEYCODE_BUTTON_START, "START");
    /* The program's own keys: the settings over the game, and fast forward while held. */
    private final Control settings = add(Kind.KEY, KeyEvent.KEYCODE_ESCAPE, "☰");
    private final Control fast = add(Kind.KEY, KeyEvent.KEYCODE_TAB, "▶▶");

    public TouchPad(Context context) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2 * dp);
        line.setTextAlign(Paint.Align.CENTER);
        fill.setStyle(Paint.Style.FILL);
        fill.setTextAlign(Paint.Align.CENTER);
    }

    private Control add(Kind kind, int code, String label) {
        Control control = new Control(kind, code, label);
        controls.add(control);
        return control;
    }

    private void place(Control c, float x, float y, float radius) {
        c.x = x;
        c.y = y;
        c.radius = radius;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        /* The unit is a dp, smaller on a screen too low for the whole pad. */
        float u = Math.min(dp, h / 480f);
        float button = 32 * u, gap = 62 * u, middle = h - 235 * u;
        place(left, 125 * u, middle, 72 * u);
        place(directions, 265 * u, h - 95 * u, 66 * u);
        place(right, w - 275 * u, h - 95 * u, 66 * u);
        float x = w - 125 * u;
        place(cross, x, middle + gap, button);
        place(circle, x + gap, middle, button);
        place(square, x - gap, middle, button);
        place(triangle, x, middle - gap, button);
        place(l2, 55 * u, 45 * u, 30 * u);
        place(l1, 135 * u, 45 * u, 30 * u);
        place(r2, w - 55 * u, 45 * u, 30 * u);
        place(r1, w - 135 * u, 45 * u, 30 * u);
        place(l3, 50 * u, h - 45 * u, 22 * u);
        place(r3, w - 50 * u, h - 45 * u, 22 * u);
        place(select, w / 2f - 45 * u, h - 32 * u, 24 * u);
        place(start, w / 2f + 45 * u, h - 32 * u, 24 * u);
        place(settings, w / 2f - 45 * u, 30 * u, 22 * u);
        place(fast, w / 2f + 45 * u, 30 * u, 22 * u);
    }

    /** The pad was added to the program: tells it where the triggers rest, once it listens. */
    void start() {
        for (int delay = 0; delay <= 2000; delay += 250)
            postDelayed(this::rest, delay);
    }

    private void rest() {
        for (Control c : controls)
            if (c.kind == Kind.TRIGGER && c.pointer == NONE)
                ZoharPad.axis(c.code, -1f);
    }

    /** Lets go of everything. */
    void release() {
        for (Control c : controls)
            if (c.pointer != NONE)
                up(c);
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int index = event.getActionIndex(), id = event.getPointerId(index);
        switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
        case MotionEvent.ACTION_POINTER_DOWN: {
            Control c = at(event.getX(index), event.getY(index));
            if (c == null)
                return event.getActionMasked() != MotionEvent.ACTION_DOWN;
            down(c, id, event.getX(index), event.getY(index));
            break;
        }
        case MotionEvent.ACTION_MOVE:
            for (int i = 0; i < event.getPointerCount(); i++)
                for (Control c : controls)
                    if (c.pointer == event.getPointerId(i) && (c.kind == Kind.STICK || c.kind == Kind.DPAD))
                        move(c, event.getX(i), event.getY(i));
            break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_POINTER_UP:
            for (Control c : controls)
                if (c.pointer == id)
                    up(c);
            break;
        case MotionEvent.ACTION_CANCEL:
            release();
            break;
        default:
            return true;
        }
        invalidate();
        return true;
    }

    /** The free control nearest to a touch, a little beyond its edge too. */
    private Control at(float x, float y) {
        Control best = null;
        float nearest = Float.MAX_VALUE;
        for (Control c : controls) {
            float distance = (float)Math.hypot(x - c.x, y - c.y) / c.radius;
            if (c.pointer == NONE && distance < 1.3f && distance < nearest) {
                nearest = distance;
                best = c;
            }
        }
        return best;
    }

    private void down(Control c, int pointer, float x, float y) {
        c.pointer = pointer;
        switch (c.kind) {
        case BUTTON: ZoharPad.button(c.code, true); break;
        case TRIGGER: ZoharPad.axis(c.code, 1f); break;
        case KEY: SDLActivity.onNativeKeyDown(c.code); break;
        default: move(c, x, y);
        }
    }

    private void up(Control c) {
        c.pointer = NONE;
        switch (c.kind) {
        case BUTTON: ZoharPad.button(c.code, false); break;
        case TRIGGER: ZoharPad.axis(c.code, -1f); break;
        case KEY: SDLActivity.onNativeKeyUp(c.code); break;
        default: move(c, c.x, c.y);
        }
    }

    private void move(Control c, float x, float y) {
        float dx = (x - c.x) / c.radius, dy = (y - c.y) / c.radius;
        float length = (float)Math.hypot(dx, dy);
        if (length > 1) {
            dx /= length;
            dy /= length;
        }
        if (c.kind == Kind.STICK) {
            c.dx = dx;
            c.dy = dy;
            ZoharPad.axis(c.code, dx);
            ZoharPad.axis(c.code + 1, dy);
            return;
        }
        /* Eight directions: a diagonal takes both. */
        float across = length < 0.25f || Math.abs(dx) < Math.abs(dy) * 0.42f ? 0 : Math.signum(dx);
        float along = length < 0.25f || Math.abs(dy) < Math.abs(dx) * 0.42f ? 0 : Math.signum(dy);
        direction(KeyEvent.KEYCODE_DPAD_LEFT, c.dx < 0, across < 0);
        direction(KeyEvent.KEYCODE_DPAD_RIGHT, c.dx > 0, across > 0);
        direction(KeyEvent.KEYCODE_DPAD_UP, c.dy < 0, along < 0);
        direction(KeyEvent.KEYCODE_DPAD_DOWN, c.dy > 0, along > 0);
        c.dx = across;
        c.dy = along;
    }

    private static void direction(int code, boolean before, boolean now) {
        if (before != now)
            ZoharPad.button(code, now);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        for (Control c : controls) {
            boolean held = c.pointer != NONE;
            line.setColor(held ? HELD : IDLE);
            if (c.kind == Kind.DPAD) {
                drawDirections(canvas, c);
                continue;
            }
            fill.setColor(held && c.kind != Kind.STICK ? FILL_HELD : FILL);
            canvas.drawCircle(c.x, c.y, c.radius, fill);
            canvas.drawCircle(c.x, c.y, c.radius, line);
            if (c.kind == Kind.STICK) {
                fill.setColor(held ? FILL_HELD : IDLE);
                canvas.drawCircle(c.x + c.dx * c.radius * 0.6f, c.y + c.dy * c.radius * 0.6f, c.radius * 0.42f, fill);
                continue;
            }
            fill.setColor(held ? HELD : IDLE);
            fill.setTextSize(c.radius * (c.label.length() > 3 ? 0.55f : c.label.length() > 1 ? 0.7f : 1f));
            canvas.drawText(c.label, c.x, c.y - (fill.ascent() + fill.descent()) / 2, fill);
        }
    }

    private void drawDirections(Canvas canvas, Control c) {
        for (int i = 0; i < 4; i++) {
            boolean held = i == 0 ? c.dy < 0 : i == 1 ? c.dx > 0 : i == 2 ? c.dy > 0 : c.dx < 0;
            float half = c.radius * 0.3f, inner = c.radius * 0.18f, bend = c.radius * 0.45f;
            shape.reset();
            shape.moveTo(c.x, c.y - inner);
            shape.lineTo(c.x + half, c.y - bend);
            shape.lineTo(c.x + half, c.y - c.radius);
            shape.lineTo(c.x - half, c.y - c.radius);
            shape.lineTo(c.x - half, c.y - bend);
            shape.close();
            canvas.save();
            canvas.rotate(90 * i, c.x, c.y);
            fill.setColor(held ? FILL_HELD : FILL);
            line.setColor(held ? HELD : IDLE);
            canvas.drawPath(shape, fill);
            canvas.drawPath(shape, line);
            canvas.restore();
        }
    }
}
