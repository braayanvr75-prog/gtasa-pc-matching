package mu.alma.gtasa.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.libsdl.app.SDLActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * The on-screen PlayStation pad, drawn over SDL's surface.
 *
 * The port attaches a virtual SDL game controller at start ("Phone Controls"), so GTA San
 * Andreas runs in its console (joypad) mode even with no controller in the phone. This view
 * feeds that controller:
 *
 *  - the left stick is the pad's left stick (analog movement; the value is scaled by where
 *    the thumb is, so a small push walks and a full push sprints),
 *  - the right stick is the pad's right stick: the camera turns while it is held off centre,
 *    exactly as on a PlayStation,
 *  - the face buttons are the PlayStation diamond: Triangle (jump / handbrake), Circle
 *    (enter / exit a vehicle), Cross (fire / accelerate) and Square (sprint / brake),
 *  - L1/R1 and L2/R2 sit where a DualShock's shoulders do: L2/R2 cycle weapons on foot and
 *    look left/right in a vehicle, R1 aims or pulls the handbrake, L1 answers the phone or
 *    fires the alternate weapon,
 *  - Start pauses, Select changes the camera, L3 ducks or sounds the horn, R3 looks behind.
 *
 * The game's own Controller Setup menu therefore works, and the pad changes only its labels
 * between foot and vehicle. In a menu the overlay sends the arrow keys and Enter/Escape that
 * the PC front-end already understands, so navigation is the same as before.
 *
 * The pad follows the game: in a vehicle Cross accelerates, Square brakes, Triangle pulls the
 * handbrake, Circle exits and R1 is the handbrake, while L2/R2 look sideways. In a menu the
 * shoulder and stick buttons disappear so a stray tap can't press a game control. A new
 * touch, a lost pointer, the activity pausing, losing focus or being hidden all release every
 * button and centre every stick, so a missed ACTION_UP can't leave CJ walking.
 */
public class TouchControlsView extends View {

    // SDL_GameControllerAxis: the pads a game controller has
    private static final int AXIS_LEFT_X = 0, AXIS_LEFT_Y = 1, AXIS_RIGHT_X = 2, AXIS_RIGHT_Y = 3;
    private static final int AXIS_TRIGGER_LEFT = 4, AXIS_TRIGGER_RIGHT = 5;

    // SDL_GameControllerButton: the buttons a game controller has
    private static final int PAD_A = 0, PAD_B = 1, PAD_X = 2, PAD_Y = 3;
    private static final int PAD_BACK = 4, PAD_START = 6, PAD_LEFT_STICK = 7, PAD_RIGHT_STICK = 8;
    private static final int PAD_LEFT_SHOULDER = 9, PAD_RIGHT_SHOULDER = 10;

    // SDL's virtual pad keeps a released trigger at the bottom of its travel (-32768); 0 is
    // the middle. The game treats the middle of the travel as a press, and both triggers
    // held at once mean "look behind" in a vehicle, so a release must go all the way down.
    private static final int TRIGGER_RELEASED = -32768;
    private static final int TRIGGER_PRESSED = 32767;

    // the PlayStation symbols drawn inside the face buttons
    private static final int SYMBOL_NONE = 0, SYMBOL_TRIANGLE = 1, SYMBOL_CIRCLE = 2,
            SYMBOL_CROSS = 3, SYMBOL_SQUARE = 4;

    // what the game's default pad configuration makes of each (ControllerConfig.cpp's
    // InitDefaultControlConfigJoyPad): Cross fires, Square sprints/accelerates, Triangle
    // jumps/brakes, Circle enters and exits, R1 aims/handbrakes, L2 and R2 cycle weapons and
    // look left and right, Select changes the camera, Start pauses, L3 ducks/honks and R3
    // looks behind.
    private static final float STICK_DEAD = 0.30f;   // the game's own pad dead zone
    private static final float LOOK_DEAD = 0.26f;
    private static final float MENU_ON = 0.34f;
    private static final float MENU_OFF = 0.22f;
    private static final float LOOK_RATE = 1.0f;     // right stick at full travel, before the launcher's slider

    private static final int FORWARD = 0, BACK = 1, LEFT = 2, RIGHT = 3;
    private static final int[][] MENU_KEYS = {
            {KeyEvent.KEYCODE_DPAD_UP},
            {KeyEvent.KEYCODE_DPAD_DOWN},
            {KeyEvent.KEYCODE_DPAD_LEFT},
            {KeyEvent.KEYCODE_DPAD_RIGHT},
    };

