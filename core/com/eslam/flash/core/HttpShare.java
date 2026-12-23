package com.eslam.flash.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Local HTTP server so an iPhone (or any browser) can download files from the phone and upload
 * files to it over the local hotspot. No internet involved: everything stays on the LAN.
 */
public final class HttpShare {

    public interface Listener {
        void onUpload(String name, long size);

        void onError(Throwable t);
    }

    private final int port;
    private final File dir;
    private final Listener listener;
    private final List<File> offered = new CopyOnWriteArrayList<>();

    private volatile ServerSocket server;
    private volatile boolean running;

    public HttpShare(int port, File dir, Listener listener) {
        this.port = port;
        this.dir = dir;
        this.listener = listener;
    }

    public void start() throws IOException {
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(port), 32);
        server = ss;
        running = true;
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    Socket s = ss.accept();
                    Thread c = new Thread(() -> serve(s), "flash-http");
                    c.setDaemon(true);
                    c.start();
                } catch (IOException e) {
                    if (!running && listener != null) listener.onError(e);
                }
            }
        }, "flash-http-accept");
        t.setDaemon(true);
        t.start();
    }

    public int port() {
        return server == null ? port : server.getLocalPort();
    }

    public void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    public void offer(List<File> files) {
        offered.clear();
        if (files != null) offered.addAll(files);
    }

    public void addOffered(File f) {
        if (f != null && f.exists() && !offered.contains(f)) offered.add(f);
    }

    // ------------------------------------------------------------------ request handling

    private void serve(Socket s) {
        try {
            s.setSoTimeout(0);
            s.setKeepAlive(true);
            s.setTcpNoDelay(true);
            InputStream raw = new BufferedInputStream(s.getInputStream(), 64 * 1024);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 64 * 1024);

            String requestLine = readLine(raw);
            if (requestLine == null || requestLine.isEmpty()) {
                s.close();
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                s.close();
                return;
            }
            String method = parts[0];
            String target = parts[1];

            long contentLength = -1;
            boolean chunked = false;
            String line;
            while ((line = readLine(raw)) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c <= 0) continue;
                String name = line.substring(0, c).trim().toLowerCase(Locale.US);
                String value = line.substring(c + 1).trim();
                if (name.equals("content-length")) {
                    try {
                        contentLength = Long.parseLong(value);
                    } catch (NumberFormatException ignored) {
                    }
                } else if (name.equals("transfer-encoding") && value.toLowerCase(Locale.US).contains("chunked")) {
                    chunked = true;
                }
            }

            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }

            if (path.equals("/") || path.equals("/index.html")) {
                byte[] body = page().getBytes(StandardCharsets.UTF_8);
                header(out, 200, "OK", "text/html; charset=utf-8", body.length);
                if (!method.equals("HEAD")) out.write(body);
                out.flush();
            } else if (path.equals("/f")) {
                serveDownload(out, method, query);
            } else if (path.equals("/u")) {
                serveUpload(raw, out, query, contentLength, chunked);
            } else if (path.equals("/hotspot-detect.html") || path.equals("/library/test/success.html")
                    || path.equals("/generate_204") || path.equals("/ncsi.txt") || path.equals("/success.txt")) {
                byte[] body = "Success".getBytes(StandardCharsets.UTF_8);
                header(out, 200, "OK", "text/html; charset=utf-8", body.length);
                if (!method.equals("HEAD")) out.write(body);
                out.flush();
            } else if (path.equals("/ping")) {
                byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
                header(out, 200, "OK", "text/plain; charset=utf-8", body.length);
                out.write(body);
                out.flush();
            } else {
                byte[] body = "not found".getBytes(StandardCharsets.UTF_8);
                header(out, 404, "Not Found", "text/plain; charset=utf-8", body.length);
                out.write(body);
                out.flush();
            }
            s.close();
        } catch (Throwable t) {
            if (listener != null) listener.onError(t);
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void serveDownload(OutputStream out, String method, String query) throws IOException {
        int index = -1;
        for (String kv : query.split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equals("i")) {
                try {
                    index = Integer.parseInt(kv.substring(e + 1));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (index < 0 || index >= offered.size()) {
            byte[] body = "not found".getBytes(StandardCharsets.UTF_8);
            header(out, 404, "Not Found", "text/plain; charset=utf-8", body.length);
            out.write(body);
            out.flush();
            return;
        }
        File f = offered.get(index);
        if (!f.exists()) {
            byte[] body = "gone".getBytes(StandardCharsets.UTF_8);
            header(out, 404, "Not Found", "text/plain; charset=utf-8", body.length);
            out.write(body);
            out.flush();
            return;
        }
        long length = f.length();
        String encoded = java.net.URLEncoder.encode(f.getName(), "UTF-8").replace("+", "%20");
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 200 OK\r\n");
        h.append("Content-Type: application/octet-stream\r\n");
        h.append("Content-Length: ").append(length).append("\r\n");
        h.append("Content-Disposition: attachment; filename=\"").append(f.getName().replace("\"", "")).append("\"; filename*=UTF-8''").append(encoded).append("\r\n");
        h.append("Accept-Ranges: bytes\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        if (!method.equals("HEAD")) {
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
        }
        out.flush();
    }

    private void serveUpload(InputStream raw, OutputStream out, String query, long contentLength, boolean chunked)
            throws IOException {
        String name = null;
        for (String kv : query.split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equals("name")) {
                name = URLDecoder.decode(kv.substring(e + 1), "UTF-8");
            }
        }
        if (name == null || name.trim().isEmpty()) name = "file";
        File target = unique(Proto.sanitize(name));
        long written = 0;
        try (FileOutputStream fos = new FileOutputStream(target)) {
            byte[] buf = new byte[1 << 20];
            if (chunked) {
                written = readChunked(raw, fos, buf);
            } else if (contentLength >= 0) {
                long left = contentLength;
                while (left > 0) {
                    int want = (int) Math.min(buf.length, left);
                    int n = raw.read(buf, 0, want);
                    if (n < 0) throw new IOException("upload ended early");
                    fos.write(buf, 0, n);
                    left -= n;
                    written += n;
                }
            } else {
                int n;
                while ((n = raw.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    written += n;
                }
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            throw e;
        }
        byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
        header(out, 200, "OK", "text/plain; charset=utf-8", body.length);
        out.write(body);
        out.flush();
        if (listener != null) listener.onUpload(target.getName(), written);
    }

    private long readChunked(InputStream in, OutputStream out, byte[] buf) throws IOException {
        long total = 0;
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) throw new IOException("bad chunk");
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
            long size = Long.parseLong(sizeLine.trim(), 16);
            if (size == 0) {
                readLine(in);
                return total;
            }
            long left = size;
            while (left > 0) {
                int want = (int) Math.min(buf.length, left);
                int n = in.read(buf, 0, want);
                if (n < 0) throw new IOException("chunk ended early");
                out.write(buf, 0, n);
                left -= n;
                total += n;
            }
            readLine(in);
        }
    }

    private File unique(String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            File c = new File(dir, base + " (" + i + ")" + ext);
            if (!c.exists()) return c;
        }
        return new File(dir, System.currentTimeMillis() + "-" + name);
    }

    // ------------------------------------------------------------------ helpers

    private static void header(OutputStream out, int code, String reason, String type, long length)
            throws IOException {
        String h = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.UTF_8));
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) break;
        }
        if (c < 0 && sb.length() == 0) return null;
        return sb.toString();
    }

    private String page() {
        StringBuilder rows = new StringBuilder();
        int i = 0;
        for (File f : offered) {
            if (!f.exists()) continue;
            rows.append("<a class=\"row\" href=\"/f?i=").append(i).append("\">")
                    .append("<span class=\"name\">").append(esc(f.getName())).append("</span>")
                    .append("<span class=\"size\">").append(Proto.human(f.length())).append("</span>")
                    .append("</a>");
            i++;
        }
        if (rows.length() == 0) rows.append("<div class=\"empty\">—</div>");
        return "<!doctype html><html dir=\"rtl\" lang=\"ar\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1\">"
                + "<title>Flash</title><style>"
                + "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}"
                + "body{margin:0;padding:18px;font-family:-apple-system,'Segoe UI',Tahoma,sans-serif;"
                + "background:#F6F7FB;color:#12203B}"
                + "h1{font-size:26px;text-align:center;margin:4px 0 18px;color:#0B2A5B}"
                + ".h{font-size:14px;color:#6B7488;margin:18px 0 8px}"
                + ".row{display:flex;justify-content:space-between;align-items:center;background:#fff;"
                + "border:1px solid #DCE2EC;border-radius:14px;padding:16px;margin-bottom:10px;"
                + "text-decoration:none;color:#12203B;font-size:17px}"
                + ".name{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;padding-left:10px}"
                + ".size{color:#6B7488;font-size:14px;white-space:nowrap}"
                + ".empty{color:#9AA3B5;text-align:center;padding:10px}"
                + ".box{background:#fff;border:1px solid #DCE2EC;border-radius:14px;padding:16px;margin-top:8px}"
                + "input[type=file]{width:100%;font-size:16px;margin-bottom:14px}"
                + "button{width:100%;height:58px;border:0;border-radius:14px;background:#1B6EF3;color:#fff;"
                + "font-size:19px;font-weight:700}"
                + "button:disabled{background:#9DBBF0}"
                + ".p{margin-top:12px;font-size:15px;color:#1B6EF3;text-align:center;min-height:20px}"
                + "</style></head><body>"
                + "<h1>Flash</h1>"
                + "<div class=\"h\">الملفات</div>" + rows
                + "<div class=\"h\">ارفع</div>"
                + "<div class=\"box\"><input id=\"pick\" type=\"file\" multiple>"
                + "<button id=\"send\">ارفع</button><div class=\"p\" id=\"p\"></div></div>"
                + "<script>"
                + "var pick=document.getElementById('pick'),btn=document.getElementById('send'),p=document.getElementById('p');"
                + "btn.onclick=function(){var fs=pick.files;if(!fs||!fs.length)return;btn.disabled=true;var i=0;"
                + "function next(){if(i>=fs.length){location.reload();return;}var f=fs[i++];"
                + "var x=new XMLHttpRequest();x.open('POST','/u?name='+encodeURIComponent(f.name));"
                + "x.upload.onprogress=function(e){if(e.lengthComputable){p.textContent=f.name+' '+Math.round(e.loaded*100/e.total)+'%';}};"
                + "x.onload=function(){next();};x.onerror=function(){p.textContent='مش عارف يرفع';btn.disabled=false;};"
                + "x.send(f);}next();};"
                + "</script></body></html>";
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
