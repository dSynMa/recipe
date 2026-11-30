import org.apache.commons.cli.*;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Scanner;
import java.util.logging.LogManager;
import java.util.logging.Logger;

import org.json.JSONArray;
import org.json.JSONObject;
import org.petitparser.context.ParseError;
import org.petitparser.context.Result;
import org.petitparser.parser.Parser;
import recipe.RCheckInterop;
import recipe.analysis.NuXmvInteraction;
import recipe.analysis.ToNuXmv;
import recipe.interpreter.Interpreter;
import recipe.lang.utils.Pair;

public class CLIApp
{
    static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    static {
        try {
            InputStream properties = CLIApp.class.getResourceAsStream("/logging.properties");
            LogManager.getLogManager().readConfiguration(properties);
        } catch (IOException e) {
            Logger.getGlobal().severe(e.toString());
        }
    }

    static String npm = isWindows() ? "npm.cmd" : "npm";

    /**
     * Directory used by {@code -tmp}. The option advertises {@code $TMPDIR},
     * but Java's temp-file APIs otherwise use {@code java.io.tmpdir}.
     */
    static Path tempDirectory() {
        String tmpdir = System.getenv("TMPDIR");
        if (tmpdir == null || tmpdir.trim().isEmpty()) {
            tmpdir = System.getProperty("java.io.tmpdir");
        }
        return Path.of(tmpdir);
    }

