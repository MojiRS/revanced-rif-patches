package app.revanced.extension.rif;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * "Video download date": a video rif saves keeps the creation time inside the file (Redgifs
 * files keep their upload date), and the gallery sorts by it. Right after rif has copied the
 * bytes, and before it lets MediaStore scan the file, this sets the MP4's {@code mvhd}
 * creation and modification time to now. Files that aren't MP4-style videos are left alone
 * ({@link Mp4Date}). Never throws: on any failure the file stays as rif wrote it.
 */
public final class VideoDownloadDate {
    private static final String TAG = "RifVideoDate";

    private VideoDownloadDate() {}

    /** Android 10+: hooked into DownloadService.V, just before it sets is_pending=0 on {@code uri}. */
    public static void stampUri(Context context, Uri uri) {
        ParcelFileDescriptor pfd = null;
        try {
            if (context == null || uri == null) return;
            pfd = context.getContentResolver().openFileDescriptor(uri, "rw");
            if (pfd == null) return;
            final FileChannel in = new FileInputStream(pfd.getFileDescriptor()).getChannel();
            final FileChannel out = new FileOutputStream(pfd.getFileDescriptor()).getChannel();
            Mp4Date.stampNow(new ChannelSource(in, out), System.currentTimeMillis());
        } catch (Throwable t) {
            Log.w(TAG, "keeping the downloaded file's date as is", t);
        } finally {
            // Closing the descriptor ends the write, which must happen before the scan.
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Before Android 10: hooked into DownloadService.V, just before it adds the file to the gallery. */
    public static void stampFile(File file) {
        RandomAccessFile raf = null;
        try {
            if (file == null || !file.isFile()) return;
            raf = new RandomAccessFile(file, "rw");
            FileChannel ch = raf.getChannel();
            Mp4Date.stampNow(new ChannelSource(ch, ch), System.currentTimeMillis());
        } catch (Throwable t) {
            Log.w(TAG, "keeping the downloaded file's date as is", t);
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Reads from one channel and writes through another (a descriptor's two stream views, or one file's single channel). */
    private static final class ChannelSource implements Mp4Date.Source {
        private final FileChannel in;
        private final FileChannel out;

        ChannelSource(FileChannel in, FileChannel out) {
            this.in = in;
            this.out = out;
        }

        @Override
        public long length() throws IOException {
            return in.size();
        }

        @Override
        public void read(long pos, byte[] dst, int len) throws IOException {
            ByteBuffer buf = ByteBuffer.wrap(dst, 0, len);
            long at = pos;
            while (buf.hasRemaining()) {
                int n = in.read(buf, at);
                if (n < 0) throw new IOException("unexpected end of file");
                at += n;
            }
        }

        @Override
        public void write(long pos, byte[] src) throws IOException {
            ByteBuffer buf = ByteBuffer.wrap(src);
            long at = pos;
            while (buf.hasRemaining()) at += out.write(buf, at);
        }
    }
}
