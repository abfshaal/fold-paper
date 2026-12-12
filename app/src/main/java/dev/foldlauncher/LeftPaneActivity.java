package dev.foldlauncher;

/** A regular home surface with a task identity separate from the other pane. */
public final class LeftPaneActivity extends PaneHomeActivity {
    @Override int side() { return 0; }
}
