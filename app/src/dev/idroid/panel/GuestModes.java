// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;

/**
 * The modes of the files this app writes into the guest's root. Android's umask is 0077, so
 * mkdirs() makes a folder 0700 and a written file 0600, while ikernel answers access() from
 * the guest's own owner and mode (kernel/bsd.cpp, access_guest): a path under /System belongs
 * to root and keeps the host's mode (kernel/darwin.cpp, apply_guest_mode), so every other
 * user of the guest - backboardd, SpringBoard, cameracaptured - was refused the driver bundle
 * it has to load. Nothing here needs Android: it is java.io.File's own two calls.
 */
final class GuestModes {
    private GuestModes() {}

    /** A file of the guest's that any of its users may read and run. */
    static void share(File f) {
        f.setReadable(true, false);
        f.setExecutable(true, false);
    }

    /** A folder on the way to one: readable and enterable by any of them. */
    static void shareDir(File f) {
        f.setReadable(true, false);
        f.setExecutable(true, false);
    }

    /**
     * `f` and every folder between it and `stop`, the two included: mkdirs() makes all of the
     * missing ones 0700 at once, and a folder no other user may enter hides everything under
     * it however open the files themselves are. Nothing above `f` is touched where `stop` is
     * not one of its folders, so a caller that named the wrong root cannot open the machine.
     */
    static void sharePath(File f, File stop) {
        if (!under(f, stop)) {
            shareDir(f);
            return;
        }
        for (File p = f; p != null; p = p.getParentFile()) {
            shareDir(p);
            if (p.equals(stop)) break;
        }
    }

    /** Whether `stop` is `f` or one of its folders. */
    private static boolean under(File f, File stop) {
        if (stop == null) return false;
        for (File p = f; p != null; p = p.getParentFile()) if (p.equals(stop)) return true;
        return false;
    }
}
