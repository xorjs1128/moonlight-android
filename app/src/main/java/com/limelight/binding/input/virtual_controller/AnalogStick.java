/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * This is a analog stick on screen element. It is used to get 2-Axis user input.
 */
public class AnalogStick extends VirtualControllerElement {

    /**
     * outer radius size in percent of the ui element
     */
    public static final int SIZE_RADIUS_COMPLETE = 90;
    /**
     * analog stick size in percent of the ui element
     */
    public static final int SIZE_RADIUS_ANALOG_STICK = 90;
    /**
     * dead zone size in percent of the ui element
     */
    public static final int SIZE_RADIUS_DEADZONE = 90;
    /**
     * time frame for a double click
     */
    public final static long timeoutDoubleClick = 350;

    /**
     * touch down time until the deadzone is lifted to allow precise movements with the analog sticks
     */
    public final static long timeoutDeadzone = 150;

    /**
     * Listener interface to update registered observers.
     */
    public interface AnalogStickListener {

        /**
         * onMovement event will be fired on real analog stick movement (outside of the deadzone).
         *
         * @param x horizontal position, value from -1.0 ... 0 .. 1.0
         * @param y vertical position, value from -1.0 ... 0 .. 1.0
         */
        void onMovement(float x, float y);

        /**
         * onClick event will be fired on click on the analog stick
         */
        void onClick();

        /**
         * onDoubleClick event will be fired on a double click in a short time frame on the analog
         * stick.
         */
        void onDoubleClick();

        /**
         * onRevoke event will be fired on unpress of the analog stick.
         */
        void onRevoke();
    }

    /**
     * Movement states of the analog sick.
     */
    private enum STICK_STATE {
        NO_MOVEMENT,
        MOVED_IN_DEAD_ZONE,
        MOVED_ACTIVE
    }

    /**
     * Click type states.
     */
    private enum CLICK_STATE {
        SINGLE,
        DOUBLE
    }

    /**
     * configuration if the analog stick should be displayed as circle or square
     */
    private boolean circle_stick = true; // TODO: implement square sick for simulations

    /**
     * outer radius, this size will be automatically updated on resize
     */
    private float radius_complete = 0;
    /**
     * analog stick radius, this size will be automatically updated on resize
     */
    private float radius_analog_stick = 0;
    /**
     * dead zone radius, this size will be automatically updated on resize
     */
    private float radius_dead_zone = 0;

    /**
     * horizontal position in relation to the center of the element
     */
    private float relative_x = 0;
    /**
     * vertical position in relation to the center of the element
     */
    private float relative_y = 0;


    private double movement_radius = 0;
    private double movement_angle = 0;

    private float position_stick_x = 0;
    private float position_stick_y = 0;

    /**
     * How this stick reports touch input.
     */
    public enum StickMode {
        /** Classic stick: fixed base graphic, drawn at all times. */
        FIXED,
        /**
         * Invisible stick (never drawn, even while held). The point where the finger first
         * touches down inside the element becomes the stick's center for the duration of
         * that touch; the center does not recenter while dragging, only on the next
         * touch-down. Mimics the "floating" virtual joystick style used by apps like
         * Droideck.
         */
        FLOATING,
        /**
         * Invisible, relative/mouse-like input: each touch move reports a deflection
         * proportional to the finger's movement since the previous event rather than its
         * distance from an anchor point, and the output decays back to zero shortly after
         * the finger stops moving (even while still held down). Feels like dragging a
         * finger on a trackpad.
         */
        TRACKPAD
    }

    private StickMode stickMode = StickMode.FIXED;

    /**
     * Active center/anchor of the stick, in element-local coordinates. Equal to the
     * element's own center in FIXED mode. In FLOATING mode it is set to the touch-down
     * point once per touch. In TRACKPAD mode it is continuously updated to the previous
     * touch point, so relative_x/relative_y below always hold the delta since the last
     * event instead of the distance from a fixed anchor.
     */
    private float center_x = 0;
    private float center_y = 0;

