package mu.alma.gtasa.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.libsdl.app.SDLActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * On-screen controls, "glass" style, drawn over SDL's surface.
 *
 * Same job as the original PlayStation overlay (it feeds the virtual SDL game controller the
 * port attaches at start) but with two differences:
 *
 *  - there is NO right stick. The camera is turned by dragging a finger on any free part of the
 *    right side of the screen, like a touch shooter. The drag is converted into right-stick
 *    axis values (see applyLook), so the game still sees a normal pad and its own Controller
 *    Setup menu keeps working;
 *  - the buttons are rounded "squircles" with action labels (FIRE, RUN, JUMP, ENTER ...) that
 *    change between on foot and in a vehicle, instead of the PlayStation symbols.
 *
 * Public API (constructor, setGameState, releaseAll) and the two native methods are unchanged,
 * so GameActivity and main.c do not need to be touched.
 */
public class TouchControlsView extends View {

    // SDL_GameControllerAxis
    private static final int AXIS_LEFT_X = 0, AXIS_LEFT_Y = 1, AXIS_RIGHT_X = 2, AXIS_RIGHT_Y = 3;
    private static final int AXIS_TRIGGER_LEFT = 4, AXIS_TRIGGER_RIGHT = 5;

    // SDL_GameControllerButton
    private static final int PAD_A = 0, PAD_B = 1, PAD_X = 2, PAD_Y = 3;
    private static final int PAD_BACK = 4, PAD_START = 6, PAD_LEFT_STICK = 7, PAD_RIGHT_STICK = 8;
    private static final int PAD_LEFT_SHOULDER = 9, PAD_RIGHT_SHOULDER = 10;

    // A released SDL virtual trigger sits at the bottom of its travel, not at 0.
    private static final int TRIGGER_RELEASED = -32768;
    private static final int TRIGGER_PRESSED = 32767;

    // ---- tuning ----------------------------------------------------------
    private static final float STICK_DEAD = 0.30f;   // the game's own pad dead zone
    private static final float MENU_ON = 0.34f;
    private static final float MENU_OFF = 0.22f;

    /**
     * Finger travel (fraction of the screen's short side) that one frame of FULL stick tilt "pays
     * for". Smaller = the camera turns more for the same swipe. The launcher's look sensitivity
     * divides it, so 250% turns 2.5 times as much.
     */
    private static final float LOOK_PX_PER_FULL_FRAME = 0.010f;
    /** Most finger travel (fraction of the short side) kept waiting to be turned into camera. */
    private static final float LOOK_MAX_BANK = 0.30f;
    /** The game ignores the right stick below ~0.3, so any real movement is lifted above it. */
    private static final float LOOK_MIN_OUTPUT = 0.34f;
    /** 0..1, how fast the axis follows the finger. Lower = smoother, higher = more direct. */
    private static final float LOOK_SMOOTHING = 0.50f;
    /** Set to true if you want "drag up = look down". */
    private static final boolean INVERT_Y = false;
    /** The left 45% of the screen is the movement stick, the rest is the camera. */
    private static final float MOVE_ZONE = 0.45f;

    private static final int FORWARD = 0, BACK = 1, LEFT = 2, RIGHT = 3;
    private static final int[][] MENU_KEYS = {
            {KeyEvent.KEYCODE_DPAD_UP},
            {KeyEvent.KEYCODE_DPAD_DOWN},
            {KeyEvent.KEYCODE_DPAD_LEFT},
            {KeyEvent.KEYCODE_DPAD_RIGHT},
    };

    // button shapes
    private static final int SHAPE_SQUIRCLE = 0, SHAPE_PILL = 1;

    private static final class Control {
        final String footLabel;
        final String vehicleLabel;
        final String menuLabel;    // null = hidden label style same as foot
        final int padButton;       // -1 for a trigger axis
        final int triggerAxis;     // -1 for a button
        final int menuKey;         // 0: not used in the front-end
        final float nx, ny, nr;    // position/radius. nx,ny = fraction of screen (ox,oy used when anchored)
        final int shape;
        final int accent;

