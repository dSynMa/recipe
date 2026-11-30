package recipe.lang.expressions.predicate;

import org.petitparser.parser.Parser;
import org.petitparser.parser.combinators.SettableParser;
import org.petitparser.parser.primitive.FailureParser;
import org.petitparser.parser.primitive.StringParser;
import org.petitparser.parser.primitive.CharacterParser;
import org.petitparser.tools.ExpressionBuilder;
import recipe.Config;
import recipe.lang.expressions.Expression;
import recipe.lang.expressions.Predicate;
import recipe.lang.expressions.TypedValue;
import recipe.lang.expressions.TypedVariable;
import recipe.lang.expressions.arithmetic.*;
import recipe.lang.store.Store;
import recipe.lang.types.Boolean;
import recipe.lang.types.Enum;
import recipe.lang.types.Type;
import recipe.lang.types.UnionType;
import recipe.lang.utils.TypingContext;
import recipe.lang.utils.exceptions.*;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static org.petitparser.parser.primitive.CharacterParser.of;

public abstract class Condition implements Expression<Boolean> {
    protected static String renderOperand(Expression<?> operand) {
        // Preserve grouping when a compound Boolean expression is used as an operand.
        return operand instanceof Condition ? "(" + operand + ")" : operand.toString();
    }

    protected static String renderNuXmvOperand(Expression<?> operand) {
        String rendered = operand.toNuXmv();
        return operand instanceof Condition ? "(" + rendered + ")" : rendered;
    }

	static TypedValue<Boolean> TRUE;
	static TypedValue<Boolean> FALSE;