    /** Previous touch point in TRACKPAD mode, used to measure the delta for each new event. */
    private float trackpad_last_x = 0;
    private float trackpad_last_y = 0;

    /** Event time (ms) of the previous TRACKPAD touch sample, to turn each delta into a speed. */
    private long trackpad_last_event_time = 0;

    /** Multiplies the computed finger speed in TRACKPAD mode before it is clamped. */
    private static final float TRACKPAD_SENSITIVITY = 1.5f;

    /**
     * In TRACKPAD mode, the finger SPEED (dp/second, converted to px/second via screen
     * density) that counts as a full stick deflection.
     *
     * This used to be a travel DISTANCE instead (a fraction of screen size), normalizing each
     * touch event's raw pixel delta directly. That looked reasonable on paper but was wrong in
     * practice: Android delivers touch samples every ~8-16ms regardless of how fast the finger
     * is actually moving, so even a hard, fast "yank" only moves a handful of pixels within any
     * single delivered event - the fast motion shows up as many small per-event deltas in quick
     * succession, not as one single large one. Normalizing that tiny per-sample distance against
     * a (comparatively huge) full-screen-fraction distance meant the output stayed near-zero no
     * matter how hard the finger was dragged - exactly the "0.9 on the fixed stick, barely 0.05
     * on the trackpad stick even at max effort" symptom this fixes.
     *
     * Dividing each event's delta by the elapsed time since the previous one converts it into a
     * speed instead, which is independent of how the touch samples happen to be batched/paced -
     * a fast flick delivered as many tiny high-frequency samples now reports the same speed as
     * the same flick delivered as one or two larger samples.
     */
    private static final float TRACKPAD_FULL_DEFLECTION_DP_PER_SECOND = 1000f;

    /** How long to wait after the last move event before snapping TRACKPAD output to zero. */
    private static final long TRACKPAD_RECENTER_DELAY_MS = 80;

    private final Runnable trackpadRecenterRunnable = new Runnable() {
        @Override
        public void run() {
            // Finger stopped moving (but may still be down): decay the output to zero so
            // the stick doesn't report a "stuck" deflection between move events.
            if (stickMode == StickMode.TRACKPAD && isPressed()) {
                movement_radius = 0;
                movement_angle = 0;
                updatePosition(System.currentTimeMillis());
                // No invalidate() here: TRACKPAD sticks are never drawn, so there's
                // nothing for a redraw to show.
            }
        }
    };

    private final Paint paint = new Paint();

    private STICK_STATE stick_state = STICK_STATE.NO_MOVEMENT;
    private CLICK_STATE click_state = CLICK_STATE.SINGLE;

    private List<AnalogStickListener> listeners = new ArrayList<>();
    private long timeLastClick = 0;

    private static double getMovementRadius(float x, float y) {
        return Math.sqrt(x * x + y * y);
    }

    private static double getAngle(float way_x, float way_y) {
        // prevent divisions by zero for corner cases
        if (way_x == 0) {
            return way_y < 0 ? Math.PI : 0;
        } else if (way_y == 0) {
            if (way_x > 0) {
                return Math.PI * 3 / 2;
            } else if (way_x < 0) {
                return Math.PI * 1 / 2;
            }
        }
        // return correct calculated angle for each quadrant
        if (way_x > 0) {
            if (way_y < 0) {
                // first quadrant
                return 3 * Math.PI / 2 + Math.atan((double) (-way_y / way_x));
            } else {
                // second quadrant
                return Math.PI + Math.atan((double) (way_x / way_y));
            }
        } else {
            if (way_y > 0) {
                // third quadrant
                return Math.PI / 2 + Math.atan((double) (way_y / -way_x));
            } else {
                // fourth quadrant
                return 0 + Math.atan((double) (-way_x / -way_y));
            }
        }
    }

    public AnalogStick(VirtualController controller, Context context, int elementId) {
        super(controller, context, elementId);
        // reset stick position
        position_stick_x = getWidth() / 2;
        position_stick_y = getHeight() / 2;
        center_x = getWidth() / 2;
        center_y = getHeight() / 2;
    }