        // anchored to the bottom-right corner, in units of min(w,h); used when anchored = true
        boolean anchored;
        float ax, ay;

        boolean showInVehicle = true;
        boolean showOnFoot = true;
        boolean showInMenu = false;
        boolean alwaysKey = false;  // a front-end key in play too (the pause button)
        boolean pauseGlyph = false;

        float x, y, r;
        int pointerId = -1;
        boolean pressed;

        Control(String foot, String vehicle, String menu, int padButton, int triggerAxis, int menuKey,
                float nx, float ny, float nr, int shape, int accent) {
            this.footLabel = foot;
            this.vehicleLabel = vehicle;
            this.menuLabel = menu;
            this.padButton = padButton;
            this.triggerAxis = triggerAxis;
            this.menuKey = menuKey;
            this.nx = nx;
            this.ny = ny;
            this.nr = nr;
            this.shape = shape;
            this.accent = accent;
        }

        boolean visible(boolean inVehicle, boolean frontend) {
            return frontend ? showInMenu : (inVehicle ? showInVehicle : showOnFoot);
        }

        String label(boolean inVehicle, boolean frontend) {
            if (frontend && menuLabel != null)
                return menuLabel;
            return inVehicle ? vehicleLabel : footLabel;
        }
    }

    private final float scale;
    private final float opacity;
    private final float lookSensitivity;
    private final float density;

    private final List<Control> controls = new ArrayList<Control>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path glyphPath = new Path();
    private final RectF rect = new RectF();

    // the left stick: it appears where the thumb lands, inside the left zone
    private float stickX, stickY, stickRadius, knobX, knobY;
    private float stickHomeX, stickHomeY;
    private float stickOriginX, stickOriginY;
    private int stickPointer = -1;
    private int leftAxisX, leftAxisY;
    private final boolean[] directionHeld = new boolean[4];

    // camera by touch: one finger dragging on the free area
    private int lookPointer = -1;
    private float lookLastX, lookLastY;     // last finger position, to get the per-frame delta
    private float lookAccX, lookAccY;       // finger travel since the last frame
    private float lookOutX, lookOutY;       // smoothed output, -1..1
    private float lookTouchX, lookTouchY;   // where to draw the little touch ring
    private int rightAxisX, rightAxisY;

    private int leftTrigger = TRIGGER_RELEASED, rightTrigger = TRIGGER_RELEASED;

    private boolean inVehicle;
    private boolean frontend;

    private static final String BUILD_TAG = "TOUCH CAM";

    private final Runnable lookTick = new Runnable() {
        @Override
        public void run() {
            if (lookPointer == -1)
                return;
            applyLook();
            postOnAnimation(this);
        }
    };

