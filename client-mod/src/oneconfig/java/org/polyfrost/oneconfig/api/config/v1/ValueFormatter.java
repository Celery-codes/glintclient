package org.polyfrost.oneconfig.api.config.v1;

/** Turns a slider's value into the text shown beside it. */
public interface ValueFormatter {
	String format(Number value);
}
