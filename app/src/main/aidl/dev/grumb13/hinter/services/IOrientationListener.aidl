package dev.grumb13.hinter.services;

oneway interface IOrientationListener {
    void onOrientation(int displayId, int orientation);
    // Beta4: top activity of the watched display changed (event-driven stack change).
    void onTopActivity(int displayId, String packageName, String activityName);
}