    public void addAnalogStickListener(AnalogStickListener listener) {
        listeners.add(listener);
    }

    /**
     * Sets how this stick reports touch input. See {@link StickMode} for details.
     */
    public void setStickMode(StickMode stickMode) {
        this.stickMode = stickMode;
    }

    /**
     * The magnitude that counts as a full stick deflection, in whatever unit {@code
     * movement_radius} is currently expressed in. For FIXED/FLOATING this is the element's own
     * drawable travel range in px (its size IS the physical throw of the stick). For TRACKPAD,
     * movement_radius instead holds a finger SPEED (px/second - see
     * {@link #TRACKPAD_FULL_DEFLECTION_DP_PER_SECOND}), independent of the element's own size,
     * since that mode's hit area is unrelated to how sensitive it should feel.
     */
    private float getFullDeflectionRadius() {
        if (stickMode == StickMode.TRACKPAD) {
            float density = getResources().getDisplayMetrics().density;
            return TRACKPAD_FULL_DEFLECTION_DP_PER_SECOND * density;
        }
        return radius_complete - radius_analog_stick;
    }

    private void notifyOnMovement(float x, float y) {
        _DBG("movement x: " + x + " movement y: " + y);
        // notify listeners
        for (AnalogStickListener listener : listeners) {
            listener.onMovement(x, y);
        }
    }

    private void notifyOnClick() {
        _DBG("click");
        // notify listeners
        for (AnalogStickListener listener : listeners) {
            listener.onClick();
        }
    }

    private void notifyOnDoubleClick() {
        _DBG("double click");
        // notify listeners
        for (AnalogStickListener listener : listeners) {
            listener.onDoubleClick();
        }
    }

