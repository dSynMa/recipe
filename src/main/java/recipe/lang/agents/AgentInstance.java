package recipe.lang.agents;

import org.petitparser.context.Result;
import org.petitparser.parser.Parser;
import org.petitparser.parser.combinators.SettableParser;
import org.petitparser.parser.primitive.CharacterParser;
import org.petitparser.parser.primitive.FailureParser;
import recipe.lang.expressions.Expression;
import recipe.lang.expressions.TypedVariable;
import recipe.lang.expressions.predicate.Condition;
import recipe.lang.types.Boolean;
import recipe.lang.types.Enum;
import recipe.lang.utils.LazyParser;
import recipe.lang.utils.Parsing;
import recipe.lang.utils.TypingContext;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

public class AgentInstance {
    private String label;
    private Expression<Boolean> init;

    public String getLabel() {
        return label;
    }

    public String toString(){
        return getLabel();
    }

    public Expression<Boolean> getInit() {
        return init;
    }

    public void updateInit(Expression<Boolean> newInit) {
        this.init = newInit;
    }

    public Agent getAgent() {
        return agent;
    }

    private Agent agent;

    public AgentInstance(String label, Expression<Boolean> init, Agent agent) {
        this.label = Parsing.constantName(label);
        this.init = init;
        this.agent = agent;
    }

    public static Parser parser(Set<Agent> agents){
        Map<String,Agent> agentNames = new HashMap<>();
        agents.forEach((x) -> {
            agentNames.put(x.getName(), x);
        });

        Map<String, Map<String, TypedVariable>> agentLocalVars = new HashMap<>();
        agents.forEach((x) -> agentLocalVars.put(x.getName(), x.getStore().getAttributes()));

        AtomicReference<TypingContext> context = new AtomicReference<>(new TypingContext());

        Parser agentParser = Parsing.disjunctiveStringParser(new ArrayList(agentNames.keySet()))
                .map((String val) -> {
                    TypingContext contextt = new TypingContext();
                    for(TypedVariable tv : agentLocalVars.get(val).values()){
                        contextt.set(tv.getName(), tv.getType());
                    }
                    context.get().clear();
                    context.get().setAll(contextt);
                    return val;
                });

        Parser parser = (agentParser.trim()
                .seq(CharacterParser.of('(').trim())
                .seq(CharacterParser.word().plus().flatten().trim())
                .seq(CharacterParser.of(',').trim())
                .seq(new LazyParser<TypingContext>((TypingContext contextt) -> {
                    try {
                        return Condition.parser(contextt);
                    } catch (Exception e) {
                        e.printStackTrace();
                        return FailureParser.withMessage("Failed to parse initial condition in AgentInstance.");
                    }
                }, context.get()).trim())
                .seq(CharacterParser.of(')').trim())
                .map((List<Object> values) -> {
                    return new AgentInstance(Parsing.constantName((String) values.get(2)), (Expression<Boolean>) values.get(4), agentNames.get((String) values.get(0)));
                }));
                //.or(agentParser.map((String value) -> {
                //    return new AgentInstance("", Condition.getTrue(), agentNames.get(value));
                // }));

        return parser;
    }

    private static final class InstanceSpec {
        final String agentName;
        final String instanceName;
        final String initializer;

        InstanceSpec(String agentName, String instanceName, String initializer) {
            this.agentName = agentName;
            this.instanceName = instanceName;
            this.initializer = initializer;
        }
    }

    /** Parses a list of instances, then resolves initializers with all instance names in scope. */
    public static Parser listParser(Set<Agent> agents) {
        Map<String, Agent> agentNames = new HashMap<>();
        agents.forEach(agent -> agentNames.put(agent.getName(), agent));

        Map<String, Map<String, TypedVariable>> agentLocalVars = new HashMap<>();
        agents.forEach(agent -> agentLocalVars.put(agent.getName(), agent.getStore().getAttributes()));

        Parser agentParser = Parsing.disjunctiveStringParser(new ArrayList<>(agentNames.keySet()));
        Parser instance = agentParser.trim()
            .seq(CharacterParser.of('(').trim())
            .seq(CharacterParser.word().plus().flatten().trim())
            .seq(CharacterParser.of(',').trim())
            .seq(balancedExpression().trim())
            .seq(CharacterParser.of(')').trim())
            .map(values -> {
                List<Object> parts = (List<Object>) values;
                return new InstanceSpec(
                    (String) parts.get(0),
                    (String) parts.get(2),
                    (String) parts.get(4));
            });

        return instance.separatedBy(CharacterParser.of('|').trim())
            .map(specs -> buildInstances((List<?>) specs, agentNames, agentLocalVars));
    }

    private static Parser balancedExpression() {
        SettableParser expression = SettableParser.undefined();
        Parser plain = CharacterParser.noneOf("()").star().flatten();
        Parser grouped = CharacterParser.of('(')
            .seq(expression)
            .seq(CharacterParser.of(')'))
            .flatten();
        expression.set(plain.seq(grouped.star()).flatten());
        return expression;
    }

    private static List<AgentInstance> buildInstances(List<?> rawSpecs,
                                                     Map<String, Agent> agentNames,
                                                     Map<String, Map<String, TypedVariable>> agentLocalVars) {
        List<InstanceSpec> specs = new ArrayList<>();
        for (Object value : rawSpecs) {
            if (value instanceof InstanceSpec) specs.add((InstanceSpec) value);
        }
        List<String> instanceNames = new ArrayList<>(specs.size());
        for (InstanceSpec spec : specs) instanceNames.add(spec.instanceName);

        Enum locationType;
        try {
            locationType = Enum.getEnum(recipe.Config.locationLabel);
            locationType.setValues(instanceNames);
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not resolve the location type", e);
        }

        TypingContext instanceContext = new TypingContext();
        for (String instanceName : instanceNames) {
            instanceContext.set(instanceName, locationType);
        }

        List<AgentInstance> instances = new ArrayList<>(specs.size());
        for (InstanceSpec spec : specs) {
            Agent agent = agentNames.get(spec.agentName);
            if (agent == null) {
                throw new IllegalArgumentException("Unknown agent type '" + spec.agentName + "'");
            }
            TypingContext context = new TypingContext();
            context.setAll(instanceContext);
            for (TypedVariable variable : agentLocalVars.get(spec.agentName).values()) {
                context.set(variable.getName(), variable.getType());
            }
            Result parsed;
            try {
                parsed = Condition.parser(context).end().parse(spec.initializer);
            } catch (Exception e) {
                throw new IllegalArgumentException("Could not parse initial condition for instance '"
                    + spec.instanceName + "'", e);
            }
            if (!parsed.isSuccess()) {
                throw new IllegalArgumentException("Could not parse initial condition for instance '"
                    + spec.instanceName + "': " + parsed.getMessage());
            }
            instances.add(new AgentInstance(
                Parsing.constantName(spec.instanceName),
                (Expression<Boolean>) parsed.get(),
                agent));
        }
        return instances;
    }
}
