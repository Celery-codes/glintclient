package dev.glintclient.notes;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The calculator: a line of arithmetic worked out. Free of game classes.
 *
 * <p>It knows {@code + - * / % ^}, brackets, a few functions (sqrt, abs, floor, ceil,
 * round, min, max), pi and e, and four endings a number can have for counting items:
 * {@code k} (a thousand), {@code s} (a stack of 64), {@code sb} (a shulker box of 27
 * stacks) and {@code dc} (a double chest of 54), so {@code 3sb + 12s} is 5952.
 */
public final class Calc {
	/** What a line came to: a number, or why not. */
	public record Result(boolean ok, double value, String error) {
		static Result of(double value) {
			return new Result(true, value, "");
		}

		static Result error(String why) {
			return new Result(false, 0, why);
		}

		/** The number as text, or nothing for an error. */
		public String text() {
			return ok ? format(value) : "";
		}
	}

	private static final class Problem extends RuntimeException {
		Problem(String message) {
			super(message, null, false, false);
		}
	}

	public static final int STACK = 64;
	public static final int SHULKER = 27 * STACK;
	public static final int DOUBLE_CHEST = 54 * STACK;

	private final String text;
	private int at;

	private Calc(String text) {
		this.text = text;
	}

	/** Work a line out. An empty line is an error with no message. */
	public static Result evaluate(String line) {
		if (line == null || line.isBlank()) {
			return Result.error("");
		}
		Calc calc = new Calc(line);
		try {
			double value = calc.sum();
			calc.spaces();
			if (calc.at < calc.text.length()) {
				throw new Problem("Didn't expect \"" + calc.text.charAt(calc.at) + "\"");
			}
			if (Double.isNaN(value) || Double.isInfinite(value)) {
				throw new Problem("Not a number");
			}
			return Result.of(value);
		} catch (Problem problem) {
			return Result.error(problem.getMessage());
		}
	}

	/** A number as it is shown: whole if it is whole, otherwise up to six decimals, never in powers of ten. */
	public static String format(double value) {
		if (value == Math.rint(value) && Math.abs(value) < 1e15) {
			return Long.toString((long) value);
		}
		BigDecimal rounded = new BigDecimal(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
		String plain = rounded.toPlainString();
		return plain.equals("-0") ? "0" : plain;
	}

	private void spaces() {
		while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
			at++;
		}
	}

	private boolean take(char wanted) {
		spaces();
		if (at < text.length() && text.charAt(at) == wanted) {
			at++;
			return true;
		}
		return false;
	}

	private double sum() {
		double value = product();
		while (true) {
			if (take('+')) {
				value += product();
			} else if (take('-')) {
				value -= product();
			} else {
				return value;
			}
		}
	}

	private double product() {
		double value = signed();
		while (true) {
			if (take('*') || take('×')) {
				value *= signed();
			} else if (take('/') || take('÷')) {
				double by = signed();
				if (by == 0) {
					throw new Problem("Can't divide by zero");
				}
				value /= by;
			} else if (take('%')) {
				double by = signed();
				if (by == 0) {
					throw new Problem("Can't divide by zero");
				}
				value %= by;
			} else {
				return value;
			}
		}
	}

	private double signed() {
		if (take('-')) {
			return -signed();
		}
		if (take('+')) {
			return signed();
		}
		double base = counted();
		// To the right first: 2^3^2 is 2^9, and -2^2 is -4.
		return take('^') ? Math.pow(base, signed()) : base;
	}

	/** A value with any endings that count items: 3s, 2sb, 1dc, 5k. */
	private double counted() {
		double value = value();
		while (at < text.length() && Character.isLetter(text.charAt(at))) {
			int start = at;
			while (at < text.length() && Character.isLetter(text.charAt(at))) {
				at++;
			}
			String ending = text.substring(start, at).toLowerCase(java.util.Locale.ROOT);
			value *= switch (ending) {
				case "k" -> 1000;
				case "s" -> STACK;
				case "sb" -> SHULKER;
				case "dc" -> DOUBLE_CHEST;
				default -> throw new Problem("Don't know \"" + ending + "\"");
			};
		}
		return value;
	}

	private double value() {
		spaces();
		if (at >= text.length()) {
			throw new Problem("Unfinished");
		}
		char first = text.charAt(at);
		if (first == '(') {
			at++;
			double inside = sum();
			if (!take(')')) {
				throw new Problem("Missing )");
			}
			return inside;
		}
		if (Character.isDigit(first) || first == '.') {
			int start = at;
			while (at < text.length() && (Character.isDigit(text.charAt(at)) || text.charAt(at) == '.')) {
				at++;
			}
			try {
				return Double.parseDouble(text.substring(start, at));
			} catch (NumberFormatException e) {
				throw new Problem("\"" + text.substring(start, at) + "\" isn't a number");
			}
		}
		if (Character.isLetter(first)) {
			int start = at;
			while (at < text.length() && Character.isLetter(text.charAt(at))) {
				at++;
			}
			return named(text.substring(start, at).toLowerCase(java.util.Locale.ROOT));
		}
		throw new Problem("Didn't expect \"" + first + "\"");
	}

	private double named(String name) {
		switch (name) {
			case "pi":
				return Math.PI;
			case "e":
				return Math.E;
			default:
				break;
		}
		if (!take('(')) {
			throw new Problem("Don't know \"" + name + "\"");
		}
		double first = sum();
		double second = 0;
		boolean two = name.equals("min") || name.equals("max");
		if (two) {
			if (!take(',')) {
				throw new Problem(name + " takes two numbers");
			}
			second = sum();
		}
		if (!take(')')) {
			throw new Problem("Missing )");
		}
		return switch (name) {
			case "sqrt" -> {
				if (first < 0) {
					throw new Problem("No square root of a number below zero");
				}
				yield Math.sqrt(first);
			}
			case "abs" -> Math.abs(first);
			case "floor" -> Math.floor(first);
			case "ceil" -> Math.ceil(first);
			case "round" -> Math.rint(first) == first ? first : Math.floor(first + 0.5);
			case "min" -> Math.min(first, second);
			case "max" -> Math.max(first, second);
			default -> throw new Problem("Don't know \"" + name + "\"");
		};
	}
}
