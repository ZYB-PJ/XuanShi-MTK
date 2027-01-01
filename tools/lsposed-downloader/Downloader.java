package com.xuanshi.downloader;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Boot-time HTTPS downloader with a pinned SHA-256 integrity check. */
public final class Downloader {
    private Downloader() {}

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("usage: Downloader URL OUTPUT EXPECTED_SHA256");
            System.exit(2);
        }
        String expected = args[2].toLowerCase();
        File tmp = new File(args[1] + ".part");
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(args[0]).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(120000);
            conn.setRequestProperty("User-Agent", "XuanShi-LSPosed-Downloader/1.0");
            int code = conn.getResponseCode();
            if (code != 200) throw new IllegalStateException("HTTP " + code);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 OutputStream out = new FileOutputStream(tmp)) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    md.update(buffer, 0, n);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format("%02x", b & 0xff));
            String actual = hex.toString();
            if (!actual.equalsIgnoreCase(expected)) {
                tmp.delete();
                throw new IllegalStateException("SHA-256 mismatch: " + actual);
            }
            File target = new File(args[1]);
            if (target.exists() && !target.delete()) throw new IllegalStateException("cannot remove old file");
            if (!tmp.renameTo(target)) throw new IllegalStateException("cannot rename download");
            System.out.println("OK " + actual);
        } catch (Throwable error) {
            tmp.delete();
            System.err.println("DOWNLOAD_FAILED " + error);
            System.exit(1);
        }
    }
}