    private static final class Control {
        final String label;
        String menuLabel;          // what the front-end calls it, or null for the same label
        final int padButton;       // -1 for a trigger axis
        final int triggerAxis;     // -1 for a button
        final int menuKey;         // 0: not used in the front-end
        final float nx, ny, nr;    // position and radius, as fractions of the screen
        final int symbol;          // a PlayStation face symbol, or SYMBOL_NONE
        final boolean pill;        // shoulders and Start/Select are rounded bars

        boolean showInVehicle = true;
        boolean showOnFoot = true;
        boolean showInMenu = false;
        boolean alwaysKey = false;  // a front-end key in play too (the pause button)

        float x, y, r;
        int pointerId = -1;
        boolean pressed;

        Control(String label, int padButton, int triggerAxis, int menuKey, float nx, float ny, float nr,
                int symbol, boolean pill) {
            this.label = label;
            this.padButton = padButton;
            this.triggerAxis = triggerAxis;
            this.menuKey = menuKey;
            this.nx = nx;
            this.ny = ny;
            this.nr = nr;
            this.symbol = symbol;
            this.pill = pill;
        }

        boolean visible(boolean inVehicle, boolean frontend) {
            return frontend ? showInMenu : (inVehicle ? showInVehicle : showOnFoot);
        }

        String label(boolean frontend) {
            return frontend && menuLabel != null ? menuLabel : label;
        }
    }

    private final float scale;
    private final float opacity;
    private final float lookSensitivity;

    private final List<Control> controls = new ArrayList<Control>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint symbolPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path symbolPath = new Path();

    // the left stick: it appears where the thumb lands, inside the screen
    private float stickX, stickY, stickRadius, knobX, knobY;
    private float stickHomeX, stickHomeY;
    private float stickOriginX, stickOriginY;
    private int stickPointer = -1;
    private int leftAxisX, leftAxisY;
    private final boolean[] directionHeld = new boolean[4];

    // the right stick: a fixed PlayStation stick in the look half of the screen
    private float lookHomeX, lookHomeY, lookRadius, lookKnobX, lookKnobY;
    private int lookPointer = -1;
    private int rightAxisX, rightAxisY;

    private int leftTrigger = TRIGGER_RELEASED, rightTrigger = TRIGGER_RELEASED;

    private boolean inVehicle;
    private boolean frontend;

    public TouchControlsView(Context context, float scale, float opacity, float lookSensitivity) {
        super(context);
        this.scale = scale;
        this.opacity = opacity;
        this.lookSensitivity = lookSensitivity;

        setClickable(true);
        setFocusable(false);

        // the face buttons, bottom right, in the PlayStation diamond. Their position is set in
        // onSizeChanged so the four stay an even diamond on every screen shape.
        Control cross = add("CROSS", PAD_A, -1, KeyEvent.KEYCODE_ENTER, 0f, 0f, 0.064f,
                SYMBOL_CROSS, false);
        cross.showInMenu = true;
        cross.menuLabel = "OK";
        Control circle = add("CIRCLE", PAD_B, -1, KeyEvent.KEYCODE_ESCAPE, 0f, 0f, 0.064f,
                SYMBOL_CIRCLE, false);
        circle.showInMenu = true;
        circle.menuLabel = "BACK";
        add("SQUARE", PAD_X, -1, 0, 0f, 0f, 0.064f, SYMBOL_SQUARE, false);
        add("TRIANGLE", PAD_Y, -1, 0, 0f, 0f, 0.064f, SYMBOL_TRIANGLE, false);

        // shoulders and triggers, at the top corners where index fingers rest: L1/R1 are
        // the upper bumpers, L2/R2 the triggers below them, as on a DualShock
        add("L1", PAD_LEFT_SHOULDER, -1, 0, 0.075f, 0.105f, 0.048f, SYMBOL_NONE, false);
        add("L2", -1, AXIS_TRIGGER_LEFT, 0, 0.075f, 0.220f, 0.048f, SYMBOL_NONE, false);
        add("R2", -1, AXIS_TRIGGER_RIGHT, 0, 0.925f, 0.220f, 0.048f, SYMBOL_NONE, false);
        add("R1", PAD_RIGHT_SHOULDER, -1, 0, 0.925f, 0.105f, 0.048f, SYMBOL_NONE, false);

        // Select and Start, in the middle, as on the pad
        add("SELECT", PAD_BACK, -1, 0, 0.455f, 0.085f, 0.040f, SYMBOL_NONE, false);
        Control start = add("START", PAD_START, -1, KeyEvent.KEYCODE_ESCAPE, 0.545f, 0.085f,
                0.040f, SYMBOL_NONE, false);
        start.showInMenu = true;
        start.alwaysKey = true;
        start.menuLabel = "PAUSE";

        // pressing a stick: L3 ducks on foot and sounds the horn in a vehicle, R3 looks behind
        add("L3", PAD_LEFT_STICK, -1, 0, 0.285f, 0.600f, 0.040f, SYMBOL_NONE, false);
        add("R3", PAD_RIGHT_STICK, -1, 0, 0.700f, 0.940f, 0.036f, SYMBOL_NONE, false);

    }

