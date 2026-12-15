// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Point;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * iOS's files in Android's: the folders of the root that hold what the iPhone's user keeps,
 * as a documents provider, so that Android's Files app and every app's file picker open,
 * save, copy, rename and delete them. As Twoyi's TwoyiDocumentsProvider shows its guest's
 * storage, but with document ids that name a root and a path in it (never a path of this
 * device), and every path checked to stay inside its root, through links too.
 *
 * Two roots for each iOS device installed (the phone, the iPad), each id naming its device, so
 * a document kept by another app stays that device's after the app switches devices:
 *  - "On My iPhone": the Files app's own storage (the FileProvider.LocalStorage app group's
 *    "File Provider Storage"), once iOS's Files app has made it. What Android puts there shows
 *    in iOS's Files app under On My iPhone.
 *  - "iOS user folder": /private/var/mobile, the whole of the iPhone user's home (Media, the
 *    apps' containers): for someone who knows what they move.
 *
 * Files are this app's own, as every iOS process is a child of it with its uid (README), so
 * nothing is copied or translated: what one side writes the other reads. iOS's apps see a
 * change when they look again (Files: pull down to refresh).
 */
public final class IosFiles extends DocumentsProvider {
    private static final String TAG = "iDroid";
    static final String AUTHORITY = "dev.idroid.panel.files";

    private static final String FILES = "files", MOBILE = "mobile";
    // Root ids: DEVICE.KIND, as "phone.files"; document ids: ROOT:PATH, as "phone.files:Notes/a.txt".
    private static final String LOCAL_STORAGE = "group.com.apple.FileProvider.LocalStorage";
    private static final String METADATA = ".com.apple.mobile_container_manager.metadata.plist";