    public TouchControlsView(Context context, float scale, float opacity, float lookSensitivity) {
        super(context);
        this.scale = scale;
        this.opacity = opacity;
        this.lookSensitivity = lookSensitivity;
        this.density = context.getResources().getDisplayMetrics().density;

        setClickable(true);
        setFocusable(false);

        final int ORANGE = 0xFFFF8A3D;
        final int AMBER = 0xFFFFC93C;
        final int MINT = 0xFF3DDC97;
        final int PINK = 0xFFFF4D8D;
        final int ICE = 0xFFBFD7EA;
        final int SLATE = 0xFF9AA7B2;

        // Face buttons, bottom right, in a thumb arc.
        //
        // What the game really does with each SDL button (checked in the source:
        // InitDefaultControlConfigJoyPad's non-special branch, which is the one a pad with
        // vendor/product 0 gets, and window_sdl2.cpp's button table):
        //   SDL B (right)  = fire
        //   SDL A (bottom) = sprint on foot / accelerate in a vehicle
        //   SDL X (left)   = jump on foot / brake in a vehicle
        //   SDL Y (top)    = enter / exit a vehicle
        //   R1 = lock target / handbrake, L1 = phone / alt fire
        Control run = add("RUN", "GAS", "OK", PAD_A, -1, KeyEvent.KEYCODE_ENTER,
                0f, 0f, 0.098f, SHAPE_SQUIRCLE, ORANGE);
        run.anchored = true;
        run.ax = 0.24f;
        run.ay = 0.27f;
        run.showInMenu = true;

        Control fire = add("FIRE", "FIRE", null, PAD_B, -1, 0,
                0f, 0f, 0.072f, SHAPE_SQUIRCLE, PINK);
        fire.anchored = true;
        fire.ax = 0.21f;
        fire.ay = 0.55f;

        Control jump = add("JUMP", "BRAKE", null, PAD_X, -1, 0,
                0f, 0f, 0.068f, SHAPE_SQUIRCLE, MINT);
        jump.anchored = true;
        jump.ax = 0.50f;
        jump.ay = 0.25f;

        Control enter = add("ENTER", "EXIT", "BACK", PAD_Y, -1, KeyEvent.KEYCODE_ESCAPE,
                0f, 0f, 0.064f, SHAPE_SQUIRCLE, AMBER);
        enter.anchored = true;
        enter.ax = 0.41f;
        enter.ay = 0.49f;
        enter.showInMenu = true;

        // shoulders and triggers at the top corners, where index fingers rest
        add("ALT", "ALT", null, PAD_LEFT_SHOULDER, -1, 0, 0.075f, 0.105f, 0.040f, SHAPE_PILL, ICE);
        add("\u2039 WPN", "LOOK \u2039", null, -1, AXIS_TRIGGER_LEFT, 0, 0.075f, 0.220f, 0.040f, SHAPE_PILL, ICE);
        add("WPN \u203A", "\u203A LOOK", null, -1, AXIS_TRIGGER_RIGHT, 0, 0.925f, 0.220f, 0.040f, SHAPE_PILL, ICE);
        add("AIM", "HAND", null, PAD_RIGHT_SHOULDER, -1, 0, 0.925f, 0.105f, 0.040f, SHAPE_PILL, ICE);

        // camera-change and pause, top centre
        add("CAM", "CAM", null, PAD_BACK, -1, 0, 0.455f, 0.085f, 0.034f, SHAPE_PILL, SLATE);
        Control start = add("", "", "PAUSE", PAD_START, -1, KeyEvent.KEYCODE_ESCAPE, 0.545f, 0.085f,
                0.034f, SHAPE_PILL, SLATE);
        start.showInMenu = true;
        start.alwaysKey = true;
        start.pauseGlyph = true;

        // pressing a stick: L3 ducks / honks, R3 looks behind
        add("DUCK", "HORN", null, PAD_LEFT_STICK, -1, 0, 0.285f, 0.600f, 0.040f, SHAPE_SQUIRCLE, SLATE);
        Control rear = add("REAR", "REAR", null, PAD_RIGHT_STICK, -1, 0, 0f, 0f, 0.040f, SHAPE_SQUIRCLE, SLATE);
        rear.anchored = true;
        rear.ax = 0.80f;
        rear.ay = 0.12f;

        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    }

    private Control add(String foot, String vehicle, String menu, int padButton, int triggerAxis, int menuKey,
                        float nx, float ny, float nr, int shape, int accent) {
        Control control = new Control(foot, vehicle, menu, padButton, triggerAxis, menuKey, nx, ny, nr,
                shape, accent);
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

        for (Control c : controls) {
            if (c.anchored) {
                c.x = w - c.ax * unit * scale;
                c.y = h - c.ay * unit * scale;
                // keep scaled layouts on screen
                c.x = Math.max(c.nr * unit * scale, c.x);
                c.y = Math.max(c.nr * unit * scale, c.y);
            } else {
                c.x = w * c.nx;
                c.y = h * c.ny;
            }
            c.r = unit * c.nr * scale;
        }
    }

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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int a = (int) (opacity * 255f);

