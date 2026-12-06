package chenxi.netmusic.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;

/**
 * Serves song files straight out of the playlist tree so the system share sheet can hand the
 * original bytes to another app (chat, cloud drive, another player) without copying anything first.
 *
 * <p>Paths come in as the relative path inside {@link Paths#playlistsDir()}; the resolved file is
 * checked against the canonical root, so a crafted URI cannot escape the storage directory.
 */
public final class ShareProvider extends ContentProvider {

    public static final String AUTHORITY = "chenxi.netmusic.app.share";

    /** Content uri for a song file (must live inside the playlist tree). */
    public static Uri uriFor(File song) {
        String rel = relOf(song);
        StringBuilder sb = new StringBuilder();
        for (String part : rel.split("/")) {
            if (part.length() == 0) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(Uri.encode(part));
        }
        return Uri.parse("content://" + AUTHORITY + "/" + sb);
    }

    /** Path of {@code f} relative to the playlist root, or its name when it sits outside. */
    static String relOf(File f) {
        try {
            String root = Paths.playlistsDir().getCanonicalPath() + File.separator;
            String path = f.getCanonicalPath();
            if (path.startsWith(root)) return path.substring(root.length()).replace(File.separatorChar, '/');
        } catch (Exception e) {
            Logs.b("provider: relOf failed (" + e.getClass().getSimpleName() + ")");
        }
        return f.getName();
    }

    /** MIME type guessed from the extension, used by the share sheet. */
    public static String mimeOf(File f) {
        String ext = Paths.extOf(f == null ? "" : f.getName()).toLowerCase(Locale.US);
        if ("mp3".equals(ext)) return "audio/mpeg";
        if ("flac".equals(ext)) return "audio/flac";
        if ("ogg".equals(ext) || "opus".equals(ext)) return "audio/ogg";
        if ("wav".equals(ext)) return "audio/wav";
        if ("m4a".equals(ext) || "m4s".equals(ext) || "aac".equals(ext)) return "audio/mp4";
        if ("wma".equals(ext)) return "audio/x-ms-wma";
        if ("mp4".equals(ext)) return "video/mp4";
        if ("mkv".equals(ext)) return "video/x-matroska";
        if ("webm".equals(ext)) return "video/webm";
        if ("avi".equals(ext)) return "video/x-msvideo";
        if ("mov".equals(ext)) return "video/quicktime";
        if ("3gp".equals(ext)) return "video/3gpp";
        if (Paths.isVideo(ext)) return "video/*";
        return "audio/*";
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        if (getContext() == null) throw new FileNotFoundException("no context");
        String encoded = uri == null ? "" : uri.getEncodedPath();
        if (encoded == null || encoded.length() == 0) throw new FileNotFoundException("empty");
        if (encoded.startsWith("/")) encoded = encoded.substring(1);
        // Decode segment by segment so a file name containing "/" cannot be smuggled in.
        StringBuilder rel = new StringBuilder();
        for (String part : encoded.split("/")) {
            if (part.length() == 0) continue;
            String decoded = Uri.decode(part);
            if (decoded.contains("..") || decoded.indexOf('/') >= 0 || decoded.indexOf('\0') >= 0) {
                throw new FileNotFoundException("bad segment");
            }
            if (rel.length() > 0) rel.append('/');
            rel.append(decoded);
        }
        if (rel.length() == 0) throw new FileNotFoundException("empty path");
        File root = Paths.playlistsDir();
        File f = new File(root, rel.toString());
        try {
            String rootPath = root.getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(rootPath)) throw new FileNotFoundException("outside root");
        } catch (java.io.IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
        if (!f.isFile() || f.length() == 0) throw new FileNotFoundException(rel.toString());
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        try {
            return mimeOf(resolve(uri));
        } catch (FileNotFoundException e) {
            return "application/octet-stream";
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        try {
            File f = resolve(uri);
            MatrixCursor c = new MatrixCursor(new String[] {
                    OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE });
            c.addRow(new Object[] { f.getName(), f.length() });
            return c;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
