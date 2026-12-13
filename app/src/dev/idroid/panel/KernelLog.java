// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.util.List;

/**
 * The settings' kernel log: ikernel's own record of the calls it answers.
 *
 * A defect in the guest - a file call answered wrongly, a program that cannot do what it
 * should - is visible only with that record, and the record is a command-line option
 * (`--log`). Asking a user to type it into a file under the app's data directory is asking
 * them to have a computer to hand: these turn it into switches, and the next boot writes the
 * option.
 *
 * Two of them, because they answer different questions. The file calls are the ones that
 * carry a name, and they are small enough to keep for a whole session: a fault that takes a
 * minute to reproduce is still in the log when it happens. Everything is everything ikernel
 * has, at six to eight megabytes a second while iOS starts - ten seconds of a boot - and is
 * the one to turn on when what is wrong is not a file.
 *
 * What is in it is decided here, without Android's types, so that it can be tested on a host:
 * the option means the same at every boot, and a mask chosen by hand in `ikernel.args` is not
 * overridden.
 */
final class KernelLog {
    /** The preference (the settings' "panel" file) of the file-call switch. */
    static final String KEY = "kernel_log";

    /** And of the one that turns on everything. */
    static final String KEY_ALL = "kernel_log_all";

    /** The option the switches add. */
    private static final String OPTION = "--log";

    /** What it is given: the file calls alone, or every kind ikernel has. */
    static final String MASK_FILES = "fs";

    static final String MASK_ALL = "all";

    /**
     * What to add to a boot's command line: the option and its mask for whichever switch is
     * on, and nothing when neither is. Everything wins over the file calls alone, as it
     * includes them. A mask in `ikernel.args` was asked for by hand, which is the user being
     * more specific than a switch can be, and is left alone.
     */
    static String[] forBoot(boolean all, boolean files, List<String> args) {
        if (givenByHand(args)) return new String[0];
        if (all) return new String[] {OPTION, MASK_ALL};
        if (files) return new String[] {OPTION, MASK_FILES};
        return new String[0];
    }

    /**
     * Whether `ikernel.args` already passes the option. Only the option counts, not its mask:
     * a guest program that happens to be started with an argument spelled `trap` says nothing
     * about the kernel's log, and reading it as a mask would quietly turn the switch off.
     */
    static boolean givenByHand(List<String> args) {
        if (args == null) return false;
        for (String a : args) if (a != null && OPTION.equals(a.trim())) return true;
        return false;
    }
}
