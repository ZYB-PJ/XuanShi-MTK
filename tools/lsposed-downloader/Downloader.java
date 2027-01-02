package com.xuanshi.downloader;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;

/**
 * Boot-time HTTPS downloader with resumable transfers and a pinned SHA-256.
 *
 * The boot provisioner invokes this repeatedly until the complete file is
 * present. A failed transfer keeps OUTPUT.part so the next attempt can send a
 * Range request and continue instead of starting over. Only a complete,
 * checksum-verified transfer is renamed to OUTPUT.
 */
public final class Downloader {
    private static final int MAX_REDIRECTS = 8;
    private static final String USER_AGENT = "XuanShi-Downloader/2.0";

    private Downloader() {}

    public static void main(String[] args) {
        if (args.length != 3 && args.length != 4) {
            System.err.println("usage: Downloader URL OUTPUT EXPECTED_SHA256 [EXPECTED_SIZE]");
            System.exit(2);
        }
        String expected = args[2].trim().toLowerCase();
        long expectedSize = args.length == 4 ? Long.parseLong(args[3]) : 0L;
        File target = new File(args[1]);
        File partial = new File(args[1] + ".part");
        try {
            if (expected.length() != 64 || !expected.matches("[0-9a-f]+")) {
                throw new IllegalArgumentException("EXPECTED_SHA256 must be 64 hex characters");
            }
            File parent = target.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IllegalStateException("cannot create " + parent);
            }
            if (target.isFile() && expected.equals(sha256(target))) {
                System.out.println("OK " + expected + " (" + target.length() + " bytes, already present)");
                return;
            }
            if (target.isFile() && !target.delete()) {
                throw new IllegalStateException("cannot remove stale output " + target);
            }
            if (partial.isFile() && expectedSize > 0 && partial.length() >= expectedSize) {
                if (expected.equals(sha256(partial))) {
                    publish(partial, target);
                    System.out.println("OK " + expected + " (" + target.length() + " bytes, recovered partial)");
                    return;
                }
                if (!partial.delete()) {
                    throw new IllegalStateException("cannot discard oversized or corrupt partial");
                }
            }

            long offset = partial.isFile() ? partial.length() : 0L;
            HttpURLConnection conn = openWithRedirects(args[0], offset);
            try {
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_NOT_IMPLEMENTED) {
                    throw new IllegalStateException("HTTP 501");
                }
                if (code == 416 && offset > 0) {
                    // The server says our Range starts past the end. It may be a
                    // completed .part left by an interrupted post-check. Let the
                    // checksum decide; a mismatch below deletes the bad partial.
                    if (expected.equals(sha256(partial))) {
                        publish(partial, target);
                        System.out.println("OK " + expected + " (" + target.length() + " bytes, resumed complete)");
                        return;
                    }
                    if (!partial.delete()) {
                        throw new IllegalStateException("cannot discard range-rejected partial");
                    }
                    throw new IllegalStateException("HTTP 416; partial discarded, retry will start at zero");
                }

                boolean append;
                if (code == HttpURLConnection.HTTP_PARTIAL) {
                    String contentRange = conn.getHeaderField("Content-Range");
                    if (offset <= 0 || contentRange == null || !contentRange.startsWith("bytes " + offset + "-")) {
                        throw new IllegalStateException("unexpected Content-Range: " + contentRange);
                    }
                    append = true;
                    System.out.println("RESUME " + offset);
                } else if (code == HttpURLConnection.HTTP_OK) {
                    // Range unsupported (or first attempt): replace the partial.
                    if (offset > 0) System.out.println("RESTART server ignored Range at " + offset);
                    offset = 0;
                    append = false;
                } else {
                    throw new IllegalStateException("HTTP " + code);
                }

                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     OutputStream out = new FileOutputStream(partial, append)) {
                    byte[] buffer = new byte[64 * 1024];
                    long total = offset;
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        out.write(buffer, 0, n);
                        total += n;
                    }
                    out.flush();
                }
            } finally {
                conn.disconnect();
            }

            long downloaded = partial.length();
            if (expectedSize > 0 && downloaded < expectedSize) {
                // Some CDNs/proxies terminate a 200 response early. If what we
                // have is still a ZIP prefix, keep it for a Range resume.
                if (!looksLikeZip(partial)) {
                    partial.delete();
                    throw new IllegalStateException("short non-ZIP response (" + downloaded +
                            " of " + expectedSize + " bytes)");
                }
                System.err.println("INCOMPLETE " + downloaded + "/" + expectedSize + " bytes; partial kept");
                System.exit(3);
            }
            if (expectedSize > 0 && downloaded != expectedSize) {
                partial.delete();
                throw new IllegalStateException("unexpected size " + downloaded +
                        " (expected " + expectedSize + "); partial discarded");
            }
            String actual = sha256(partial);
            if (!actual.equals(expected)) {
                long badLength = partial.length();
                partial.delete();
                throw new IllegalStateException("SHA-256 mismatch: got " + actual +
                        " for " + badLength + " bytes; partial discarded");
            }
            publish(partial, target);
            System.out.println("OK " + actual + " (" + target.length() + " bytes)");
        } catch (Throwable error) {
            // Keep OUTPUT.part on network/stream failures for Range resume.
            // The caller logs and retries forever; checksum failures already
            // deleted an unusable partial above.
            System.err.println("DOWNLOAD_FAILED " + error + " (partial=" +
                    (partial.isFile() ? partial.length() : 0L) + " bytes)");
            System.exit(1);
        }
    }

    private static HttpURLConnection openWithRedirects(String initial, long offset) throws Exception {
        String current = initial;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            URL url = new URL(current);
            String protocol = url.getProtocol();
            if (!"https".equalsIgnoreCase(protocol) && !"http".equalsIgnoreCase(protocol)) {
                throw new IllegalArgumentException("unsupported URL scheme: " + protocol);
            }
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(20_000);
            conn.setReadTimeout(120_000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (offset > 0) conn.setRequestProperty("Range", "bytes=" + offset + "-");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IllegalStateException("HTTP " + code + " without Location");
                }
                current = new URL(url, location).toString();
                continue;
            }
            return conn;
        }
        throw new IllegalStateException("too many redirects");
    }

    private static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) md.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : md.digest()) hex.append(String.format("%02x", b & 0xff));
        return hex.toString();
    }

    private static boolean looksLikeZip(File file) {
        if (!file.isFile() || file.length() < 4) return false;
        try (InputStream in = new FileInputStream(file)) {
            int a = in.read();
            int b = in.read();
            int c = in.read();
            int d = in.read();
            return a == 'P' && b == 'K' && (c == 3 || c == 5 || c == 7) &&
                    (d == 4 || d == 6 || d == 8);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void publish(File partial, File target) throws Exception {
        Files.move(partial.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
