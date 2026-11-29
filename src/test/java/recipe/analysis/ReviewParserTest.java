package recipe.analysis;

import java.util.Arrays;

import org.junit.Test;
import org.petitparser.context.Result;

import recipe.Config;
import recipe.lang.expressions.location.AnyLocation;
import recipe.lang.expressions.location.Location;
import recipe.lang.expressions.location.NamedLocation;
import recipe.lang.types.Boolean;
import recipe.lang.types.Enum;
import recipe.lang.utils.TypingContext;

import static org.junit.Assert.*;
import static recipe.analysis.TranslationTestModels.source;

/**
 * Regression tests for parser-side issues raised in the review of recipe#51.
 */
public class ReviewParserTest {

    private static Result parse(String script) throws Exception {
        return recipe.lang.System.parser().end().parse(script);
    }

    private static void assertRejected(String script) throws Exception {
        try {
            Result result = parse(script);
            assertFalse(result.toString(), result.isSuccess());
        } catch (Exception expected) {
            // The parser rejected the input.
        }
    }

    private static String rootSource(String name) throws Exception {
        try (java.io.InputStream input = ReviewParserTest.class.getResourceAsStream(
                "/recipe/analysis/" + name + ".rcp")) {
            assertNotNull(name, input);
            return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @Test
    public void javaParserAllowsForwardInstanceReferencesInInitializers() throws Exception {
        String script = String.join("\n",
            "channels: c",
            "message-structure: NAME : location",
            "",
            "agent Node",
            "    local: x : location, y : location",
            "    init: x = myself & y = myself",
            "    receive-guard: true",
            "    repeat: (",
            "        s: <TRUE> SUPPLY@(any)(NAME := myself)[y := NAME]",
            "        +",
            "        g: <TRUE> GET@(true)(NAME := myself)[y := NAME]",
            "    )",
            "",
            "system = Node(one, y = two) | Node(two, y = one)",
            "",
            "SPEC F (one-y = two & two-y = one);");

        Result parsed = parse(script);
        assertTrue(parsed.toString(), parsed.isSuccess());
    }

    @Test
    public void javaParserReservesMyselfEvenWithoutLocationType() throws Exception {
        String script = rootSource("send-receive")
            .replace("local: sent: boolean", "local: sent: boolean, myself: boolean");

        assertRejected(script);
    }

    @Test
    public void javaParserRejectsAssignmentsToMyself() throws Exception {
        String script = String.join("\n",
            "channels: c",
            "message-structure: NAME : location",
            "",
            "agent Node",
            "    local: x : location, y : location",
            "    init: x = myself & y = myself",
            "    receive-guard: true",
            "    repeat: (",
            "        s: <TRUE> SUPPLY@(any)(NAME := myself)[y := NAME, myself := myself]",
            "        +",
            "        g: <TRUE> GET@(true)(NAME := myself)[y := NAME]",
            "    )",
            "",
            "system = Node(one, true) | Node(two, true)",
            "",
            "SPEC F (one-y = two & two-y = one);");
        String base = script.replace(", myself := myself", "");

        assertTrue(parse(base).toString(), parse(base).isSuccess());
        assertRejected(script);
    }


    @Test
    public void getPayloadReferencingACommunicationVariableIsNotSilentlyIgnored() throws Exception {
        String script = rootSource("supply-get")
            .replace("GET@TRUE [received := value]",
                "GET@TRUE(value := @ready) [received := value]");
        recipe.lang.System system = parse(script).get();
        try {
            String output = ToNuXmv.transform(system);
            assertTrue("GET payload was silently dropped:\n" + output, output.contains("ready"));
        } catch (Exception rejection) {
            assertTrue(String.valueOf(rejection.getMessage()),
                rejection.getMessage().contains("GET@TRUE")
                    || rejection.getMessage().toLowerCase().contains("payload"));
        }
    }

    @Test
    public void namedLocationsMustHaveLocationType() throws Exception {
        TypingContext context = new TypingContext();
        context.set("x", Boolean.getType());

        Result parsed = NamedLocation.parser(context).end().parse("x");
        assertTrue(parsed.toString(), parsed.isFailure());
    }

    @Test
    public void anyLocationDoesNotConsumeAnAgentNamePrefix() throws Exception {
        Enum.clear();
        Enum locations = new Enum(Config.locationLabel, Arrays.asList("anyAgent"));
        TypingContext context = new TypingContext();
        context.set("anyAgent", locations);

        Result parsed = Location.parser(context).end().parse("anyAgent");
        assertTrue(parsed.toString(), parsed.isSuccess());
        assertTrue(parsed.get() instanceof NamedLocation);
        assertFalse(parsed.get() instanceof AnyLocation);
    }

    @Test
    public void locationKeywordConflictIsReportedAsReserved() throws Exception {
        assertReservedMessage(String.join("\n",
            "channels: c",
            "enum location { a }",
            "agent A",
            "    local: sent: boolean",
            "    init: !sent",
            "    receive-guard: TRUE",
            "    repeat: send: <TRUE> c! TRUE() [sent := TRUE]",
            "system = A(a, TRUE)"));
    }

    @Test
    public void channelKeywordConflictIsReportedAsReserved() throws Exception {
        assertReservedMessage(String.join("\n",
            "channels: c",
            "enum channel { c }",
            "agent A",
            "    local: sent: boolean",
            "    init: !sent",
            "    receive-guard: TRUE",
            "    repeat: send: <TRUE> c! TRUE() [sent := TRUE]",
            "system = A(a, TRUE)"));
    }

    private static void assertReservedMessage(String script) throws Exception {
        String message;
        try {
            Result parsed = parse(script);
            assertTrue(parsed.toString(), parsed.isFailure());
            message = parsed.getMessage();
        } catch (Exception failure) {
            message = failure.getMessage();
        }
        assertTrue(String.valueOf(message), message.toLowerCase().contains("reserved"));
    }
}
