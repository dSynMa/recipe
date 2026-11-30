package recipe.analysis;

import org.junit.Test;

import static recipe.analysis.TranslationTestModels.*;

public class P2PQuantifiedObservationTest {

    private String model(String getLocation, String observation) {
        return String.join("\n",
            "channels: c",
            "message-structure: value: boolean",
            "communication-variables: ready: boolean",
            "",
            "agent Sender",
            "    local: sent: boolean",
            "    init: !sent",
            "    relabel: ready <- TRUE",
            "    receive-guard: TRUE",
            "    repeat: send: <TRUE> SUPPLY@(any)(value := TRUE)[sent := TRUE]",
            "",
            "agent Receiver",
            "    local: received: boolean",
            "    init: !received",
            "    relabel: ready <- !received",
            "    receive-guard: channel == c",
            "    repeat: receive: <value> GET@" + getLocation + " [received := value]",
            "",
            "system = Sender(sender, TRUE) | Receiver(receiver, TRUE)",
            "",
            "SPEC G (" + observation + " true);");
    }

    @Test
    public void universalQuantifierUsesTheGetterPredicateAssignments() throws Exception {
        String output = ToNuXmv.transform(parse(model("(@ready)", "<forall(ready)>")));
        assertValid(output);
        assertCtl(output, "EX obs0", true);
    }

    @Test
    public void universalQuantifierRejectsAssignmentsOutsideTheGetterPredicate() throws Exception {
        String output = ToNuXmv.transform(parse(model("(@ready)", "<forall(!ready)>")));
        assertValid(output);
        assertCtl(output, "AG !obs0", true);
    }

    @Test
    public void existentialQuantifierUsesTheGetterPredicateAssignments() throws Exception {
        String output = ToNuXmv.transform(parse(model("(@ready)", "<exists(ready)>")));
        assertValid(output);
        assertCtl(output, "EX obs0", true);
    }

    @Test
    public void existentialQuantifierRejectsAssignmentsOutsideTheGetterPredicate() throws Exception {
        String output = ToNuXmv.transform(parse(model("(@ready)", "<exists(!ready)>")));
        assertValid(output);
        assertCtl(output, "AG !obs0", true);
    }

    @Test
    public void unrestrictedGetterQuantifiesOverAllAssignments() throws Exception {
        String output = ToNuXmv.transform(parse(model("TRUE", "<forall(ready)>")));
        assertValid(output);
        assertCtl(output, "AG !obs0", true);
    }

    @Test
    public void unrestrictedGetterExistentialFindsAnAssignment() throws Exception {
        String output = ToNuXmv.transform(parse(model("TRUE", "<exists(ready)>")));
        assertValid(output);
        assertCtl(output, "EX obs0", true);
    }

    @Test
    public void observationsSeeBothGetterAndSupplierPayloads() throws Exception {
        String model = String.join("\n",
            "channels: c",
            "message-structure: S : location, G : location",
            "",
            "agent Sender",
            "    local: sent: boolean",
            "    init: !sent",
            "    receive-guard: TRUE",
            "    repeat: send: <TRUE> SUPPLY@(any)(S := myself)[]",
            "",
            "agent Receiver",
            "    local: got: boolean",
            "    init: !got",
            "    receive-guard: channel == c",
            "    repeat: receive: <TRUE> GET@(true)(G := myself)[]",
            "",
            "system = Sender(s, TRUE) | Receiver(g, TRUE)",
            "",
            "SPEC G (<S = s & G = g>true);");

        String output = ToNuXmv.transform(parse(model));
        assertValid(output);
        assertCtl(output, "EX obs0", true);
    }
}