    private Control add(String label, int padButton, int triggerAxis, int menuKey, float nx, float ny, float nr,
                        int symbol, boolean pill) {
        Control control = new Control(label, padButton, triggerAxis, menuKey, nx, ny, nr, symbol, pill);
        controls.add(control);
        return control;
    }

    private static native void nativePadAxis(int axis, int value);

    private static native void nativePadButton(int button, boolean down);

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float unit = Math.min(w, h);

        stickRadius = unit * 0.140f * scale;
        stickHomeX = w * 0.165f;
        stickHomeY = h * 0.725f;
        if (stickPointer == -1) {
            stickX = stickHomeX;
            stickY = stickHomeY;
            knobX = stickX;
            knobY = stickY;
        }

        lookRadius = unit * 0.115f * scale;
        lookHomeX = w * 0.665f;
        lookHomeY = h * 0.775f;
        if (lookPointer == -1) {
            lookKnobX = lookHomeX;
            lookKnobY = lookHomeY;
        }

        // the PlayStation diamond: Triangle top, Circle right, Cross bottom, Square left
        float faceCx = w * 0.850f;
        float faceCy = h * 0.700f;
        float faceOffset = unit * 0.125f;

        for (Control c : controls) {
            if (c.symbol != SYMBOL_NONE) {
                c.x = faceCx;
                c.y = faceCy;
                if (c.symbol == SYMBOL_TRIANGLE)
                    c.y -= faceOffset;
                else if (c.symbol == SYMBOL_CIRCLE)
                    c.x += faceOffset;
                else if (c.symbol == SYMBOL_CROSS)
                    c.y += faceOffset;
                else if (c.symbol == SYMBOL_SQUARE)
                    c.x -= faceOffset;
            } else {
                c.x = w * c.nx;
                c.y = h * c.ny;
            }
            c.r = unit * c.nr * scale;
        }
    }

    // A touch can end without an ACTION_UP: the system takes the gesture, the activity goes
    // away, or the window is hidden. Releasing here is the safety net that keeps a held stick
    // or button from moving CJ while nobody is touching.
    @Override
    protected void onDetachedFromWindow() {
        releaseAll();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        if (visibility != VISIBLE)
            releaseAll();
        super.onWindowVisibilityChanged(visibility);
    }

    // ---- drawing ---------------------------------------------------------
    // Remaster look: dark glass discs, a thin white rim and white pictograms that
    // change between foot, vehicle and menu. A pressed button turns solid white.

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int a = (int) (opacity * 255f);

        drawStick(canvas, stickX, stickY, stickRadius, knobX, knobY, a);
        if (!frontend)
            drawStick(canvas, lookHomeX, lookHomeY, lookRadius, lookKnobX, lookKnobY, a);

        for (Control c : controls) {
            if (!c.visible(inVehicle, frontend))
                continue;
            float r = c.pressed ? c.r * 0.93f : c.r;
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(c.pressed ? Color.argb(a, 255, 255, 255) : Color.argb((int) (a * 0.45f), 0, 0, 0));
            canvas.drawCircle(c.x, c.y, r, fill);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(Math.max(2f, c.r * 0.05f));
            border.setColor(Color.argb((int) (a * 0.75f), 255, 255, 255));
            canvas.drawCircle(c.x, c.y, r, border);

            canvas.save();
            canvas.translate(c.x, c.y);
            canvas.scale(r, r);
            drawIcon(canvas, c, c.pressed ? Color.argb(a, 20, 20, 20) : Color.argb(a, 255, 255, 255));
            canvas.restore();
        }
    }

    private void drawStick(Canvas canvas, float cx, float cy, float radius, float kx, float ky, int a) {
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.argb((int) (a * 0.28f), 0, 0, 0));
        canvas.drawCircle(cx, cy, radius, fill);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(2f, radius * 0.022f));
        border.setColor(Color.argb((int) (a * 0.65f), 255, 255, 255));
        canvas.drawCircle(cx, cy, radius, border);
        fill.setColor(Color.argb((int) (a * 0.80f), 255, 255, 255));
        canvas.drawCircle(kx, ky, radius * 0.38f, fill);
        border.setColor(Color.argb((int) (a * 0.30f), 0, 0, 0));
        canvas.drawCircle(kx, ky, radius * 0.27f, border);
    }

    /** One pictogram, in a space where the button's radius is 1. */
    private void drawIcon(Canvas k, Control c, int color) {
        Paint p = symbolPaint;
        p.setColor(color);
        p.setStrokeWidth(0.11f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStyle(Paint.Style.STROKE);

        if (frontend) {
            if (c.padButton == PAD_A) {            // accept
                line(k, -.42f, .02f, -.12f, .32f, .44f, -.28f);
            } else if (c.padButton == PAD_B) {     // back
                line(k, .45f, 0, -.42f, 0);
                line(k, -.1f, -.32f, -.42f, 0, -.1f, .32f);
            } else {
                pause(k);
            }
            return;
        }
        switch (c.padButton) {
            case PAD_A:                            // fire: fist on foot, sight in a vehicle
                if (inVehicle) sight(k); else fist(k);
                break;
            case PAD_X:                            // sprint / accelerate
                if (inVehicle) {
                    pedal(k, .24f);
                } else {
                    dot(k, .14f, -.46f, .13f);
                    line(k, .06f, -.25f, -.1f, .12f, .2f, .28f, .14f, .55f);
                    line(k, -.1f, .12f, -.26f, .36f, -.52f, .38f);
                    line(k, -.34f, -.06f, -.14f, -.24f, .06f, -.2f, .22f, 0, .46f, -.02f);
                }
                break;
            case PAD_Y:                            // jump / brake
                if (inVehicle) {
                    pedal(k, .42f);
                } else {
                    line(k, -.3f, -.05f, 0, -.42f, .3f, -.05f);
                    line(k, 0, -.38f, 0, .22f);
                    line(k, -.35f, .48f, .35f, .48f);
                }
                break;
            case PAD_B:                            // car, arrow in or out
                line(k, -.52f, .24f, -.52f, .02f, -.34f, -.04f, -.18f, -.34f, .22f, -.34f,
                        .4f, -.04f, .54f, .02f, .54f, .24f, -.52f, .24f);
                dot(k, -.28f, .3f, .12f);
                dot(k, .3f, .3f, .12f);
                break;
            case PAD_LEFT_SHOULDER:                // phone / alternate fire
                line(k, -.34f, -.4f, -.18f, -.44f, -.06f, -.18f, -.18f, -.08f, .08f, .18f,
                        .18f, .06f, .44f, .18f, .4f, .34f);
                line(k, .4f, .34f, .18f, .44f, -.14f, .22f, -.34f, -.08f, -.34f, -.4f);
                break;
            case PAD_RIGHT_SHOULDER:               // aim / handbrake
                if (inVehicle) {
                    k.drawCircle(0, 0, .4f, p);
                    line(k, 0, -.2f, 0, .06f);
                    dot(k, 0, .22f, .07f);
                } else {
                    sight(k);
                }
                break;
            case PAD_START:
                pause(k);
                break;
            case PAD_BACK:                         // camera
                line(k, -.5f, -.26f, .18f, -.26f, .18f, .28f, -.5f, .28f, -.5f, -.26f);
                line(k, .18f, -.04f, .5f, -.24f, .5f, .26f, .18f, .06f);
                break;
            case PAD_LEFT_STICK:                   // duck / horn
                if (inVehicle) {
                    line(k, -.46f, -.14f, -.22f, -.14f, .1f, -.4f, .1f, .4f, -.22f, .14f,
                            -.46f, .14f, -.46f, -.14f);
                    line(k, .32f, -.22f, .46f, 0, .32f, .22f);
                } else {
                    line(k, -.34f, -.3f, 0, .02f, .34f, -.3f);
                    line(k, -.34f, .08f, 0, .4f, .34f, .08f);
                }
                break;
            case PAD_RIGHT_STICK:                  // look behind
                line(k, -.2f, -.38f, -.44f, -.14f, -.2f, .1f);
                line(k, -.44f, -.14f, .12f, -.14f, .38f, .06f, .38f, .38f);
                break;
            default:                               // L2 / R2: weapon or side view
                float d = c.triggerAxis == AXIS_TRIGGER_LEFT ? -1f : 1f;
                line(k, -.14f * d, -.36f, .22f * d, 0, -.14f * d, .36f);
                if (!inVehicle)
                    dot(k, -.32f * d, 0, .09f);
                break;
        }
    }

    private void line(Canvas k, float... pt) {
        symbolPaint.setStyle(Paint.Style.STROKE);
        symbolPath.reset();
        symbolPath.moveTo(pt[0], pt[1]);
        for (int i = 2; i < pt.length; i += 2)
            symbolPath.lineTo(pt[i], pt[i + 1]);
        k.drawPath(symbolPath, symbolPaint);
    }

    private void dot(Canvas k, float x, float y, float r) {
        symbolPaint.setStyle(Paint.Style.FILL);
        k.drawCircle(x, y, r, symbolPaint);
        symbolPaint.setStyle(Paint.Style.STROKE);
    }

    private void sight(Canvas k) {
        k.drawCircle(0, 0, .34f, symbolPaint);
        line(k, 0, -.56f, 0, -.2f);
        line(k, 0, .2f, 0, .56f);
        line(k, -.56f, 0, -.2f, 0);
        line(k, .2f, 0, .56f, 0);
    }

    private void fist(Canvas k) {
        line(k, -.38f, -.28f, .38f, -.28f, .38f, .18f, .2f, .46f, -.22f, .46f, -.38f, .18f, -.38f, -.28f);
        line(k, -.13f, -.28f, -.13f, 0);
        line(k, .12f, -.28f, .12f, 0);
        line(k, -.38f, .06f, .12f, .06f);
    }

    private void pedal(Canvas k, float half) {
        line(k, -half, -.46f, half, -.46f, half, .46f, -half, .46f, -half, -.46f);
        for (float y = -.22f; y < .3f; y += .22f)
            line(k, -half + .12f, y, half - .12f, y);
    }

    private void pause(Canvas k) {
        line(k, -.18f, -.34f, -.18f, .34f);
        line(k, .18f, -.34f, .18f, .34f);
    }

    // ---- the game's state ------------------------------------------------

    /**
     * Called when the game starts or stops a vehicle and when a menu opens or closes.
     * The pad changes with it, and a menu releases everything so a direction held when the
     * menu opened cannot move CJ behind it.
     */
    public void setGameState(boolean vehicle, boolean menu) {
        if (vehicle != inVehicle) {
            for (Control c : controls) {
                if (c.pressed && !c.visible(vehicle, frontend)) {
                    release(c);
                    c.pointerId = -1;
                }
            }
            inVehicle = vehicle;
            invalidate();
        }
        if (menu != frontend) {
            releaseAll();
            frontend = menu;
            invalidate();
        }
    }

    // ---- touch -----------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // A down starts a gesture. Anything still marked held is a touch Android never
                // sent the end of: let it go before this one starts, or a lost up leaves CJ
                // walking on his own.
                releaseAll();
                pointerDown(event, event.getActionIndex());
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                pointerDown(event, event.getActionIndex());
                break;
            case MotionEvent.ACTION_MOVE:
                pointerMove(event);
                releaseLostPointers(event);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                pointerUp(event, event.getActionIndex());
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_OUTSIDE:
                releaseAll();
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void pointerDown(MotionEvent event, int index) {
        int id = event.getPointerId(index);
        float x = event.getX(index);
        float y = event.getY(index);

        // a button under the finger, nearest first
        Control hit = null;
        float best = Float.MAX_VALUE;
        for (Control c : controls) {
            if (!c.visible(inVehicle, frontend))
                continue;
            float distance = hitDistance(c, x, y);
            if (distance <= 1.15f && distance < best) {
                hit = c;
                best = distance;
            }
        }
        if (hit != null) {
            if (hit.pointerId == -1 && press(hit))
                hit.pointerId = id;
            return;
        }

        // the left part of the screen is the movement stick: it appears where the thumb lands,
        // so it can be kept off the radar at the bottom left
        if (x < getWidth() * 0.45f) {
            if (stickPointer == -1) {
                stickPointer = id;
                stickX = Math.max(stickRadius * 0.7f,
                        Math.min(x, getWidth() * 0.45f - stickRadius * 0.3f));
                stickY = Math.max(stickRadius * 0.7f,
                        Math.min(y, getHeight() - stickRadius * 0.7f));
                // directions count from the ring the thumb can see, not from a clamped point
                stickOriginX = stickX;
                stickOriginY = stickY;
                knobX = stickX;
                knobY = stickY;
                // a direction a lost touch left held goes with the new one
                for (int d = 0; d < 4; d++)
                    setMenuDirection(d, false);
            }
            return;
        }

        // everything else is the camera stick (but not behind a menu). It is fixed at its
        // drawn home, like the pad's right stick; the thumb pushes it from there.
        if (!frontend && lookPointer == -1) {
            lookPointer = id;
            lookKnobX = lookHomeX;
            lookKnobY = lookHomeY;
        }
    }

    private static float hitDistance(Control c, float x, float y) {
        float dx = x - c.x;
        float dy = y - c.y;
        if (c.pill) {
            float halfW = c.r * 1.45f;
            return Math.max(Math.abs(dx) / halfW, Math.abs(dy) / c.r);
        }
        return (float) Math.hypot(dx, dy) / c.r;
    }

    private void pointerMove(MotionEvent event) {
        for (int i = 0; i < event.getPointerCount(); i++) {
            int id = event.getPointerId(i);
            float x = event.getX(i);
            float y = event.getY(i);
            if (id == stickPointer) {
                updateStick(x, y);
            } else if (id == lookPointer) {
                updateLook(x, y);
            }
        }
    }

    private void pointerUp(MotionEvent event, int index) {
        int id = event.getPointerId(index);
        for (Control c : controls) {
            if (c.pointerId == id) {
                release(c);
                c.pointerId = -1;
            }
        }
        if (id == stickPointer)
            releaseStick();
        if (id == lookPointer)
            releaseLook();
    }

    /**
     * A pointer we were tracking is gone from the event, though no ACTION_UP named it:
     * Android can lose one when a system gesture or a second window takes over. Releasing
     * it here keeps a direction or a button from staying held forever.
     */
    private void releaseLostPointers(MotionEvent event) {
        for (Control c : controls) {
            if (c.pointerId != -1 && event.findPointerIndex(c.pointerId) == -1) {
                release(c);
                c.pointerId = -1;
            }
        }
        if (stickPointer != -1 && event.findPointerIndex(stickPointer) == -1)
            releaseStick();
        if (lookPointer != -1 && event.findPointerIndex(lookPointer) == -1)
            releaseLook();
    }

    private void releaseStick() {
        stickPointer = -1;
        stickX = stickHomeX;
        stickY = stickHomeY;
        knobX = stickX;
        knobY = stickY;
        if (frontend) {
            for (int d = 0; d < 4; d++)
                setMenuDirection(d, false);
        } else {
            setAxis(AXIS_LEFT_X, 0);
            setAxis(AXIS_LEFT_Y, 0);
        }
    }

    private void releaseLook() {
        lookPointer = -1;
        lookKnobX = lookHomeX;
        lookKnobY = lookHomeY;
        setAxis(AXIS_RIGHT_X, 0);
        setAxis(AXIS_RIGHT_Y, 0);
    }

    private boolean press(Control c) {
        c.pressed = true;
        if (c.alwaysKey) {
            SDLActivity.onNativeKeyDown(c.menuKey);
        } else if (frontend) {
            if (c.menuKey != 0)
                SDLActivity.onNativeKeyDown(c.menuKey);
        } else if (c.triggerAxis != -1) {
            setAxis(c.triggerAxis, TRIGGER_PRESSED);
        } else {
            nativePadButton(c.padButton, true);
        }
        return true;
    }

    private void release(Control c) {
        if (!c.pressed)
            return;
        if (c.alwaysKey) {
            SDLActivity.onNativeKeyUp(c.menuKey);
        } else if (frontend) {
            if (c.menuKey != 0)
                SDLActivity.onNativeKeyUp(c.menuKey);
        } else if (c.triggerAxis != -1) {
            setAxis(c.triggerAxis, TRIGGER_RELEASED);
        } else {
            nativePadButton(c.padButton, false);
        }
        c.pressed = false;
    }

    private void updateStick(float x, float y) {
        // travel from where the thumb landed, not from the drawn ring's centre
        float dx = (x - stickOriginX) / stickRadius;
        float dy = (y - stickOriginY) / stickRadius;
        float length = (float) Math.hypot(dx, dy);

        float shownX = dx, shownY = dy;
        if (length > 1f) {
            shownX /= length;
            shownY /= length;
            length = 1f;
        }
        knobX = stickX + shownX * stickRadius * 0.62f;
        knobY = stickY + shownY * stickRadius * 0.62f;

        if (frontend) {
            updateMenuDirection(FORWARD, -dy);
            updateMenuDirection(BACK, dy);
            updateMenuDirection(LEFT, -dx);
            updateMenuDirection(RIGHT, dx);
            return;
        }

        // the pad's own dead zone is 0.3 of the radius in CapturePad; below it the stick is
        // centred, and the knob still follows the thumb so the pad feels alive
        if (length < STICK_DEAD) {
            setAxis(AXIS_LEFT_X, 0);
            setAxis(AXIS_LEFT_Y, 0);
            return;
        }
        setAxis(AXIS_LEFT_X, (int) (shownX * 32767f));
        setAxis(AXIS_LEFT_Y, (int) (shownY * 32767f));
    }

    private void updateLook(float x, float y) {
        // the right stick is rate based: how far it is pushed is how fast the camera turns
        float dx = (x - lookHomeX) / lookRadius;
        float dy = (y - lookHomeY) / lookRadius;
        float length = (float) Math.hypot(dx, dy);
        float shownX = dx, shownY = dy;
        if (length > 1f) {
            shownX /= length;
            shownY /= length;
            length = 1f;
        }
        lookKnobX = lookHomeX + shownX * lookRadius * 0.62f;
        lookKnobY = lookHomeY + shownY * lookRadius * 0.62f;

        if (length < LOOK_DEAD) {
            setAxis(AXIS_RIGHT_X, 0);
            setAxis(AXIS_RIGHT_Y, 0);
            return;
        }
        float rate = Math.min(1f, lookSensitivity * LOOK_RATE);
        setAxis(AXIS_RIGHT_X, (int) (shownX * 32767f * rate));
        setAxis(AXIS_RIGHT_Y, (int) (shownY * 32767f * rate));
    }

    private void setAxis(int axis, int value) {
        // only send a change: SDL's event queue and the game's pad code both read these, and
        // a stream of identical values would keep the event thread busy
        if (axis == AXIS_LEFT_X) {
            if (leftAxisX == value)
                return;
            leftAxisX = value;
        } else if (axis == AXIS_LEFT_Y) {
            if (leftAxisY == value)
                return;
            leftAxisY = value;
        } else if (axis == AXIS_RIGHT_X) {
            if (rightAxisX == value)
                return;
            rightAxisX = value;
        } else if (axis == AXIS_RIGHT_Y) {
            if (rightAxisY == value)
                return;
            rightAxisY = value;
        } else if (axis == AXIS_TRIGGER_LEFT) {
            if (leftTrigger == value)
                return;
            leftTrigger = value;
        } else if (axis == AXIS_TRIGGER_RIGHT) {
            if (rightTrigger == value)
                return;
            rightTrigger = value;
        }
        nativePadAxis(axis, value);
    }

    private void updateMenuDirection(int direction, float amount) {
        // hysteresis, so a thumb resting on a threshold doesn't scroll a menu forever
        float threshold = directionHeld[direction] ? MENU_OFF : MENU_ON;
        setMenuDirection(direction, amount > threshold);
    }

    private void setMenuDirection(int direction, boolean on) {
        if (directionHeld[direction] == on)
            return;
        directionHeld[direction] = on;
        for (int key : MENU_KEYS[direction]) {
            if (on)
                SDLActivity.onNativeKeyDown(key);
            else
                SDLActivity.onNativeKeyUp(key);
        }
    }

    /** Releases everything: called when the game pauses, loses focus, or opens a menu. */
    public void releaseAll() {
        for (Control c : controls) {
            if (c.pointerId != -1 || c.pressed) {
                release(c);
                c.pointerId = -1;
            }
        }
        releaseStick();
        releaseLook();
        for (int d = 0; d < 4; d++)
            setMenuDirection(d, false);
        setAxis(AXIS_TRIGGER_LEFT, TRIGGER_RELEASED);
        setAxis(AXIS_TRIGGER_RIGHT, TRIGGER_RELEASED);
        invalidate();
    }
}
