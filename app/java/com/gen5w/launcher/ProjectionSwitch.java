package com.gen5w.launcher;

import com.gen5w.launcher.ipc.ProjectionState;
import com.gen5w.launcher.ipc.SwitcherClient;

/** UI thread only. Ignore stale replies after the dialog closes. */
final class ProjectionSwitch {
    interface Listener {
        void changed(String notice);
    }

    private final Listener listener;
    private int generation;
    private boolean busy;
    private ProjectionState state;

    ProjectionSwitch(Listener listener) {
        this.listener = listener;
    }

    void reset() {
        generation++;
        busy = false;
        state = null;
    }

    String label() {
        return busy ? "\u2026" : state == null ? "\u2014" : state.label();
    }

    String driver() {
        return state == null ? "" : state.driver;
    }

    boolean ready() {
        return !busy && state != null;
    }

    boolean busy() {
        return busy;
    }

    void refresh() {
        if (!busy) send(null);
    }

    void toggle() {
        if (!busy) send(state); // A tap without a verified state only refreshes.
    }

    private void send(final ProjectionState before) {
        final int ticket = ++generation;
        busy = true;
        listener.changed("");
        SwitcherClient.projectionWidthAsync(
                before == null ? "read" : before.toggleRequest(),
                new SwitcherClient.SimpleCallback() {
                    @Override
                    public void onResult(boolean ok, String message) {
                        if (ticket != generation) return;
                        busy = false;
                        state = ok ? ProjectionState.parse(message) : null;
                        if (state == null || (before != null && !before.matchesResult(state))) {
                            state = null;
                            listener.changed(!ok && message != null && !message.trim().isEmpty()
                                    ? message : "Unable to verify. Refresh to check.");
                        } else {
                            listener.changed(before == null ? ""
                                    : "Full Screen " + state.label()
                                            + " for Android Auto and CarPlay. Reconnect your phone.");
                        }
                    }
                });
    }
}
