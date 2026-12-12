package dev.foldlauncher;

import android.annotation.SuppressLint;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.util.function.BooleanSupplier;

/** Delays touch clicks until Android can distinguish a single tap from a double tap. */
final class AppTapGesture {
    @SuppressLint("ClickableViewAccessibility") // performClick/performLongClick retain keyboard and accessibility actions.
    static void attach(View view, BooleanSupplier active, Runnable beside) {
        GestureDetector detector = new GestureDetector(view.getContext(), new GestureDetector.SimpleOnGestureListener() {
            private boolean usable() { return view.isAttachedToWindow() && view.isShown() && active.getAsBoolean(); }
            @Override public boolean onDown(MotionEvent event) { view.setPressed(true); return true; }
            @Override public boolean onSingleTapUp(MotionEvent event) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                if (usable()) view.performClick();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent event) {
                if (usable()) beside.run();
                return true;
            }
            @Override public void onLongPress(MotionEvent event) {
                view.setPressed(false);
                if (usable()) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    view.performLongClick();
                }
            }
            @Override public boolean onScroll(MotionEvent first, MotionEvent current, float x, float y) {
                view.setPressed(false);
                return false;
            }
        });
        view.setOnTouchListener((target, event) -> {
            detector.onTouchEvent(event);
            if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL)
                view.setPressed(false);
            return true;
        });
    }

    private AppTapGesture() {}
}
