import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Test helper: when the server announces its port, check whether it is
 * already accepting connections at that exact moment.
 */
public class ServerStartProbe {
    public static void main(String[] args) throws Exception {
        PrintStream original = System.err;
        AtomicBoolean reachable = new AtomicBoolean(false);
        StringBuilder line = new StringBuilder();
        System.setErr(new PrintStream(new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                original.write(b);
                if (b == '\n') {
                    String text = line.toString();
                    if (text.startsWith("PORT: ")) {
                        int port = Integer.parseInt(text.substring("PORT: ".length()).trim());
                        try {
                            HttpClient client = HttpClient.newBuilder()
                                .connectTimeout(Duration.ofMillis(500))
                                .build();
                            HttpResponse<String> response = client.send(
                                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"))
                                    .timeout(Duration.ofMillis(500))
                                    .GET()
                                    .build(),
                                HttpResponse.BodyHandlers.ofString());
                            reachable.set(response.statusCode() == 200);
                        } catch (Exception unreachable) {
                            reachable.set(false);
                        }
                    }
                    line.setLength(0);
                } else if (b != '\r') {
                    line.append((char) b);
                }
            }
        }));

        try {
            Server.start(1, 0, Path.of(args[0]));
            original.println("REACHABLE=" + reachable.get());
        } finally {
            Server.stop();
        }
        System.exit(0);
    }
}
