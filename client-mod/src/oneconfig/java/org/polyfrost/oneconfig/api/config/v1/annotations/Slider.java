package org.polyfrost.oneconfig.api.config.v1.annotations;

import org.polyfrost.oneconfig.api.config.v1.ValueFormatter;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A number in a range, on an {@code int} or {@code float} field. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Slider {
	String title() default "";

	String description() default "";

	String category() default "";

	String subcategory() default "";

	float min() default 0f;

	/** Left at 0, the range is 0 to 100. */
	float max() default 0f;

	/** Left at 0, whole numbers step by 1 and the rest by a hundredth of the range. */
	float step() default 0f;

	/** How the value is shown beside the slider. */
	Class<? extends ValueFormatter> formatter() default ValueFormatter.class;
}