    private static final String[] ROOT_COLUMNS = {
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_AVAILABLE_BYTES, Root.COLUMN_MIME_TYPES,
    };
    private static final String[] DOCUMENT_COLUMNS = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
    };

    @Override
    public boolean onCreate() {
        return true;
    }

    static File mobile(Context c, Device d) {
        return new File(d.home(c), "root/private/var/mobile");
    }

    /** The Files app's On My iPhone folder of the device the app is now, null until iOS has made it. */
    static File localStorage(Context c) {
        return localStorage(c, Device.current(c));
    }

    static File localStorage(Context c, Device d) {
        File[] groups = new File(mobile(c, d), "Containers/Shared/AppGroup").listFiles();
        if (groups == null) return null;
        for (File g : groups) {
            File storage = new File(g, "File Provider Storage");
            if (!storage.isDirectory()) continue;
            // The container manager's metadata names the group; a binary plist keeps the string whole.
            File meta = new File(g, METADATA);
            if (meta.length() <= 0 || meta.length() > 65536) continue;
            byte[] bytes = new byte[(int) meta.length()];
            try (FileInputStream in = new FileInputStream(meta)) {
                int n = 0;
                for (int r; n < bytes.length && (r = in.read(bytes, n, bytes.length - n)) > 0; ) n += r;
            } catch (IOException e) {
                continue;
            }
            if (new String(bytes, StandardCharsets.ISO_8859_1).contains(LOCAL_STORAGE)) return storage;
        }
        return null;
    }

    private static String rootId(Device d, String kind) {
        return d.name().toLowerCase(Locale.ROOT) + "." + kind;
    }

    /** The iOS device a root id names, if it is installed; null otherwise (never the current one instead). */
    private Device device(String root) {
        int dot = root.indexOf('.');
        if (dot < 0) return null;
        for (Device d : Device.values())
            if (d.ios() && d.name().toLowerCase(Locale.ROOT).equals(root.substring(0, dot)))
                return d.installed(getContext()) ? d : null;
        return null;
    }

    private File base(String root) {
        Device d = device(root);
        if (d == null) return null;
        String kind = root.substring(root.indexOf('.') + 1);
        if (FILES.equals(kind)) return localStorage(getContext(), d);
        if (MOBILE.equals(kind)) return mobile(getContext(), d);
        return null;
    }

    /** The file a document id names; throws where it names none, or one outside its root. */
    private File file(String id) throws FileNotFoundException {
        int colon = id.indexOf(':');
        File base = colon < 0 ? null : base(id.substring(0, colon));
        if (base == null) throw new FileNotFoundException("no root for " + id);
        return inside(base, id.substring(colon + 1), id);
    }

    /** base/rel, if it stays inside base through links; throws otherwise. */
    private static File inside(File base, String rel, String id) throws FileNotFoundException {
        return IosFileTree.inside(base, rel, id);
    }

    /**
     * Tells Android to read the roots again: they come and go with a device's firmware and
     * with its Files app's storage, and Android keeps the list it read last.
     */
    static void rootsChanged(Context c) {
        c.getContentResolver().notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null, false);
    }

    /** What queryRoots would list now, to tell when it changes (SendToAndroid looks). */
    static String rootsState(Context c) {
        StringBuilder b = new StringBuilder();
        for (Device d : Device.listed())
            if (d.ios() && d.installed(c)) b.append(d.name()).append(localStorage(c, d) != null ? "+" : "-");
        return b.toString();
    }

    private String id(String parentId, String name) {
        int colon = parentId.indexOf(':');
        String rel = parentId.substring(colon + 1);
        return parentId.substring(0, colon + 1) + (rel.isEmpty() ? name : rel + "/" + name);
    }

    private static String root(String id) {
        return id.substring(0, Math.max(0, id.indexOf(':')));
    }

    private static String parent(String id) {
        int colon = id.indexOf(':'), slash = id.lastIndexOf('/');
        return slash > colon ? id.substring(0, slash) : id.substring(0, colon + 1);
    }

    @Override
    public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : ROOT_COLUMNS);
        Context ctx = getContext();
        for (Device d : Device.listed()) {
            if (!d.ios() || !d.installed(ctx)) continue;
            File files = localStorage(ctx, d);
            if (files != null) addRoot(c, d, FILES, R.string.files_root_files, R.string.files_root_files_summary, files);
            addRoot(c, d, MOBILE, R.string.files_root_mobile, R.string.files_root_mobile_summary, mobile(ctx, d));
        }
        c.setNotificationUri(ctx.getContentResolver(), DocumentsContract.buildRootsUri(AUTHORITY));
        return c;
    }

    private void addRoot(MatrixCursor c, Device d, String kind, int title, int summary, File dir) {
        if (!dir.isDirectory()) return;
        String id = rootId(d, kind);
        MatrixCursor.RowBuilder row = c.newRow();
        row.add(Root.COLUMN_ROOT_ID, id);
        row.add(Root.COLUMN_DOCUMENT_ID, id + ":");
        row.add(Root.COLUMN_TITLE, d.words(getContext().getString(title)).toString());
        row.add(Root.COLUMN_SUMMARY, d.words(getContext().getString(summary)).toString());
        row.add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE | Root.FLAG_LOCAL_ONLY | Root.FLAG_SUPPORTS_IS_CHILD);
        row.add(Root.COLUMN_ICON, R.mipmap.ic_launcher);
        row.add(Root.COLUMN_AVAILABLE_BYTES, dir.getUsableSpace());
        row.add(Root.COLUMN_MIME_TYPES, "*/*");
    }

    @Override
    public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOCUMENT_COLUMNS);
        File f = file(id);
        if (!f.exists()) throw new FileNotFoundException(id);
        addDocument(c, id, f);
        return c;
    }

    @Override
    public Cursor queryChildDocuments(String parentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOCUMENT_COLUMNS);
        // The root is found once for the listing, not once a child (the Files app's storage is a search).
        int colon = parentId.indexOf(':');
        File base = colon < 0 ? null : base(parentId.substring(0, colon));
        if (base == null) throw new FileNotFoundException("no root for " + parentId);
        for (File f : IosFileTree.listChildren(base, parentId.substring(colon + 1), parentId)) {
            addDocument(c, id(parentId, f.getName()), f);
        }
        c.setNotificationUri(getContext().getContentResolver(),
                DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentId));
        return c;
    }

    private void addDocument(MatrixCursor c, String id, File f) {
        int flags = 0;
        boolean top = id.endsWith(":");
        if (f.isDirectory()) {
            if (f.canWrite()) flags |= Document.FLAG_DIR_SUPPORTS_CREATE;
        } else if (f.canWrite()) {
            flags |= Document.FLAG_SUPPORTS_WRITE;
        }
        if (mime(f).startsWith("image/")) flags |= Document.FLAG_SUPPORTS_THUMBNAIL;
        if (!top && f.getParentFile() != null && f.getParentFile().canWrite())
            flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME;
        MatrixCursor.RowBuilder row = c.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, id);
        String root = root(id);
        Device d = top ? device(root) : null;
        row.add(Document.COLUMN_DISPLAY_NAME, top ? (d != null ? d : Device.PHONE).words(getContext().getString(
                root.endsWith("." + FILES) ? R.string.files_root_files : R.string.files_root_mobile)).toString() : f.getName());
        row.add(Document.COLUMN_MIME_TYPE, mime(f));
        row.add(Document.COLUMN_SIZE, f.isDirectory() ? null : f.length());
        row.add(Document.COLUMN_LAST_MODIFIED, f.lastModified());
        row.add(Document.COLUMN_FLAGS, flags);
    }

    private static String mime(File f) {
        if (f.isDirectory()) return Document.MIME_TYPE_DIR;
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (m != null) return m;
        }
        return "application/octet-stream";
    }

    @Override
    public String getDocumentType(String id) throws FileNotFoundException {
        return mime(file(id));
    }

    @Override
    public boolean isChildDocument(String parentId, String id) {
        if (!root(parentId).equals(root(id))) return false;
        try {
            String p = file(parentId).getCanonicalPath(), c = file(id).getCanonicalPath();
            return c.startsWith(p + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        File f = file(id);
        if (f.isDirectory()) throw new FileNotFoundException(id + " is a folder");
        int access = ParcelFileDescriptor.parseMode(mode);
        if ((access & ParcelFileDescriptor.MODE_WRITE_ONLY) == 0)  // (MODE_READ_WRITE has its bit too)
            return ParcelFileDescriptor.open(f, access);
        // Written: iOS is told when the writer closes it, so a Files window that shows the
        // folder in Android redraws too. Until then the file is being written (writing()).
        String key = identity(f);
        if (key != null) {
            synchronized (WRITERS) {
                WRITERS.merge(key, 1, Integer::sum);
            }
        }
        try {
            return ParcelFileDescriptor.open(f, access, new android.os.Handler(android.os.Looper.getMainLooper()),
                    e -> {
                        if (key != null) {
                            synchronized (WRITERS) {
                                if (WRITERS.computeIfPresent(key, (k, n) -> n > 1 ? n - 1 : null) == null)
                                    PLACEHOLDERS.remove(key);  // saved into: no longer only made
                            }
                        }
                        shared(f);
                        changed(parent(id));
                    });
        } catch (IOException e) {
            if (key != null) {
                synchronized (WRITERS) {
                    WRITERS.computeIfPresent(key, (k, n) -> n > 1 ? n - 1 : null);
                }
            }
            throw new FileNotFoundException(id + ": " + e.getMessage());
        }
    }

    /**
     * Files an Android app has open for writing through this provider, by identity (device and
     * inode, which a rename keeps): how many descriptors.
     */
    private static final java.util.Map<String, Integer> WRITERS = new java.util.HashMap<>();
    /** Files createDocument made that no writer has closed yet: empty, but not a finished save. */
    private static final java.util.Set<String> PLACEHOLDERS = new java.util.HashSet<>();

    private static String identity(File f) {
        try {
            android.system.StructStat st = android.system.Os.stat(f.getPath());
            return st.st_dev + ":" + st.st_ino;
        } catch (android.system.ErrnoException e) {
            return null;
        }
    }

    /** Whether an Android app has f open for writing through this provider (SendToAndroid waits). */
    static boolean writing(File f) {
        String key = identity(f);
        synchronized (WRITERS) {
            return key != null && WRITERS.containsKey(key);
        }
    }

    /** Whether f is a document made here and not yet saved into (SendToAndroid waits). */
    static boolean placeholder(File f) {
        String key = identity(f);
        synchronized (WRITERS) {
            return key != null && PLACEHOLDERS.contains(key);
        }
    }

    @Override
    public AssetFileDescriptor openDocumentThumbnail(String id, Point size, CancellationSignal signal)
            throws FileNotFoundException {
        // The picture itself: Android's Files app scales it.
        ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.MODE_READ_ONLY);
        return new AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    @Override
    public String createDocument(String parentId, String mimeType, String displayName) throws FileNotFoundException {
        File dir = file(parentId);
        String name = displayName.replace('/', '_');
        if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "_";
        File f = new File(dir, name);
        for (int n = 2; f.exists(); n++) {  // as Twoyi's: "name (2)" beside one that exists
            int dot = name.lastIndexOf('.');
            String stem = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
            f = new File(dir, stem + " (" + n + ")" + ext);
        }
        String id = id(parentId, f.getName());
        file(id);
        try {
            boolean made = Document.MIME_TYPE_DIR.equals(mimeType) ? f.mkdir() : f.createNewFile();
            if (!made) throw new IOException("not made");
            String key = f.isFile() ? identity(f) : null;
            if (key != null) {
                synchronized (WRITERS) {
                    PLACEHOLDERS.add(key);
                }
            }
        } catch (IOException e) {
            throw new FileNotFoundException("cannot make " + id + ": " + e.getMessage());
        }
        shared(f);
        changed(parentId);
        return id;
    }

    @Override
    public String renameDocument(String id, String displayName) throws FileNotFoundException {
        File f = file(id);
        String name = displayName.replace('/', '_');
        String parentId = parent(id), to = id(parentId, name);
        File t = file(to);
        if (t.exists() || !f.renameTo(t)) throw new FileNotFoundException("cannot rename " + id + " to " + name);
        changed(parentId);
        return to;
    }

    @Override
    public void deleteDocument(String id) throws FileNotFoundException {
        File f = file(id);
        if (id.endsWith(":")) throw new FileNotFoundException("a root is not deleted");
        if (!delete(f)) throw new FileNotFoundException("cannot delete " + id);
        changed(parent(id));
    }

    /** f and, for a folder, everything in it; a link is removed, never followed. */
    private static boolean delete(File f) {
        return IosFileTree.delete(f);
    }

    /** Readable and writable by everyone, as iOS's own files there: the umask makes it this user's alone. */
    static void shared(File f) {
        if (!f.setReadable(true, false) || !f.setWritable(true, false))
            Log.w(TAG, "cannot share " + f);
        if (f.isDirectory()) f.setExecutable(true, false);
    }

    private void changed(String parentId) {
        Context c = getContext();
        Uri uri = DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentId);
        c.getContentResolver().notifyChange(uri, null, false);
    }

    // ---- What the rest of the app uses: the transfer screen and the iOS storage volume ----

    /** The iOS file system's root: the same tree the guest sees as "/". */
    static File root(Context c) {
        return new File(Kernel.home(c), "root");
    }

    /** The Files app's On My iPhone folder of the device the app is now, or null. */
    static File filesApp(Context c) {
        return localStorage(c);
    }

    /** One app's folder of "On My iPhone": the app container's own Documents directory. */
    static final class AppFolder {
        final String name;      // what the app calls itself, which is what Files shows
        final File documents;
        AppFolder(String name, File documents) { this.name = name; this.documents = documents; }
    }

    /**
     * The app folders "On My iPhone" shows beside the shared storage.
     *
     * An app's own Documents is in that app's data container, not in File Provider Storage, so
     * the shared storage has no entry for it; Files adds the folder of each app that opens its
     * documents in place, named as that app names itself. What decides it is the app's own
     * Info.plist, in its bundle container (/private/var/containers/Bundle/Application/<UUID>/
     * <name>.app): UIFileSharingEnabled or LSSupportsOpeningDocumentsInPlace is what Files reads
     * to list the folder at all. An app that sets neither, or whose bundle cannot be read, is
     * left out: listing every container would put folders there that iOS's Files has not.
     */
    static List<AppFolder> appFolders(Context c) {
        List<AppFolder> found = new ArrayList<>();
        File apps = new File(root(c), "private/var/mobile/Containers/Data/Application");
        File[] containers = apps.listFiles();
        if (containers == null) return found;
        Map<String, File> bundles = bundles(c);
        for (File container : containers) {
            File documents = new File(container, "Documents");
            if (!documents.isDirectory()) continue;
            String id = identifier(new File(container, METADATA));
            if (id == null) continue;
            File bundle = bundles.get(id);
            if (bundle == null) continue;
            Map<String, Object> info = Plist.dictionary(new File(bundle, "Info.plist"));
            if (!Plist.bool(info, "UIFileSharingEnabled")
                    && !Plist.bool(info, "LSSupportsOpeningDocumentsInPlace")) continue;
            // The app's own name, as Files shows it. A bundle that has none is left out rather
            // than shown by its identifier, which is not a name iOS ever puts there.
            String name = Plist.string(info, "CFBundleDisplayName");
            if (name == null) name = Plist.string(info, "CFBundleName");
            if (name == null) continue;
            found.add(new AppFolder(name, documents));
        }
        found.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
        return found;
    }

    /** Every installed app's bundle by bundle id: /private/var/containers/Bundle/Application. */
    private static Map<String, File> bundles(Context c) {
        Map<String, File> byId = new HashMap<>();
        File[] containers = new File(root(c), "private/var/containers/Bundle/Application").listFiles();
        if (containers == null) return byId;
        for (File container : containers) {
            File[] items = container.listFiles();
            if (items == null) continue;
            for (File app : items) {
                if (!app.getName().endsWith(".app") || !app.isDirectory()) continue;
                String id = Plist.string(Plist.dictionary(new File(app, "Info.plist")), "CFBundleIdentifier");
                if (id != null) byId.put(id, app);
            }
        }
        return byId;
    }

    /**
     * The name a container's metadata plist gives it, or null.
     *
     * A container manager writes it as MCMMetadataIdentifier; the firmware's own plists are
     * binary and this app's are XML, and both are read. A plist whose key cannot be read is
     * left to the byte scan below, which finds the name by its shape.
     */
    private static String identifier(File plist) {
        String id = Plist.string(Plist.dictionary(plist), "MCMMetadataIdentifier");
        return id != null ? id : scanner(plist);
    }

    /**
     * The bundle id a plist names in its bytes, or null.
     *
     * The identifier is read as the first reverse-domain name in it that is not the container
     * manager's own - the app's, and the only one there of that shape.
     */
    private static String scanner(File plist) {
        if (!plist.isFile()) return null;
        byte[] bytes = new byte[(int) Math.min(plist.length(), 8192)];
        int n = 0;
        try (java.io.InputStream in = new java.io.FileInputStream(plist)) {
            while (n < bytes.length) {
                int r = in.read(bytes, n, bytes.length - n);
                if (r < 0) break;
                n += r;
            }
        } catch (java.io.IOException e) {
            Log.w(TAG, "cannot read " + plist, e);
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[A-Za-z][A-Za-z0-9-]*(?:\\.[A-Za-z0-9-]+){2,}")
                .matcher(new String(bytes, 0, n, java.nio.charset.StandardCharsets.ISO_8859_1));
        String apple = null;
        while (m.find()) {
            String s = m.group();
            if (s.startsWith("com.apple.mobile_container_manager")) continue;
            if (!s.startsWith("com.apple.")) return s;
            if (apple == null) apple = s;
        }
        return apple;
    }

    /**
     * The host file a guest path names. The path is resolved through the links in the root (the
     * firmware's /var -> private/var) and refused where it would leave the root.
     */
    static File resolve(Context c, String guestPath) {
        File root = root(c);
        String path = guestPath == null || guestPath.isEmpty() ? "/" : guestPath;
        File f = new File(root, path.startsWith("/") ? path.substring(1) : path);
        try {
            String base = root.getCanonicalPath();
            String full = f.getCanonicalPath();
            if (!full.equals(base) && !full.startsWith(base + File.separator)) return null;
            return new File(full);
        } catch (IOException e) {
            return null;
        }
    }

    /** The guest path of a file of the root, or null where it is not one. */
    static String guestPath(Context c, File f) {
        try {
            String base = root(c).getCanonicalPath();
            String full = f.getCanonicalPath();
            if (full.equals(base)) return "/";
            if (!full.startsWith(base + File.separator)) return null;
            return full.substring(base.length());
        } catch (IOException e) {
            return null;
        }
    }

    /** The name a content provider gives a file, or null. */
    static String name(Context c, Uri u) {
        if ("file".equals(u.getScheme())) return u.getLastPathSegment();
        try (Cursor cur = c.getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) return cur.getString(0);
        } catch (RuntimeException e) {
            Log.w(TAG, "no name for " + u, e);
        }
        String last = u.getLastPathSegment();
        return last == null ? null : new File(last).getName();
    }

    /**
     * Copies what a content Uri names into the iOS directory, as NAME, and returns the file.
     * The bytes go to NAME.part first, which iOS's own listings never take for a file.
     */
    static File put(Context c, Uri u, File dir) throws IOException {
        return put(c, u, dir, name(c, u));
    }

    /** As above, under the name the caller knows it by (a picked folder's own listing). */
    static File put(Context c, Uri u, File dir, String name) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot make " + dir);
        // The bytes arrive in a file of their own (TransferNames.part): Android makes its
        // name, so two copies of one name at once never share it, and its dot keeps it out
        // of what the list shows. The name the file will have is taken by making it
        // (TransferNames.reserve), so a copy that finishes at the same moment cannot take
        // the same one: an earlier transfer is never overwritten.
        File part = TransferNames.part(dir);
        File to = null;
        try {
            try (InputStream in = c.getContentResolver().openInputStream(u)) {
                if (in == null) throw new IOException("no stream for " + u);
                try (OutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
            }
            to = TransferNames.reserve(dir, TransferNames.safe(name));
            if (!part.renameTo(to)) throw new IOException("cannot rename " + part);
        } catch (IOException | RuntimeException e) {
            part.delete();  // no half file, and no temporary one left behind
            if (to != null) to.delete();  // nor a name taken for a file that never arrived
            throw e;
        }
        to.setReadable(true, false);
        to.setWritable(true, false);
        return to;
    }

    /**
     * Copies an iOS file into Android's Downloads/iDroid under `into` (a folder below that,
     * or null for the top), returning the Uri it is at: a MediaStore download, which needs no
     * storage permission. (iDroid needs a 5.13 kernel, so the versions before Android 10 are
     * not ones it runs on.) The folder named is made by MediaStore as part of the insert.
     */
    static Uri pull(Context c, File f, String into, String name) throws IOException {
        if (Build.VERSION.SDK_INT < 29) throw new IOException("Android 10 or later");
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name != null ? name : f.getName());
        v.put(MediaStore.Downloads.MIME_TYPE, mime(f));
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/iDroid"
                + (into == null || into.isEmpty() ? "" : "/" + into));
        // Pending until the bytes are all there: a copy this app is killed in the middle of
        // stays a pending item, which nothing lists and MediaStore collects, rather than half
        // a file with the name the user asked for. It is the same rule that keeps a copy
        // still arriving out of an export (`.part`), kept where Android can enforce it.
        v.put(MediaStore.Downloads.IS_PENDING, 1);
        ContentResolver cr = c.getContentResolver();
        Uri target = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (target == null) throw new IOException("MediaStore refused " + f.getName());
        try (InputStream in = new BufferedInputStream(new FileInputStream(f));
             OutputStream out = cr.openOutputStream(target)) {
            if (out == null) throw new IOException("no stream for " + target);
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            if (cr.update(target, done, null, null) != 1) throw new IOException("cannot publish " + target);
        } catch (IOException | RuntimeException e) {
            cr.delete(target, null, null);
            throw e;
        }
        return target;
    }

    /** A name no other file in the directory has, for a new file of that name. */
    static File free(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) { base = name.substring(0, dot); ext = name.substring(dot); }
        for (int i = 2; i < 1000; ++i) {
            f = new File(dir, base + " " + i + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + " " + System.currentTimeMillis() + ext);
    }

}
