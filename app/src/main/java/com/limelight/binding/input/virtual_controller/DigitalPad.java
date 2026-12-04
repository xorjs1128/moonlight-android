/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;

import java.util.ArrayList;
import java.util.List;

public class DigitalPad extends VirtualControllerElement {
    public final static int DIGITAL_PAD_DIRECTION_NO_DIRECTION = 0;
    int direction = DIGITAL_PAD_DIRECTION_NO_DIRECTION;
    public final static int DIGITAL_PAD_DIRECTION_LEFT = 1;
    public final static int DIGITAL_PAD_DIRECTION_UP = 2;
    public final static int DIGITAL_PAD_DIRECTION_RIGHT = 4;
    public final static int DIGITAL_PAD_DIRECTION_DOWN = 8;
    List<DigitalPadListener> listeners = new ArrayList<>();

    private static final int DPAD_MARGIN = 5;

    private final Paint paint = new Paint();
    private final Path crossPath = new Path();
    private final Path hBarPath = new Path();
    private final Path vBarPath = new Path();
    private final RectF rect = new RectF();

    public DigitalPad(VirtualController controller, Context context) {
        super(controller, context, EID_DPAD);
    }

    public void addDigitalPadListener(DigitalPadListener listener) {
        listeners.add(listener);
    }

    @Override
    protected void onElementDraw(Canvas canvas) {
        // set transparent background
        canvas.drawColor(Color.TRANSPARENT);

        paint.setAntiAlias(true);

        float strokeWidth = getDefaultStrokeWidth();
        float margin = strokeWidth + DPAD_MARGIN;
        float cornerRadius = getPercent(Math.min(getWidth(), getHeight()), 12);

        // Build one solid cross/plus shape (a union of a horizontal and a vertical rounded
        // bar) instead of four separate rectangle outlines stitched together with diagonal
        // corner lines - that always left visible seams and gaps at the joints.
        hBarPath.reset();
        rect.set(margin, getPercent(getHeight(), 33), getWidth() - margin, getPercent(getHeight(), 66));
        hBarPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW);

        vBarPath.reset();
        rect.set(getPercent(getWidth(), 33), margin, getPercent(getWidth(), 66), getHeight() - margin);
        vBarPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW);

        crossPath.reset();
        crossPath.op(hBarPath, vBarPath, Path.Op.UNION);

        // Base pad: frosted-glass fill + a single crisp outline around the whole cross.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(getDefaultFillColor());
        canvas.drawPath(crossPath, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        paint.setColor(getDefaultColor());
        canvas.drawPath(crossPath, paint);

        if (direction != DIGITAL_PAD_DIRECTION_NO_DIRECTION) {
            // Highlight only the pressed arm(s), clipped to the cross so the highlight
            // never pokes outside the rounded outline.
            canvas.save();
            canvas.clipPath(crossPath);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(pressedColor);

            if ((direction & DIGITAL_PAD_DIRECTION_LEFT) > 0) {
                canvas.drawRect(0, getPercent(getHeight(), 33), getPercent(getWidth(), 50), getPercent(getHeight(), 66), paint);
            }
            if ((direction & DIGITAL_PAD_DIRECTION_RIGHT) > 0) {
                canvas.drawRect(getPercent(getWidth(), 50), getPercent(getHeight(), 33), getWidth(), getPercent(getHeight(), 66), paint);
            }
            if ((direction & DIGITAL_PAD_DIRECTION_UP) > 0) {
                canvas.drawRect(getPercent(getWidth(), 33), 0, getPercent(getWidth(), 66), getPercent(getHeight(), 50), paint);
            }
            if ((direction & DIGITAL_PAD_DIRECTION_DOWN) > 0) {
                canvas.drawRect(getPercent(getWidth(), 33), getPercent(getHeight(), 50), getPercent(getWidth(), 66), getHeight(), paint);
            }

            canvas.restore();
        }
    }

    private void newDirectionCallback(int direction) {
        _DBG("direction: " + direction);

        // notify listeners
        for (DigitalPadListener listener : listeners) {
            listener.onDirectionChange(direction);
        }
    }

    @Override
    public boolean onElementTouchEvent(MotionEvent event) {
        // get masked (not specific to a pointer) action
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                direction = 0;

                if (event.getX() < getPercent(getWidth(), 33)) {
                    direction |= DIGITAL_PAD_DIRECTION_LEFT;
                }
                if (event.getX() > getPercent(getWidth(), 66)) {
                    direction |= DIGITAL_PAD_DIRECTION_RIGHT;
                }
                if (event.getY() > getPercent(getHeight(), 66)) {
                    direction |= DIGITAL_PAD_DIRECTION_DOWN;
                }
                if (event.getY() < getPercent(getHeight(), 33)) {
                    direction |= DIGITAL_PAD_DIRECTION_UP;
                }
                newDirectionCallback(direction);
                invalidate();

                return true;
            }
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP: {
                direction = 0;
                newDirectionCallback(direction);
                invalidate();

                return true;
            }
            default: {
            }
        }

        return true;
    }

    public interface DigitalPadListener {
        void onDirectionChange(int direction);
    }
}
