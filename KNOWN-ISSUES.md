# Known issues

Read this before reporting. Please don't open a new issue for what is listed here; if you have
something new about one, add it with your logs to the issue named.

## First boot stuck (v0.1)

On v0.1, a boot that stays on the Apple logo or "Starting iOS for the first time" has three known
causes, all fixed in [v0.2](https://github.com/tiann/iDroid/releases/tag/v0.2):

- on Adreno GPUs, backboardd aborted with `Metal failed to build render pipeline` (`luma_boost_lph`,
  which needs `VK_EXT_attachment_feedback_loop_layout`): #2;
- the first boot of a new system waited for a daemon v0.1 had removed: #43;
- iconservicesagent crashed, so the Home Screen had no icons: #6.

**Uninstall v0.1 first**, then install the latest release and let it download and prepare the
firmware again: a system v0.1 prepared does not get the fixes.

## Fixed in v0.5

Seen on v0.4 and fixed in [v0.5](https://github.com/tiann/iDroid/releases/tag/v0.5), which installs
over it and keeps the iOS system; these need no new issue:

- **Safari's page stays black or white, or freezes after its first frame**, while Safari's own bar
  still answers: `com.apple.WebKit.GPU` aborted on a `TwoPlaneBlend` pipeline the GPU host refused
  (#113, #294). #152 draws those blends in the shader.
- **The boot stays on the Apple logo**, every Control widget trapping: #342, fixed by #356.
- **The screen freezes a second after the Home Screen shows** on the Adreno 740, with the phone
  getting hot: #367, fixed by #396.
- **No sound from music, videos or ringtones**: #491.
- **An IPA whose `Info.plist` is an XML property list is refused** as having no bundle identifier:
  #208, fixed by #336.
- **Flutter apps open to a black screen**: #341.

The rest of what v0.5 fixed and brought (haptics, the motion sensors, Home from Android's Back) is
in [its notes](https://github.com/tiann/iDroid/releases/tag/v0.5).

Still open in v0.5 and on `main`:

- **iOS shows Wi-Fi off and no cellular service.** iOS reaches the Internet through Android's
  connection whatever these show (#96): try a page in Safari. iOS has no cellular modem; showing
  Android's Wi-Fi in iOS is #235.
- **No network in some apps, or in all of iOS**: #210.
- **Photos draws a photo black at full size** (its thumbnail draws): #193.
- **A large Unity game (星布谷地, `PetitPlanet`) opens, shows its notice and logs in, then cannot
  download its data.** Its download is libcurl's `getaddrinfo()`, which #210 breaks; the game's own
  `Player.log` says `error=No Internet Connection` for its first API call, and the JIGUANG SDK it
  ships repeats `DNS request failed`. Login itself works because it goes through Network.framework.
  While the game is up its UI runs at about 10 fps (the completion wait, #671), and `audiomxd`
  asserts `waveform is not loaded` when the game asks for its audio.
- **Android's navigation gestures get in the way of iOS's** swipe up from the bottom and its
  swipes down from the top: #87. For the Home Screen, v0.5 takes a Back gesture from the right
  edge of the screen, or the Back button. A swipe an iOS app takes from the right edge itself
  (Safari's forward) does not reach it for that.

## iOS's Files app: Recents empty, some apps' share sheet blank, compression failing

The firmware's `fileproviderd` reaches the file system through calls `ikernel` answers. Several
of them were missing — `copyfile`, `delete`, `exchangedata`, `listxattr` (which always answered
"no attributes"), the kqueue filter a file's changes arrive on (`EVFILT_VNODE`, registered and
never firing), and a `getattrlist` that refused a request naming any attribute it did not know —
and a file provider that gets errors from those has nothing to list: Files' **Recents** and
**Recently Deleted** come up empty, a share sheet that lists files is blank, and a compression
is refused. They are implemented now, from reading the code paths: a `listxattr` that reports the
firmware's own attributes, a `copyfile` that copies bytes and metadata, a `delete`, an
`exchangedata`, a vnode watch over the host's `inotify`, and a `getattrlist` that answers what it
knows. **Not yet confirmed on a device**: expect these to fix the three symptoms, and report with
logs where one still shows.

Two deviations from XNU, both without an equivalent in Linux:

- **`exchangedata(2)`** — where the file system cannot exchange two directory entries
  (`renameat2`'s `RENAME_EXCHANGE`), the files' contents trade places instead: a process that
  already has one of them open keeps what it opened, where XNU's would see the other file.
- **`getattrlist(2)`** — an attribute this kernel does not answer is dropped and the rest of
  the request is answered, where XNU refuses the whole list. A caller asking only for one of
  those gets a result without it rather than `EINVAL`.

Still unimplemented: `searchfs(2)`, `ENOSYS` (it is what Spotlight's indexer asks for).
`getdirentriesattr(2)`, the bulk listing that came before `getattrlistbulk`, is answered now.

### The second round: what the device's log could not say

A log bundle from the phone (`idroid-logs-*.zip`) showed the three symptoms as **errors**, not
empty lists: Files says the content is unavailable (an unknown error), a delete reports **-43**,
a compression says **no such file or directory**. It could not say which call failed: ikernel logs
nothing by default (`--log` was never set), the app's logcat holds only its own process, and the
firmware's own `os_log` output does not reach it. So this round fixes what the code shows and
makes the next log name the failure:

- **`/var`, `/tmp`, `/etc` did not exist.** A device's root has them as links into `/private`
  (firmware installs them); `tools/fwprep` never made them, and `ikernel` sets the guest's
  `HOME=/var/root` and `TMPDIR=/tmp/`. Every operation that stages a file first (`ditto` for a
  compression, a delete to `/var/mobile/.Trash`, a share sheet's copy, Quick Look) then fails
  with `ENOENT` before it starts. `fwprep data` makes them now, and the app makes them at every
  boot (`GuestFiles.dataDirs`) for a Data volume prepared by an older build.
- **`-43` is `EPROTONOSUPPORT`, and only `socket(2)`/`socketpair(2)` returned it.** Darwin's socket
  type carries `SOCK_CLOEXEC`/`SOCK_NONBLOCK` in its high bits and XNU masks them off; ikernel
  passed the whole word to Linux, whose `socketpair(2)` rejects it, so `open_socket`'s
  `type != SOCK_STREAM` test failed the call. The Files app's XPC transport is exactly such a
  pair, so every file operation over it was refused. The type is masked now.
- **Files' own daemons were pruned.** `fileproviderd`, `filecoordinationd` and `quicklookd` had
  their eager launch removed (they are asked for by Mach service at the moment a list opens, and
  a launchd that must start them then answers too late), and `searchd`,
  `corespotlightservice`, `spotlight.IndexAgent` and `spotlightknowledged` were removed
  outright - the index Recents reads is theirs. All are back; `launchdPruneVersion` is bumped so
  an existing root is rewritten.
- **The Files app's provider directories were missing** (`Mobile Documents`, the local file
  provider's storage, `Containers/Data`): a provider whose root directory is absent answers
  "content unavailable" rather than an empty list.
- **`fsgetpath(2)` answered `ENOENT`** for any inode not in a 16-entry table of shared-cache
  files, though callers ask it about files they have just listed. The inodes getattrlist reports
  are remembered now, and a miss walks the volume for the id.
- **Failures are recorded.** Every BSD call that returns an error is written to ikernel's log,
  at most three times per program, call and errno, whatever `--log` says, and
  `LogShare`/`SettingsActivity`'s "share the logs" sends `SIGPWR` (30) first, which makes ikernel
  write a table of them by program and errno. A report of a failure from now on carries its
  cause.

### The third round: the identity of a file

A second log bundle (with the failure table in it) named the call behind most of the symptoms:
**`fsgetpath(2)` answered `ENOENT` 1312 times**, 1176 of them in Files. That call is how
Foundation turns a file object id back into a path - the step before a rename, a copy, a delete,
a compress, and before a preview. Every miss reaches the user as `-43` ("the file could not be
found"), which is why a file that is plainly in the list cannot be deleted, and why a compress
says "no such file or directory" about its own source. Four faults fed it:

- **Only the object that asked for `ATTR_CMN_FULLPATH` was remembered.** A directory listing
  packs a hundred entries per `getattrlist` call without asking for a full path, so nearly every
  id it returned was unknown, and each later lookup walked the volume instead (next item).
  Every object whose attributes are packed is remembered now, `getattrlist` and
  `getattrlistbulk` alike.
- **The table was one process's own.** The ids in a list are packed by `fileproviderd` and named
  by Files, so a per-process table left the second process to walk the volume for every id. The
  table lives in the shared arena now (`init_ino_cache`, made before the first fork): 2048
  entries of 512-byte paths, an object's own path kept apart from a listing's hint, behind 64
  striped locks, with a 512-slot process-local fallback.
- **The walk gave up at 4096 objects**, which Files' own trees exceed, and it refused ids whose
  fsid was not one of the guest's mounts - but `stat(2)` reported the raw host device number
  there while `getattrlist` and `fsgetpath` use the guest's fsid, so the two ids of one file did
  not match. `stat` (`do_stat`, `fstat`, and the disk-node paths) reports the guest device
  number everywhere now, and the walk is kept to the volume the fsid names: the AppGroup and
  Data/Application containers first (2048 entries each), then the rest of it with 4096.
- **A miss now logs the id, the volume and the program** (under `--log missing`), so the next
  bundle names what still goes unresolved instead of only counting it.

Also in this round: Spotlight's indexers (`searchd`, `corespotlightservice`,
`spotlight.IndexAgent`) are out of the pruned list - the index behind Recents and Files' search
is theirs, and a provider with no index answers "content unavailable" rather than an empty
list.

### The fourth round: the permission a decompression was refused

Compression works on the phone and decompression failed as **a permission error**, and the
Files app had become slow to open a folder. Both are in the code:

- **`setxattr` passed the host's `EPERM` on.** Linux keeps `user.*` attributes on a regular
  file and a directory only, and refuses them on a symbolic link, a FIFO, a socket and a device
  node; XNU keeps them on a link as readily as on a file. An archive restored into the guest
  holds all of those, so restoring its metadata failed where the bytes had already gone in -
  the decompression's permission error. A refusal of that kind answers as a file system without
  extended attributes does now (nothing to remove, `ENOATTR` to read, the set is done), and a
  refusal by a file that could have kept the attribute is still the caller's. The same for
  `removexattr` and `listxattr`, and `XATTR_CREATE`/`XATTR_REPLACE` are passed on in the
  host's numbering, so a create over an existing name is `EEXIST`.
- **`access(2)` answered from the host's user.** One host user is every guest user, so the
  host's answer was the owner's answer whatever the caller was: a program running as one of the
  system's users was told it could write another's file and the call that followed was refused.
  It is answered from the guest's owner and mode now, and the superuser's execute right is
  XNU's (anything for a folder, and a file only if it is executable at all).
- **The host's umask narrowed what a guest asked for.** A file created `0644` came out `0600`
  and a folder `0755` came out `0700`, which a caller that reads the mode back - `ditto`,
  before it copies a tree - sees as its own request refused. Creating calls record the mode they
  were asked for (`open`, `mkdir`, `mkfifo`, and a copy's own entries), and an unpacked tree's
  folders keep the mode the archive gave them instead of the one the host needed to write into
  them.
- **A folder of 16k entries was slow to open.** The table from an object id to its path was a
  ring of 8192 entries behind one shared futex, read twice per lookup and written once per
  packed entry of a listing; `getattrlistbulk` took that lock once per entry. The table is in
  shared memory now: 2048 slots, an object's own path kept apart from a listing's hint, behind
  64 striped locks, with a 512-slot process-local fallback.
- **`kFail` and `kFs` were one bit**, so `--log fail` alone wrote the whole file-call log;
  and `log_fail` scanned up to all 512 of its slots of shared memory per failed call, which a
  provider failing one call in a loop pays on every one. The bit is its own and the slot is
  found by hash. `--log all` names every kind at once.
- **`Recently Deleted` is still "content unavailable", and the `.Trash` is not why.** The
  folder it lists (`Library/FileProvider/File Provider Storage/.Trash`) has always been there,
  and a delete moves the entry into it: the writing side works. What fails is the reading side -
  the provider's enumeration of that folder yields no item, and a provider that cannot list its
  trash shows "content unavailable" rather than an empty list. Not diagnosed yet. `searchfs`
  (225) is the one file call still answered `ENOSYS`; the `*_extended` forms that were (the
  fifth round, below) are answered now. `getdirentriesattr` (222), also once `ENOSYS`, is
  answered as XNU's `getattrlist` contract packs it: one group per entry, its own length in
  front, and 1 from the call once the last entry of the folder has been returned. Another
  candidate is left: the attributes a CoreSpotlight/DesktopServices `getattrlistbulk` asks for
  are packed, but `ATTR_CMN_GEN_COUNT` and `ATTR_CMN_DOCUMENT_ID` come back 0, and a caller that
  needs a non-zero document id would see the same. A failing call's line now carries the path it
  was given as well as its name, in every boot and without `--log`, so the next collection says
  which names the provider was refused - and the boot also says at its top which log kinds were
  on, where a log with none looked like a boot in which no file call failed.
- **Decompression now reports `100078`,** which is not a Darwin errno (those stop at 106) and
  not a POSIX one: it is a framework error the Files app's ArchiveService returns, and the
  domain string beside it is what names it. Until it is decoded, what the kernel can say is the
  call underneath it - which `--log fail` and `--log fs` now record.

**Tested on a device**: vivo X300 Pro (Android 16, API 36) - compression works, decompression of a
single file works, anything with a folder in it still fails.

**Not confirmed on a device**: the rest of this round - the permission, umask, `access`, listing
and log changes above - was not run on the phone these were reported from.

### The fifth round: the folder a decompression could not make

The log of the boot that reported both faults is the first kept by failing call rather than by
kind, so it holds the answer of every call that failed and the program it failed in, exactly in
its counts while the lines are at most three per (program, call, errno). It named three faults
in the code, none of them in the GPU:

- **`mkdir_extended` (292) was answered `ENOSYS`, and a folder in an archive needs it.** XNU's
  `syscalls.master` lists it beside `mkdir` as `mkdir_extended(path, mode, attrlist *, acl *,
  extended_state *)`: `mkdir(2)` with the initial attributes and the ACL the new folder is to
  carry. ikernel had no case for it, so it reached the dispatcher's `default` and came back
  `ENOSYS` - never a legitimate answer for a call the guest makes. ArchiveService asked for it,
  then made the same folder with `mkdir` (136), which answered `EEXIST` (17): that fallback is
  why an archive of one file unpacks and one with a folder in it does not. It is `mkdir(2)`'s
  answer now, the attributes and the ACL not acted on, as `open_extended` and
  `chmod_extended` already did not act on theirs.
- **Every other `*_extended` form had no case either**, and each was `ENOSYS` where a guest
  asked for it: `umask_extended` (278), `stat_extended` (279), `lstat_extended` (280),
  `fstat_extended` (281), `fchmod_extended` (283) and `mkfifo_extended` (291). Each answers as
  its plain form does now, and each of the ones that takes a path is named in the `--log fs`
  table, so a failing one prints the name it was given. `open_extended` (277) was the only one
  of the ten answered before this.
- **`unlink` of a directory answered `EISDIR` (21).** Linux's `unlink(2)` refuses a directory
  with `EISDIR`; XNU's answers `EPERM`, and a caller that means to remove the folder is sent on
  by `EPERM` to `rmdir`, where `EISDIR` reads as a fault. ArchiveService, unpacking over a
  folder that was already there, was given `EISDIR` twice and stopped there. `unlink` and
  `unlinkat` without `AT_REMOVEDIR` answer `EPERM` for a directory now.

What the same log says about **Recently Deleted** is a lead and not a diagnosis: the provider's
program (fileproviderd) failed `getattrlist` (220) with `ENOTDIR` (20) eight times, and
`stat64` (338) with `ENOTDIR` 148 times in SpringBoard. `ENOTDIR` is what a lookup answers when
a component of the path is not a folder, so either the provider asked beneath something that is
not one, or the folder it walks is not the one it thinks. The paths are not in this log: it was
kept by (program, call, errno) alone, which named no name. The next collection has them without
being asked for - the failure line carries the path of a file call now, `--log fs` or not - and
the paths of the `ENOTDIR` failures are what the diagnosis stands on.

**Tested on a device**: no - this round is read out of the log of the boot that reported the two
faults, and the calls are answered from XNU's own table. What the device has to say about them
is the next report.

### Recently Deleted: what the newest log does and does not say

The `.Trash` lead stands, and this boot adds nothing to it: no line of it names `Trash`. What
it does say is where the provider got to - `fileproviderd` opening the AppGroup container and
`mkdirat("File Provider Storage")` answering `EEXIST`, so the folder it lists is there and it
is the one the app writes into. The delete itself is unrecorded in this boot because no entry
was deleted in it. **What is needed is a log of a boot in which an item is deleted and the
`Recently Deleted` tab is then opened**: the failure lines carry the paths now, so the
`getattrlist`/`openat` the listing is refused will name the folder it looked under.

## Moving files between Android and iOS

iOS's root is the app's `files/root`, so no protocol is needed to move a file across: one
program writes to both. Three ways to do it:

- **Settings → Files between Android and iOS** (`TransferActivity`): a file manager over the
  iOS tree that opens at **the guest's root**, the whole of iOS at the paths iOS itself uses, so
  that a path names the same file in both systems. (It used to open inside
  `/private/var/mobile/Media`, which showed that one folder's files and nothing else, so the two
  trees looked unrelated.) Its menu jumps to "My iPhone" (that shared folder, which Photos also
  reads) or back to the top. It has a back button, the path as breadcrumbs, a per-entry menu
  (open, copy to Android, delete), hidden files behind an option, and the two directions of a
  copy at the bottom ("Send here" takes any Android file into the folder shown; "Copy all to
  Android" takes the folder's files, a folder's own included, into Android's `Download/iDroid`).
- **The system's file picker**: the app offers iOS as a storage volume (`IosFilesProvider`, a
  `DocumentsProvider`), so any app's open/save dialog, and Android's own Files app, can read a
  file from iOS or save one into it.
- **By hand**: `adb push` into `/data/data/dev.idroid.panel/files/root/private/var/mobile/Media`
  (`run-as dev.idroid.panel` on a debug build).

A file written from Android has no owner attribute (only `ikernel` writes those, for the
guest's own calls), so iOS sees it as owned by the host user the app's uid maps to. Files are
made readable and writable for everyone for that reason (0666, 0777 for a directory).

## How long it takes

On the test phone (Adreno 840), preparing the firmware takes about two minutes after the download,
and the first boot reaches the Home Screen in about 40 seconds; later boots take under a minute. A
first boot still short of the Home Screen after several minutes is stuck, not loading: report it
with the logs.

## What a device needs

The first-run guide checks these; a device with a red item cannot run iDroid for now, and needs
no issue.

| Requirement | Notes |
| --- | --- |
| LSE atomics | Older cores such as Cortex-A73/A53 (the Snapdragon 685's) lack them and **will not be supported**: iOS has about a million of these instructions, and doing them in software would make it too slow (#17). |
| Linux 5.13 or later, or a 5.10 kernel with the PAC key-control prctl backported (e.g. Android 5.10 GKI). Linux 4.19+ where the processor has no PAuth | Only a system update from the maker can bring a newer kernel; an app cannot (#33). |
| 6 GB of memory for iOS, 8 GB recommended | The guide lets you continue with less. Support for 4 GB is experimental. Enable memory expansion if available. Android may stop iOS when memory runs low. |
| 50 GB of free storage | |

Processors without `paca`/`pacg` (such as the Dimensity 9500): #68 removed that requirement in
[v0.3](https://github.com/tiann/iDroid/releases/tag/v0.3) (#20).

## GPU

Android 10 uses CPU rendering. The GPU host and its Vulkan library need Android 11 or
later, independent of the Linux kernel version.

| GPU | State |
| --- | --- |
| Adreno | Mostly supported: the test phone has an Adreno 840, and the first-boot problem on the 750, 825, 829 and 830 is fixed in v0.2. The Adreno 740 (Snapdragon 8 Gen 2), whose Qualcomm driver is below the floor, draws through Mesa's Turnip, which the package carries ([docs/gpu/adreno-740-turnip.md](docs/gpu/adreno-740-turnip.md)). Some models fail the GPU check (the Snapdragon 7 Gen 4's, #61). |
| Mali | GPU rendering has been tested on Mali-G715 (Pixel 9a and Pixel 9 Pro XL), Mali-G2 Ultra NX (Dimensity 9600 Pro), Mali-G925-Immortalis (Xiaomi 15S Pro), and Mali-G615 MC6 (motorola edge 60 pro, driver r44p1; with the main-branch floor and camera patches the GPU draws and runs without `ERROR_DEVICE_LOST`, #28). Drivers without `VK_EXT_robustness2::nullDescriptor` use guarded texture accesses (#103, #541). `logicOp` and `dualSrcBlend` are optional too: a driver without them is above the floor where it meets the rest of it, and only a pipeline that asks for another logic operation, or whose fragment function declares a second colour output (`[[color(0), index(1)]]`), whether or not a blend reads it, is refused (#28). On Mali-G615 the missing `dualSrcBlend` refuses backboardd's `fixed_frag_lph_cph` pipeline, which restarts iOS when an app is killed from the guest's multitasking view (#472). |
| PowerVR | Supported on the C-Series (driver 26.1, tested on the Pixel 11 Pro XL) and the D-Series (DXT-48-1536 MC1, driver 26.1, tested on the Pixel 10 Pro, [docs/gpu/powervr.md](docs/gpu/powervr.md)): `shaderOutputViewportIndex` is optional (#21) and `BGRA8Unorm` storage goes through an RGBA8 view (#121). A screen opened for the first time can still stall while the driver compiles its pipelines; the pipeline cache (#22) spares the next time. Tracked in #16. |

One PowerVR D-Series limitation is known and accepted (#663): a shader that takes a derivative
(or an implicit texture LOD) of a color it fetched from the framebuffer can draw a wrong pixel
along a triangle's edge. Such a device reports `shaderTileImageReadFromHelperInvocation` false,
so the on-chip tile read (`VK_EXT_shader_tile_image`) returns Vulkan's *poison* in an edge's
helper lane, where the slower sampled path would read the correct texel. A plain
`[[color(n)]]` fetch that does not feed a derivative is unaffected; the fault needs that
narrow shader shape and a triangle edge in the same pixel.

That is the case when the guide's "Graphics" item says the GPU cannot draw for iOS. To ask for a
GPU, give its tracking issue a 👍 or write in
[Discussions](https://github.com/tiann/iDroid/discussions/categories/ideas), rather than opening
an issue.

### The driver bundle no other user of the guest could read (beta, after v0.6)

The log of the boot that reported the GPU broken says it in one line per program: six
`access(33) = errno 13` on `/System/Library/Extensions/reims-graphics.bundle`, from
`cameracaptured`, `backboardd`, `SpringBoard`, `chronod`, `MercuryPosterExtension` and
`SBRendererService` - exactly the six clients `gpu-host` logged opening in the boot that drew.
In that boot it logged none, `rt-diag` counted no pipeline and no texture, and the display said
`the app has no surface`. The GPU's own parts are byte-identical to v0.6's and no GPU file
changed since; what changed is the answer to `access(2)`.

- **`access(2)` is answered as the guest, and `/System` keeps the host's mode.** Commit
  `7297a3d` made `B_access`/`B_faccessat` answer from `access_guest()`, which reads the mode
  the guest is shown. `apply_guest_mode()` returns early for a path on the immutable System
  volume - `/System`, `/Applications`, `/usr`, `/bin`, `/sbin` - giving it owner 0 and the
  host's mode rather than a recorded one, which is what those volumes are. But the driver
  bundle is a file **the app writes** under `/System` at every boot, and the app runs under
  Android's umask 0077: `mkdirs()` made the bundle's folders 0700 and the written files 0600.
  Before `7297a3d`, `access(2)` went to the host's `access(2)` and the host's one user owns
  them all, so everyone was allowed; now every user of the guest but root is refused, and the
  processes that draw for iOS cannot load the driver. The app widens what it writes now
  (`GuestModes.share`, `shareDir`, `sharePath`), the folders it makes on the way included.
- **The inode/path table is not involved.** It was the other candidate, and it is not:
  `record_inode_path`/`note_inode_path` (commit `40b9b8d`) are read by `openbyid_np` and
  `fsgetpath` alone, neither appears in this boot's failures, and `git diff v0.6..HEAD` has
  no change in `kernel/gpu.cpp`, `gpu.h`, `iosurface.cpp`, `display_link.h` or `iokit*.cpp`.

**Tested on a device**: no - the fix is the app's, and no boot has run it yet. What the same
log does establish is the refusal, and that the bundle is the only thing of the GPU path it
refuses: the file is there, its bytes match the package's, and nothing else on that path
fails.

## The signing key

The project's signing key stays private: any APK signed with it installs as an update over the
official app. Sign your own builds with your own key and package name
([TRADEMARKS.md](TRADEMARKS.md)); the official app's logs need no rebuild (#57).

## How to report

Long-press iDroid's icon → **Settings** → **Share logs**, after the problem and before opening the
app again (each boot overwrites the log), and attach the ZIP file to a
[bug report](https://github.com/tiann/iDroid/issues/new/choose). A report without logs is closed
at once; reply to it with them and it is reopened.
