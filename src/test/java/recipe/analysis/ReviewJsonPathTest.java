package recipe.analysis;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import recipe.lang.System;
import recipe.lang.ltol.BigAnd;

import static org.junit.Assert.*;

/**
 * Regression tests for the JSON/editor path issues raised in the review of
 * recipe#51. These tests intentionally expose the current behaviour.
 */
public class ReviewJsonPathTest {

    private static JSONObject resource(String name) throws Exception {
        try (InputStream input = ReviewJsonPathTest.class.getResourceAsStream(name)) {
            assertNotNull(name, input);
            return new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static JSONObject twoway() throws Exception {
        return resource("/recipe/analysis/deserialization/twoway.json");
    }

    private static JSONObject bool(String value) {
        return new JSONObject().put("$type", "BoolLiteral").put("value", value);
    }

    private static JSONObject number(long value) {
        return new JSONObject().put("$type", "NumberLiteral").put("value", value);
    }

    private static JSONObject uminus(JSONObject expr) {
        return new JSONObject()
            .put("$type", "UMinus")
            .put("operator", "-")
            .put("expr", expr);
    }

    private static JSONObject spec(JSONObject expr) {
        return new JSONObject()
            .put("$type", "Ltol")
            .put("quants", new JSONArray())
            .put("expr", expr);
    }

    private static JSONObject modelWithSpec(JSONObject model, JSONObject spec) {
        return model.put("specs", new JSONArray().put(spec));
    }

    private static System deserialize(JSONObject model) {
        try {
            return System.deserialize(model);
        } catch (Exception failure) {
            throw new AssertionError("Deserialization unexpectedly failed: " + failure.getMessage(), failure);
        }
    }

    private static String transform(System system) {
        try {
            return ToNuXmv.transform(system);
        } catch (Exception failure) {
            throw new AssertionError("Translation unexpectedly failed: " + failure.getMessage(), failure);
        }
    }

    @Test
    public void quantifiersAreAppliedOutsideIn() throws Exception {
        System system = deserialize(
            resource("/recipe/analysis/review/quantifier-order.json"));
        assertTrue("forall should wrap exists",
            system.getSpecs().get(1) instanceof BigAnd);
    }

    @Test
    public void untilIsDeserialized() throws Exception {
        System system = deserialize(
            resource("/recipe/analysis/review/until.json"));
        assertEquals(2, system.getSpecs().size());
    }

    @Test
    public void unaryMinusIsDeserialized() throws Exception {
        deserialize(modelWithSpec(twoway(), spec(uminus(number(1)))));
    }

    @Test
    public void unaryMinusOfALiteralIsFolded() throws Exception {
        System system = deserialize(modelWithSpec(twoway(), spec(uminus(number(1)))));
        assertEquals("-1", system.getSpecs().get(0).toString());
    }

    @Test
    public void unaryMinusOfTheMinimumIntegerIsValid() throws Exception {
        System system = deserialize(modelWithSpec(twoway(), spec(uminus(number(2147483648L)))));
        assertEquals("-2147483648", system.getSpecs().get(0).toString());
    }

    @Test
    public void unaryMinusOverflowIsRejected() throws Exception {
        assertThrows(IllegalArgumentException.class, () ->
            System.deserialize(modelWithSpec(twoway(), spec(uminus(number(2147483649L))))));
    }

    @Test
    public void anyKindQuantifiersAreDeserialized() throws Exception {
        JSONObject quantifier = new JSONObject()
            .put("$type", "LtolQuant")
            .put("op", "forall")
            .put("name", "a")
            .put("anyKind", "Agent");
        JSONObject quantified = new JSONObject()
            .put("$type", "Ltol")
            .put("quants", new JSONArray().put(quantifier))
            .put("expr", bool("true"));

        deserialize(modelWithSpec(twoway(), quantified));
    }

    @Test
    public void integerLiteralOverflowIsRejectedByTheIntegerParser() throws Exception {
        assertThrows(IllegalArgumentException.class, () ->
            System.deserialize(modelWithSpec(twoway(), spec(number(2147483648L)))));
    }

    @Test
    public void rangeBoundOverflowIsRejectedByTheIntegerParser() throws Exception {
        JSONObject model = twoway();
        JSONObject range = model.getJSONArray("agents").getJSONObject(0)
            .getJSONArray("locals").getJSONObject(2).getJSONObject("rangeType");
        range.put("lower", 4294967296L);
        range.put("upper", 4294967297L);

        assertThrows(IllegalArgumentException.class, () -> System.deserialize(model));
    }

    @Test
    public void channelObservationReadsTheSerializedChanField() throws Exception {
        JSONObject model = twoway();
        model.put("enums", new JSONArray().put(new JSONObject()
            .put("$type", "Enum")
            .put("name", "channel")
            .put("cases", new JSONArray().put(new JSONObject()
                .put("$type", "Case")
                .put("name", "c")))));
        JSONObject observation = new JSONObject()
            .put("$type", "ChannelObs")
            .put("operator", "==")
            .put("chan", new JSONObject().put("$refText", "c"));
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));

        deserialize(modelWithSpec(model, spec(diamond)));
    }

