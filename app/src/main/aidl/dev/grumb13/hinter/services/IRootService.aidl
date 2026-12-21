package dev.grumb13.hinter.services;

import dev.grumb13.hinter.services.IOrientationListener;

interface IRootService {
    String executeCommand(String cmd);
    String launchAppOnDisplay(String packageName, int displayId);
    String grantPermissions(in List<String> perms);
    String exitTasks(String packageName);
    String dispatchKey(int keyCode, int action, int displayID, int metaState);
    String dispatch(in MotionEvent event, int displayID);
    int createVirtualDisplay(String name, int width, int height, int dpi, in Surface surface);
    void resizeVirtualDisplay(int displayId, int width, int height, int dpi);
    void updateVirtualDisplaySurface(int displayId, in Surface surface);
    void destroyVirtualDisplay(int displayId);
    String getTopAppOnDisplay(int displayId);

    // Releases every virtual display this root process still holds - orphans
    // left by a previous app process (crash/force-stop). Returns how many.
    int destroyAllVirtualDisplays();

    // Sends an app's task to the back of the main display (hidden in the app
    // list, still running) without bringing it to the foreground.
    String moveTaskToBack(String packageName);

    // Releases the app's virtual display and parks the app in the background
    // of the main screen the moment Android has moved it there (Android puts
    // it in front when its display goes away).
    String moveToMainScreenInBackground(String packageName, int displayId);

    // Diagnosis: one compact line per window on the display (name, type,
    // frame, visible), to see what draws over a bubble app.
    String describeDisplayWindows(int displayId);

    // Like dispatch, but says whether Android took the event ("ok"/"failed");
    // with waitForResult Android first finds the window it goes to.
    String dispatchChecked(in MotionEvent event, int displayID, boolean waitForResult);

    // Moves the app from its bubble display to the FRONT of the main screen the
    // way Recents does (startActivityFromRecents), then releases the emptied
    // display. The answer starts with "DONE " only when the display was
    // released; otherwise nothing was released and the caller runs its old path.
    String moveToMainScreenInFront(String packageName, int displayId);

    // Lab6: a fresh picture of the app while it is in front of the main screen
    // (the picture Recents shows), as "buffer" (HardwareBuffer, missing when
    // none) and "log" (what happened). Used as the cover while it moves into
    // the bubble. Changes nothing on the screen.
    Bundle snapshotOfFront(String packageName);

    // Lab 8b: releases a display an app has just LEFT (anti-sleep moves it to
    // a new display) in DESTROY mode, the way the full-screen path does, so
    // Android's display-disconnect handling cannot pull the app away from its
    // new display. Falls back to the plain release when something other than a
    // launcher is still on it. The answer starts with "DONE " when the display
    // was released and "KEEP " when it was kept so nothing on it is closed.
    String releaseEmptyDisplay(int displayId);

    // v1.5.7: terminates stale sibling `:rootsvc` processes from older APK
    // versions so Android's DisplayManagerService releases their orphaned
    // virtual displays immediately. Returns an empty string when none exist.
    String cleanupStaleRootProcesses();

    // 1.6.2 (review E8): like updateVirtualDisplaySurface, but answers whether
    // this process still holds the display. False: nothing was re-pointed and
    // the surface was released.
    boolean updateVirtualDisplaySurfaceChecked(int displayId, in Surface surface);

    // 1.6.2 (review F2): the app registers a token from its own process. When
    // that process dies and no new client registers within a grace period, this
    // process undoes what the app left behind: it releases the wake locks and
    // removes the 30 fps caps it set (tracked from executeCommand), and releases
    // every virtual display without DESTROY mode, so their apps move to the main
    // screen instead of closing. Returns what the previous such cleanup did
    // ("" when none ran since the last registration).
    String registerClient(IBinder token);

    // 1.6.5 (78): hides the bars Android shows for a moment on a display
    // (IWindowManager.hideTransientBars; needs STATUS_BAR, which the shell has).
    // Android's power-key "panic" gesture shows them on EVERY display, and only
    // the main screen hides them again. Does nothing when none show. "ok" or "Error: ...".
    String hideTransientBars(int displayId);

    // Beta3: reports orientation requests of the task on displayId without
    // polling. True when the watch is active; a null listener removes the
    // watch for displayId. A task on another display never reaches the callback.
    boolean watchOrientation(int displayId, IOrientationListener listener);

    // One snapshot after a move timeout. -1 for unknown, neither or both.
    int rehomeTaskDisplay(String packageName, int oldId, int newId);
}