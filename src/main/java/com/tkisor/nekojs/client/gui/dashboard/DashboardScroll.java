package com.tkisor.nekojs.client.gui.dashboard;

/** Retains the requested offset across reflow; a temporary wider view must not erase it. */
public final class DashboardScroll {
    private double requested;
    public int offset(int contentHeight, int viewportHeight) {
        return (int) Math.min(requested, Math.max(0, contentHeight - viewportHeight));
    }
    public void move(double delta, int contentHeight, int viewportHeight) {
        int maximum = Math.max(0, contentHeight - viewportHeight);
        requested = Math.clamp(Math.min(requested, maximum) + delta, 0, maximum);
    }
    public void to(double offset) { requested = Math.max(0, offset); }
}