        drawMoveStick(canvas, a);

        // a soft ring under the camera finger, so you see the touch is registered
        if (lookPointer != -1 && !frontend) {
            float ringR = Math.min(getWidth(), getHeight()) * 0.07f;
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(null);
            fill.setColor(Color.argb((int) (a * 0.10f), 255, 255, 255));
            canvas.drawCircle(lookTouchX, lookTouchY, ringR, fill);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(density * 1.5f);
            border.setColor(Color.argb((int) (a * 0.35f), 255, 255, 255));
            canvas.drawCircle(lookTouchX, lookTouchY, ringR, border);
        }

        for (Control c : controls) {
            if (!c.visible(inVehicle, frontend))
                continue;
            drawButton(canvas, c, a);
        }

        labelPaint.setTextAlign(Paint.Align.LEFT);
        labelPaint.setTextSize(Math.max(16f, getWidth() * 0.016f));
        labelPaint.setColor(Color.argb((int) (a * 0.40f), 255, 255, 255));
        canvas.drawText(BUILD_TAG, getWidth() * 0.022f, getHeight() * 0.985f, labelPaint);
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    private void drawButton(Canvas canvas, Control c, int a) {
        int ar = Color.red(c.accent), ag = Color.green(c.accent), ab = Color.blue(c.accent);

        // pressed buttons shrink a little and light up in their own colour
        float k = c.pressed ? 0.93f : 1f;
        float r = c.r * k;
        setShapeRect(c, r);
        float corner = c.shape == SHAPE_PILL ? r : r * 0.42f;

        // glass body: lighter on top, darker at the bottom
        int top = c.pressed ? Color.argb((int) (a * 0.85f), ar, ag, ab)
                : Color.argb((int) (a * 0.34f), 255, 255, 255);
        int bottom = c.pressed ? Color.argb((int) (a * 0.55f), ar, ag, ab)
                : Color.argb((int) (a * 0.40f), 12, 14, 20);
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(new LinearGradient(0, rect.top, 0, rect.bottom, top, bottom, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, corner, corner, fill);
        fill.setShader(null);

        // thin accent outline
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(density * 1.5f, r * 0.04f));
        border.setColor(Color.argb((int) (a * (c.pressed ? 1f : 0.85f)), ar, ag, ab));
        canvas.drawRoundRect(rect, corner, corner, border);

        // accent bar at the bottom of squircles, a small "LED"
        if (c.shape == SHAPE_SQUIRCLE) {
            float barHalf = r * 0.28f;
            float barY = c.y + r * 0.66f;
            glyphPaint.setStyle(Paint.Style.STROKE);
            glyphPaint.setStrokeCap(Paint.Cap.ROUND);
            glyphPaint.setStrokeWidth(Math.max(density * 2f, r * 0.07f));
            glyphPaint.setColor(Color.argb(a, ar, ag, ab));
            canvas.drawLine(c.x - barHalf, barY, c.x + barHalf, barY, glyphPaint);
        }

        if (c.pauseGlyph && !frontend) {
            drawPauseGlyph(canvas, c, r, a);
        } else {
            drawLabel(canvas, c, c.label(inVehicle, frontend), r, a);
        }
    }

    private void setShapeRect(Control c, float r) {
        float halfW = c.shape == SHAPE_PILL ? r * 1.45f : r;
        rect.set(c.x - halfW, c.y - r, c.x + halfW, c.y + r);
    }

    private void drawPauseGlyph(Canvas canvas, Control c, float r, int a) {
        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeWidth(Math.max(density * 2.5f, r * 0.20f));
        glyphPaint.setColor(Color.argb(a, 245, 247, 248));
        float h = r * 0.46f;
        float gap = r * 0.30f;
        canvas.drawLine(c.x - gap, c.y - h, c.x - gap, c.y + h, glyphPaint);
        canvas.drawLine(c.x + gap, c.y - h, c.x + gap, c.y + h, glyphPaint);
    }

