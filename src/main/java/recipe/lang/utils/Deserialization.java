package recipe.lang.utils;

import static recipe.Config.channelLabel;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import recipe.Config;
import recipe.lang.expressions.Expression;
import recipe.lang.expressions.Predicate;
import recipe.lang.expressions.TypedValue;
import recipe.lang.expressions.TypedVariable;
import recipe.lang.expressions.arithmetic.Addition;
import recipe.lang.expressions.arithmetic.Division;
import recipe.lang.expressions.arithmetic.Multiplication;
import recipe.lang.expressions.arithmetic.Subtraction;
import recipe.lang.expressions.predicate.And;
import recipe.lang.expressions.predicate.GuardReference;
import recipe.lang.expressions.predicate.Implies;
import recipe.lang.expressions.predicate.IsEqualTo;
import recipe.lang.expressions.predicate.IsGreaterOrEqualThan;
import recipe.lang.expressions.predicate.IsGreaterThan;
import recipe.lang.expressions.predicate.IsLessOrEqualThan;
import recipe.lang.expressions.predicate.IsLessThan;
import recipe.lang.expressions.predicate.IsNotEqualTo;
import recipe.lang.expressions.predicate.Not;
import recipe.lang.expressions.predicate.Or;
import recipe.lang.ltol.Atom;
import recipe.lang.ltol.BigAnd;
import recipe.lang.ltol.BigOr;
import recipe.lang.ltol.Eventually;
import recipe.lang.ltol.Globally;
import recipe.lang.ltol.LTOL;
import recipe.lang.ltol.Necessary;
import recipe.lang.ltol.Next;
import recipe.lang.ltol.Observation;
import recipe.lang.ltol.Possibly;
import recipe.lang.agents.Agent;
import recipe.lang.types.Boolean;
import recipe.lang.types.BoundedInteger;
import recipe.lang.types.Enum;
import recipe.lang.types.Guard;
import recipe.lang.types.Integer;
import recipe.lang.types.Type;
import recipe.lang.types.UnionType;
import recipe.lang.utils.exceptions.MismatchingTypeException;
import recipe.lang.utils.exceptions.ParsingException;

public class Deserialization {
    public static void checkType(JSONObject jObj, String expected) throws ParsingException {
        String objType = jObj.optString("$type");
        if (!expected.equals(objType)) {
            throw new ParsingException(String.format(
                "Wrong $type (expected %s, got %s)", expected, objType));
        }
    }

    /** Parse an integer literal instead of allowing getInt() to wrap. */
    private static int integerValue(String text) {
        try {
            return (java.lang.Integer) Integer.getType().interpret(text);
        } catch (MismatchingTypeException e) {
            throw new IllegalArgumentException("Invalid integer literal '" + text
                + "': " + e.getMessage(), e);
        }
    }

    private static int jsonInteger(JSONObject object, String key) {
        return integerValue(String.valueOf(object.get(key)).trim());
    }

    public static Type deserializeType(JSONObject jObj) throws Exception {
        if (jObj.has("customType")) {
            JSONObject customType = jObj.getJSONObject("customType");
            return Enum.getEnum(customType.getString("$refText"));
        } else if (jObj.has("rangeType")) {
            JSONObject jRange = jObj.getJSONObject("rangeType");
            return new BoundedInteger(jsonInteger(jRange, "lower"), jsonInteger(jRange, "upper"));
        } else if (jObj.has("builtinType")) {
            String bt = jObj.getString("builtinType");
            switch (bt) {
                case "int":
                    return recipe.lang.types.Integer.getType();
                case "bool":
                    return recipe.lang.types.Boolean.getType();
                case "location":
                    return Enum.getEnum(Config.locationLabel);
                default:
                    throw new Exception("Unexpected builtinType " + bt);
            }
        } else {
            throw new ParsingException("Unexpected type for " + jObj.optString("name"));
        }
    }

    public static Expression deserializeRef(String name, TypingContext ctx) throws Exception {
        if (name.equals(Config.broadcast)) {
            return new TypedValue<Type>(Enum.getEnum(Config.channelLabel), name);
        }
        Type type = ctx.get(name);
        if (type == null) {
            throw new Exception(name + " has no type in context " + ctx);
        }
        if (type instanceof Enum) {
            try {
                ((Enum) type).interpret(name);
                return new TypedValue<Type>(type, name);
            }
            catch (MismatchingTypeException e) {
            }
        }
        return new TypedVariable<Type>(type, name);
    }

