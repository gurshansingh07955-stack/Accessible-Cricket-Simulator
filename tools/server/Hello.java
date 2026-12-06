import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.Executors;

/**
 * Online mode, host test: the smallest possible web server. It answers every request with a few facts, so we can measure on the free host: how long it takes to
 * start, how long it takes to wake after sleeping (the "uptimeSeconds" in the answer is small right after a wake-up), how much memory and how many CPUs it gets.
 * No libraries, only what comes with Java. It is not the game server.
 */
public class Hello {
    private static final long STARTED = System.currentTimeMillis();

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "10000"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", exchange -> {
            Runtime rt = Runtime.getRuntime();
            String json = "{\"ok\":true,"
                + "\"what\":\"Accessible Cricket Simulator online mode, host test\","
                + "\"startedAt\":\"" + Instant.ofEpochMilli(STARTED) + "\","
                + "\"now\":\"" + Instant.now() + "\","
                + "\"uptimeSeconds\":" + ((System.currentTimeMillis() - STARTED) / 1000) + ","
                + "\"javaVersion\":\"" + System.getProperty("java.version") + "\","
                + "\"cpus\":" + rt.availableProcessors() + ","
                + "\"maxMemoryMb\":" + (rt.maxMemory() / (1024 * 1024)) + ","
                + "\"path\":\"" + exchange.getRequestURI().getPath().replace("\"", "") + "\"}";
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, "HEAD".equals(exchange.getRequestMethod()) ? -1 : body.length);
            if (!"HEAD".equals(exchange.getRequestMethod())) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("Hello server started on port " + port + " at " + Instant.now());
    }
}
