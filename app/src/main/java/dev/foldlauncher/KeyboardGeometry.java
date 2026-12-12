package dev.foldlauncher;

import android.graphics.Rect;

/** Main-thread-only position of our own visible IME card, shared with launcher windows and pane controls. */
final class KeyboardGeometry {
    private static Rect card;
    private static final java.util.Set<Runnable> listeners = new java.util.HashSet<>();

    static void show(Rect bounds) {
        if (bounds.equals(card)) return;
        card = new Rect(bounds);
        changed();
    }
    static void hide() {
        if (card == null) return;
        card = null;
        changed();
    }
    static boolean visible() { return card != null; }
    static void addListener(Runnable listener) { listeners.add(listener); }
    static void removeListener(Runnable listener) { listeners.remove(listener); }
    private static void changed() {
        for (Runnable listener : java.util.List.copyOf(listeners)) listener.run();
    }

    /** Insets for a window that overlaps our own visible keyboard, in physical display coordinates. */
    static int bottomInset(Rect window) {
        return card!=null && card.left<window.right && card.right>window.left && card.top<window.bottom && card.bottom>window.top
                ? window.bottom-Math.max(window.top,card.top) : 0;
    }

    private KeyboardGeometry() {}
}