    private static Expression<Boolean> observationEquality(JSONObject jExpr,
                                                           Expression lhs,
                                                           Expression rhs)
            throws ParsingException, MismatchingTypeException {
        String operator = jExpr.optString("operator", null);
        if (operator == null) {
            throw new ParsingException("Missing operator in " + jExpr.optString("$type", "observation"));
        }
        switch (operator) {
            case "=":
            case "==":
                return new IsEqualTo(lhs, rhs);
            case "!=":
                return new IsNotEqualTo(lhs, rhs);
            default:
                throw new ParsingException("Unexpected observation operator: " + operator);
        }
    }

    public static Expression deserializeExpr(JSONObject jExpr, TypingContext context)
            throws MismatchingTypeException, ParsingException, Exception {
        Type type;
        switch (jExpr.getString("$type")) {
            case "NumberLiteral":
                int literal = jsonInteger(jExpr, "value");
                return new TypedValue<Integer>(Integer.getType(), String.valueOf(literal));
            case "UMinus": {
                JSONObject operand = jExpr.getJSONObject("expr");
                if ("NumberLiteral".equals(operand.optString("$type"))) {
                    String raw = String.valueOf(operand.get("value")).trim();
                    String negated = raw.startsWith("-") ? raw.substring(1) : "-" + raw;
                    return new TypedValue<Integer>(Integer.getType(),
                        String.valueOf(integerValue(negated)));
                }
                return new Subtraction(
                    (Expression<recipe.lang.types.Number>) (Expression) new TypedValue<Integer>(
                        Integer.getType(), "0"),
                    (Expression<recipe.lang.types.Number>) (Expression) deserializeExpr(operand, context));
            }
            case "Myself":
                context.markUsed(Config.myselfKeyword);
                return new TypedVariable<Enum>(Enum.getEnum(Config.locationLabel), Config.myselfKeyword);
            case "BoolLiteral":
                return new TypedValue<Boolean>(recipe.lang.types.Boolean.getType(), jExpr.optString("value"));
            case "Broadcast":
                return new TypedValue<Enum>(Enum.getEnum(Config.channelLabel), Config.broadcast);
            case "ChannelRef":
            case "Ref":
                if (jExpr.has("variable")) {
                    String name = jExpr.getJSONObject("variable").getString("$refText");
                    return deserializeRef(name, context);
                } else if (jExpr.has("currentChannel")) {
                    return new TypedVariable<Type>(Enum.getEnum(Config.channelLabel), Config.chanLabel);
                }
            case "Neg":
                return new Not(deserializeExpr(jExpr.getJSONObject("expr"), context));
            case "Expr":
                return deserializeExpr(jExpr.getJSONObject("left"), context);
            case "GuardCall":
                JSONArray jValues = jExpr.getJSONArray("args");
                Expression[] values = new Expression[jValues.length()];
                for (int i = 0; i < jValues.length(); i++) {
                    values[i] = deserializeExpr(jValues.getJSONObject(i), context);
                }
                Guard guardType = (Guard) context.get(jExpr.getJSONObject("guard").getString("$refText"));
                return new GuardReference(guardType, values);
            case "PropVarRef":
                String name = jExpr.getJSONObject("variable").getString("$refText");
                // Communication variables are referenced with an @ prefix; keep it
                // so ConcreteStore can evaluate the agent's relabelling.
                type = context.get(name.startsWith("@") ? name.substring(1) : name);
                return new TypedVariable<Type>(type, name);
            case "AutomatonState":
                return new TypedVariable<Integer>(
                    Integer.getType(),
                    jExpr.getJSONObject("instance").getString("$refText") + "-automaton-state");
            case "QualifiedRef":
                String instance = jExpr.getJSONObject("instance").getString("$refText");
                String variable = jExpr.getJSONObject("variable").getString("$refText");
                Type instanceType = context.get(instance);
                if (instanceType instanceof Enum) {
                    Agent instanceAgent = Config.getAgent(((Enum) instanceType).name());
                    if (instanceAgent != null) {
                        TypedVariable local = instanceAgent.getStore().getAttributes().get(variable);
                        if (local != null) {
                            return new TypedVariable<Type>(local.getType(), instance + '-' + variable);
                        }
                    }
                }
                // Quantifier-bound instances are resolved during expansion.
                return new TypedVariable(null, instance + '-' + variable);
            case "BinExpr":
            case "CompoundExpr":
            case "Comparison":
            case "BinObs":
                Expression lhs = deserializeExpr(jExpr.getJSONObject("left"), context);
                if (!jExpr.has("operator")) {
                    return lhs;
                }
                String op = jExpr.getString("operator");
                Expression rhs = deserializeExpr(jExpr.getJSONObject("right"), context);
                switch (op) {
                    case "=": // TODO remove single =?
                    case "==":
                        return new IsEqualTo(lhs, rhs);
                    case "!=":
                        return new IsNotEqualTo(lhs, rhs);
                    case ">=":
                        return new IsGreaterOrEqualThan(lhs, rhs);
                    case "<=":
                        return new IsLessOrEqualThan(lhs, rhs);
                    case ">":
                        return new IsGreaterThan(lhs, rhs);
                    case "<":
                        return new IsLessThan(lhs, rhs);
                    case "&":
                        return new And(lhs, rhs);
                    case "|":
                        return new Or(lhs, rhs);
                    case "->":
                        return new Implies(lhs, rhs);
                    case "+":
                        return new Addition(lhs, rhs);
                    case "-":
                        return new Subtraction(lhs, rhs);
                    case "*":
                        return new Multiplication(lhs, rhs);
                    case "/":
                        return new Division(lhs, rhs);
                    default:
                        throw new ParsingException("unexpected operator in Expr: " + op);
                }
            case "LiteralObs":
                String value = jExpr.getString("value");
                recipe.lang.types.Boolean boolType = recipe.lang.types.Boolean.getType();
                switch (value) {
                    case "true":
                        return new TypedValue<recipe.lang.types.Boolean>(boolType, "true");
                    case "false":
                        return new TypedValue<Boolean>(boolType, "false");
                    case "p2p":
                        return new TypedVariable<Type>(boolType, Config.p2pLabel);
                    default:
                        throw new ParsingException(
                            String.format("Cannot deserialize %s into Expression\nFull node:%s", jExpr.getString("$type"), jExpr));
                }
            case "SenderObs":
                String sender = jExpr.getJSONObject("sender").getString("$refText");
                Expression senderExpr = deserializeRef(sender, context);
                return observationEquality(jExpr,
                    new TypedVariable<Type>(Config.getAgentType(), "sender"), senderExpr);
            case "GetterObs":
                String getter = jExpr.getJSONObject("getter").getString("$refText");
                Expression getterExpr = deserializeRef(getter, context);
                return observationEquality(jExpr,
                    new TypedVariable<Type>(Config.getAgentType(), "getter"), getterExpr);
            case "ChannelObs":
                Enum chanEnum = Enum.getEnum(Config.channelLabel);
                Expression channelLhs = new TypedVariable<Type>(chanEnum, Config.chanLabel);
                if (jExpr.has("bcast")) {
                    TypedValue<Type> bcast = new TypedValue<Type>(
                        Enum.getEnum(Config.channelLabel), Config.broadcast);
                    return observationEquality(jExpr, channelLhs, bcast);
                }
                if (!jExpr.has("chan")) {
                    throw new ParsingException("ChannelObs requires 'chan' or 'bcast'");
                }
                String chanName = jExpr.getJSONObject("chan").getString("$refText");
                return observationEquality(jExpr,
                    channelLhs, deserializeRef(chanName, context));
            case "ExistsObs":
                    return new Predicate("exists", deserializeExpr(jExpr.getJSONObject("expr"), context));
            case "ForallObs":
                return new Predicate("forall", deserializeExpr(jExpr.getJSONObject("expr"), context));
            default:
                throw new ParsingException(
                        String.format("Cannot deserialize %s into Expression\nFull node:%s", jExpr.getString("$type"), jExpr));
        }
    }


