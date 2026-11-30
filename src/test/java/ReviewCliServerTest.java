import flak.App;
import flak.AppFactory;
import flak.Flak;
import org.json.JSONObject;
import org.junit.Test;
import recipe.Config;
import recipe.RCheckInterop;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/**
 * Regression tests for CLI and server issues raised in the review of recipe#51.
 */
public class ReviewCliServerTest {

    private static final Path MODEL = Path.of(
        "src/test/resources/recipe/analysis/send-receive.rcp");
    private static final Path TWOWAY_JSON = Path.of(
        "src/test/resources/recipe/analysis/deserialization/twoway.json");

    private static ProcessBuilder process(String... arguments) {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String[] command = new String[arguments.length + 3];
        command[0] = java;
        command[1] = "-cp";
        command[2] = System.getProperty("java.class.path");
        System.arraycopy(arguments, 0, command, 3, arguments.length);
        return new ProcessBuilder(command).redirectErrorStream(true);
    }

    private static String output(Process process) throws Exception {
        try (InputStream input = process.getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test(timeout = 30000)
    public void cliRejectsBothInputFlags() throws Exception {
        Process process = process("CLIApp",
            "-i", MODEL.toString(),
            "-j", TWOWAY_JSON.toString()).start();
        String output = output(process);
        int exit = process.waitFor();
        assertNotEquals(output, 0, exit);
    }

    @Test(timeout = 30000)
    public void cliAcceptsShortSourceFileNamesWithTmp() throws Exception {
        Path directory = Files.createTempDirectory("rcheck-short-name-");
        Path model = directory.resolve("a.rcp");
        Files.copy(MODEL, model);
        try {
            Process process = process("CLIApp", "-i", "a.rcp", "-n", "-tmp")
                .directory(directory.toFile())
                .start();
            String output = output(process);
            int exit = process.waitFor();
            assertEquals(output, 0, exit);
            assertFalse(output, output.contains("Prefix string too short"));
            assertTrue(output, output.contains("rcheck-a"));
        } finally {
            deleteTree(directory);
        }
    }

    @Test(timeout = 30000)
    public void cliHonoursTmpdirForGeneratedFiles() throws Exception {
        Path tmpdir = Files.createTempDirectory("rcheck-tmpdir-");
        try {
            ProcessBuilder builder = process("CLIApp", "-i", MODEL.toAbsolutePath().toString(), "-n", "-tmp");
            builder.environment().put("TMPDIR", tmpdir.toAbsolutePath().toString());
            Process process = builder.start();
            String output = output(process);
            int exit = process.waitFor();
            assertEquals(output, 0, exit);
            assertTrue("Generated file was not placed under $TMPDIR:\n" + output,
                output.contains(tmpdir.toAbsolutePath().toString()));
        } finally {
            deleteTree(tmpdir);
        }
    }

    @Test(timeout = 30000)
    public void serverReportsItsPortOnlyAfterListening() throws Exception {
        Process process = process("ServerStartProbe", TWOWAY_JSON.toAbsolutePath().toString()).start();
        String output = output(process);
        assertEquals(output, 0, process.waitFor());
        assertTrue(output, output.contains("REACHABLE=true"));
    }

    @Test(timeout = 30000)
    public void setSystemPreservesPlusInJsonMode() throws Exception {
        Path directory = Files.createTempDirectory("rcheck-set-system-");
        Path fakeCli = directory.resolve("cli.sh");
        Files.writeString(fakeCli, String.join("\n",
            "#!/bin/sh",
            "file=\"$2\"",
            "if grep -q 'count + 2' \"$file\"; then",
            "  cat \"" + TWOWAY_JSON.toAbsolutePath() + "\"",
            "else",
            "  echo 'script was decoded twice' >&2",
            "  exit 1",
            "fi"));
        fakeCli.toFile().setExecutable(true);

        String previous = Config.rcheckPath;
        Config.rcheckPath = fakeCli.toAbsolutePath().toString();
        Server server = new Server();
        Field jsonInput = Server.class.getDeclaredField("jsonInput");
        jsonInput.setAccessible(true);
        jsonInput.setBoolean(server, true);
        App app = start(server);
        try {
            String script = URLEncoder.encode("count + 2", StandardCharsets.UTF_8);
            URI uri = URI.create("http://127.0.0.1:" + app.getServer().getPort()
                + "/setSystem?script=" + script);
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(response.body(), 200, response.statusCode());
            JSONObject result = new JSONObject(response.body());
            assertFalse(response.body(), result.has("error"));
        } finally {
            stop(app, server);
            Config.rcheckPath = previous;
            deleteTree(directory);
        }
    }


    @Test(timeout = 30000)
    public void serverErrorResponsesAreValidJson() throws Exception {
        String previous = Config.rcheckPath;
        Path directory = Files.createTempDirectory("rcheck-error-json-");
        Config.rcheckPath = directory.resolve("missing\"cli").toAbsolutePath().toString();
        Server server = new Server();
        Field jsonInput = Server.class.getDeclaredField("jsonInput");
        jsonInput.setAccessible(true);
        jsonInput.setBoolean(server, true);
        App app = start(server);
        try {
            URI uri = URI.create("http://127.0.0.1:" + app.getServer().getPort()
                + "/setSystem?script=anything");
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(response.body(), 200, response.statusCode());
            JSONObject result = new JSONObject(response.body());
            assertTrue(response.body(), result.has("error"));
        } finally {
            stop(app, server);
            Config.rcheckPath = previous;
            deleteTree(directory);
        }
    }


    @Test(timeout = 30000)
    public void configPathHandlesPlusSignsInTheCodeSource() throws Exception {
        Path directory = Files.createTempDirectory("rcheck+config-");
        Path classes = Files.createDirectories(directory.resolve("classes/recipe"));
        Path source = Path.of(Config.class.getProtectionDomain().getCodeSource().getLocation().toURI())
            .resolve("recipe/Config.class");
        Files.copy(source, classes.resolve("Config.class"));
        Path cli = directory.resolve("cli.js");
        Files.writeString(cli, "");

        try {
            String javaCommand = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            String classpath = directory.resolve("classes") + java.io.File.pathSeparator
                + System.getProperty("java.class.path");
            Process process = new ProcessBuilder(javaCommand, "-cp", classpath, "ConfigProbe")
                .redirectErrorStream(true)
                .start();
            String output = output(process);
            assertEquals(output, 0, process.waitFor());
            assertEquals(output, cli.toRealPath().toString(), output.trim());
        } finally {
            deleteTree(directory);
        }
    }

    @Test(timeout = 30000)
    public void rcheckInteropDeletesTemporaryFileWhenParsingFails() throws Exception {
        String previousCli = Config.rcheckPath;
        Path tmpdir = Path.of(System.getProperty("java.io.tmpdir"));
        java.util.Set<Path> before = interopTemporaryFiles(tmpdir);
        Path directory = Files.createTempDirectory("rcheck-interop-");
        try {
            Config.rcheckPath = directory.resolve("missing-cli").toAbsolutePath().toString();
            assertThrows(Exception.class, () -> RCheckInterop.parseAndDeserialize("not a model"));
            java.util.Set<Path> after = interopTemporaryFiles(tmpdir);
            after.removeAll(before);
            assertTrue("Temporary .rcp files were left behind: " + after, after.isEmpty());
        } finally {
            Config.rcheckPath = previousCli;
            deleteTree(directory);
        }
    }

    private static java.util.Set<Path> interopTemporaryFiles(Path tmpdir) throws Exception {
        java.util.Set<Path> files = new java.util.HashSet<>();
        try (Stream<Path> entries = Files.list(tmpdir)) {
            entries.filter(file -> file.getFileName().toString().startsWith("rcheck")
                && file.toString().endsWith(".rcp")).forEach(files::add);
        }
        return files;
    }

    private static App start(Server server) throws Exception {
        AppFactory factory = Flak.getFactory();
        factory.setLocalAddress(new InetSocketAddress("127.0.0.1", 0));
        App app = factory.createApp();
        app.scan(server);
        app.start();
        return app;
    }

    private static void stop(App app, Server server) throws Exception {
        app.getServer().stop();
        Field service = Server.class.getDeclaredField("service");
        service.setAccessible(true);
        ((ExecutorService) service.get(server)).shutdownNow();
    }

    private static void deleteTree(Path directory) throws Exception {
        try (Stream<Path> files = Files.walk(directory)) {
            files.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) {
                }
            });
        }
    }
}