    @Test
    public void channelObservationUsesTheChanVariable() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "ChannelObs")
            .put("operator", "==")
            .put("bcast", "*");
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));

        System system = deserialize(modelWithSpec(twoway(), spec(diamond)));
        String spec = system.getSpecs().get(0).toString();
        assertTrue(spec, spec.contains("<chan = *>"));
    }


    @Test
    public void channelObservationRequiresAnOperator() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "ChannelObs")
            .put("bcast", "*");
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));

        assertThrows(Exception.class, () ->
            System.deserialize(modelWithSpec(twoway(), spec(diamond))));
    }

    @Test
    public void channelObservationRejectsTheLegacyChannelField() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "ChannelObs")
            .put("operator", "==")
            .put("channel", new JSONObject().put("$refText", "c"));
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));

        assertThrows(Exception.class, () ->
            System.deserialize(modelWithSpec(twoway(), spec(diamond))));
    }

    @Test
    public void observationInequalityIsPreserved() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "ChannelObs")
            .put("operator", "!=")
            .put("bcast", "*");
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));

        System system = deserialize(modelWithSpec(twoway(), spec(diamond)));
        String spec = system.getSpecs().get(0).toString();
        assertTrue(spec, spec.contains("!= *"));
    }

    @Test
    public void forwardGuardReferencesAreResolved() throws Exception {
        JSONObject model = twoway();
        model.put("guards", new JSONArray()
            .put(new JSONObject()
                .put("$type", "Guard")
                .put("name", "g1")
                .put("params", new JSONArray())
                .put("body", new JSONObject()
                    .put("$type", "GuardCall")
                    .put("guard", new JSONObject().put("$refText", "g2"))
                    .put("args", new JSONArray())))
            .put(new JSONObject()
                .put("$type", "Guard")
                .put("name", "g2")
                .put("params", new JSONArray())
                .put("body", bool("true"))));

        deserialize(model);
    }

    @Test
    public void ltolEqualityOperatorsAreDeserialized() throws Exception {
        JSONObject left = new JSONObject()
            .put("$type", "Globally")
            .put("operator", "G")
            .put("expr", bool("true"));
        JSONObject right = new JSONObject()
            .put("$type", "Globally")
            .put("operator", "G")
            .put("expr", bool("false"));
        JSONObject comparison = new JSONObject()
            .put("$type", "BinExpr")
            .put("operator", "==")
            .put("left", left)
            .put("right", right);

        deserialize(modelWithSpec(twoway(), spec(comparison)));
    }

    @Test
    public void messageFieldsAreRejectedInAgentInitializers() throws Exception {
        JSONObject model = twoway();
        model.getJSONArray("agents").getJSONObject(0).put("init", new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "NAME")));

        assertThrows(Exception.class, () -> System.deserialize(model));
    }

    @Test
    public void messageFieldsAreAllowedInObservationDescriptors() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "A"));
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");

        String output = transform(deserialize(modelWithSpec(model, spec(diamond))));
        TranslationTestModels.assertValid(output);
    }

    @Test
    public void messageFieldsAreRejectedInPlainSpecExpressions() throws Exception {
        JSONObject field = new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "A"));
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");

        assertThrows(Exception.class, () ->
            System.deserialize(modelWithSpec(model, spec(field))));
    }

    @Test
    public void messageFieldsCannotBeAssignedFromOtherMessageFields() throws Exception {
        JSONObject model = twoway();
        JSONObject get = findFirst(model.getJSONArray("agents").getJSONObject(0), "Get");
        assertNotNull(get);
        get.getJSONArray("data").getJSONObject(0).put("right", new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "NAME")));

        assertThrows(Exception.class, () -> System.deserialize(model));
    }

    @Test
    public void missingAgentInitializerDefaultsToTrue() throws Exception {
        JSONObject model = twoway();
        model.getJSONArray("agents").getJSONObject(0).remove("init");

        System system = deserialize(model);
        assertEquals(recipe.lang.expressions.predicate.Condition.getTrue().toString(),
            system.getAgentInstances().get(0).getAgent().getInit().toString());
        TranslationTestModels.assertValid(transform(system));
    }

    @Test
    public void jsonGetMyselfIsRejectedLikeGetSelf() throws Exception {
        System system = deserialize(
            resource("/recipe/analysis/review/get-myself.json"));
        Exception translation = assertThrows(Exception.class, () -> ToNuXmv.transform(system));
        assertEquals("GET@SELF is not allowed.", translation.getMessage());

        Exception interpreter = assertThrows(Exception.class,
            () -> new recipe.interpreter.Interpreter(system));
        assertEquals("GET@SELF is not allowed.", interpreter.getMessage());
    }

    @Test
    public void p2pObservationFiresWhenASupplyGetPairRuns() throws Exception {
        System system = deserialize(
            resource("/recipe/analysis/review/twoway-p2p.json"));
        String output = transform(system);
        TranslationTestModels.assertCtl(output, "EX obs0", true);
    }

    @Test
    public void instanceNamesMustBeValidConstants() throws Exception {
        JSONObject model = twoway();
        model.getJSONArray("system").getJSONObject(0).put("name", "one-two");

        assertThrows(IllegalArgumentException.class, () -> System.deserialize(model));
    }

    @Test
    public void instanceNamesAreVisibleInsideAgentBodies() throws Exception {
        JSONObject model = twoway();
        JSONObject update = findFirst(model.getJSONArray("agents").getJSONObject(0), "UpdateAssign");
        assertNotNull(update);
        update.put("left", new JSONObject().put("$refText", "loc1"));
        update.put("right", new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "two")));

        deserialize(model);
    }


    @Test
    public void getterObservationIsEvaluatedForGetTransitions() throws Exception {
        System system = deserialize(
            resource("/recipe/analysis/review/twoway-getter.json"));
        String output = transform(system);
        TranslationTestModels.assertCtl(output, "EX obs0", true);
    }

    @Test
    public void qualifiedReferencesUseTheInstanceDeclarationType() throws Exception {
        JSONObject model = twoway();
        JSONObject agent = model.getJSONArray("agents").getJSONObject(0);
        agent.getJSONArray("locals").put(new JSONObject()
            .put("$type", "Local")
            .put("name", "flag")
            .put("builtinType", "bool"));
        model.put("guards", new JSONArray().put(new JSONObject()
            .put("$type", "Guard")
            .put("name", "isSet")
            .put("params", new JSONArray().put(new JSONObject()
                .put("$type", "Param")
                .put("name", "v")
                .put("builtinType", "bool")))
            .put("body", new JSONObject()
                .put("$type", "Ref")
                .put("variable", new JSONObject().put("$refText", "v")))));
        JSONObject qualified = new JSONObject()
            .put("$type", "QualifiedRef")
            .put("instance", new JSONObject().put("$refText", "one"))
            .put("variable", new JSONObject().put("$refText", "flag"));
        JSONObject call = new JSONObject()
            .put("$type", "GuardCall")
            .put("guard", new JSONObject().put("$refText", "isSet"))
            .put("args", new JSONArray().put(qualified));

        deserialize(modelWithSpec(model, spec(call)));
    }


    @Test
    public void getterObservationForBroadcastIsResolved() throws Exception {
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");
        JSONObject observation = new JSONObject()
            .put("$type", "GetterObs")
            .put("operator", "==")
            .put("getter", new JSONObject().put("$refText", "r"));
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));
        model.getJSONArray("specs").put(spec(diamond));

        String output = transform(deserialize(model));
        TranslationTestModels.assertValid(output);
    }


    @Test
    public void jsonCannotAssignToMyself() throws Exception {
        JSONObject model = twoway();
        JSONObject update = findFirst(model.getJSONArray("agents").getJSONObject(0), "UpdateAssign");
        assertNotNull(update);
        update.put("left", new JSONObject().put("$refText", "myself"));

        assertThrows(IllegalArgumentException.class, () -> System.deserialize(model));
    }

    @Test
    public void jsonOmitsMyselfFromTheStoreWhenUnused() throws Exception {
        System system = System.deserialize(
            resource("/recipe/analysis/deserialization/broadcast.json"));
        assertFalse(system.getAgentInstances().get(0).getAgent().getStore()
            .getAttributes().containsKey(recipe.Config.myselfKeyword));
    }

    @Test
    public void jsonKeepsMyselfInTheStoreWhenUsed() throws Exception {
        System system = System.deserialize(twoway());
        assertTrue(system.getAgentInstances().get(0).getAgent().getStore()
            .getAttributes().containsKey(recipe.Config.myselfKeyword));
    }


    @Test
    public void p2pIsFalseForBroadcast() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "LiteralObs")
            .put("value", "p2p");
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");

        String output = transform(deserialize(modelWithSpec(model, spec(diamond))));
        TranslationTestModels.assertValid(output);
        TranslationTestModels.assertCtl(output, "AG !obs0", true);
    }

    @Test
    public void negatedP2pIsTrueForBroadcast() throws Exception {
        JSONObject observation = new JSONObject()
            .put("$type", "Neg")
            .put("expr", new JSONObject()
                .put("$type", "LiteralObs")
                .put("value", "p2p"));
        JSONObject diamond = new JSONObject()
            .put("$type", "Diamond")
            .put("obs", observation)
            .put("expr", bool("true"));
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");

        String output = transform(deserialize(modelWithSpec(model, spec(diamond))));
        TranslationTestModels.assertValid(output);
        TranslationTestModels.assertCtl(output, "EX obs0", true);
    }


    @Test
    public void messageFieldsAreRejectedInReceiveGuards() throws Exception {
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");
        model.getJSONArray("agents").getJSONObject(0).put("recvguard", new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "A")));

        assertThrows(Exception.class, () -> System.deserialize(model));
    }

    @Test
    public void messageFieldsAreRejectedInInstanceInitializers() throws Exception {
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");
        model.getJSONArray("system").getJSONObject(0).put("init", new JSONObject()
            .put("$type", "Ref")
            .put("variable", new JSONObject().put("$refText", "A")));

        assertThrows(Exception.class, () -> System.deserialize(model));
    }


    private JSONObject withoutReceiverInstance() throws Exception {
        JSONObject model = resource("/recipe/analysis/deserialization/broadcast.json");
        JSONArray system = model.getJSONArray("system");
        for (int i = system.length() - 1; i >= 0; i--) {
            if (system.getJSONObject(i).getJSONObject("agent").getString("$refText").equals("Receiver")) {
                system.remove(i);
            }
        }
        return model;
    }

    private JSONObject quantifiedReceiverSpec(String op, boolean body) {
        JSONObject quantifier = new JSONObject()
            .put("$type", "LtolQuant")
            .put("op", op)
            .put("name", "a")
            .put("kinds", new JSONArray().put(new JSONObject().put("$refText", "Receiver")));
        return new JSONObject()
            .put("$type", "Ltol")
            .put("quants", new JSONArray().put(quantifier))
            .put("expr", bool(body ? "true" : "false"));
    }

    @Test
    public void forallOverAgentTypeWithoutInstancesIsTrue() throws Exception {
        JSONObject model = withoutReceiverInstance();
        String output = transform(deserialize(modelWithSpec(model, quantifiedReceiverSpec("forall", false))));
        TranslationTestModels.assertValid(output);
        assertTrue(output, output.contains("LTLSPEC TRUE"));
    }

    @Test
    public void existsOverAgentTypeWithoutInstancesIsFalse() throws Exception {
        JSONObject model = withoutReceiverInstance();
        String output = transform(deserialize(modelWithSpec(model, quantifiedReceiverSpec("exists", true))));
        TranslationTestModels.assertValid(output);
        assertTrue(output, output.contains("LTLSPEC FALSE"));
    }

    private static JSONObject findFirst(Object value, String type) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            if (type.equals(object.optString("$type"))) return object;
            for (String key : object.keySet()) {
                JSONObject found = findFirst(object.get(key), type);
                if (found != null) return found;
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                JSONObject found = findFirst(array.get(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