    private void drawLabel(Canvas canvas, Control c, String label, float r, int a) {
        if (label == null || label.isEmpty())
            return;
        float maxWidth = c.shape == SHAPE_PILL ? r * 2.55f : r * 1.55f;
        float textSize = Math.min(r * (c.shape == SHAPE_PILL ? 0.95f : 0.50f),
                maxWidth / (0.62f * Math.max(1, label.length())));
        textSize = Math.max(r * 0.36f, textSize);
        labelPaint.setTextSize(textSize);
        labelPaint.setColor(Color.argb(a, 245, 247, 248));
        Paint.FontMetrics f = labelPaint.getFontMetrics();
        float cy = c.y - (f.ascent + f.descent) * 0.5f;
        if (c.shape == SHAPE_SQUIRCLE)
            cy -= r * 0.08f;   // leave room for the accent bar
        canvas.drawText(label, c.x, cy, labelPaint);
    }

    private void drawMoveStick(Canvas canvas, int a) {
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(null);
        fill.setColor(Color.argb((int) (a * 0.18f), 255, 255, 255));
        canvas.drawCircle(stickX, stickY, stickRadius, fill);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Math.max(density * 1.5f, stickRadius * 0.035f));
        border.setColor(Color.argb((int) (a * 0.55f), 255, 255, 255));
        canvas.drawCircle(stickX, stickY, stickRadius, border);

        // four small ticks instead of a plain ring
        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeWidth(Math.max(density * 2f, stickRadius * 0.05f));
        glyphPaint.setColor(Color.argb((int) (a * 0.70f), 255, 255, 255));
        float in = stickRadius * 0.74f, out = stickRadius * 0.88f;
        canvas.drawLine(stickX, stickY - in, stickX, stickY - out, glyphPaint);
        canvas.drawLine(stickX, stickY + in, stickX, stickY + out, glyphPaint);
        canvas.drawLine(stickX - in, stickY, stickX - out, stickY, glyphPaint);
        canvas.drawLine(stickX + in, stickY, stickX + out, stickY, glyphPaint);

