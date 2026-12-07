/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.LimeLog;
import com.limelight.R;
import com.limelight.binding.input.ControllerHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class VirtualController {
    public static class ControllerInputContext {
        public short inputMap = 0x0000;
        public byte leftTrigger = 0x00;
        public byte rightTrigger = 0x00;
        public short rightStickX = 0x0000;
        public short rightStickY = 0x0000;
        public short leftStickX = 0x0000;
        public short leftStickY = 0x0000;
    }

    public enum ControllerMode {
        Active,
        MoveButtons,
        ResizeButtons
    }

    private static final boolean _PRINT_DEBUG_INFORMATION = false;

    private final ControllerHandler controllerHandler;
    private final Context context;
    private final Handler handler;

    private final Runnable delayedRetransmitRunnable = new Runnable() {
        @Override
        public void run() {
            sendControllerInputContextInternal();
        }
    };

    private FrameLayout frame_layout = null;

    ControllerMode currentMode = ControllerMode.Active;
    ControllerInputContext inputContext = new ControllerInputContext();

    private Button buttonConfigure = null;

    // TEMPORARY diagnostic overlay for the trackpad-stick-not-recognized investigation.
    // Shows the live client-side stick values on screen so we can tell whether the OSC is
    // actually producing non-zero output (a host/game-side issue) or not (a client bug).
    // Safe to remove once that's confirmed either way.
    private static final boolean DEBUG_SHOW_STICK_VALUES = true;
    private TextView debugStickText = null;
    private TextView debugTrackpadText = null;

    private List<VirtualControllerElement> elements = new ArrayList<>();

    // --- Linked A/B/X/Y face-button group editing ---
    //
    // When enabled, dragging any one of the face buttons in Move/Resize mode moves or
    // resizes the whole group together (as a rigid cross/diamond shape) instead of just
    // that one button, so position and relative size never drift out of sync between them.
    private boolean groupFaceButtons = true;
    private List<VirtualControllerElement> faceButtonGroup = new ArrayList<>();

    // Snapshot of the group's layout at the start of the current move/resize gesture, so
    // every move event recomputes the whole group from a fixed reference instead of
    // compounding rounding error onto the previous event's result.
    private final Map<VirtualControllerElement, int[]> groupGestureSnapshot = new HashMap<>();
    private float groupGestureCenterX, groupGestureCenterY;
    private float groupGestureStartTouchX, groupGestureStartTouchY;
    private double groupGestureStartDistance;

    public VirtualController(final ControllerHandler controllerHandler, FrameLayout layout, final Context context) {
        this.controllerHandler = controllerHandler;
        this.frame_layout = layout;
        this.context = context;
        this.handler = new Handler(Looper.getMainLooper());

        buttonConfigure = new Button(context);
        buttonConfigure.setAlpha(0.25f);
        buttonConfigure.setFocusable(false);
        buttonConfigure.setBackgroundResource(R.drawable.ic_settings);
        buttonConfigure.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String message;

                if (currentMode == ControllerMode.Active){
                    currentMode = ControllerMode.MoveButtons;
                    message = "Entering configuration mode (Move buttons)";
                } else if (currentMode == ControllerMode.MoveButtons) {
                    currentMode = ControllerMode.ResizeButtons;
                    message = "Entering configuration mode (Resize buttons)";
                } else {
                    currentMode = ControllerMode.Active;
                    VirtualControllerConfigurationLoader.saveProfile(VirtualController.this, context);
                    message = "Exiting configuration mode";
                }

                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();

                buttonConfigure.invalidate();

                for (VirtualControllerElement element : elements) {
                    element.invalidate();
                }
            }
        });

        if (DEBUG_SHOW_STICK_VALUES) {
            debugStickText = new TextView(context);
            debugStickText.setTextColor(Color.YELLOW);
            debugStickText.setTextSize(14);
            debugStickText.setBackgroundColor(0xAA000000);
            debugStickText.setPadding(12, 6, 12, 6);
            debugStickText.setText("RS: 0, 0");
            FrameLayout.LayoutParams debugParams = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            debugParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            debugParams.topMargin = 60;
            frame_layout.addView(debugStickText, debugParams);
            debugStickText.bringToFront();

            debugTrackpadText = new TextView(context);
            debugTrackpadText.setTextColor(Color.CYAN);
            debugTrackpadText.setTextSize(12);
            debugTrackpadText.setBackgroundColor(0xAA000000);
            debugTrackpadText.setPadding(12, 6, 12, 6);
            debugTrackpadText.setText("");
            FrameLayout.LayoutParams debugParams2 = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            debugParams2.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            debugParams2.topMargin = 100;
            frame_layout.addView(debugTrackpadText, debugParams2);
            debugTrackpadText.bringToFront();
        }
    }

    Handler getHandler() {
        return handler;
    }

    public void hide() {
        for (VirtualControllerElement element : elements) {
            element.setVisibility(View.INVISIBLE);
        }

        buttonConfigure.setVisibility(View.INVISIBLE);
    }

    public void show() {
        for (VirtualControllerElement element : elements) {
            element.setVisibility(View.VISIBLE);
        }

        buttonConfigure.setVisibility(View.VISIBLE);
    }

    public void removeElements() {
        for (VirtualControllerElement element : elements) {
            frame_layout.removeView(element);
        }
        elements.clear();
        faceButtonGroup.clear();
        groupGestureSnapshot.clear();

        frame_layout.removeView(buttonConfigure);
    }

    public void setGroupFaceButtons(boolean enabled) {
        this.groupFaceButtons = enabled;
    }

    public void setFaceButtonGroup(List<VirtualControllerElement> group) {
        this.faceButtonGroup = group;
    }

    /**
     * Whether a move/resize drag starting on this element should be treated as a group
     * gesture (i.e. it's one of the linked A/B/X/Y buttons and grouping is enabled).
     */
    boolean isGroupEditTarget(VirtualControllerElement element) {
        return groupFaceButtons && faceButtonGroup.size() > 1 && faceButtonGroup.contains(element);
    }

    /**
     * Called on ACTION_DOWN for a group member: snapshots every member's current layout and
     * the touch point, as the fixed reference for the rest of this gesture.
     */
    void beginGroupGesture(VirtualControllerElement pressedElement, float touchLocalX, float touchLocalY) {
        groupGestureSnapshot.clear();

        float sumCenterX = 0, sumCenterY = 0;
        for (VirtualControllerElement member : faceButtonGroup) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) member.getLayoutParams();
            groupGestureSnapshot.put(member, new int[]{lp.leftMargin, lp.topMargin, lp.width, lp.height});
            sumCenterX += lp.leftMargin + lp.width / 2f;
            sumCenterY += lp.topMargin + lp.height / 2f;
        }
        groupGestureCenterX = sumCenterX / faceButtonGroup.size();
        groupGestureCenterY = sumCenterY / faceButtonGroup.size();

        groupGestureStartTouchX = pressedElement.getX() + touchLocalX;
        groupGestureStartTouchY = pressedElement.getY() + touchLocalY;
        groupGestureStartDistance = Math.max(1.0,
                distance(groupGestureStartTouchX, groupGestureStartTouchY, groupGestureCenterX, groupGestureCenterY));
    }

    /** Translates every group member by the same amount, keeping the cross shape rigid. */
    void applyGroupMove(VirtualControllerElement pressedElement, float touchLocalX, float touchLocalY) {
        float currentTouchX = pressedElement.getX() + touchLocalX;
        float currentTouchY = pressedElement.getY() + touchLocalY;
        float dx = currentTouchX - groupGestureStartTouchX;
        float dy = currentTouchY - groupGestureStartTouchY;

        for (VirtualControllerElement member : faceButtonGroup) {
            int[] snap = groupGestureSnapshot.get(member);
            if (snap == null) {
                continue;
            }

            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) member.getLayoutParams();
            lp.leftMargin = Math.max(0, Math.round(snap[0] + dx));
            lp.topMargin = Math.max(0, Math.round(snap[1] + dy));
            lp.rightMargin = 0;
            lp.bottomMargin = 0;
            member.requestLayout();
        }
    }

    /**
     * Scales every group member (size and distance from the group's center) by the same
     * factor, derived from how far the dragged button has moved from the group's center
     * relative to where it started. This always preserves the group's proportions - only
     * its overall size changes.
     */
    void applyGroupResize(VirtualControllerElement pressedElement, float touchLocalX, float touchLocalY) {
        float currentTouchX = pressedElement.getX() + touchLocalX;
        float currentTouchY = pressedElement.getY() + touchLocalY;
        double currentDistance = distance(currentTouchX, currentTouchY, groupGestureCenterX, groupGestureCenterY);

        // Clamp so one drag can't collapse the group to nothing or blow it up off-screen.
        double scale = Math.max(0.3, Math.min(currentDistance / groupGestureStartDistance, 4.0));

        for (VirtualControllerElement member : faceButtonGroup) {
            int[] snap = groupGestureSnapshot.get(member);
            if (snap == null) {
                continue;
            }

            int newWidth = (int) Math.max(20, Math.round(snap[2] * scale));
            int newHeight = (int) Math.max(20, Math.round(snap[3] * scale));

            double origCenterX = snap[0] + snap[2] / 2.0;
            double origCenterY = snap[1] + snap[3] / 2.0;
            double newCenterX = groupGestureCenterX + (origCenterX - groupGestureCenterX) * scale;
            double newCenterY = groupGestureCenterY + (origCenterY - groupGestureCenterY) * scale;

            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) member.getLayoutParams();
            lp.leftMargin = Math.max(0, (int) Math.round(newCenterX - newWidth / 2.0));
            lp.topMargin = Math.max(0, (int) Math.round(newCenterY - newHeight / 2.0));
            lp.width = newWidth;
            lp.height = newHeight;
            lp.rightMargin = 0;
            lp.bottomMargin = 0;
            member.requestLayout();
        }
    }

    private static double distance(double x1, double y1, double x2, double y2) {
        double dx = x1 - x2, dy = y1 - y2;
        return Math.sqrt(dx * dx + dy * dy);
    }

    public void setOpacity(int opacity) {
        for (VirtualControllerElement element : elements) {
            element.setOpacity(opacity);
        }
    }


    public void addElement(VirtualControllerElement element, int x, int y, int width, int height) {
        elements.add(element);
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(width, height);
        layoutParams.setMargins(x, y, 0, 0);

        frame_layout.addView(element, layoutParams);
    }

    public List<VirtualControllerElement> getElements() {
        return elements;
    }

    private static final void _DBG(String text) {
        if (_PRINT_DEBUG_INFORMATION) {
            LimeLog.info("VirtualController: " + text);
        }
    }

    public void refreshLayout() {
        removeElements();

        DisplayMetrics screen = context.getResources().getDisplayMetrics();

        int buttonSize = (int)(screen.heightPixels*0.06f);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(buttonSize, buttonSize);
        params.leftMargin = 15;
        params.topMargin = 15;
        frame_layout.addView(buttonConfigure, params);

        // Start with the default layout
        VirtualControllerConfigurationLoader.createDefaultLayout(this, context);

        // Apply user preferences onto the default layout
        VirtualControllerConfigurationLoader.loadFromPreferences(this, context);

        if (DEBUG_SHOW_STICK_VALUES && debugStickText != null) {
            debugStickText.bringToFront();
        }
        if (DEBUG_SHOW_STICK_VALUES && debugTrackpadText != null) {
            debugTrackpadText.bringToFront();
        }
    }

    /** TEMPORARY diagnostic hook - see DEBUG_SHOW_STICK_VALUES above. */
    public void debugTrackpadInfo(String info) {
        if (DEBUG_SHOW_STICK_VALUES && debugTrackpadText != null) {
            debugTrackpadText.setText(info);
        }
    }

    public ControllerMode getControllerMode() {
        return currentMode;
    }

    public ControllerInputContext getControllerInputContext() {
        return inputContext;
    }

    private void sendControllerInputContextInternal() {
        _DBG("INPUT_MAP + " + inputContext.inputMap);
        _DBG("LEFT_TRIGGER " + inputContext.leftTrigger);
        _DBG("RIGHT_TRIGGER " + inputContext.rightTrigger);
        _DBG("LEFT STICK X: " + inputContext.leftStickX + " Y: " + inputContext.leftStickY);
        _DBG("RIGHT STICK X: " + inputContext.rightStickX + " Y: " + inputContext.rightStickY);

        if (DEBUG_SHOW_STICK_VALUES && debugStickText != null) {
            debugStickText.setText(
                    "LS: " + inputContext.leftStickX + ", " + inputContext.leftStickY +
                    "  RS: " + inputContext.rightStickX + ", " + inputContext.rightStickY);
        }

        if (controllerHandler != null) {
            controllerHandler.reportOscState(
                    inputContext.inputMap,
                    inputContext.leftStickX,
                    inputContext.leftStickY,
                    inputContext.rightStickX,
                    inputContext.rightStickY,
                    inputContext.leftTrigger,
                    inputContext.rightTrigger
            );
        }
    }

    void sendControllerInputContext() {
        // Cancel retransmissions of prior gamepad inputs
        handler.removeCallbacks(delayedRetransmitRunnable);

        sendControllerInputContextInternal();

        // HACK: GFE sometimes discards gamepad packets when they are received
        // very shortly after another. This can be critical if an axis zeroing packet
        // is lost and causes an analog stick to get stuck. To avoid this, we retransmit
        // the gamepad state a few times unless another input event happens before then.
        handler.postDelayed(delayedRetransmitRunnable, 25);
        handler.postDelayed(delayedRetransmitRunnable, 50);
        handler.postDelayed(delayedRetransmitRunnable, 75);
    }
}
