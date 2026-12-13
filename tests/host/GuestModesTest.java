// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

/**
 * Host test of GuestModes (app/src/dev/idroid/panel/GuestModes.java): the files this app
 * writes into the guest's root are made 0600 and its folders 0700 by Android's umask 0077, and
 * ikernel answers the guest's access() from the guest's owner and mode, so a file left that way
 * is one no other user of the guest may read. share and shareDir widen it without widening what
 * the app itself needs. No Android: plain java.io.File on a temporary folder.
 *   scripts/test-host.sh
 */
public final class GuestModesTest {
    private static int failures;

    private static void check(boolean ok, String what) {
        if (!ok) {
            System.err.println("FAIL " + what);
            ++failures;
        } else {
            System.out.println("ok " + what);
        }
    }

    private static Set<PosixFilePermission> mode(File f) throws IOException {
        return Files.getPosixFilePermissions(f.toPath());
    }

    private static boolean readable(Set<PosixFilePermission> m) {
        return m.contains(PosixFilePermission.OTHERS_READ);
    }

    private static boolean enterable(Set<PosixFilePermission> m) {
        return m.contains(PosixFilePermission.OTHERS_EXECUTE);
    }

    /** What mkdirs() leaves a folder under umask 0077, whatever the test runner's own is. */
    private static void narrow(File f, String what) throws IOException {
        Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rwx------"));
        check(!enterable(mode(f)), what);
    }

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("guestmodes",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxrwxrwx")))
                .toFile();
        try {
            // The driver bundle: a folder mkdirs() made, a file the app wrote into it.
            File bundle = new File(base, "System/Library/Extensions/reims-graphics.bundle");
            check(bundle.mkdirs(), "the bundle's folders are made");
            narrow(bundle, "mkdirs() leaves a folder 0700: no other user of the guest enters it");
            File driver = new File(bundle, "reims-graphics");
            try (FileOutputStream out = new FileOutputStream(driver)) {
                out.write(new byte[] {1, 2, 3});
            }
            Files.setPosixFilePermissions(driver.toPath(), PosixFilePermissions.fromString("rw-------"));
            check(!readable(mode(driver)), "a file written by the app is 0600: no other user reads it");

            GuestModes.shareDir(bundle);
            check(enterable(mode(bundle)), "shareDir lets another user of the guest enter the folder");
            check(readable(mode(bundle)), "shareDir lets it list the folder");
            check(mode(bundle).contains(PosixFilePermission.OWNER_WRITE), "the app still writes it");

            GuestModes.share(driver);
            check(readable(mode(driver)), "share lets another user of the guest read the file");
            check(enterable(mode(driver)), "share lets it run the file");
            check(mode(driver).contains(PosixFilePermission.OWNER_WRITE), "the app still writes the file");

            // mkdirs() makes every missing folder on the way 0700, not only the last one, and
            // one no other user may enter hides everything under it however open they are.
            File deep = new File(base, "root/private/var/mobile/Media");
            check(deep.mkdirs(), "a deep tree is made");
            narrow(deep, "its deepest folder is 0700");
            File onTheWay = new File(base, "root/private");
            narrow(onTheWay, "and so is one on the way");
            GuestModes.sharePath(deep, new File(base, "root"));
            check(enterable(mode(deep)), "sharePath opens the folder it was given");
            check(enterable(mode(onTheWay)), "sharePath opens the folders on the way");

            // A root that is not on the way: the folder it was given, and nothing above it.
            File apart = new File(base, "apart/deeper");
            check(apart.mkdirs(), "a second tree is made");
            narrow(apart, "its folder is 0700");
            File above = apart.getParentFile();
            narrow(above, "and so is the one above it");
            GuestModes.sharePath(apart, deep);
            check(enterable(mode(apart)), "sharePath still opens the folder it was given");
            check(!enterable(mode(above)), "but stops where its root does, and opens nothing above it");

            // A file of the user's own, one the app never wrote: share() keeps every bit it had.
            File own = new File(base, "own");
            try (FileOutputStream out = new FileOutputStream(own)) {
                out.write(new byte[] {4});
            }
            Files.setPosixFilePermissions(own.toPath(), PosixFilePermissions.fromString("rw-r-----"));
            GuestModes.share(own);
            check(mode(own).contains(PosixFilePermission.GROUP_READ), "a bit already there is kept");
        } finally {
            delete(base);
        }
        if (failures != 0) {
            System.err.println("guestmodestest: " + failures + " failed");
            System.exit(1);
        }
        System.out.println("guestmodestest: all ok");
    }

    private static void delete(File f) {
        File[] all = f.listFiles();
        if (all != null) for (File c : all) delete(c);
        f.delete();
    }
}
