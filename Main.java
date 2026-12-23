import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

public class Main {
    static class User { int id; String name, email, password, teach, learn; }
    static class Req { int id, from, to; String status = "pending"; }
    static List<User> users = new ArrayList<>();
    static List<Req> reqs = new ArrayList<>();
    static Map<String, User> sessions = new HashMap<>();

    public static void main(String[] args) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 5000), 0);
        s.createContext("/", Main::handle);
        s.start();
        System.out.println("Open http://127.0.0.1:5000");
    }

    static void handle(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        if (path.equals("/")) { send(x, 200, "text/html", Files.readString(Path.of("static/index.html"))); return; }
        String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String cookie = x.getRequestHeaders().getFirst("Cookie");
        String sid = "";
        if (cookie != null) {
            Matcher m = Pattern.compile("sid=([\\w-]+)").matcher(cookie);
            if (m.find()) sid = m.group(1);
        }
        User me = sessions.get(sid);

        if (path.equals("/api/register")) {
            User u = new User();
            u.name = get(body, "name"); u.email = get(body, "email").toLowerCase();
            u.teach = get(body, "teach"); u.learn = get(body, "learn");
            String pw = get(body, "password");
            if (u.name.isBlank() || u.email.isBlank() || pw.isBlank() || u.teach.isBlank() || u.learn.isBlank()) { fail(x, "Fill in all fields"); return; }
            if (find(u.email) != null) { fail(x, "Email already registered"); return; }
            u.password = hash(pw); u.id = users.size() + 1; users.add(u);
            login(x, u);
        } else if (path.equals("/api/login")) {
            User u = find(get(body, "email").toLowerCase());
            if (u == null || !u.password.equals(hash(get(body, "password")))) { fail(x, "Wrong email or password"); return; }
            login(x, u);
        } else if (path.equals("/api/logout")) {
            sessions.remove(sid); ok(x);
        } else if (me == null) {
            fail(x, "Please log in");
        } else if (path.equals("/api/dashboard")) {
            dashboard(x, me);
        } else if (path.startsWith("/api/request/")) {
            int to = Integer.parseInt(path.substring(13));
            for (Req r : reqs)
                if ((r.from == me.id && r.to == to) || (r.from == to && r.to == me.id)) { fail(x, "A request already exists"); return; }
            Req r = new Req(); r.id = reqs.size() + 1; r.from = me.id; r.to = to; reqs.add(r);
            ok(x);
        } else if (path.startsWith("/api/accept/")) {
            int id = Integer.parseInt(path.substring(12));
            for (Req r : reqs) if (r.id == id && r.to == me.id) r.status = "accepted";
            ok(x);
        } else {
            send(x, 404, "application/json", "{\"error\":\"Not found\"}");
        }
    }

    static void dashboard(HttpExchange x, User me) throws IOException {
        List<String> matches = new ArrayList<>(), others = new ArrayList<>(), list = new ArrayList<>();
        for (User u : users) {
            if (u == me) continue;
            boolean match = common(u.teach, me.learn) && common(u.learn, me.teach);
            (match ? matches : others).add("{\"id\":" + u.id + ",\"name\":" + q(u.name) + ",\"teach\":" + q(u.teach)
                + ",\"learn\":" + q(u.learn) + ",\"match\":" + match + "}");
        }
        matches.addAll(others);
        for (Req r : reqs) {
            if (r.from != me.id && r.to != me.id) continue;
            boolean sent = r.from == me.id;
            User o = users.get((sent ? r.to : r.from) - 1);
            list.add("{\"id\":" + r.id + ",\"sent\":" + sent + ",\"status\":" + q(r.status) + ",\"name\":" + q(o.name)
                + ",\"email\":" + q(r.status.equals("accepted") ? o.email : "") + "}");
        }
        send(x, 200, "application/json", "{\"name\":" + q(me.name) + ",\"people\":[" + String.join(",", matches)
            + "],\"requests\":[" + String.join(",", list) + "]}");
    }

    static boolean common(String a, String b) {
        Set<String> s = new HashSet<>(Arrays.asList(a.toLowerCase().trim().split("\\s*,\\s*")));
        s.retainAll(Arrays.asList(b.toLowerCase().trim().split("\\s*,\\s*")));
        return !s.isEmpty();
    }
    static User find(String email) {
        for (User u : users) if (u.email.equals(email)) return u;
        return null;
    }
    static String get(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1).replaceAll("\\\\(.)", "$1") : "";
    }
    static String q(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }
    static String hash(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(h);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    static void login(HttpExchange x, User u) throws IOException {
        String sid = UUID.randomUUID().toString();
        sessions.put(sid, u);
        x.getResponseHeaders().add("Set-Cookie", "sid=" + sid + "; Path=/; HttpOnly; SameSite=Strict");
        ok(x);
    }
    static void ok(HttpExchange x) throws IOException { send(x, 200, "application/json", "{\"ok\":true}"); }
    static void fail(HttpExchange x, String m) throws IOException { send(x, 400, "application/json", "{\"error\":" + q(m) + "}"); }
    static void send(HttpExchange x, int code, String type, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        x.sendResponseHeaders(code, b.length);
        x.getResponseBody().write(b);
        x.close();
    }
}