    public static Type deserializeQType (JSONArray jQTypes, TypingContext ctx) {
        UnionType t = new UnionType();
        for (int j = 0; j < jQTypes.length(); j++) {
            String kind = jQTypes.getJSONObject(j).getString("$refText");
            Type qType = ctx.get(kind);
            if (jQTypes.length() == 1) return qType;
            else t.addType(qType);
        }
        return t;
    }

    public static LTOL deserializeLTOL(JSONObject jPhi, TypingContext parentContext) throws Exception {
        return deserializeLTOL(jPhi, parentContext, parentContext);
    }

    public static LTOL deserializeLTOL(JSONObject jPhi, TypingContext parentContext,
                                       TypingContext observationContext) throws Exception {
        String type = jPhi.getString("$type");
        LTOL phi;
        Expression obs;
        TypingContext ctx = new TypingContext();
        ctx.setAll(parentContext);
        ctx.set(Config.chanLabel, Enum.getEnum(Config.channelLabel));
        TypingContext obsCtx = new TypingContext();
        obsCtx.setAll(observationContext);
        obsCtx.set(Config.chanLabel, Enum.getEnum(Config.channelLabel));

        JSONArray jQuants = jPhi.optJSONArray("quants");
        List<TypedVariable> quantVars = new ArrayList<>();
        if (jQuants != null && jQuants.length() > 0) {
            for (int i = 0; i < jQuants.length(); i++) {
                JSONObject jq = jQuants.getJSONObject(i);
                String qName = jq.getString("name");
                Type qType;
                if (jq.has("anyKind")) {
                    String anyKind = jq.getString("anyKind");
                    if (!"Agent".equals(anyKind)) {
                        throw new ParsingException("Unsupported quantifier kind: " + anyKind);
                    }
                    qType = new UnionType(new ArrayList<>(Config.getAgentType().getTypes()));
                } else {
                    qType = deserializeQType(jq.getJSONArray("kinds"), ctx);
                }
                quantVars.add(new TypedVariable<Type>(qType, qName));
                ctx.set(qName, qType);
                obsCtx.set(qName, qType);
            }
            LTOL result = deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx);
            // Quantifiers are written left-to-right; the leftmost is outermost.
            for (int i = jQuants.length() - 1; i >= 0; i--) {
                JSONObject jq = jQuants.getJSONObject(i);
                switch (jq.getString("op")) {
                    case "forall":
                        result = new BigAnd(quantVars.get(i), result);
                        break;
                    case "exists":
                        result = new BigOr(quantVars.get(i), result);
                    default:
                        break;
                }
            }
            return result;
        }