	static {
		try {
			TRUE = new TypedValue<Boolean>(Boolean.getType(), "TRUE");
			FALSE = new TypedValue<Boolean>(Boolean.getType(), "FALSE");
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	public static TypedValue<Boolean> getTrue(){
		return TRUE;
	}

	public static TypedValue<Boolean> getFalse(){
		return FALSE;
	}

	public boolean isSatisfiedBy(Store store) throws AttributeTypeException, AttributeNotInStoreException, MismatchingTypeException, NotImplementedYetException {
		TypedValue value = valueIn(store);
		if(value.getValue().equals(true)){
			return true;
		} else{
			return false;
		}
	}

	public abstract TypedValue<Boolean> valueIn(Store store) throws AttributeNotInStoreException, AttributeTypeException, MismatchingTypeException, NotImplementedYetException;
	public abstract Expression<Boolean> simplify() throws AttributeNotInStoreException, AttributeTypeException, MismatchingTypeException, TypeCreationException, RelabellingTypeException;

	public static Parser typeParser(TypingContext context) throws Exception {
		return Condition.parser(context);
	}

	public static org.petitparser.parser.Parser parser(TypingContext context) throws Exception {
		SettableParser condition = SettableParser.undefined();

		ExpressionBuilder builder = new ExpressionBuilder();
		builder.group()
				.primitive(atomicParser(context, condition))
				.wrapper(of('(').trim(), of(')').trim(),
						(List<Expression<Boolean>> values) -> values.get(1));

		// negation is a prefix
		builder.group()
				.prefix(of('!').trim(), (List<Condition> values) -> new Not(values.get(1)));

		for(String pred : context.getPredicates()){
			builder.group()
					.prefix(StringParser.of(pred).seq(CharacterParser.word().not()).trim(), (List<Condition> values) -> new Predicate(pred, values.get(1)));
		}

		// Equality binds before conjunction; equivalence and implication bind after disjunction.
        builder.group()
                .left(StringParser.of("=").plus().trim(), (List<Condition> values) -> {
                    try {
                        return new IsEqualTo(values.get(0), values.get(2));
                    } catch (MismatchingTypeException e) {
                        throw new IllegalArgumentException(e);
                    }
                })
                .left(StringParser.of("!=").trim(), (List<Condition> values) -> new IsNotEqualTo(values.get(0), values.get(2)));
        builder.group()
                .left(of('&').plus().trim(), (List<Condition> values) -> new And(values.get(0), values.get(2)));
        builder.group()
                .left(of('|').plus().trim(), (List<Condition> values) -> new Or(values.get(0), values.get(2)));
        builder.group()
                .left(StringParser.of("<->").trim(), (List<Condition> values) -> {
                    try {
                        return new IsEqualTo(values.get(0), values.get(2));
                    } catch (MismatchingTypeException e) {
                        throw new IllegalArgumentException(e);
                    }
                });
        builder.group()
                .right(StringParser.of("->").trim(), (List<Condition> values) -> new Implies(values.get(0), values.get(2)));

		condition.set(builder.build());

		return condition;
	}

    /** State atoms for LTOL: Boolean connectives and grouping belong to the LTOL parser. */
    public static Parser atomicParser(TypingContext context) throws Exception {
        SettableParser arguments = SettableParser.undefined();
        arguments.set(parser(context));
        return atomicParser(context, arguments);
    }

    private static Parser atomicParser(TypingContext context, SettableParser condition) throws Exception {
		Parser primitiveBoolean =
				(context.getSubContext(Boolean.getType()).variableParser().map((TypedVariable<Boolean> value) -> {
					try {
						return new IsEqualTo<>(value, Condition.getTrue());
					} catch (MismatchingTypeException e) {
						e.printStackTrace();
						return null;
					}
				}))
						.or(Boolean.getType().valueParser().map((TypedValue<Boolean> value) -> {
							try {
								return new IsEqualTo<>(value, Condition.getTrue());
							} catch (MismatchingTypeException e) {
								e.printStackTrace();
								return null;
							}
						}))
                        .or(GuardReference.parser(context, condition));

		Parser arithmetic = ArithmeticExpression.parser(context);

		Parser enumEquality;
		UnionType agentType = Config.getAgentType();
		if(agentType.getTypes().size() > 0) {
			TypingContext agentTypingContext = context.getSubContext(Config.getAgentType());
			Parser agentParser = agentTypingContext.variableParser().or(context.variableParser().not()
                    .seq(Config.getAgentType().valueParser()).pick(1));
			enumEquality = (IsEqualTo.parser(agentParser).or(IsNotEqualTo.parser(agentParser)));
		} else{
			enumEquality = null;
		}

		for(String label : Enum.getEnumLabels()){
			recipe.lang.types.Enum enumm = Enum.getEnum(label);
			TypingContext enumTypingContext = context.getSubContext(enumm);
			Parser enummParser = enumTypingContext.variableParser().or(context.variableParser().not()
                .seq(enumm.valueParser()).pick(1));
			if (enumm.name().equals(Config.locationLabel)) {
				enummParser = enummParser.or(recipe.lang.utils.Parsing.myselfParser(context));
			}
			Parser enummEqualityParser = IsEqualTo.parser(enummParser).or(IsNotEqualTo.parser(enummParser));
			if(enumEquality == null){
				enumEquality = enummEqualityParser;
			}
			else{
				enumEquality = enumEquality.or(enummEqualityParser);
			}
		}

		if(enumEquality == null){
			enumEquality = FailureParser.withMessage("");
		}

        return enumEquality
						.or(IsEqualTo.parser(arithmetic))
						.or(IsNotEqualTo.parser(arithmetic))
						.or(IsGreaterOrEqualThan.parser(ArithmeticExpression.parser(context)))
						.or(IsGreaterThan.parser(ArithmeticExpression.parser(context)))
						.or(IsLessOrEqualThan.parser(ArithmeticExpression.parser(context)))
						.or(IsLessThan.parser(ArithmeticExpression.parser(context)))
						.or(primitiveBoolean).trim();
    }

	public abstract Expression<Boolean> relabel(Function<TypedVariable, Expression> relabelling) throws RelabellingTypeException, MismatchingTypeException;

	@Override
	public int hashCode(){
		return Objects.hash(this.toString());
	}

	@Override
	public java.lang.Boolean isValidAssignmentFor(TypedVariable var){
		return var.getType().accepts(getType());
	}

	@Override
	public Type getType(){
		return Boolean.getType();
	}
	@Override
	public boolean equals(Object expr){
		return this.toString().equals(expr.toString());
	}
}
