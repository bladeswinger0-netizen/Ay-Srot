// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
package io.github.aysrot.dhara;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

/** HTTP layer for the extractor, built on HttpURLConnection so it runs on Android and the JVM. */
final class DharaDownloader extends Downloader {
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0";
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        checkInterrupted();

        HttpURLConnection c =
                (HttpURLConnection) new URL(request.url()).openConnection();

        try {
            checkInterrupted();

            c.setConnectTimeout(10_000);
            c.setReadTimeout(20_000);
            c.setRequestMethod(request.httpMethod());
            c.setRequestProperty("User-Agent", USER_AGENT);

            for (Map.Entry<String, List<String>> h : request.headers().entrySet()) {
                c.setRequestProperty(h.getKey(), null);
                for (String value : h.getValue()) {
                    checkInterrupted();
                    c.addRequestProperty(h.getKey(), value);
                }
            }

            byte[] body = request.dataToSend();
            if (body != null) {
                checkInterrupted();
                c.setDoOutput(true);
                try (OutputStream out = c.getOutputStream()) {
                    checkInterrupted();
                    out.write(body);
                    checkInterrupted();
                }
            }

            checkInterrupted();
            int code = c.getResponseCode();
            checkInterrupted();

            if (code == 429) {
                throw new ReCaptchaException("Rate limited", request.url());
            }

            Map<String, List<String>> headers = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet()) {
                checkInterrupted();
                if (h.getKey() != null) {
                    headers.put(h.getKey(), h.getValue());
                }
            }

            String text = "";
            try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                if (in != null) {
                    text = read(in);
                }
            }

            checkInterrupted();
            return new Response(
                    code, c.getResponseMessage(), headers, text, c.getURL().toString());
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;

        while (true) {
            checkInterrupted();
            n = in.read(buffer);
            checkInterrupted();

            if (n == -1) {
                break;
            }

            if (out.size() + n > MAX_BYTES) {
                throw new IOException("Response too large");
            }

            out.write(buffer, 0, n);
        }

        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("HTTP request interrupted");
        }
    }
}
