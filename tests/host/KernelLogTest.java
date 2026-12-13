// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Host test of KernelLog: what the settings' debug switch adds to a boot's command line. */
public final class KernelLogTest {
    private static int failures;

    private static void check(boolean ok, String what) {
        if (!ok) {
            System.err.println("FAIL " + what);
            ++failures;
        }
    }

    public static void main(String[] args) {
        List<String> none = Collections.emptyList();

        // Off is off: a boot says what it always said.
        check(KernelLog.forBoot(false, false, none).length == 0, "both off adds nothing");

        // Either switch adds the option and its mask, in that order, as ikernel's own parser
        // reads them.
        String[] all = KernelLog.forBoot(true, false, none);
        check(all.length == 2, "everything adds two arguments");
        check("--log".equals(all[0]) && "all".equals(all[1]), "everything adds --log all");
        String[] files = KernelLog.forBoot(false, true, none);
        check(files.length == 2 && "fs".equals(files[1]), "the file calls add --log fs");

        // Everything includes the file calls, so it is the one the command line names when
        // both are on, and only one --log is ever added.
        String[] both = KernelLog.forBoot(true, true, none);
        check(both.length == 2 && "all".equals(both[1]), "everything wins over the file calls");

        // The option chosen by hand in ikernel.args is not overridden by a switch.
        check(!KernelLog.givenByHand(none), "nothing given by hand");
        check(KernelLog.givenByHand(Arrays.asList("--log", "path")), "given by hand: --log path");
        check(KernelLog.givenByHand(Arrays.asList("  --log  ")), "given by hand, padded");
        check(!KernelLog.givenByHand(Arrays.asList("--panel-port", "1")), "another option is not the log");
        check(KernelLog.forBoot(true, false, Arrays.asList("--log", "path")).length == 0,
                "hand-chosen mask wins");
        check(KernelLog.forBoot(true, false, Arrays.asList("  --log  ")).length == 0,
                "hand-chosen mask, padded");

        // Only the option counts: a guest program started with an argument spelled "fs" - or
        // any other option's value - says nothing about the kernel's log.
        check(!KernelLog.givenByHand(Arrays.asList("fs")), "a bare fs is not the option");
        check(!KernelLog.givenByHand(Arrays.asList("--guest-env", "fs")), "a value is not the option");
        check(KernelLog.forBoot(false, true, Arrays.asList("fs")).length == 2,
                "a bare fs does not turn it off");
        check(KernelLog.forBoot(true, false, Arrays.asList("--guest-env", "A=1")).length == 2,
                "other options do not count");

        if (failures != 0) {
            System.err.println("KernelLogTest: " + failures + " failed");
            System.exit(1);
        }
        System.out.println("KernelLogTest: all ok");
    }
}