    public static void main( String[] args ) throws Exception
    {
        Options options = new Options();

        Option input = new Option("i", "input", true, "info: input recipe script file\nargs: <recipe script>");
        Option inputJson = new Option("j", "json", true, "info: input system as JSON file\nargs: <json file>");
        Option nuxmv = new Option("n", "smv", false, "info: output to smv file");
        Option dot = new Option("d", "dot", false, "info: output agents DOT files");
        Option mc = new Option("mc", "mc", false, "info: model checks input script file");
        Option bmc = new Option("bmc", "bmc", true, "info: bounded model checks input script file\nargs: bound (by default 10)");
        Option simulation = new Option("sim", "simulate", false, "info: opens file in simulation mode");
        Option gui = new Option("g", "gui", false, "info: opens gui");
        Option api = new Option("a", "api", false, "info: runs api server");
        Option threads = new Option("t", "threads", true, "info: how many threads to use in model-checking (default=num of hw threads)");
        Option port = new Option("p", "port", true, "info: port the server will listen to (default 54044, 0 for a free port)");
        Option tmp = new Option("tmp", false, "info: generate files in $TMPDIR");
        Option cex = new Option("cex", true, "nuxmv counterexample to be translated\nargs: <text file>");

//        input.setRequired(true);

        options.addOption(input);
        options.addOption(inputJson);
        options.addOption(nuxmv);
        options.addOption(dot);
        options.addOption(mc);
        options.addOption(bmc);
        options.addOption(simulation);
        options.addOption(gui);
        options.addOption(api);
        options.addOption(threads);
        options.addOption(port);
        options.addOption(tmp);
        options.addOption(cex);

        CommandLineParser parser = new DefaultParser();
        HelpFormatter formatter = new HelpFormatter();
        CommandLine cmd = null;

        try {
            cmd = parser.parse(options, args);
        } catch (ParseException e) {
            System.out.println(e.getMessage());
            formatter.printHelp("recipe", options);

            System.exit(1);
        }

        if (cmd.hasOption("i") && cmd.hasOption("j")) {
            System.err.println("Options -i and -j are mutually exclusive.");
            System.exit(1);
        }

        if (cmd.hasOption("api")) {
            int numThreads = Runtime.getRuntime().availableProcessors();
            if (cmd.hasOption("t")) {
                numThreads = Integer.parseInt(cmd.getOptionValue("t"));
            }
            int serverPort = 54044;
            if (cmd.hasOption("p")) {
                serverPort = Integer.parseInt(cmd.getOptionValue("p"));
            }
            Path jsonPath = cmd.hasOption("j") ? Path.of(cmd.getOptionValue("j")) : null;
            Server.start(numThreads, serverPort, jsonPath);
            return;
        }

        if(cmd.hasOption("gui")){
            Server.start();
            ProcessBuilder processBuilder = new ProcessBuilder();
            File dir = new File(System.getProperty("user.dir") + File.separator + "frontend-react");

            processBuilder.directory(dir);
            processBuilder.command(npm, "start");
            Process exec = processBuilder.start();

            exec.getInputStream().transferTo(System.out);
        } else if(!cmd.hasOption("i") && !cmd.hasOption("j")){
            formatter.printHelp("recipe", options);

            System.exit(1);
        } else {

            Path inputFilePath = cmd.hasOption("i") ? Path.of(cmd.getOptionValue("i")) : null;
            Path jsonPath = cmd.hasOption("j") ? Path.of(cmd.getOptionValue("j")) : null;
            String name = (inputFilePath != null ? inputFilePath : jsonPath)
                .getFileName().toString().split("\\.")[0];

            String transform = "";
            recipe.lang.System system = null;
            try {
                if (jsonPath != null) {
                    system = recipe.lang.System.deserialize(RCheckInterop.parseJson(jsonPath));
                } else {
                    String script = String.join("\n", Files.readAllLines(inputFilePath));
                    Parser systemParser = recipe.lang.System.parser().end();
                    Result r = systemParser.parse(script);
                    if (r.isFailure()) {
                        System.out.println(r.getMessage());
                        System.out.println(r.getPosition());
                        System.out.println("Could not parse the following: \n" + script.substring(r.getPosition()));
                        return;
                    }
                    system = r.get();
                }

                transform = ToNuXmv.transform(system);
            } catch (Exception e) {
                System.out.println(e.getMessage());
                System.exit(1);
            }

            String tempPrefix = "rcheck-" + name;
            if (cmd.hasOption("smv")) {
                Path smvPath;
                if (cmd.hasOption("tmp")) {
                    smvPath = Files.createTempFile(tempDirectory(), tempPrefix, ".smv");
                    System.err.println(smvPath);
                } else {
                    smvPath = Path.of(name + ".smv");
                }
                Files.write(smvPath, transform.getBytes(StandardCharsets.UTF_8));
            }
            if (cmd.hasOption("dot")) {
                Path directory;
                if (cmd.hasOption("tmp")) {
                    directory = Files.createTempDirectory(tempDirectory(), tempPrefix);
                } else if (!Files.exists(Path.of(name))) {
                    directory = Files.createDirectory(Path.of(name));
                } else {
                    directory = Path.of(name);
                }
                JSONArray json = new JSONArray(system.toDOT());
                for(int i = 0; i < json.length(); i++){
                    String agentName = new JSONObject(json.getString(i)).getString("name");
                    String agentDot = new JSONObject(json.getString(i)).getString("graph");
                    Path dotPath = directory.resolve(agentName + ".dot");
                    Files.write(dotPath, agentDot.getBytes(StandardCharsets.UTF_8));
                    System.err.println(dotPath);
                }
            }
            if (cmd.hasOption("cex")) {
                try {
                    String cexText = Files.readString(Path.of(cmd.getOptionValue("cex")));
                    Interpreter interpreter = Interpreter.ofTrace(system, cexText);
                    System.out.println(new JSONArray(interpreter.traceToJSON()).toString(2));
                } catch (Exception e) {
                    System.err.println("Error translating counterexample:");
                    System.err.println(e.getMessage());
                    System.exit(1);
                }
            }
            Scanner scanner = new Scanner(System.in);
            NuXmvInteraction nuXmvInteraction = null;
            if (cmd.hasOption("mc")) {
                try {
                    if (system.getSpecs() == null || system.getSpecs().size() == 0) {
                        System.out.println("No specifications to model check.");
                    } else {
                        StringBuilder out = new StringBuilder();
                        var specifications = ToNuXmv.ltolToLTLAndObservationVariables(system.getSpecs()).getLeft();
                        nuXmvInteraction = new NuXmvInteraction(system);
                        try {
                            for (var specification : specifications) {
                                String spec = specification.toNuXmv();
                                int bound = 0;
                                if (system.isSymbolic()) {
                                    System.out.println("There is a symbolic specification, and thus bounded model checking will be used. Please specify an integer bound: ");
                                    bound = Integer.parseInt(scanner.nextLine().trim());
                                }
                                Pair<Boolean, String> result = nuXmvInteraction.modelCheck(spec, false, bound);
                                out.append(spec).append(result.getLeft() ? ":\n" : " (error) :\n")
                                        .append(result.getRight()).append('\n');
                            }
                        } finally {
                            if (!cmd.hasOption("sim")) nuXmvInteraction.stopNuXmvThread();
                        }
                        System.out.println(out);
                    }
                } catch (ParseError parseError) {
                    System.out.println(parseError.getFailure().toString());
                } catch (Exception e) {
                    System.out.println(e.getMessage());
                }
            }
            if (cmd.hasOption("bmc")) {
                try {
                    if (system.getSpecs() == null || system.getSpecs().size() == 0) {
                        System.out.println("No specifications to model check.");
                    } else {
                        String out = "";
                        nuXmvInteraction = new NuXmvInteraction(system);
                        for (int i = 0; i < system.getSpecs().size(); i++) {
                            String spec = system.getSpecs().get(i).toString();
                            if(!system.getSpecs().get(i).isPureLTL()){
                                System.out.println("LTOL model checking not supported yet, skipping model checking of:\n" + spec);
                                continue;
                            }
                            int bound = 10;
                            try {
                                bound = Integer.parseInt(cmd.getOptionValue("bmc"));
                            } catch (Exception e) {
                                System.out.println(cmd.getOptionValue("bmc") + " is not a valid bound. Using a bound of 10.");
                            }

                            Pair<Boolean, String> result = nuXmvInteraction.modelCheck(spec, true, bound);
                            if (result.getLeft()) {
                                out += spec + ":\n" + result.getRight() + "\n";
                            } else {
                                out += spec + " (error) :\n" + result.getRight() + "\n";
                            }
                        }
                        if (!cmd.hasOption("sim")) nuXmvInteraction.stopNuXmvThread();
                        System.out.println(out);
                    }
                } catch (ParseError parseError) {
                    System.out.println(parseError.getFailure().toString());
                } catch (Exception e) {
                    System.out.println(e.getMessage());
                }
            }
            if (cmd.hasOption("sim")) {
                if (nuXmvInteraction == null) {
                    nuXmvInteraction = new NuXmvInteraction(system);
                }

                System.out.println("You have started simulation interactive mode, exit by pressing <ctrl+c>.");
                System.out.println("Write any constraint you wish of the initial state and press <enter> to continue.");
                if (!scanner.hasNextLine()) {
                    scanner.close();
                    return;
                }
                String constraint = scanner.nextLine();
                Pair<Boolean, String> result = nuXmvInteraction.simulation_pick_init_state(constraint);
                if (!result.getLeft()) {
                    System.out.println(result.getRight());
                    scanner.close();
                    return;
                }

                while (true) {
                    System.out.println("Write any constraint you wish of the next state and press <enter> to continue.");
                    if (!scanner.hasNextLine()) break;
                    constraint = scanner.nextLine();
                    result = nuXmvInteraction.simulation_next(constraint);
                    System.out.println(result.getRight());
                    if (!result.getLeft()) {
                        scanner.close();
                        return;
                    }
                }
                scanner.close();
            }
        }
    }
}