        float kr = stickRadius * 0.34f;
        fill.setShader(new LinearGradient(0, knobY - kr, 0, knobY + kr,
                Color.argb((int) (a * 0.95f), 255, 255, 255),
                Color.argb((int) (a * 0.55f), 190, 200, 210), Shader.TileMode.CLAMP));
        canvas.drawCircle(knobX, knobY, kr, fill);
        fill.setShader(null);
    }

    // ---- the game's state ------------------------------------------------

    /**
     * Called when the game starts or stops a vehicle and when a menu opens or closes.
     * Labels change with it, and a menu releases everything so a direction held when the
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
                // sent the end of: let it go before this one starts.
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

        // left zone: floating movement stick (also the menu D-pad)
        if (x < getWidth() * MOVE_ZONE) {
            if (stickPointer == -1) {
                stickPointer = id;
                stickX = Math.max(stickRadius * 0.7f,
                        Math.min(x, getWidth() * MOVE_ZONE - stickRadius * 0.3f));
                stickY = Math.max(stickRadius * 0.7f,
                        Math.min(y, getHeight() - stickRadius * 0.7f));
                stickOriginX = stickX;
                stickOriginY = stickY;
                knobX = stickX;
                knobY = stickY;
                for (int d = 0; d < 4; d++)
                    setMenuDirection(d, false);
            }
            return;
        }

        // everything else is the camera: drag to turn it (not behind a menu)
        if (!frontend && lookPointer == -1) {
            lookPointer = id;
            lookLastX = x;
            lookLastY = y;
            lookTouchX = x;
            lookTouchY = y;
            lookAccX = 0f;
            lookAccY = 0f;
            lookOutX = 0f;
            lookOutY = 0f;
            removeCallbacks(lookTick);
            postOnAnimation(lookTick);
        }
    }

    private static float hitDistance(Control c, float x, float y) {
        float dx = x - c.x;
        float dy = y - c.y;
        if (c.shape == SHAPE_PILL) {
            float halfW = c.r * 1.45f;
            return Math.max(Math.abs(dx) / halfW, Math.abs(dy) / c.r);
        }
        return Math.max(Math.abs(dx), Math.abs(dy)) / c.r;
    }

    private void pointerMove(MotionEvent event) {
        for (int i = 0; i < event.getPointerCount(); i++) {
            int id = event.getPointerId(i);
            float x = event.getX(i);
            float y = event.getY(i);
            if (id == stickPointer) {
                updateStick(x, y);
            } else if (id == lookPointer) {
                // touch events may arrive several times per frame: just add up the travel,
                // applyLook() turns it into an axis value once per frame
                lookAccX += x - lookLastX;
                lookAccY += y - lookLastY;
                lookLastX = x;
                lookLastY = y;
                lookTouchX = x;
                lookTouchY = y;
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

    /** A pointer we were tracking vanished without an ACTION_UP: let go of what it held. */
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
        removeCallbacks(lookTick);
        lookAccX = 0f;
        lookAccY = 0f;
        lookOutX = 0f;
        lookOutY = 0f;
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

        if (length < STICK_DEAD) {
            setAxis(AXIS_LEFT_X, 0);
            setAxis(AXIS_LEFT_Y, 0);
            return;
        }
        setAxis(AXIS_LEFT_X, (int) (shownX * 32767f));
        setAxis(AXIS_LEFT_Y, (int) (shownY * 32767f));
    }

    /**
     * Runs once per frame while a finger is on the camera area.
     *
     * A stick turns the camera by RATE, a finger drags by DISTANCE, and a short swipe held as a
     * rate turns the camera hardly at all. So the finger's travel is kept in a "bank": every
     * frame the stick is tilted in proportion to what is in the bank, and the same amount is paid
     * out of it. The camera therefore turns in proportion to how far the finger moved, however
     * fast it moved, and the stick falls back to centre once the bank is empty.
     */
    private void applyLook() {
        float unit = Math.min(getWidth(), getHeight());
        float perFrame = unit * LOOK_PX_PER_FULL_FRAME / Math.max(0.1f, lookSensitivity);
        if (perFrame <= 0f)
            return;
        float maxBank = unit * LOOK_MAX_BANK;
        lookAccX = Math.max(-maxBank, Math.min(maxBank, lookAccX));
        lookAccY = Math.max(-maxBank, Math.min(maxBank, lookAccY));

        float targetX = clamp(lookAccX / perFrame);
        float targetY = clamp(lookAccY / perFrame);
        // pay out what was turned this frame (never more than is in the bank)
        lookAccX -= Math.signum(targetX) * Math.min(Math.abs(lookAccX), Math.abs(targetX) * perFrame);
        lookAccY -= Math.signum(targetY) * Math.min(Math.abs(lookAccY), Math.abs(targetY) * perFrame);
        if (Math.abs(lookAccX) < 0.5f)
            lookAccX = 0f;
        if (Math.abs(lookAccY) < 0.5f)
            lookAccY = 0f;

        if (INVERT_Y)
            targetY = -targetY;

        lookOutX += (targetX - lookOutX) * LOOK_SMOOTHING;
        lookOutY += (targetY - lookOutY) * LOOK_SMOOTHING;

        setAxis(AXIS_RIGHT_X, toAxis(lookOutX));
        setAxis(AXIS_RIGHT_Y, toAxis(lookOutY));
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }

    /** -1..1 to an SDL axis value, lifting real movement above the game's dead zone. */
    private static int toAxis(float v) {
        float m = Math.abs(v);
        if (m < 0.03f)
            return 0;
        m = LOOK_MIN_OUTPUT + (1f - LOOK_MIN_OUTPUT) * m;
        return (int) (Math.signum(v) * m * 32767f);
    }

    private void setAxis(int axis, int value) {
        // only send a change: SDL's event queue and the game's pad code both read these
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
