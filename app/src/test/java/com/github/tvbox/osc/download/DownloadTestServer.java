package com.github.tvbox.osc.download;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

final class DownloadTestServer implements Closeable {
    interface Handler { Result handle(String path, Map<String, String> headers) throws Exception; }
    static final class Result {
        final int status;
        final Map<String, String> headers;
        final byte[] body;
        Result(int status, Map<String, String> headers, byte[] body) { this.status = status; this.headers = headers; this.body = body; }
        static Result body(byte[] body) { return new Result(200, new LinkedHashMap<String, String>(), body); }
    }

    private final ServerSocket socket;
    private final Handler handler;
    private volatile boolean running = true;

    DownloadTestServer(Handler handler) throws Exception {
        this.handler = handler;
        socket = new ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"));
        Thread worker = new Thread(() -> {
            while (running) {
                try {
                    final Socket client = socket.accept();
                    Thread request = new Thread(() -> serve(client));
                    request.setDaemon(true);
                    request.start();
                } catch (Exception ignored) { if (running) throw new RuntimeException(ignored); }
            }
        });
        worker.setDaemon(true);
        worker.start();
    }

    private void serve(Socket client) {
        try {
            BufferedReader input = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
            String first = input.readLine();
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = input.readLine()) != null && !line.isEmpty()) {
                int separator = line.indexOf(':');
                if (separator > 0) headers.put(line.substring(0, separator).trim().toLowerCase(java.util.Locale.US), line.substring(separator + 1).trim());
            }
            String path = first == null ? "" : first.split(" ")[1];
            Result result = handler.handle(path, headers);
            if (result == null) result = Result.body(new byte[0]);
            OutputStream output = client.getOutputStream();
            StringBuilder status = new StringBuilder("HTTP/1.1 ").append(result.status).append(result.status == 200 ? " OK\r\n" : " Response\r\n");
            for (Map.Entry<String, String> header : result.headers.entrySet()) status.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
            boolean chunked = "chunked".equals(result.headers.get("Transfer-Encoding"));
            if (!chunked) status.append("Content-Length: ").append(result.body.length).append("\r\n");
            status.append("Connection: close\r\n\r\n");
            output.write(status.toString().getBytes(StandardCharsets.US_ASCII));
            if (chunked) output.write((Integer.toHexString(result.body.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
            output.write(result.body);
            if (chunked) output.write("\r\n0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            output.flush();
        } catch (Exception ignored) { }
        finally { try { client.close(); } catch (Exception ignored) { } }
    }

    DownloadRequest request(String path) {
        return new DownloadRequest("fixture", "clip", "Test clip", "http://127.0.0.1:" + port() + path, null);
    }

    int port() { return socket.getLocalPort(); }
    @Override public void close() throws java.io.IOException { running = false; socket.close(); }
}