        switch (type) {
            case "Ltol":
                return deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx);
            case "Globally":
                return new Globally(deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx));
            case "Finally":
                return new Eventually(deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx));
            case "Next":
                return new Next(deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx));
            case "Neg":
                return new recipe.lang.ltol.Not(deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx));
            case "CompoundExpr":
            case "BinExpr":
            case "Comparison":
                LTOL lhs = deserializeLTOLorExpr(jPhi.getJSONObject("left"), ctx, obsCtx);
                if (!jPhi.has(("operator"))) {
                    return lhs;

                }
                LTOL rhs = deserializeLTOLorExpr(jPhi.getJSONObject("right"), ctx, obsCtx);
                String op = jPhi.getString("operator");
                switch (op) {
                    case "&":
                        return new recipe.lang.ltol.And(lhs, rhs);
                    case "|":
                        return new recipe.lang.ltol.Or(lhs, rhs);
                    case "->":
                        return new recipe.lang.ltol.Or(new recipe.lang.ltol.Not(lhs), rhs);
                    case "<->":
                        return new recipe.lang.ltol.Iff(lhs, rhs);
                    case "==":
                    case "=":
                        return new recipe.lang.ltol.Iff(lhs, rhs);
                    case "!=":
                        return new recipe.lang.ltol.Not(
                            new recipe.lang.ltol.Iff(lhs, rhs));
                    case "U":
                        return new recipe.lang.ltol.Until(lhs, rhs);
                    case "W":
                        return new recipe.lang.ltol.Or(
                            new recipe.lang.ltol.Globally(lhs),
                            new recipe.lang.ltol.Until(lhs, rhs));
                    case "R":
                        return new recipe.lang.ltol.Not(
                            new recipe.lang.ltol.Until(
                                new recipe.lang.ltol.Not(lhs),
                                new recipe.lang.ltol.Not(rhs)));
                    default:
                        throw new Exception("Unexpected operator " + op);
                }
            case "Diamond":
                obs = deserializeExpr(jPhi.getJSONObject("obs"), obsCtx);
                phi = deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx);
                return new Necessary(new Observation(obs), phi);
            case "Box":
                obs = deserializeExpr(jPhi.getJSONObject("obs"), obsCtx);
                phi = deserializeLTOLorExpr(jPhi.getJSONObject("expr"), ctx, obsCtx);
                return new Possibly(new Observation(obs), phi);
            case "Expr":
                try {
                    return deserializeLTOL(jPhi.getJSONObject("left"), ctx, obsCtx);
                }
                catch (ParsingException e) {
                    return new Atom(deserializeExpr(jPhi.getJSONObject("left"), ctx));
                }
            default:
                throw new ParsingException(String.format("Cannot deserialize %s into LTOL", type));
        }
    }

    public static LTOL deserializeLTOLorExpr(JSONObject jPhi, TypingContext ctx) throws Exception {
        return deserializeLTOLorExpr(jPhi, ctx, ctx);
    }

    public static LTOL deserializeLTOLorExpr(JSONObject jPhi, TypingContext ctx,
                                             TypingContext observationContext) throws Exception {
        try {
            Expression expr = deserializeExpr(jPhi, ctx);
            return new Atom(expr);
        } catch (ParsingException notAnExpression) {
            return deserializeLTOL(jPhi, ctx, observationContext);
        }
    }
}