    private void notifyOnRevoke() {
        _DBG("revoke");
        // notify listeners
        for (AnalogStickListener listener : listeners) {
            listener.onRevoke();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        // calculate new radius sizes depending
        radius_complete = getPercent(getCorrectWidth() / 2, 100) - 2 * getDefaultStrokeWidth();
        radius_dead_zone = getPercent(getCorrectWidth() / 2, 30);
        radius_analog_stick = getPercent(getCorrectWidth() / 2, 20);

        // reset the default (fixed) center whenever the element is resized/repositioned
        center_x = getWidth() / 2;
        center_y = getHeight() / 2;

        super.onSizeChanged(w, h, oldw, oldh);
    }

    @Override
    protected void onElementDraw(Canvas canvas) {
        // set transparent background
        canvas.drawColor(Color.TRANSPARENT);

        if (stickMode != StickMode.FIXED) {
            // Floating/trackpad mode: draw nothing at all, including while held.
            return;
        }

        paint.setAntiAlias(true);

        boolean moved = stick_state == STICK_STATE.MOVED_IN_DEAD_ZONE || stick_state == STICK_STATE.MOVED_ACTIVE;
        boolean activeLook = isPressed() && click_state != CLICK_STATE.SINGLE;

        // Base pad: a faint frosted-glass disc instead of a bare outline, so the whole
        // movement range reads as one surface rather than two disconnected rings.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(activeLook ? getPressedFillColor() : getDefaultFillColor());
        canvas.drawCircle(center_x, center_y, radius_complete, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(getDefaultStrokeWidth());
        paint.setColor(activeLook ? pressedColor : getDefaultColor());
        canvas.drawCircle(center_x, center_y, radius_complete, paint);

        // Dead zone: a thin, subtle ring so it reads as a reference line, not a second button.
        paint.setStrokeWidth(getDefaultStrokeWidth() / 2f);
        paint.setColor(getDefaultColor() & 0x80FFFFFF);
        canvas.drawCircle(center_x, center_y, radius_dead_zone, paint);

        // The thumb cap: a solid filled knob (not another hollow ring) so it's obvious at a
        // glance where the stick currently sits, with a soft shadow for a little depth.
        float knobX = moved ? position_stick_x : center_x;
        float knobY = moved ? position_stick_y : center_y;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(moved ? pressedColor : getDefaultColor());
        paint.setShadowLayer(radius_analog_stick * 0.3f, 0, radius_analog_stick * 0.12f, 0x66000000);
        canvas.drawCircle(knobX, knobY, radius_analog_stick, paint);
        paint.clearShadowLayer();

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(getDefaultStrokeWidth() / 2f);
        paint.setColor(0x80FFFFFF);
        canvas.drawCircle(knobX, knobY, radius_analog_stick, paint);
    }

    private void updatePosition(long eventTime) {
        // get 100% way
        float complete = getFullDeflectionRadius();

        // calculate relative way
        float correlated_y = (float) (Math.sin(Math.PI / 2 - movement_angle) * (movement_radius));
        float correlated_x = (float) (Math.cos(Math.PI / 2 - movement_angle) * (movement_radius));

        // update positions
        position_stick_x = center_x - correlated_x;
        position_stick_y = center_y - correlated_y;

        if (stickMode == StickMode.TRACKPAD) {
            // The dead-zone/"hold still for a bit to unlock precision" model below is built
            // for a stick with a persistent anchor, where movement_radius is the cumulative
            // distance from touch-down. TRACKPAD mode re-anchors to the previous touch point
            // on every move event instead, so movement_radius here is just that single
            // event's delta - almost always smaller than the dead zone. Gating on it (and on
            // a 150ms hold timer that makes no sense for a continuously-moving delta tracker)
            // was suppressing the first ~150ms of every drag, and sometimes effectively all
            // of a short one. Every move in this mode is real, intentional input - report it
            // immediately.
            stick_state = STICK_STATE.MOVED_ACTIVE;
        } else {
            // Stay active even if we're back in the deadzone because we know the user is actively
            // giving analog stick input and we don't want to snap back into the deadzone.
            // We also release the deadzone if the user keeps the stick pressed for a bit to allow
            // them to make precise movements.
            stick_state = (stick_state == STICK_STATE.MOVED_ACTIVE ||
                    eventTime - timeLastClick > timeoutDeadzone ||
                    movement_radius > radius_dead_zone) ?
                    STICK_STATE.MOVED_ACTIVE : STICK_STATE.MOVED_IN_DEAD_ZONE;
        }

        //  trigger move event if state active
        if (stick_state == STICK_STATE.MOVED_ACTIVE) {
            notifyOnMovement(-correlated_x / complete, correlated_y / complete);
        }
    }

    @Override
    public boolean onElementTouchEvent(MotionEvent event) {
        // save last click state
        CLICK_STATE lastClickState = click_state;

        if (stickMode != StickMode.FIXED && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            // Anchor the (invisible) stick's center at the touch-down point. In FLOATING
            // mode the center then stays fixed for the rest of this touch - it is only
            // re-chosen on the next touch-down, never while dragging. In TRACKPAD mode it
            // is immediately superseded on the first move event below.
            center_x = event.getX();
            center_y = event.getY();
            trackpad_last_event_time = event.getEventTime();
            removeCallbacks(trackpadRecenterRunnable);
        }

        if (stickMode == StickMode.TRACKPAD && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            // Re-anchor to the previous touch point before measuring, so what we measure
            // below is the delta since the last event rather than distance from touch-down.
            // A held-but-stationary finger then reports no new deflection.
            center_x = trackpad_last_x;
            center_y = trackpad_last_y;
        }

        // get absolute way for each axis
        relative_x = -(center_x - event.getX());
        relative_y = -(center_y - event.getY());

        if (stickMode == StickMode.TRACKPAD) {
            // Convert this event's raw pixel delta into a speed (px/second) by dividing by the
            // elapsed time since the previous sample, instead of using the raw delta directly.
            // Touch samples arrive every ~8-16ms regardless of finger speed, so the raw
            // per-event delta for even a hard, fast flick is small - dividing by time is what
            // actually lets "faster" register as "bigger," independent of how finely the
            // platform happens to be sampling.
            float rawDeltaX = relative_x;
            float rawDeltaY = relative_y;
            long eventTime = event.getActionMasked() == MotionEvent.ACTION_DOWN ?
                    trackpad_last_event_time : event.getEventTime();
            long dtMs = Math.max(1, eventTime - trackpad_last_event_time);
            relative_x = (relative_x * 1000f / dtMs) * TRACKPAD_SENSITIVITY;
            relative_y = (relative_y * 1000f / dtMs) * TRACKPAD_SENSITIVITY;

            trackpad_last_x = event.getX();
            trackpad_last_y = event.getY();
            trackpad_last_event_time = event.getEventTime();

            // TEMPORARY diagnostic: show the raw numbers behind the final ratio so we can see
            // exactly which term is responsible if the output is still too small - the raw
            // per-event pixel delta, the elapsed time between samples, the derived speed, and
            // the full-deflection threshold it's being compared against.
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float speedX = relative_x / TRACKPAD_SENSITIVITY;
                float threshold = getFullDeflectionRadius();
                virtualController.debugTrackpadInfo(String.format(java.util.Locale.US,
                        "dt=%dms dx=%.1f dy=%.1f spdX=%.0f thr=%.0f dens=%.2f",
                        dtMs, rawDeltaX, rawDeltaY, speedX, threshold,
                        getResources().getDisplayMetrics().density));
            }

            // ACTION_DOWN already cleared this callback above; avoid scanning/clearing the
            // Handler queue a second time for the same event.
            if (event.getActionMasked() != MotionEvent.ACTION_DOWN) {
                removeCallbacks(trackpadRecenterRunnable);
            }
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                postDelayed(trackpadRecenterRunnable, TRACKPAD_RECENTER_DELAY_MS);
            }
        }

        // get radius and angel of movement from center
        movement_radius = getMovementRadius(relative_x, relative_y);
        movement_angle = getAngle(relative_x, relative_y);

        // pass touch event to parent if out of outer circle
        //
        // In floating/trackpad mode there is no fixed circle to be "outside" of - any touch
        // landing inside this element's bounds is a valid place to anchor the stick - so this
        // check only applies to the classic fixed-center stick.
        if (stickMode == StickMode.FIXED && movement_radius > radius_complete && !isPressed())
            return false;

        // chop radius if out of outer circle or near the edge
        float fullDeflectionRadius = getFullDeflectionRadius();
        if (movement_radius > fullDeflectionRadius) {
            movement_radius = fullDeflectionRadius;
        }

        // handle event depending on action
        switch (event.getActionMasked()) {
            // down event (touch event)
            case MotionEvent.ACTION_DOWN: {
                // set to dead zoned, will be corrected in update position if necessary
                stick_state = STICK_STATE.MOVED_IN_DEAD_ZONE;
                // check for double click
                if (lastClickState == CLICK_STATE.SINGLE &&
                        event.getEventTime() - timeLastClick <= timeoutDoubleClick) {
                    click_state = CLICK_STATE.DOUBLE;
                    notifyOnDoubleClick();
                } else {
                    click_state = CLICK_STATE.SINGLE;
                    notifyOnClick();
                }
                // reset last click timestamp
                timeLastClick = event.getEventTime();
                // set item pressed and update
                setPressed(true);
                break;
            }
            // up event (revoke touch)
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP: {
                setPressed(false);
                removeCallbacks(trackpadRecenterRunnable);
                break;
            }
        }

        if (isPressed()) {
            // when is pressed calculate new positions (will trigger movement if necessary)
            updatePosition(event.getEventTime());
        } else {
            stick_state = STICK_STATE.NO_MOVEMENT;
            notifyOnRevoke();

            // not longer pressed reset analog stick
            notifyOnMovement(0, 0);
        }

        // Refresh the view, but only when something is actually visible to redraw.
        // onElementDraw() is a no-op for FLOATING/TRACKPAD sticks (they're never drawn,
        // even while held), so invalidating on every ACTION_MOVE while dragging one would
        // just schedule a draw pass that paints nothing - wasted work on the hottest path
        // this element has.
        if (stickMode == StickMode.FIXED) {
            invalidate();
        }
        // accept the touch event
        return true;
    }
}
